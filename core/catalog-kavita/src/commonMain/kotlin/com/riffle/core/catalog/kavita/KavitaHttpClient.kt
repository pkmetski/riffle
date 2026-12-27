package com.riffle.core.catalog.kavita

import io.ktor.client.HttpClient
import io.ktor.client.request.accept
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.head
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.util.date.getTimeMillis
import kotlin.concurrent.Volatile

/**
 * Thin Ktor wrapper for Kavita's REST API. Stamps `Authorization: Bearer <jwt>` on every request.
 * Unlike Komga's static Basic header, Kavita JWTs expire — so on a 401 the client re-exchanges the
 * stored API key for a fresh JWT (once) and retries the request transparently. Callers only supply
 * the URL path/body.
 */
class KavitaHttpClient(
    private val client: HttpClient,
    private val baseUrl: String,
    private val apiKey: String,
    initialJwt: String,
    private val userAgent: String = "Riffle/dev kavita-source",
) {

    @Volatile
    private var jwt: String = initialJwt

    /** The current bearer token. Updated in place when a 401 forces a re-exchange. */
    fun currentJwt(): String = jwt

    /** Re-exchange the stored API key for a fresh JWT, updating [currentJwt]. Returns true on success. */
    suspend fun reauthenticate(): Boolean {
        val fresh = exchangeKavitaApiKeyForJwt(client, baseUrl, apiKey, userAgent) ?: return false
        jwt = fresh
        return true
    }

    /**
     * Proactively refresh the JWT when it is expired or within [TOKEN_REFRESH_SKEW_SECONDS] of expiry.
     * Used by handle-based download paths ([KavitaCatalog.fetchFile]) that hand the bearer token to an
     * external downloader and so cannot react to a downstream 401 the way [withReauth] does.
     */
    suspend fun ensureFreshToken() {
        val exp = kavitaJwtExpiryEpochSeconds(jwt) ?: return
        val nowSeconds = getTimeMillis() / 1000
        if (nowSeconds >= exp - TOKEN_REFRESH_SKEW_SECONDS) reauthenticate()
    }

    suspend fun getString(url: String): String {
        val response = withReauth {
            client.get(url) {
                applyAuth()
                accept(ContentType.Application.Json)
            }
        }
        return readSuccessOrThrow("GET", url, response)
    }

    suspend fun ping(url: String): Boolean = try {
        client.head(url) { applyAuth() }.status.isSuccess()
    } catch (_: Exception) {
        false
    }

    suspend fun postJson(url: String, jsonBody: String): String =
        withReauth {
            client.post(url) {
                applyAuth()
                accept(ContentType.Application.Json)
                contentType(ContentType.Application.Json)
                setBody(jsonBody)
            }
        }.let { readSuccessOrThrow("POST", url, it) }

    suspend fun postJsonDiscard(url: String, jsonBody: String) {
        val response = withReauth {
            client.post(url) {
                applyAuth()
                contentType(ContentType.Application.Json)
                setBody(jsonBody)
            }
        }
        readSuccessOrThrow("POST", url, response)
    }

    suspend fun delete(url: String) {
        val response = withReauth { client.delete(url) { applyAuth() } }
        readSuccessOrThrow("DELETE", url, response)
    }

    suspend fun getBytes(url: String): ByteArray {
        val response = withReauth { client.get(url) { applyAuth() } }
        if (!response.status.isSuccess()) {
            throw KavitaHttpException(
                code = response.status.value,
                url = url,
                method = "GET",
                statusMessage = response.status.description,
            )
        }
        return response.bodyAsBytes()
    }

    suspend fun getStatus(url: String): Int = try {
        withReauth { client.get(url) { applyAuth() } }.status.value
    } catch (_: Exception) {
        -1
    }

    private fun io.ktor.client.request.HttpRequestBuilder.applyAuth() {
        header(HttpHeaders.Authorization, "Bearer $jwt")
        header(HttpHeaders.UserAgent, userAgent)
    }

    /**
     * Run [request]; on a 401 re-exchange the API key for a fresh JWT and retry exactly once. A
     * second 401 (or a failed exchange) surfaces as the original 401 via [readSuccessOrThrow]. This
     * is Kavita's expiry story: tokens are short-lived, the API key is durable.
     */
    private suspend inline fun withReauth(request: () -> HttpResponse): HttpResponse {
        val first = request()
        if (first.status.value != 401) return first
        if (!reauthenticate()) return first
        return request()
    }

    private suspend fun readSuccessOrThrow(method: String, url: String, response: HttpResponse): String {
        val bodyStr = runCatching { response.bodyAsText() }.getOrDefault("")
        if (!response.status.isSuccess()) {
            val truncated = if (bodyStr.length > 500) bodyStr.take(500) + "…(truncated)" else bodyStr
            throw KavitaHttpException(
                code = response.status.value,
                url = url,
                method = method,
                statusMessage = response.status.description,
                responseBody = truncated,
            )
        }
        return bodyStr
    }

    private companion object {
        const val TOKEN_REFRESH_SKEW_SECONDS = 30L
    }
}

class KavitaHttpException(
    val code: Int,
    val url: String,
    val method: String = "?",
    val statusMessage: String = "",
    val responseBody: String = "",
) : Exception(
    buildString {
        append("Kavita HTTP ").append(code).append(' ').append(method).append(' ').append(url)
        if (statusMessage.isNotBlank()) append(" — ").append(statusMessage)
        if (responseBody.isNotBlank()) append(" | body: ").append(responseBody)
    },
) {
    constructor(code: Int, url: String, message: String) : this(
        code = code,
        url = url,
        method = "?",
        statusMessage = message,
        responseBody = "",
    )
}
