package com.riffle.core.catalog.chitanka

import com.riffle.core.catalog.AudiobookMediaCapability
import com.riffle.core.catalog.BookFormat
import com.riffle.core.catalog.BookmarksCapability
import com.riffle.core.catalog.CatalogAudioTrack
import com.riffle.core.catalog.CatalogFileHandle
import com.riffle.core.catalog.CollectionsCapability
import com.riffle.core.catalog.DownloadsCapability
import com.riffle.core.catalog.FacetSelection
import com.riffle.core.catalog.OfflineBrowseCapability
import com.riffle.core.catalog.PlaylistsCapability
import com.riffle.core.catalog.ProgressPeerCapability
import com.riffle.core.catalog.ReadCapability
import com.riffle.core.catalog.ReadaloudCapability
import com.riffle.core.catalog.ReadingSessionsCapability
import com.riffle.core.catalog.SeriesCapability
import com.riffle.core.catalog.StatsCapability
import com.riffle.core.catalog.ToReadListCapability
import com.riffle.core.catalog.has
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readAvailable
import io.ktor.utils.io.readRemaining
import io.ktor.utils.io.writeFully
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.io.readByteArray
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * End-to-end tests against a Ktor [MockEngine] that stands in for chitanka.info /
 * gramofonche.chitanka.info. The catalog is exercised via its public Catalog surface — URL
 * construction and request dispatch are validated by inspecting the recorded requests.
 */
class ChitankaCatalogTest {

    private fun notFoundClient(): HttpClient =
        HttpClient(MockEngine { respond(ByteReadChannel(ByteArray(0)), HttpStatusCode.NotFound) })

    // No-network catalog for the pure-logic tests (capability shape, URL dispatch, static helpers).
    private fun catalog(): ChitankaCatalog {
        val client = notFoundClient()
        val http = ChitankaHttpClient(client = client, userAgent = "Riffle/test", retryDelaysMs = emptyList())
        return ChitankaCatalog(http = http, bytesClient = client)
    }

    @Test
    fun `capability shape`() {
        val c = catalog()
        assertTrue(c.has<SeriesCapability>())
        assertTrue(c.has<AudiobookMediaCapability>())
        assertTrue(c.has<OfflineBrowseCapability>())
        assertTrue(c.has<DownloadsCapability>())
        assertTrue(c.has<ToReadListCapability>())
        assertTrue(c.has<ReadCapability>())
        // Not implemented on Chitanka:
        assertTrue(!c.has<CollectionsCapability>())
        assertTrue(!c.has<PlaylistsCapability>())
        assertTrue(!c.has<ProgressPeerCapability>())
        assertTrue(!c.has<ReadingSessionsCapability>())
        assertTrue(!c.has<StatsCapability>())
        assertTrue(!c.has<BookmarksCapability>())
        assertTrue(!c.has<ReadaloudCapability>())
    }

    @Test
    fun `listRoots returns books and audiobooks`() = runTest {
        val roots = catalog().listRoots()
        assertEquals(2, roots.size)
        assertEquals("books", roots[0].id)
        assertEquals("book", roots[0].mediaType)
        assertEquals("audiobooks", roots[1].id)
        assertEquals("audiobook", roots[1].mediaType)
    }

    @Test
    fun `audio facets are hardcoded to three gramofonche categories`() = runTest {
        val facets = catalog().listFacets("audiobooks")
        assertEquals(3, facets.size)
        assertEquals(setOf("prikazki", "pesnicki", "zagolemi"), facets.map { it.key }.toSet())
    }

    @Test
    fun `books facets include the two editorial collections`() {
        // We can't hit the real /books/category endpoint from a hermetic test — so verify the
        // constant part of the facet list at least (school + university at the tail).
        val editorial = ChitankaCatalog.EDITORIAL_COLLECTIONS
        assertEquals(2, editorial.size)
        assertEquals("collection:school", editorial[0].key)
        assertEquals("collection:university", editorial[1].key)
    }

