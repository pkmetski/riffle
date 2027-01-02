package com.riffle.core.catalog.oreilly

import com.riffle.core.catalog.BookFormat
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertTrue

class OReillyWithFileStreamTest {

    @Test
    fun `withFileStream reports positive contentLength before any chapter is fetched`() = runTest {
        val itemId = "9781098100000"
        val chapterBody = "<div id=\"sbo-rt-content\"><p>Hello world</p></div>"

        val engine = MockEngine { request ->
            val path = request.url.encodedPathAndQuery
            val json = when {
                path.contains("/spine/") ->
                    """{"count":1,"next":null,"results":[{"reference_id":"$itemId-/xhtml/ch01.xhtml","title":"Ch 1"}]}"""
                path.contains("/files/") && !path.contains("?download=false") ->
                    """{"count":1,"next":null,"results":[{"full_path":"xhtml/ch01.xhtml","media_type":"application/xhtml+xml","kind":"chapter","file_size":${chapterBody.length}}]}"""
                path.contains("?download=false") -> chapterBody
                else -> """{"identifier":"$itemId","title":"Test","language":"en"}"""
            }
            respond(json, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }

        val client = HttpClient(engine)
        val api = OReillyApi(client, cookieHeader = "orm-jwt=x", baseUrl = "https://oreilly.test")
        val catalog = OReillyCatalog(api = api, bytesClient = client, cookieHeader = "orm-jwt=x")

        var observedContentLength = -1L
        catalog.withFileStream(itemId, BookFormat.Epub, null) { stream ->
            observedContentLength = stream.contentLength
            stream.channel.readRemaining()
        }

        assertTrue(observedContentLength > 0L, "contentLength must be > 0 for progress reporting")
        client.close()
    }
}
