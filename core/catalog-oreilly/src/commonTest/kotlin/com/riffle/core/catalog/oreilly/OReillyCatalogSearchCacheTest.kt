package com.riffle.core.catalog.oreilly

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
 * Regression test for O'Reilly browse caching: a reopened shelf must serve from the shared
 * [RemoteListingCache] instead of re-fetching the whole listing. Fails if the cache wiring in
 * [OReillyCatalog.browse] is reverted.
 */
class OReillyCatalogSearchCacheTest {

    private val BASE_URL = "http://test"

    private class MutableClock(var millis: Long = 0L) : Clock {
        override fun nowMs(): Long = millis
        override fun nowNs(): Long = millis * 1_000_000L
    }

    private var searchRequests = 0
    private lateinit var client: HttpClient

    private fun newClient(): HttpClient {
        val engine = MockEngine { request ->
            val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")
            if (request.url.encodedPath.startsWith("/api/v2/search/")) searchRequests++
            respond(
                """{"results":[{"archive_id":"1","ourn":"urn:orm:book:1","title":"T",""" +
                    """"authors":["A"],"format":"book","content_format":"book"}]}""",
                HttpStatusCode.OK,
                jsonHeaders,
            )
        }
        return HttpClient(engine)
    }

    private fun catalog(cache: RemoteListingCache<List<CatalogItem>>): OReillyCatalog {
        client = newClient()
        val api = OReillyApi(client, cookieHeader = "orm-jwt=x", baseUrl = BASE_URL)
        return OReillyCatalog(
            api = api,
            bytesClient = client,
            cookieHeader = "orm-jwt=x",
            searchCache = cache,
        )
    }

    @AfterTest
    fun tearDown() {
        if (::client.isInitialized) client.close()
    }

    @Test
    fun reopenedBrowseServesFromSharedCacheWithoutRefetching() = runTest {
        val sharedCache = RemoteListingCache<List<CatalogItem>>(ttlMs = 60_000L, clock = MutableClock(0L))

        // First navigation builds a catalog and browses.
        val first = catalog(sharedCache).browse(OReillyRoots.BOOKS, page = 0)
        client.close()
        // Second navigation rebuilds the catalog (as DefaultCatalogRegistry does) but reuses the
        // shared cache — no new search request must hit the network.
        val second = catalog(sharedCache).browse(OReillyRoots.BOOKS, page = 0)

        assertEquals(1, first.size)
        assertEquals(1, second.size)
        assertEquals(1, searchRequests)
    }

    @Test
    fun differentPageIsFetchedSeparately() = runTest {
        val sharedCache = RemoteListingCache<List<CatalogItem>>(ttlMs = 60_000L, clock = MutableClock(0L))

        catalog(sharedCache).browse(OReillyRoots.BOOKS, page = 0)
        client.close()
        catalog(sharedCache).browse(OReillyRoots.BOOKS, page = 1)

        assertEquals(2, searchRequests)
    }
}