    /**
     * chitanka.info 429s the EPUB download URL when the request carries the default `okhttp/x.x.x`
     * User-Agent. Pins the fix: every download request MUST carry the same UA + Accept-Language as
     * the HTML client, plus a Referer so chitanka.info recognises the click as coming from a real
     * detail-page context.
     */
    @Test
    fun `download request carries User-Agent + Accept-Language + Referer headers`() = runTest {
        val requests = mutableListOf<HttpRequestData>()
        val client = HttpClient(
            MockEngine { request ->
                requests += request
                respond(ByteReadChannel("epub-bytes".encodeToByteArray()), HttpStatusCode.OK)
            },
        )
        val cat = ChitankaCatalog(
            http = ChitankaHttpClient(client = client, userAgent = "Riffle/test", retryDelaysMs = emptyList()),
            bytesClient = client,
            userAgent = "Riffle/test",
        )
        cat.withBytesWith429Retry("http://dl.test/download/foo.epub", itemId = "book/foo") { stream ->
            stream.channel.readRemaining().readByteArray()
        }
        val req = requests.first()
        assertEquals("Riffle/test", req.headers[HttpHeaders.UserAgent])
        assertEquals("bg,en;q=0.5", req.headers[HttpHeaders.AcceptLanguage])
        assertNotNull(req.headers[HttpHeaders.Referrer])
    }

    @Test
    fun `download request retries on 429 with backoff then succeeds`() = runTest {
        val requests = mutableListOf<HttpRequestData>()
        val client = HttpClient(
            MockEngine { request ->
                requests += request
                if (requests.size == 1) {
                    respond(ByteReadChannel(ByteArray(0)), HttpStatusCode.TooManyRequests)
                } else {
                    respond(ByteReadChannel("epub-bytes".encodeToByteArray()), HttpStatusCode.OK)
                }
            },
        )
        val cat = ChitankaCatalog(
            http = ChitankaHttpClient(client = client, userAgent = "Riffle/test", retryDelaysMs = emptyList()),
            bytesClient = client,
            userAgent = "Riffle/test",
        )
        cat.withBytesWith429Retry("http://dl.test/download/foo.epub", itemId = "book/foo") { stream ->
            stream.channel.readRemaining().readByteArray()
        }
        assertEquals(2, requests.size)
    }

    @Test
    fun `download exposes EPUB bytes before the response finishes`() = runTest {
        val payload = ByteArray(256 * 1024) { (it % 251).toByte() }
        val head = payload.copyOfRange(0, 64 * 1024)
        val tail = payload.copyOfRange(64 * 1024, payload.size)
        val release = CompletableDeferred<Unit>()
        val pipe = ByteChannel(autoFlush = true)
        val producer = launch {
            pipe.writeFully(head)
            release.await()
            pipe.writeFully(tail)
            pipe.close()
        }
        val client = HttpClient(MockEngine { respond(pipe, HttpStatusCode.OK) })
        val cat = ChitankaCatalog(
            http = ChitankaHttpClient(client = client, userAgent = "Riffle/test", retryDelaysMs = emptyList()),
            bytesClient = client,
            userAgent = "Riffle/test",
        )
        val firstRead = CompletableDeferred<Int>()

        val request = async {
            cat.withBytesWith429Retry("http://dl.test/download/foo.epub", itemId = "book/foo") { stream ->
                val buffer = ByteArray(64 * 1024)
                firstRead.complete(stream.channel.readAvailable(buffer))
                stream.channel.readRemaining()
            }
        }

        assertTrue(firstRead.await() > 0)
        assertFalse(request.isCompleted, "response should still be receiving throttled bytes")
        release.complete(Unit)
        request.join()
        producer.join()
    }

