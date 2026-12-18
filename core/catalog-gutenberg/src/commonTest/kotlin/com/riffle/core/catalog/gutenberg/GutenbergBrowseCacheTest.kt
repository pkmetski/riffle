package com.riffle.core.catalog.gutenberg

import com.riffle.core.catalog.CatalogItem
import com.riffle.core.catalog.RemoteListingCache
import com.riffle.core.common.Clock
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Regression test: a rebuilt Gutenberg catalog sharing the [RemoteListingCache] serves a reopened
 * shelf from the parsed in-memory page instead of re-fetching Gutendex. Fails if the cache wiring in
 * [GutenbergCatalog.browse] is reverted.
 */
class GutenbergBrowseCacheTest {

    private val page = """
        { "count": 1, "next": null, "previous": null, "results": [ { "id": 1, "title": "X",
          "authors": [], "translators": [], "subjects": [], "bookshelves": [],
          "languages": ["en"], "copyright": false, "media_type": "Text", "formats": {},
          "download_count": 0 } ] }
    """.trimIndent()

    private class MutableClock(var millis: Long = 0L) : Clock {
        override fun nowMs(): Long = millis
        override fun nowNs(): Long = millis * 1_000_000L
    }

    private var requests = 0
    private lateinit var client: HttpClient

    private fun catalog(cache: RemoteListingCache<List<CatalogItem>>): GutenbergCatalog {
        val engine = MockEngine { _ ->
            requests++
            respond(page, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        client = HttpClient(engine)
        val http = GutenbergHttpClient(client = client, userAgent = "Riffle/test")
        return GutenbergCatalog(http = http, bytesClient = client, listingCache = cache)
    }

    @AfterTest
    fun tearDown() {
        if (::client.isInitialized) client.close()
    }

    @Test
    fun reopenedBrowseServesFromSharedCacheWithoutRefetching() = runTest {
        val sharedCache = RemoteListingCache<List<CatalogItem>>(ttlMs = 60_000L, clock = MutableClock(0L))

        val first = catalog(sharedCache).browse(GutenbergCatalog.ROOT_BOOKS, page = 0)
        client.close()
        val second = catalog(sharedCache).browse(GutenbergCatalog.ROOT_BOOKS, page = 0)

        assertEquals(1, first.size)
        assertEquals(1, second.size)
        assertEquals(1, requests)
    }

    @Test
    fun differentPageIsFetchedSeparately() = runTest {
        val sharedCache = RemoteListingCache<List<CatalogItem>>(ttlMs = 60_000L, clock = MutableClock(0L))

        catalog(sharedCache).browse(GutenbergCatalog.ROOT_BOOKS, page = 0)
        client.close()
        catalog(sharedCache).browse(GutenbergCatalog.ROOT_BOOKS, page = 1)

        assertEquals(2, requests)
    }
}
