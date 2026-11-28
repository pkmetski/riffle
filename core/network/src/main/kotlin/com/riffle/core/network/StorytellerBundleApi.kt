package com.riffle.core.network

import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.head
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import io.ktor.http.contentLength
import io.ktor.http.isSuccess
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.IOException
import java.io.InputStream

/** A live, streaming Storyteller bundle body — valid only for the duration of the stream block. */
data class StorytellerBundleStream(val body: InputStream)

/**
 * Streaming access to the Storyteller `/synced` bundle (ADR 0027/0040). [block] runs while the
 * response is open and bytes arrive on demand, so the hundreds-of-MB readaloud bundle is never
 * buffered into memory — the earlier `client.get()` form forced Ktor to save the whole body first,
 * which OOM'd the 512 MB heap on large books.
 */
interface StorytellerBundleApi {
    /** Bounded-timeout stream for sidecar extraction so a wedged generation fails instead of hanging. */
    suspend fun <T> streamSidecar(
        baseUrl: String,
        bookId: String,
        token: String,
        insecureAllowed: Boolean,
        block: suspend (StorytellerBundleStream) -> T,
    ): NetworkResult<T>

    /** Unbounded stream for the full offline bundle download. */
    suspend fun <T> downloadBundle(
        baseUrl: String,
        bookId: String,
        token: String,
        insecureAllowed: Boolean,
        block: suspend (StorytellerBundleStream) -> T,
    ): NetworkResult<T>
}

fun interface StorytellerBundleProbeApi {
    suspend fun probeBundleSize(
        baseUrl: String,
        bookId: String,
        token: String,
        insecureAllowed: Boolean,
    ): NetworkResult<Long>
}

class StorytellerBundleApiImpl(
    private val client: HttpClient,
    private val sidecarCallTimeoutSeconds: Long = SIDECAR_CALL_TIMEOUT_SECONDS,
    private val sidecarStreamTimeoutSeconds: Long = SIDECAR_STREAM_TIMEOUT_SECONDS,
) : StorytellerBundleApi, StorytellerBundleProbeApi {

    override suspend fun <T> streamSidecar(
        baseUrl: String,
        bookId: String,
        token: String,
        insecureAllowed: Boolean,
        block: suspend (StorytellerBundleStream) -> T,
    ): NetworkResult<T> =
        withBundleStream(sidecarStreamTimeoutSeconds * 1_000L, baseUrl, bookId, token, insecureAllowed, block)

    override suspend fun <T> downloadBundle(
        baseUrl: String,
        bookId: String,
        token: String,
        insecureAllowed: Boolean,
        block: suspend (StorytellerBundleStream) -> T,
    ): NetworkResult<T> =
        withBundleStream(Long.MAX_VALUE, baseUrl, bookId, token, insecureAllowed, block)

    private suspend fun <T> withBundleStream(
        timeoutMs: Long,
        baseUrl: String,
        bookId: String,
        token: String,
        insecureAllowed: Boolean,
        block: suspend (StorytellerBundleStream) -> T,
    ): NetworkResult<T> {
        val effectiveClient = if (insecureAllowed) client.withInsecureTls() else client
        return KtorClassifier.classify {
            effectiveClient.withHttpByteStream(
                url = "$baseUrl/api/books/$bookId/synced",
                headers = mapOf(HttpHeaders.Authorization to "Bearer $token"),
                configureRequest = {
                    timeout {
                        connectTimeoutMillis = 30_000L
                        requestTimeoutMillis = timeoutMs
                        socketTimeoutMillis = if (timeoutMs == Long.MAX_VALUE) Long.MAX_VALUE else timeoutMs
                    }
                },
            ) { response ->
                currentCoroutineContext().ensureActive()
                block(StorytellerBundleStream(body = response.inputStream))
            }
        }
    }

    override suspend fun probeBundleSize(
        baseUrl: String,
        bookId: String,
        token: String,
        insecureAllowed: Boolean,
    ): NetworkResult<Long> {
        val effectiveClient = if (insecureAllowed) client.withInsecureTls() else client
        return try {
            val response = effectiveClient.head("$baseUrl/api/books/$bookId/synced") {
                header(HttpHeaders.Authorization, "Bearer $token")
                timeout {
                    requestTimeoutMillis = sidecarCallTimeoutSeconds * 1_000L
                    socketTimeoutMillis = sidecarCallTimeoutSeconds * 1_000L
                }
            }
            if (!response.status.isSuccess()) {
                return NetworkResult.Offline(IOException("HTTP ${response.status.value}"))
            }
            val length = response.contentLength()
                ?: return NetworkResult.Offline(IOException("Missing Content-Length"))
            NetworkResult.Success(length)
        } catch (e: IOException) {
            NetworkResult.Offline(e)
        }
    }

    private companion object {
        const val SIDECAR_CALL_TIMEOUT_SECONDS = 15L
        const val SIDECAR_STREAM_TIMEOUT_SECONDS = 240L
    }
}