    @Test
    fun `getAudiobookChapters returns empty when the detail page fails to resolve`() = runTest {
        // The MockEngine responds 404 for the real gramofonche host, so resolveItem returns null and
        // the catalog falls back to an empty chapter list — the audiobook player's chapter drawer
        // stays empty rather than crashing.
        val cat = catalog()
        assertTrue(cat.getAudiobookChapters("prikazki/anything").isEmpty())
    }

    @Test
    fun `synthesizeChaptersFromTracks yields one chapter per track with cumulative timing`() {
        val tracks = listOf(
            CatalogAudioTrack(
                ino = "a", index = 0, startOffsetSec = 0.0, durationSec = 900.0,
                contentUrl = "a", mimeType = "audio/mpeg",
            ),
            CatalogAudioTrack(
                ino = "b", index = 1, startOffsetSec = 900.0, durationSec = 720.5,
                contentUrl = "b", mimeType = "audio/mpeg",
            ),
        )
        val chapters = ChitankaCatalog.synthesizeChaptersFromTracks(
            tracks,
            listOf("Клан-недоклан", "Щъркел и лисица"),
        )
        assertEquals(2, chapters.size)
        assertEquals(0, chapters[0].index)
        assertEquals(0.0, chapters[0].startSec, 0.0)
        assertEquals(900.0, chapters[0].endSec, 0.0)
        assertEquals("Клан-недоклан", chapters[0].title)
        assertEquals(1, chapters[1].index)
        assertEquals(900.0, chapters[1].startSec, 0.0)
        assertEquals(1620.5, chapters[1].endSec, 1e-9)
        assertEquals("Щъркел и лисица", chapters[1].title)
    }

    @Test
    fun `synthesizeChaptersFromTracks falls back to Track N when title is missing`() {
        val tracks = listOf(
            CatalogAudioTrack(
                ino = "a", index = 0, startOffsetSec = 0.0, durationSec = 600.0,
                contentUrl = "a", mimeType = "audio/mpeg",
            ),
        )
        val chapters = ChitankaCatalog.synthesizeChaptersFromTracks(tracks, emptyList())
        assertEquals("Track 1", chapters[0].title)
    }

    @Test
    fun `buildAudiobookStream populates chapters from track titles`() {
        val tracks = listOf(
            CatalogAudioTrack(
                ino = "a", index = 0, startOffsetSec = 0.0, durationSec = 900.0,
                contentUrl = "a", mimeType = "audio/mpeg",
            ),
            CatalogAudioTrack(
                ino = "b", index = 1, startOffsetSec = 900.0, durationSec = 720.0,
                contentUrl = "b", mimeType = "audio/mpeg",
            ),
        )
        val stream = ChitankaCatalog.buildAudiobookStream(tracks, listOf("Клан-недоклан", "Щъркел и лисица"))
        assertEquals(2, stream.chapters.size)
        assertEquals("Клан-недоклан", stream.chapters[0].title)
        assertEquals("Щъркел и лисица", stream.chapters[1].title)
    }

    @Test
    fun `buildAudiobookStream sums per-track durations into totalDurationSec`() {
        val tracks = listOf(
            CatalogAudioTrack(
                ino = "https://gramofonche.chitanka.info/a.mp3",
                index = 0,
                startOffsetSec = 0.0,
                durationSec = 900.0,
                contentUrl = "https://gramofonche.chitanka.info/a.mp3",
                mimeType = "audio/mpeg",
            ),
            CatalogAudioTrack(
                ino = "https://gramofonche.chitanka.info/b.mp3",
                index = 1,
                startOffsetSec = 900.0,
                durationSec = 720.0,
                contentUrl = "https://gramofonche.chitanka.info/b.mp3",
                mimeType = "audio/mpeg",
            ),
        )
        val stream = ChitankaCatalog.buildAudiobookStream(tracks)
        assertEquals(1620.0, stream.totalDurationSec, 0.0)
        assertEquals(tracks, stream.tracks)
        assertEquals(
            listOf("https://gramofonche.chitanka.info/a.mp3", "https://gramofonche.chitanka.info/b.mp3"),
            stream.trackUrls,
        )
    }

