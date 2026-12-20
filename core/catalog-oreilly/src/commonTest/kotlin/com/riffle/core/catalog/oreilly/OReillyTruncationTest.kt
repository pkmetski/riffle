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
import kotlinx.io.readByteArray
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Detection of O'Reilly's anonymous/entitlement DRM "sample" (or an error page) vs real content.
 *
 * The content endpoint returns the reader-view fragment wrapped in `<div id="sbo-rt-content">`; a
 * sample/error page lacks that container. Detection keys on the container's presence — NOT on the
 * packaged `file_size`, which is not comparable to the fragment size and falsely flagged complete
 * content (notably a short TOC) as truncated, aborting synthesis.
 */
class OReillyTruncationTest {

    @Test
    fun `a reader-content fragment is accepted even when far smaller than the packaged file size`() {
        // Real TOC fragment captured from the live API: 3.6KB of complete, well-formed content whose
        // packaged file_size was 46KB. The old size-ratio check wrongly rejected this.
        val toc = "<div id=\"sbo-rt-content\"><nav id=\"toc\"><ol><li><a href=\"Chapter_01.xhtml\">Intro</a></li></ol></nav></div>"
        assertTrue(OReillyCatalog.isReaderContent(toc))
    }

    @Test
    fun `a short front-matter fragment is accepted`() {
        assertTrue(OReillyCatalog.isReaderContent("<div id=\"sbo-rt-content\"><p>Copyright</p></div>"))
    }

    @Test
    fun `a sample or error page without the reader container is rejected`() {
        assertFalse(OReillyCatalog.isReaderContent("<html><body><h1>Sign in to read this</h1></body></html>"))
        assertFalse(OReillyCatalog.isReaderContent(""))
    }

    @Test
    fun `bulk synthesis completes when a chapter fragment is small but complete`() = runTest {
        // Regression: the content endpoint returns a reader fragment far smaller than the declared
        // file_size (TOC 3.6KB vs 46KB). Synthesis must NOT abort on it.
        val itemId = "9781234567890"
        val urn = "urn:orm:book:$itemId"
        val smallButComplete = "<div id=\"sbo-rt-content\"><nav><ol><li>Only a few entries</li></ol></nav></div>"
        val fullChapter = "<div id=\"sbo-rt-content\"><p>${"x".repeat(5000)}</p></div>"
        val engine = MockEngine { request ->
            val pq = request.url.encodedPathAndQuery
            val json = headersOf(HttpHeaders.ContentType, "application/json")
            when {
                pq.contains("toc.xhtml?download=false") -> respond(smallButComplete, HttpStatusCode.OK)
                pq.contains("?download=false") -> respond(fullChapter, HttpStatusCode.OK)
                pq.startsWith("/api/v2/epubs/$urn/spine/") -> respond(
                    """{"count":2,"next":null,"results":[
                        {"reference_id":"$itemId-/toc.xhtml","title":"Contents"},
                        {"reference_id":"$itemId-/ch01.html","title":"Chapter 1"}
                    ]}""",
                    HttpStatusCode.OK, json,
                )
                pq.startsWith("/api/v2/epubs/$urn/files/") -> respond(
                    """{"count":2,"next":null,"results":[
                        {"full_path":"toc.xhtml","media_type":"application/xhtml+xml","kind":"chapter","file_size":46168},
                        {"full_path":"ch01.html","media_type":"application/xhtml+xml","kind":"chapter","file_size":107160}
                    ]}""",
                    HttpStatusCode.OK, json,
                )
                else -> respond("""{"identifier":"$itemId","title":"Test Book","language":"en"}""", HttpStatusCode.OK, json)
            }
        }
        val client = HttpClient(engine)
        try {
            val api = OReillyApi(client, cookieHeader = "orm-jwt=x", baseUrl = "http://test")
            val catalog = OReillyCatalog(api = api, bytesClient = client, cookieHeader = "orm-jwt=x")
            val bytes = catalog.withFileStream(itemId, BookFormat.Epub, handleHint = null) { stream ->
                stream.channel.readRemaining().readByteArray()
            }
            assertTrue(bytes.size > 1000, "a complete EPUB should be synthesized, not aborted on a small fragment")
        } finally {
            client.close()
        }
    }
}
