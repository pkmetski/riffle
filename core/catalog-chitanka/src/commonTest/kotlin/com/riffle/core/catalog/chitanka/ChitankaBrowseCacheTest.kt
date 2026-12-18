package com.riffle.core.catalog.chitanka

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
 * Regression test for the gramofonche/Chitanka reload-on-reopen bug: a rebuilt catalog sharing the
 * [RemoteListingCache] must serve a reopened shelf (and a back-navigation from item detail) from the
 * parsed in-memory listing instead of re-fetching AND re-parsing the full single-page HTML. Fails if
 * the cache wiring in [ChitankaCatalog.browse] is reverted.
 */
class ChitankaBrowseCacheTest {

    private val gramofoncheHtml = """
        <html><body><div id="content-wrapper">
          <div>
            <a href="/prikazki/aladin/">
              <img src="./aladin.jpg">
              Аладин и вълшебната лампа (реж. Мария Нанчева)
              <i>Шехерезада, Балкантон</i>
            </a>
            ..43мин
          </div>
        </div></body></html>
    """.trimIndent()

    private class MutableClock(var millis: Long = 0L) : Clock {
        override fun nowMs(): Long = millis
        override fun nowNs(): Long = millis * 1_000_000L
    }

    private var requests = 0
    private lateinit var client: HttpClient

    private fun catalog(cache: RemoteListingCache<ChitankaListingResult>): ChitankaCatalog {
        val engine = MockEngine { _ ->
            requests++
            respond(gramofoncheHtml, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "text/html"))
        }
        client = HttpClient(engine)
        val http = ChitankaHttpClient(client = client, userAgent = "Riffle/test", retryDelaysMs = emptyList())
        return ChitankaCatalog(http = http, bytesClient = client, listingCache = cache)
    }

    @AfterTest
    fun tearDown() {
        if (::client.isInitialized) client.close()
    }

    @Test
    fun reopenedGramofoncheBrowseServesFromSharedCacheWithoutRefetching() = runTest {
        val sharedCache = RemoteListingCache<ChitankaListingResult>(ttlMs = 60_000L, clock = MutableClock(0L))

        val first = catalog(sharedCache).browse(ChitankaCatalog.ROOT_AUDIOBOOKS, page = 0)
        client.close()
        val second = catalog(sharedCache).browse(ChitankaCatalog.ROOT_AUDIOBOOKS, page = 0)

        assertEquals(1, first.size)
        assertEquals(1, second.size)
        assertEquals(1, requests)
    }

    @Test
    fun laterPageSlicesTheSameCachedListWithoutRefetching() = runTest {
        val sharedCache = RemoteListingCache<ChitankaListingResult>(ttlMs = 60_000L, clock = MutableClock(0L))
        val cat = catalog(sharedCache)

        cat.browse(ChitankaCatalog.ROOT_AUDIOBOOKS, page = 0, pageSize = 50)
        // The server returns the full list regardless of page; page 1 slices the cached list.
        val page1 = cat.browse(ChitankaCatalog.ROOT_AUDIOBOOKS, page = 1, pageSize = 50)

        assertEquals(0, page1.size) // only 1 item total → page 1 is empty
        assertEquals(1, requests) // but no extra fetch
    }
}