    @Test
    fun `buildAudiobookStream on single track equals that track's duration`() {
        val tracks = listOf(
            CatalogAudioTrack(
                ino = "u", index = 0, startOffsetSec = 0.0, durationSec = 3600.0,
                contentUrl = "u", mimeType = "audio/mpeg",
            ),
        )
        assertEquals(3600.0, ChitankaCatalog.buildAudiobookStream(tracks).totalDurationSec, 0.0)
    }

    @Test
    fun `buildAudiobookStream tolerates zero-length HEAD estimates without crashing`() {
        val tracks = listOf(
            CatalogAudioTrack(
                ino = "u", index = 0, startOffsetSec = 0.0, durationSec = 0.0,
                contentUrl = "u", mimeType = "audio/mpeg",
            ),
        )
        assertEquals(0.0, ChitankaCatalog.buildAudiobookStream(tracks).totalDurationSec, 0.0)
    }

    @Test
    fun `buildStreamUrl echoes the raw mp3 url back`() {
        val url = "https://gramofonche.chitanka.info/prikazki/foo/track-1.mp3"
        val cat = catalog()
        assertEquals(url, cat.buildStreamUrl("prikazki/foo", url))
    }

    @Test
    fun `buildAudiobookStream totalDurationSec sums per-track durations`() {
        val tracks = listOf(
            CatalogAudioTrack(
                ino = "https://gramofonche.chitanka.info/prikazki/foo/a.mp3",
                index = 0,
                startOffsetSec = 0.0,
                durationSec = 1200.0,
                contentUrl = "https://gramofonche.chitanka.info/prikazki/foo/a.mp3",
                mimeType = "audio/mpeg",
            ),
            CatalogAudioTrack(
                ino = "https://gramofonche.chitanka.info/prikazki/foo/b.mp3",
                index = 1,
                startOffsetSec = 1200.0,
                durationSec = 900.5,
                contentUrl = "https://gramofonche.chitanka.info/prikazki/foo/b.mp3",
                mimeType = "audio/mpeg",
            ),
        )
        val stream = ChitankaCatalog.buildAudiobookStream(tracks)
        assertEquals(2100.5, stream.totalDurationSec, 1e-9)
        assertEquals(tracks.map { it.contentUrl }, stream.trackUrls)
        assertEquals(2, stream.chapters.size)
        assertEquals(listOf("Track 1", "Track 2"), stream.chapters.map { it.title })
    }

    @Test
    fun `getFingerprint returns null on this Source no audio dedup`() = runTest {
        val cat = catalog()
        assertNull(cat.getFingerprint("prikazki/anything"))
    }

    @Test
    fun `EDITORIAL_COLLECTIONS have distinct sortOrder from category chips`() {
        val editorialOrders = ChitankaCatalog.EDITORIAL_COLLECTIONS.map { it.sortOrder }
        assertTrue(editorialOrders.all { it > 1000 }, "editorial chips should sort last")
    }

    @Test
    fun `Cyrillic letter list covers 29 letters`() {
        assertEquals(29, ChitankaCatalog.CYRILLIC_LETTERS.size)
        assertTrue(ChitankaCatalog.CYRILLIC_LETTERS.contains("А"))
        assertTrue(ChitankaCatalog.CYRILLIC_LETTERS.contains("Я"))
    }

    // region browseUrlFor — URL dispatch by (rootId, facet).

    @Test fun `books null facet dispatches to new arrivals`() {
        val url = catalog().browseUrlFor("books", null)
        assertEquals("https://chitanka.info/new", url)
    }

    @Test fun `books category facet builds books-category url`() {
        val url = catalog().browseUrlFor("books", FacetSelection("cat:antichna-literatura"))
        assertEquals("https://chitanka.info/books/category/antichna-literatura", url)
    }

