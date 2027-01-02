package com.riffle.core.catalog.radioes

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteReadChannel

/**
 * Multiplatform stand-in for the OkHttp mock web server: an ordered response queue served by a Ktor
 * [MockEngine] plus a list of captured requests. `enqueue`/`requestCount` mirror the old mock-server
 * surface the migrated suites used, so the request/response assertions stay equivalent while the
 * tests now run on both the JVM and iOS targets.
 */
internal class FakeHttpServer {

    private data class Enqueued(val status: HttpStatusCode, val body: ByteArray)

    private val queue = ArrayDeque<Enqueued>()
    val requests = mutableListOf<HttpRequestData>()
    val requestCount: Int get() = requests.size

    fun enqueue(body: String = "", status: Int = 200) {
        queue.add(Enqueued(HttpStatusCode.fromValue(status), body.encodeToByteArray()))
    }

    fun enqueueBytes(body: ByteArray, status: Int = 200) {
        queue.add(Enqueued(HttpStatusCode.fromValue(status), body))
    }

    val engine = MockEngine { request ->
        requests.add(request)
        val next = queue.removeFirst()
        respond(
            content = ByteReadChannel(next.body),
            status = next.status,
            headers = headersOf(HttpHeaders.ContentType, "application/json"),
        )
    }
}

internal fun HttpRequestData.header(name: String): String? = headers[name]

internal fun HttpRequestData.pathAndQuery(): String = url.encodedPathAndQuery
