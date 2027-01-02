package com.riffle.core.catalog.radioes

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.http.HttpHeaders
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

class RadioEsHttpClientTest {

    private lateinit var server: FakeHttpServer
    private lateinit var httpClient: HttpClient
    private lateinit var client: RadioEsHttpClient

    @BeforeTest
    fun setUp() {
        server = FakeHttpServer()
        httpClient = HttpClient(server.engine)
        client = RadioEsHttpClient(
            client = httpClient,
            userAgent = "Riffle/test",
            retryDelaysMs = emptyList(),
        )
    }

    @AfterTest
    fun tearDown() {
        httpClient.close()
    }

    @Test
    fun `getString returns body on 200`() = runTest {
        server.enqueue(body = """{"ok":true}""", status = 200)
        val result = client.getString("https://radioes.test/podcasts/search")
        assertEquals("""{"ok":true}""", result)
    }

    @Test
    fun `getString retries once on 429 then succeeds`() = runTest {
        server.enqueue(status = 429)
        server.enqueue(body = "{}", status = 200)
        val clientWithOneRetry = RadioEsHttpClient(
            client = httpClient,
            userAgent = "Riffle/test",
            retryDelaysMs = listOf(0L),
        )
        val result = clientWithOneRetry.getString("https://radioes.test/")
        assertEquals("{}", result)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `getString throws RadioEsHttpException on 404`() = runTest {
        server.enqueue(status = 404)
        try {
            client.getString("https://radioes.test/")
            fail("Expected RadioEsHttpException")
        } catch (e: RadioEsHttpException) {
            assertEquals(404, e.code)
        }
    }

    @Test
    fun `ping returns true on 200`() = runTest {
        server.enqueue(status = 200)
        assertTrue(client.ping("https://radioes.test/"))
    }

    @Test
    fun `ping returns false on network failure`() = runTest {
        val failingClient = HttpClient(MockEngine { throw RuntimeException("boom") })
        val failing = RadioEsHttpClient(
            client = failingClient,
            userAgent = "Riffle/test",
            retryDelaysMs = emptyList(),
        )
        assertFalse(failing.ping("https://radioes.test/"))
        failingClient.close()
    }

    @Test
    fun `getString sends User-Agent header`() = runTest {
        server.enqueue(body = "{}", status = 200)
        client.getString("https://radioes.test/")
        assertEquals("Riffle/test", server.requests.first().header(HttpHeaders.UserAgent))
    }

    @Test
    fun `getString sends Accept header for JSON`() = runTest {
        server.enqueue(body = "{}", status = 200)
        client.getString("https://radioes.test/")
        val accept = server.requests.first().header(HttpHeaders.Accept) ?: ""
        assertTrue(accept.contains("application/json"), "Accept should mention application/json, got: $accept")
    }
}
