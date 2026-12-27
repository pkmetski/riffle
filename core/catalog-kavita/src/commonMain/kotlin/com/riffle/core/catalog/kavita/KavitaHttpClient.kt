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
        val fresh = exchangeKavitaApiKeyForJwt(client, baseUrl, apiKey, userAgent) ?: return first
        jwt = fresh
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
