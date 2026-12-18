package com.riffle.core.catalog.radioes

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
 * Regression test: a rebuilt radio.es catalog sharing the [RemoteListingCache] serves a reopened
 * podcasts shelf from the parsed in-memory page instead of re-fetching. This is what gives iOS the
 * fast-reopen behaviour Android gets from the OkHttp disk cache. Fails if the cache wiring in
 * [RadioEsCatalog] is reverted.
 */
class RadioEsBrowseCacheTest {

    private val podcastsPage = """
        { "totalCount": 2, "count": 2, "offset": 0, "playables": [
          { "id": "the-daily", "name": "The Daily", "author": "NYT", "categories": ["News"],
            "logo300x300": "https://x/the-daily.jpeg", "playable": true },
          { "id": "serial", "name": "Serial", "author": "Serial", "categories": ["Crime"],
            "logo300x300": "https://x/serial.jpeg", "playable": true } ] }
    """.trimIndent()

    private class MutableClock(var millis: Long = 0L) : Clock {
        override fun nowMs(): Long = millis
        override fun nowNs(): Long = millis * 1_000_000L
    }

    private var requests = 0
    private lateinit var client: HttpClient

    private fun catalog(cache: RemoteListingCache<List<CatalogItem>>): RadioEsCatalog {
        val engine = MockEngine { _ ->
            requests++
            respond(podcastsPage, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        client = HttpClient(engine)
        val http = RadioEsHttpClient(client = client, userAgent = "Riffle/test", retryDelaysMs = emptyList())
        return RadioEsCatalog(http = http, bytesClient = client, listingCache = cache)
    }

    @AfterTest
    fun tearDown() {
        if (::client.isInitialized) client.close()
    }

    @Test
    fun reopenedPodcastsBrowseServesFromSharedCacheWithoutRefetching() = runTest {
        val sharedCache = RemoteListingCache<List<CatalogItem>>(ttlMs = 60_000L, clock = MutableClock(0L))

        val first = catalog(sharedCache).browse(RadioEsCatalog.ROOT_PODCASTS, page = 0)
        client.close()
        val second = catalog(sharedCache).browse(RadioEsCatalog.ROOT_PODCASTS, page = 0)

        assertEquals(2, first.size)
        assertEquals(2, second.size)
        assertEquals(1, requests)
    }

    @Test
    fun differentPageIsFetchedSeparately() = runTest {
        val sharedCache = RemoteListingCache<List<CatalogItem>>(ttlMs = 60_000L, clock = MutableClock(0L))

        catalog(sharedCache).browse(RadioEsCatalog.ROOT_PODCASTS, page = 0)
        client.close()
        catalog(sharedCache).browse(RadioEsCatalog.ROOT_PODCASTS, page = 1)

        assertEquals(2, requests)
    }
}
