package com.riffle.core.catalog.chitanka

import com.riffle.core.catalog.FacetSelection
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Pins the browse pagination fix. chitanka.info paginates its Books listings via `.html/N` PATH
 * segments (`/books/category/x.html/2`), NOT the `?page=` query it silently ignores — so a single
 * listing response is not the whole catalogue. [ChitankaCatalog.browse] must follow the scraper's
 * parsed `nextPagePath` until the requested window is filled, then slice it to [pageSize].
 *
 * Before the fix, browse fetched one page and `drop(page * pageSize)` overshot it, so the browse
 * grid stopped after the first ~30 items with no way to load more (the reported bug). gramofonche
 * returns its whole listing on one page (no `nextPagePath`), so the same code path must still window
 * a single response without re-fetching.
 *
 * Runs in commonTest → exercises the shared (Android + iOS) code path via Ktor's multiplatform
 * [MockEngine].
 */
class ChitankaBrowsePaginationTest {

    private fun booksListing(ids: List<Int>, next: String?): String {
        val items = ids.joinToString("\n") { i ->
            """<li class="title"><a class="textlink" href="/text/$i-slug">Title $i</a></li>"""
        }
        val nextLi = if (next != null) """<li class="next"><a href="$next">next</a></li>""" else ""
        return """
            <html><body>
              <ul class="superlist fa-ul">$items</ul>
              <ul class="pagination">$nextLi</ul>
            </body></html>
        """.trimIndent()
    }

    private fun gramofoncheListing(ids: List<Int>): String {
        val items = ids.joinToString("\n") { i ->
            """<div><a href="/prikazki/slug$i/">Title $i</a></div>"""
        }
        return """
            <html><body>
              <div id="content-wrapper">$items</div>
            </body></html>
        """.trimIndent()
    }

    /** Builds a catalog whose HTTP is served by a path-routed [MockEngine]. Records request counts per path. */
    private fun catalogServing(
        host: String = "http://books.test",
        audiobooksHost: String = "http://audio.test",
        pages: Map<String, String>,
        requestCounts: MutableMap<String, Int> = mutableMapOf(),
    ): ChitankaCatalog {
        val engine = MockEngine { request ->
            val path = request.url.encodedPath
            requestCounts[path] = (requestCounts[path] ?: 0) + 1
            val body = pages[path]
            if (body == null) {
                respond(content = ByteReadChannel("not found"), status = HttpStatusCode.NotFound)
            } else {
                respond(content = ByteReadChannel(body), status = HttpStatusCode.OK)
            }
        }
        val client = HttpClient(engine)
        return ChitankaCatalog(
            http = ChitankaHttpClient(client = client, userAgent = "Riffle/test", retryDelaysMs = emptyList()),
            bytesClient = client,
            baseUrl = host,
            audiobooksBaseUrl = audiobooksHost,
        )
    }

    @Test
    fun `browse walks nextPagePath across category pages and windows them by pageSize`() = runTest {
        val cat = catalogServing(
            pages = mapOf(
                "/books/category/x" to booksListing(listOf(1, 2), next = "/books/category/x.html/2"),
                "/books/category/x.html/2" to booksListing(listOf(3, 4), next = "/books/category/x.html/3"),
                "/books/category/x.html/3" to booksListing(listOf(5), next = null),
            ),
        )
        val facet = FacetSelection("cat:x")

        val page0 = cat.browse(ChitankaCatalog.ROOT_BOOKS, page = 0, pageSize = 3, facet = facet)
        assertEquals(listOf("text/1-slug", "text/2-slug", "text/3-slug"), page0.map { it.id })

        val page1 = cat.browse(ChitankaCatalog.ROOT_BOOKS, page = 1, pageSize = 3, facet = facet)
        assertEquals(listOf("text/4-slug", "text/5-slug"), page1.map { it.id })

        val page2 = cat.browse(ChitankaCatalog.ROOT_BOOKS, page = 2, pageSize = 3, facet = facet)
        assertEquals(emptyList(), page2.map { it.id })
    }

    @Test
    fun `browse does not re-fetch a server page already walked for a previous window`() = runTest {
        val counts = mutableMapOf<String, Int>()
        val cat = catalogServing(
            pages = mapOf(
                "/books/category/x" to booksListing(listOf(1, 2), next = "/books/category/x.html/2"),
                "/books/category/x.html/2" to booksListing(listOf(3, 4), next = "/books/category/x.html/3"),
                "/books/category/x.html/3" to booksListing(listOf(5), next = null),
            ),
            requestCounts = counts,
        )
        val facet = FacetSelection("cat:x")

        cat.browse(ChitankaCatalog.ROOT_BOOKS, page = 0, pageSize = 3, facet = facet)
        cat.browse(ChitankaCatalog.ROOT_BOOKS, page = 1, pageSize = 3, facet = facet)

        // chitanka.info throttles aggressive clients (429). The session cache must keep each server
        // page to a single fetch even though the stateless page window re-walks from the start.
        assertEquals(1, counts["/books/category/x"])
        assertEquals(1, counts["/books/category/x.html/2"])
        assertEquals(1, counts["/books/category/x.html/3"])
    }

    @Test
    fun `browse windows a single-page gramofonche listing without re-fetching`() = runTest {
        val counts = mutableMapOf<String, Int>()
        val cat = catalogServing(
            pages = mapOf(
                "/prikazki/" to gramofoncheListing(listOf(1, 2, 3, 4, 5)),
            ),
            requestCounts = counts,
        )

        val page0 = cat.browse(ChitankaCatalog.ROOT_AUDIOBOOKS, page = 0, pageSize = 3, facet = null)
        assertEquals(listOf("prikazki/slug1", "prikazki/slug2", "prikazki/slug3"), page0.map { it.id })

        val page1 = cat.browse(ChitankaCatalog.ROOT_AUDIOBOOKS, page = 1, pageSize = 3, facet = null)
        assertEquals(listOf("prikazki/slug4", "prikazki/slug5"), page1.map { it.id })

        // Single-page listing (no nextPagePath): one network fetch total, re-windowed from cache.
        assertEquals(1, counts["/prikazki/"])
    }
}