    @Test fun `books collection school dispatches to collections url`() {
        val url = catalog().browseUrlFor("books", FacetSelection("collection:school"))
        assertEquals("https://chitanka.info/collections/school", url)
    }

    @Test fun `books collection university dispatches to collections url`() {
        val url = catalog().browseUrlFor("books", FacetSelection("collection:university"))
        assertEquals("https://chitanka.info/collections/university", url)
    }

    @Test fun `audiobooks null facet defaults to prikazki`() {
        val url = catalog().browseUrlFor("audiobooks", null)
        assertEquals("https://gramofonche.chitanka.info/prikazki/", url)
    }

    @Test fun `audiobooks pesnicki facet dispatches to pesnicki`() {
        val url = catalog().browseUrlFor("audiobooks", FacetSelection("pesnicki"))
        assertEquals("https://gramofonche.chitanka.info/pesnicki/", url)
    }

    @Test fun `audiobooks zagolemi facet dispatches to zagolemi`() {
        val url = catalog().browseUrlFor("audiobooks", FacetSelection("zagolemi"))
        assertEquals("https://gramofonche.chitanka.info/zagolemi/", url)
    }

    @Test fun `unknown root returns null`() {
        assertNull(catalog().browseUrlFor("nonesuch", null))
    }

    // region Gramofonche duration → audioDurationSec

    @Test fun `parseGramofoncheDurationSeconds converts minute string to seconds`() {
        assertEquals(45.0 * 60, ChitankaCatalog.parseGramofoncheDurationSeconds("45мин"), 0.0)
        assertEquals(9.0 * 60, ChitankaCatalog.parseGramofoncheDurationSeconds("9мин"), 0.0)
    }

    @Test fun `parseGramofoncheDurationSeconds sums hours and minutes`() {
        assertEquals((3600 + 20 * 60).toDouble(), ChitankaCatalog.parseGramofoncheDurationSeconds("1час 20мин"), 0.0)
        assertEquals((3600 + 5 * 60).toDouble(), ChitankaCatalog.parseGramofoncheDurationSeconds("1часа 5 мин"), 0.0)
        assertEquals(2 * 3600.0, ChitankaCatalog.parseGramofoncheDurationSeconds("2часа"), 0.0)
        assertEquals(3600.0, ChitankaCatalog.parseGramofoncheDurationSeconds("1 час"), 0.0)
    }

    @Test fun `resolveAudioDurationSec keeps scraped value and does not probe when nonzero`() = runTest {
        var probed = 0
        val result = ChitankaCatalog.resolveAudioDurationSec(
            root = ChitankaCatalog.ROOT_AUDIOBOOKS,
            scraped = 2580.0,
            hasDownloads = true,
        ) { probed++; 9999.0 }
        assertEquals(2580.0, result, 0.0)
        assertEquals(0, probed)
    }

    @Test fun `resolveAudioDurationSec falls back to per-track probe when scraped is zero`() = runTest {
        val result = ChitankaCatalog.resolveAudioDurationSec(
            root = ChitankaCatalog.ROOT_AUDIOBOOKS,
            scraped = 0.0,
            hasDownloads = true,
        ) { 1800.0 + 600.0 }
        assertEquals(2400.0, result, 0.0)
    }

    @Test fun `resolveAudioDurationSec skips probe when no downloads to probe`() = runTest {
        var probed = 0
        val result = ChitankaCatalog.resolveAudioDurationSec(
            root = ChitankaCatalog.ROOT_AUDIOBOOKS,
            scraped = 0.0,
            hasDownloads = false,
        ) { probed++; 9999.0 }
        assertEquals(0.0, result, 0.0)
        assertEquals(0, probed)
    }

