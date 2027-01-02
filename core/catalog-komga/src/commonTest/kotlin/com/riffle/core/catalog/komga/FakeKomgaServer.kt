package com.riffle.core.catalog.komga

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteReadChannel

/**
 * Multiplatform stand-in for the OkHttp MockWebServer the Komga catalog tests used before the
 * Ktor MockEngine migration. [enqueue] queues responses in order; every request is recorded so
 * tests can assert on method/path/auth/body. [takeRequest] consumes the recorded log FIFO (like
 * MockWebServer) while [requestCount] reports the total received — the two are independent so a
 * test can inspect some requests and still assert the total.
 */
class FakeKomgaServer {

    data class Recorded(
        val method: String,
        val path: String,
        val authorization: String?,
        val body: ByteArray,
    ) {
        fun bodyUtf8(): String = body.decodeToString()
    }

    private data class Resp(val status: HttpStatusCode, val body: ByteArray)

    private val queue = ArrayDeque<Resp>()
    private val recorded = mutableListOf<Recorded>()
    private var takeCursor = 0

    val requestCount: Int get() = recorded.size

    fun enqueue(body: String = "", status: Int = 200) {
        queue.addLast(Resp(HttpStatusCode.fromValue(status), body.encodeToByteArray()))
    }

    fun enqueueBytes(bytes: ByteArray, status: Int = 200) {
        queue.addLast(Resp(HttpStatusCode.fromValue(status), bytes))
    }

    fun takeRequest(): Recorded = recorded[takeCursor++]

    val engine = MockEngine { request ->
        recorded.add(
            Recorded(
                method = request.method.value,
                path = request.url.encodedPathAndQuery,
                authorization = request.headers[HttpHeaders.Authorization],
                body = request.body.toByteArray(),
            ),
        )
        val resp = if (queue.isEmpty()) Resp(HttpStatusCode.OK, ByteArray(0)) else queue.removeFirst()
        respond(ByteReadChannel(resp.body), resp.status, headersOf())
    }
}

internal const val KOMGA_TEST_BASE_URL: String = "https://komga.test"

internal fun komgaCatalog(server: FakeKomgaServer): KomgaCatalog {
    val header = buildBasicAuthHeader("user", "pass")
    val client = HttpClient(server.engine)
    val config = KomgaCatalogConfig(
        baseUrl = KOMGA_TEST_BASE_URL,
        basicAuthHeader = header,
        insecureAllowed = true,
    )
    return KomgaCatalog(config, KomgaHttpClient(client, header), client)
}
