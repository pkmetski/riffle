package com.riffle.core.catalog.gutenberg

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

class GutenbergHttpClientTest {

    private data class Canned(val status: HttpStatusCode, val body: String = "")

    private val responses = ArrayDeque<Canned>()
    private val requests = mutableListOf<HttpRequestData>()

    private fun enqueue(status: Int = 200, body: String = "") {
        responses.addLast(Canned(HttpStatusCode.fromValue(status), body))
    }

    private fun newClient() = GutenbergHttpClient(
        client = HttpClient(
            MockEngine { request ->
                requests += request
                val canned = responses.removeFirst()
                respond(canned.body, canned.status)
            },
        ),
        userAgent = "Riffle/test",
        retryDelaysMs = listOf(0L, 0L),
    )

    @Test
    fun `succeeds on first 200`() = runTest {
        enqueue(body = "hello")
        val body = newClient().getString("https://gutendex.test/x")
        assertEquals("hello", body)
    }

    @Test
    fun `retries once on 429 then succeeds`() = runTest {
        enqueue(status = 429)
        enqueue(body = "world")
        val body = newClient().getString("https://gutendex.test/x")
        assertEquals("world", body)
        assertEquals(2, requests.size)
    }

    @Test
    fun `retries once on 503 then succeeds`() = runTest {
        // gutenberg.org's EPUB mirror occasionally 503s during mirror rotation — verify the
        // retry schedule covers that in addition to the standard 429.
        enqueue(status = 503)
        enqueue(body = "world")
        val body = newClient().getString("https://gutendex.test/x")
        assertEquals("world", body)
        assertEquals(2, requests.size)
    }

    @Test
    fun `throws after three 429s`() = runTest {
        repeat(3) { enqueue(status = 429) }
        try {
            newClient().getString("https://gutendex.test/x")
            fail("expected GutenbergHttpException")
        } catch (e: GutenbergHttpException) {
            assertEquals(429, e.code)
        }
    }

    @Test
    fun `non-retryable error is not retried`() = runTest {
        enqueue(status = 500)
        try {
            newClient().getString("https://gutendex.test/x")
            fail("expected exception")
        } catch (e: GutenbergHttpException) {
            assertEquals(500, e.code)
        }
        assertEquals(1, requests.size)
    }

    @Test
    fun `user-agent is sent`() = runTest {
        enqueue(body = "ok")
        newClient().getString("https://gutendex.test/x")
        val ua = requests.single().headers[HttpHeaders.UserAgent]
        assertTrue(ua?.startsWith("Riffle/") == true, "expected Riffle UA, got $ua")
    }

    @Test
    fun `ping returns true on 200 and false on 404`() = runTest {
        enqueue(status = 200)
        enqueue(status = 404)
        val http = newClient()
        assertTrue(http.ping("https://gutendex.test/x"))
        assertTrue(!http.ping("https://gutendex.test/y"))
    }
}