    @Test fun `resolveAudioDurationSec swallows probe failures and returns zero`() = runTest {
        val result = ChitankaCatalog.resolveAudioDurationSec(
            root = ChitankaCatalog.ROOT_AUDIOBOOKS,
            scraped = 0.0,
            hasDownloads = true,
        ) { throw RuntimeException("boom") }
        assertEquals(0.0, result, 0.0)
    }

    @Test fun `resolveAudioDurationSec does not probe for non-audiobook roots`() = runTest {
        var probed = 0
        val result = ChitankaCatalog.resolveAudioDurationSec(
            root = ChitankaCatalog.ROOT_BOOKS,
            scraped = 0.0,
            hasDownloads = true,
        ) { probed++; 9999.0 }
        assertEquals(0.0, result, 0.0)
        assertEquals(0, probed)
    }

    @Test fun `resolveTrackDurationsSec distributes scraped total by bytes when probes underestimate`() {
        val probes = listOf(
            ChitankaCatalog.Companion.TrackProbe(probedSec = 760.1, bytes = 12_161_710L),
            ChitankaCatalog.Companion.TrackProbe(probedSec = 704.9, bytes = 11_279_141L),
        )
        val scraped = 43.0 * 60.0
        val result = ChitankaCatalog.resolveTrackDurationsSec(probes, scraped)
        assertEquals(scraped, result.sum(), 0.001)
        val expectedFirst = scraped * 12_161_710.0 / (12_161_710.0 + 11_279_141.0)
        assertEquals(expectedFirst, result[0], 0.001)
    }

    @Test fun `resolveTrackDurationsSec trusts probes when they match scraped total`() {
        val probes = listOf(
            ChitankaCatalog.Companion.TrackProbe(probedSec = 1352.9, bytes = 12_161_710L),
            ChitankaCatalog.Companion.TrackProbe(probedSec = 1264.2, bytes = 11_279_141L),
        )
        val scraped = 43.0 * 60.0
        val result = ChitankaCatalog.resolveTrackDurationsSec(probes, scraped)
        assertEquals(listOf(1352.9, 1264.2), result)
    }

    @Test fun `resolveTrackDurationsSec trusts probes when no scraped total is available`() {
        val probes = listOf(
            ChitankaCatalog.Companion.TrackProbe(probedSec = 1000.0, bytes = 0L),
            ChitankaCatalog.Companion.TrackProbe(probedSec = 500.0, bytes = 0L),
        )
        val result = ChitankaCatalog.resolveTrackDurationsSec(probes, scrapedTotalSec = 0.0)
        assertEquals(listOf(1000.0, 500.0), result)
    }

    @Test fun `resolveTrackDurationsSec distributes by bytes when probes all failed`() {
        val probes = listOf(
            ChitankaCatalog.Companion.TrackProbe(probedSec = null, bytes = 3_000_000L),
            ChitankaCatalog.Companion.TrackProbe(probedSec = null, bytes = 1_000_000L),
        )
        val scraped = 400.0
        val result = ChitankaCatalog.resolveTrackDurationsSec(probes, scraped)
        assertEquals(300.0, result[0], 0.001)
        assertEquals(100.0, result[1], 0.001)
    }

    @Test fun `resolveTrackDurationsSec falls back to CBR math when neither probe nor scraped total available`() {
        val probes = listOf(
            ChitankaCatalog.Companion.TrackProbe(probedSec = null, bytes = 128_000L),
            ChitankaCatalog.Companion.TrackProbe(probedSec = 42.0, bytes = 0L),
        )
        val result = ChitankaCatalog.resolveTrackDurationsSec(probes, scrapedTotalSec = 0.0)
        assertEquals(8.0, result[0], 0.001)
        assertEquals(42.0, result[1], 0.001)
    }

    @Test fun `resolveTrackDurationsSec never emits zero when scraped total is known`() {
        val probes = listOf(
            ChitankaCatalog.Companion.TrackProbe(probedSec = 300.0, bytes = 0L),
            ChitankaCatalog.Companion.TrackProbe(probedSec = null, bytes = 0L),
            ChitankaCatalog.Companion.TrackProbe(probedSec = null, bytes = 128_000L),
        )
        val scraped = 900.0
        val result = ChitankaCatalog.resolveTrackDurationsSec(probes, scraped)
        assertEquals(300.0, result[0], 0.001)
        assertEquals(300.0, result[1], 0.001)
        assertEquals(8.0, result[2], 0.001)
    }

    @Test fun `resolveTrackDurationsSec returns empty for empty input`() {
        assertEquals(emptyList<Double>(), ChitankaCatalog.resolveTrackDurationsSec(emptyList(), 60.0))
    }

    @Test fun `parseGramofoncheDurationSeconds returns zero when unknown`() {
        assertEquals(0.0, ChitankaCatalog.parseGramofoncheDurationSeconds(null), 0.0)
        assertEquals(0.0, ChitankaCatalog.parseGramofoncheDurationSeconds(""), 0.0)
        assertEquals(0.0, ChitankaCatalog.parseGramofoncheDurationSeconds("unknown"), 0.0)
    }

    // endregion

    @Test fun `search returns empty list when chitanka responds 404 no results`() = runTest {
        // chitanka.info returns HTTP 404 — not an empty HTML page — when a search query yields no
        // results. The catalog must treat 404 as empty results rather than propagating an exception.
        val client = HttpClient(MockEngine { respond(ByteReadChannel(ByteArray(0)), HttpStatusCode.NotFound) })
        val cat = ChitankaCatalog(
            http = ChitankaHttpClient(client = client, userAgent = "Riffle/test", retryDelaysMs = emptyList()),
            bytesClient = client,
            baseUrl = "http://books.test",
        )
        val results = cat.search(rootId = ChitankaCatalog.ROOT_BOOKS, query = "нещонесъществуващо", page = 0, pageSize = 50)
        assertEquals(emptyList<com.riffle.core.catalog.CatalogItem>(), results)
    }

    @Test fun `books unknown facet key falls back to new arrivals`() {
        val url = catalog().browseUrlFor("books", FacetSelection("garbage:xyz"))
        assertEquals("https://chitanka.info/new", url)
    }

    // endregion

    /**
     * Regression for bug #7: fetchFile("book/…") threw "No EPUB link" when the /text/ page had no
     * direct download link. The /book/ page always has the EPUB link; the fix falls back to it when
     * the enriching /text/ page has none.
     */
    @Test
    fun `fetchFile falls back to book-page download URL when text page has no epub link`() = runTest {
        val bookHtml = """
            <html><body>
              <h1><a class="selflink" itemprop="name">Test Book</a></h1>
              <a href="/text/12345-test-book">текст</a>
              <a href="/content/books/12345-test-book.epub">epub</a>
            </body></html>
        """.trimIndent()
        val textHtml = """
            <html><body>
              <h1><a class="selflink" itemprop="name">Test Book</a></h1>
            </body></html>
        """.trimIndent()
        val client = HttpClient(
            MockEngine { request ->
                val body = if (request.url.encodedPath.contains("/text/")) textHtml else bookHtml
                respond(ByteReadChannel(body.encodeToByteArray()), HttpStatusCode.OK)
            },
        )
        val cat = ChitankaCatalog(
            http = ChitankaHttpClient(client = client, userAgent = "Riffle/test", retryDelaysMs = emptyList()),
            bytesClient = client,
            baseUrl = "http://books.test",
        )
        val handle = cat.fetchFile("book/12345-test-book", BookFormat.Epub)
        assertTrue(handle is CatalogFileHandle.Stream, "handle must be a Stream")
        val stream = handle as CatalogFileHandle.Stream
        assertTrue(
            stream.url.endsWith(".epub"),
            "download URL must come from /book/ page when /text/ page has no EPUB link; was ${stream.url}",
        )
    }
}
