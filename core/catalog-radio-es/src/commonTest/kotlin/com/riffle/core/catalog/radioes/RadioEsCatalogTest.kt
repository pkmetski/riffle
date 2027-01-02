package com.riffle.core.catalog.radioes

import com.riffle.core.catalog.AudiobookMediaCapability
import com.riffle.core.catalog.DownloadsCapability
import com.riffle.core.catalog.FacetSelection
import com.riffle.core.catalog.LiveStreamCapability
import com.riffle.core.catalog.OfflineBrowseCapability
import com.riffle.core.catalog.ToReadListCapability
import com.riffle.core.models.SourceType
import io.ktor.client.HttpClient
import io.ktor.http.HttpHeaders
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.test.runTest
import kotlinx.io.readByteArray
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RadioEsCatalogTest {

    private lateinit var server: FakeHttpServer
    private lateinit var httpClient: HttpClient
    private lateinit var catalog: RadioEsCatalog

    @BeforeTest
    fun setUp() {
        server = FakeHttpServer()
        httpClient = HttpClient(server.engine)
        val http = RadioEsHttpClient(
            client = httpClient,
            userAgent = "Riffle/test",
            acceptLanguage = "es-ES",
            retryDelaysMs = emptyList(),
        )
        catalog = RadioEsCatalog(
            http = http,
            bytesClient = httpClient,
            apiBase = "https://radioes.test",
        )
    }

    @AfterTest
    fun tearDown() {
        httpClient.close()
    }

    // ---- Contract ------------------------------------------------------------

    @Test fun `sourceType is RADIO_ES`() = runTest {
        assertEquals(SourceType.RADIO_ES, catalog.sourceType)
    }

    @Test fun `listRoots includes a Podcasts root with correct properties`() = runTest {
        val roots = catalog.listRoots()
        val podcasts = roots.first { it.id == RadioEsCatalog.ROOT_PODCASTS }
        assertEquals("Podcasts", podcasts.name)
        assertEquals("audiobook", podcasts.mediaType)
    }

    @Test fun `catalog implements AudiobookMediaCapability`() {
        assertTrue(catalog is AudiobookMediaCapability)
    }

    @Test fun `catalog implements DownloadsCapability`() {
        assertTrue(catalog is DownloadsCapability)
    }

    @Test fun `catalog implements LiveStreamCapability`() {
        assertTrue(catalog is LiveStreamCapability)
    }

    @Test fun `isLiveStream returns true for station ids`() {
        val cap = catalog as LiveStreamCapability
        assertTrue(cap.isLiveStream("s:cope-madrid"))
    }

    @Test fun `isLiveStream returns false for podcast ids`() {
        val cap = catalog as LiveStreamCapability
        assertFalse(cap.isLiveStream("the-daily"))
    }

    @Test fun `catalog implements ToReadListCapability`() {
        assertTrue(catalog is ToReadListCapability)
    }

    @Test fun `catalog implements OfflineBrowseCapability`() {
        assertTrue(catalog is OfflineBrowseCapability)
    }

    // ---- Facets -------------------------------------------------------------

    @Test fun `listFacets returns categories and languages from tags endpoint`() = runTest {
        server.enqueue(Fixtures.TAGS)
        val facets = catalog.listFacets(RadioEsCatalog.ROOT_PODCASTS)
        assertTrue(facets.isNotEmpty(), "expected at least one category facet, got $facets")
        assertTrue(facets.any { it.key == "slug:news" })
        assertTrue(facets.any { it.key == "lang:spanish" })
    }

    @Test fun `listFacets language facets sort after category facets`() = runTest {
        server.enqueue(Fixtures.TAGS)
        val facets = catalog.listFacets(RadioEsCatalog.ROOT_PODCASTS)
        val lastCategoryOrder = facets.filter { it.key.startsWith("slug:") }.maxOf { it.sortOrder }
        val firstLanguageOrder = facets.filter { it.key.startsWith("lang:") }.minOf { it.sortOrder }
        assertTrue(firstLanguageOrder > lastCategoryOrder, "language facets should sort after category facets")
    }

    @Test fun `listFacets caches result after first fetch`() = runTest {
        server.enqueue(Fixtures.TAGS)
        catalog.listFacets(RadioEsCatalog.ROOT_PODCASTS)
        catalog.listFacets(RadioEsCatalog.ROOT_PODCASTS)
        assertEquals(1, server.requestCount, "server should only be hit once for facets")
    }

    @Test fun `listFacets returns empty for unknown root`() = runTest {
        assertTrue(catalog.listFacets("bogus").isEmpty())
    }

    // ---- Browse -------------------------------------------------------------

    @Test fun `browse hits category charts endpoint with correct offset`() = runTest {
        server.enqueue(Fixtures.PODCASTS_PAGE1)
        catalog.browse(rootId = RadioEsCatalog.ROOT_PODCASTS, page = 0, pageSize = 20)
        val path = server.requests.first().pathAndQuery()
        assertTrue(
            path.startsWith("/podcasts/category/podcasts/charts"),
            "path should start with /podcasts/category/podcasts/charts, got: $path",
        )
        assertTrue(path.contains("offset=0"), "offset=0 expected, got: $path")
    }

    @Test fun `browse page 1 sends offset equal to pageSize`() = runTest {
        server.enqueue(Fixtures.PODCASTS_PAGE1)
        catalog.browse(rootId = RadioEsCatalog.ROOT_PODCASTS, page = 1, pageSize = 20)
        val path = server.requests.first().pathAndQuery()
        assertTrue(path.contains("offset=20"), "offset=20 expected, got: $path")
    }

    @Test fun `browse with category facet uses category slug in charts path`() = runTest {
        server.enqueue(Fixtures.PODCASTS_PAGE1)
        catalog.browse(
            rootId = RadioEsCatalog.ROOT_PODCASTS,
            page = 0,
            pageSize = 20,
            facet = FacetSelection(key = "slug:news"),
        )
        val path = server.requests.first().pathAndQuery()
        assertTrue(
            path.startsWith("/podcasts/category/news/charts"),
            "/podcasts/category/news/charts expected, got: $path",
        )
    }

    @Test fun `browse with language facet adds cache-discriminator and sets Accept-Language header`() = runTest {
        server.enqueue(Fixtures.PODCASTS_PAGE1)
        catalog.browse(
            rootId = RadioEsCatalog.ROOT_PODCASTS,
            page = 0,
            pageSize = 20,
            facet = FacetSelection(key = "lang:spanish"),
        )
        val request = server.requests.first()
        val path = request.pathAndQuery()
        assertTrue(
            path.startsWith("/podcasts/category/podcasts/charts") && path.contains("_lang=spanish"),
            "/podcasts/category/podcasts/charts with _lang=spanish expected, got: $path",
        )
        assertEquals("es", request.header(HttpHeaders.AcceptLanguage))
    }

    @Test fun `browse maps podcasts to CatalogItems`() = runTest {
        server.enqueue(Fixtures.PODCASTS_PAGE1)
        val items = catalog.browse(rootId = RadioEsCatalog.ROOT_PODCASTS, page = 0, pageSize = 20)
        assertEquals(2, items.size)
        val daily = items.first { it.id == "the-daily" }
        assertEquals("The Daily", daily.title)
        assertEquals("The New York Times", daily.author)
        assertEquals(RadioEsCatalog.ROOT_PODCASTS, daily.rootId)
        assertTrue(daily.hasAudio, "hasAudio should be true for podcasts")
    }

    // ---- Search -------------------------------------------------------------

    @Test fun `search sends query param`() = runTest {
        server.enqueue(Fixtures.PODCASTS_PAGE1)
        catalog.search(rootId = RadioEsCatalog.ROOT_PODCASTS, query = "crime", page = 0, pageSize = 20)
        val path = server.requests.first().pathAndQuery()
        assertTrue(path.contains("query=crime"), "query=crime expected, got: $path")
    }

    @Test fun `search returns empty for blank query`() = runTest {
        val items = catalog.search(rootId = RadioEsCatalog.ROOT_PODCASTS, query = "  ", page = 0, pageSize = 20)
        assertTrue(items.isEmpty())
        assertEquals(0, server.requestCount, "server should not be contacted for blank query")
    }

    // ---- getItem ------------------------------------------------------------

    @Test fun `getItem fetches from podcasts detail endpoint`() = runTest {
        server.enqueue(Fixtures.DETAIL)
        val item = catalog.getItem("the-daily")
        assertNotNull(item)
        assertEquals("the-daily", item!!.id)
        assertEquals("The Daily", item.title)
        assertEquals("This is what the news should sound like.", item.description)
    }

    @Test fun `getItem returns null on empty detail response`() = runTest {
        server.enqueue("[]")
        val item = catalog.getItem("unknown-podcast")
        assertNull(item)
    }

    // ---- AudiobookMediaCapability ------------------------------------------

    @Test fun `getTracks fetches episodes and maps to CatalogAudioTracks`() = runTest {
        server.enqueue(Fixtures.EPISODES)
        val cap = catalog as AudiobookMediaCapability
        val tracks = cap.getTracks("the-daily")
        assertEquals(2, tracks.size)
        val t1 = tracks[0]
        assertEquals(0, t1.index)
        assertEquals(0.0, t1.startOffsetSec, 0.001)
        assertEquals(1800.0, t1.durationSec, 0.001)
        assertEquals("https://dts.podtrac.com/redirect.mp3/traffic.libsyn.com/test/ep1.mp3", t1.ino)
        val t2 = tracks[1]
        assertEquals(1, t2.index)
        assertEquals(1800.0, t2.startOffsetSec, 0.001)
        assertEquals(2400.0, t2.durationSec, 0.001)
    }

    @Test fun `buildStreamUrl returns the trackIno directly`() = runTest {
        val cap = catalog as AudiobookMediaCapability
        val url = cap.buildStreamUrl("the-daily", "https://host/ep.mp3")
        assertEquals("https://host/ep.mp3", url)
    }

    @Test fun `openAudiobook returns stream with correct totalDurationSec`() = runTest {
        server.enqueue(Fixtures.EPISODES)
        server.enqueue(Fixtures.DETAIL)
        val cap = catalog as AudiobookMediaCapability
        val stream = cap.openAudiobook("the-daily", "TestDevice")
        assertNotNull(stream)
        assertEquals(4200.0, stream!!.totalDurationSec, 0.001)
        assertEquals(2, stream.tracks.size)
        assertEquals(2, stream.chapters.size)
    }

    @Test fun `openAudiobook chapter titles come from episode titles in chronological order`() = runTest {
        server.enqueue(Fixtures.EPISODES)
        server.enqueue(Fixtures.DETAIL)
        val cap = catalog as AudiobookMediaCapability
        val stream = cap.openAudiobook("the-daily", "TestDevice")
        assertNotNull(stream)
        assertEquals("Episode One", stream!!.chapters[0].title)
        assertEquals("Episode Two", stream.chapters[1].title)
    }

    @Test fun `openAudiobook strips show name prefix from chapter titles`() = runTest {
        server.enqueue(Fixtures.EPISODES_PREFIXED)
        server.enqueue(Fixtures.DETAIL)
        val cap = catalog as AudiobookMediaCapability
        val stream = cap.openAudiobook("the-daily", "TestDevice")
        assertNotNull(stream)
        assertEquals("Episode One", stream!!.chapters[0].title)
        assertEquals("Episode Two", stream.chapters[1].title)
    }

    @Test fun `getAudiobookChapters returns one chapter per episode with episode title`() = runTest {
        server.enqueue(Fixtures.EPISODES)
        server.enqueue(Fixtures.DETAIL)
        val cap = catalog as AudiobookMediaCapability
        val chapters = cap.getAudiobookChapters("the-daily")
        assertEquals(2, chapters.size)
        assertEquals("Episode One", chapters[0].title)
        assertEquals("Episode Two", chapters[1].title)
        assertEquals(0.0, chapters[0].startSec, 0.001)
        assertEquals(1800.0, chapters[0].endSec, 0.001)
        assertEquals(1800.0, chapters[1].startSec, 0.001)
    }

    @Test fun `getAudiobookChapters strips show name prefix from chapter titles`() = runTest {
        server.enqueue(Fixtures.EPISODES_PREFIXED)
        server.enqueue(Fixtures.DETAIL)
        val cap = catalog as AudiobookMediaCapability
        val chapters = cap.getAudiobookChapters("the-daily")
        assertEquals(2, chapters.size)
        assertEquals("Episode One", chapters[0].title)
        assertEquals("Episode Two", chapters[1].title)
    }

    @Test fun `getFingerprint returns null`() = runTest {
        val cap = catalog as AudiobookMediaCapability
        val fp = cap.getFingerprint("the-daily")
        assertNull(fp)
    }

    // ---- Stations root ----------------------------------------------------------

    @Test fun `listRoots returns both Podcasts and Radio roots`() = runTest {
        val roots = catalog.listRoots()
        assertEquals(2, roots.size)
        assertTrue(roots.any { it.id == RadioEsCatalog.ROOT_PODCASTS })
        assertTrue(roots.any { it.id == RadioEsCatalog.ROOT_STATIONS })
    }

    @Test fun `browse stations hits local endpoint`() = runTest {
        server.enqueue(Fixtures.STATIONS)
        catalog.browse(rootId = RadioEsCatalog.ROOT_STATIONS, page = 0, pageSize = 20)
        val path = server.requests.first().pathAndQuery()
        assertTrue(path.startsWith("/stations/local"), "/stations/local expected, got: $path")
    }

    @Test fun `browse stations maps to CatalogItems with isLiveStream true`() = runTest {
        server.enqueue(Fixtures.STATIONS)
        val items = catalog.browse(rootId = RadioEsCatalog.ROOT_STATIONS, page = 0, pageSize = 20)
        assertEquals(2, items.size)
        val cope = items.first { it.id == "s:cope-madrid" }
        assertEquals("COPE Madrid", cope.title)
        assertEquals("Madrid, Spain", cope.author)
        assertTrue(cope.isLiveStream, "isLiveStream must be true for radio stations")
        assertEquals(RadioEsCatalog.ROOT_STATIONS, cope.rootId)
    }

    @Test fun `search stations hits search endpoint`() = runTest {
        server.enqueue(Fixtures.STATIONS)
        catalog.search(rootId = RadioEsCatalog.ROOT_STATIONS, query = "rock", page = 0, pageSize = 20)
        val path = server.requests.first().pathAndQuery()
        assertTrue(
            path.startsWith("/stations/search") && path.contains("query=rock"),
            "/stations/search with query=rock expected, got: $path",
        )
    }

    @Test fun `getItem for station id fetches from stations detail endpoint`() = runTest {
        server.enqueue(Fixtures.STATION_DETAIL)
        val item = catalog.getItem("s:cope-madrid")
        assertNotNull(item)
        assertEquals("s:cope-madrid", item!!.id)
        assertEquals("COPE Madrid", item.title)
        assertTrue(item.isLiveStream)
    }

    @Test fun `listFacets returns country facets for stations root`() = runTest {
        server.enqueue(Fixtures.STATION_TAGS)
        val facets = catalog.listFacets(RadioEsCatalog.ROOT_STATIONS)
        assertTrue(facets.isNotEmpty(), "expected country facets for stations, got: $facets")
        assertTrue(facets.all { it.key.startsWith("country:") })
        assertTrue(facets.any { it.key == "country:germany" })
        assertTrue(facets.any { it.key == "country:spain" })
    }

    @Test fun `listFacets for stations root uses stations tags endpoint not podcast tags`() = runTest {
        server.enqueue(Fixtures.STATION_TAGS)
        catalog.listFacets(RadioEsCatalog.ROOT_STATIONS)
        val path = server.requests.first().pathAndQuery()
        assertTrue(path.startsWith("/stations/tags"), "/stations/tags expected, got: $path")
    }

    @Test fun `listFacets for stations root caches separately from podcast facets`() = runTest {
        server.enqueue(Fixtures.TAGS)
        server.enqueue(Fixtures.STATION_TAGS)
        catalog.listFacets(RadioEsCatalog.ROOT_PODCASTS)
        catalog.listFacets(RadioEsCatalog.ROOT_STATIONS)
        assertEquals(2, server.requestCount, "each root should hit its own tags endpoint once")
    }

    @Test fun `browse stations with country facet sends search request with country name`() = runTest {
        server.enqueue(Fixtures.STATIONS)
        catalog.browse(
            rootId = RadioEsCatalog.ROOT_STATIONS,
            page = 0,
            pageSize = 20,
            facet = FacetSelection(key = "country:germany"),
        )
        val path = server.requests.first().pathAndQuery()
        assertTrue(
            path.startsWith("/stations/search") && path.contains("query=Germany"),
            "/stations/search with query=Germany expected, got: $path",
        )
    }

    @Test fun `browse stations with multi-word country facet uses space-separated name as search query`() = runTest {
        server.enqueue(Fixtures.STATIONS)
        catalog.browse(
            rootId = RadioEsCatalog.ROOT_STATIONS,
            page = 0,
            pageSize = 20,
            facet = FacetSelection(key = "country:united-states"),
        )
        val path = server.requests.first().pathAndQuery()
        assertTrue(
            path.startsWith("/stations/search") &&
                (path.contains("query=United+States") || path.contains("query=United%20States")),
            "/stations/search with query=United+States expected, got: $path",
        )
    }

    @Test fun `browse stations with no facet uses device locale Accept-Language header`() = runTest {
        server.enqueue(Fixtures.STATIONS)
        catalog.browse(rootId = RadioEsCatalog.ROOT_STATIONS, page = 0, pageSize = 20)
        assertEquals("es-ES", server.requests.first().header(HttpHeaders.AcceptLanguage))
    }

    @Test fun `openAudiobook for station returns single-track stream with totalDurationSec zero`() = runTest {
        server.enqueue(Fixtures.STATION_DETAIL)
        val cap = catalog as AudiobookMediaCapability
        val stream = cap.openAudiobook("s:cope-madrid", "TestDevice")
        assertNotNull(stream)
        assertEquals(0.0, stream!!.totalDurationSec, 0.001)
        assertEquals(1, stream.tracks.size)
        assertEquals(
            "https://madrid-cope-flucast.flumotion.com/cope/madrid.mp3.m3u",
            stream.tracks[0].contentUrl,
        )
        assertTrue(stream.chapters.isEmpty())
    }

    // ---- Accept-Language ----------------------------------------------------

    @Test fun `requests carry Accept-Language header`() = runTest {
        server.enqueue(Fixtures.PODCASTS_PAGE1)
        catalog.browse(rootId = RadioEsCatalog.ROOT_PODCASTS, page = 0, pageSize = 20)
        assertEquals("es-ES", server.requests.first().header(HttpHeaders.AcceptLanguage))
    }

    // ---- Connectivity -------------------------------------------------------

    @Test fun `connectivityCheck returns health with isReachable true on 200`() = runTest {
        server.enqueue(status = 200)
        val health = catalog.connectivityCheck()
        assertNotNull(health)
        assertTrue(health.isReachable)
    }

    // ---- withTrackStream (upload support) -----------------------------------

    @Test fun `withTrackStream streams podcast episode bytes from episode URL`() = runTest {
        val audioBytes = byteArrayOf(0x49, 0x44, 0x33) // ID3 magic bytes
        server.enqueueBytes(audioBytes, status = 200)
        val trackIno = "https://radioes.test/episodes/test.mp3"
        val received = catalog.withTrackStream(
            itemId = "the-daily",
            trackIno = trackIno,
        ) { stream ->
            stream.channel.readRemaining().readByteArray()
        }
        assertEquals(audioBytes.toList(), received.toList())
    }

    @Test fun `withTrackStream throws for live stream station items`() = runTest {
        var threwExpected = false
        try {
            catalog.withTrackStream(
                itemId = "s:cope-madrid",
                trackIno = "https://stream.example.com/live.m3u8",
            ) { }
        } catch (e: RadioEsException) {
            threwExpected = true
        }
        assertTrue(threwExpected, "expected RadioEsException for live stream")
    }

    // ---- stripShowNamePrefix ------------------------------------------------

    @Test fun `stripShowNamePrefix removes colon-space separator`() {
        assertEquals("Episode One", RadioEsCatalog.stripShowNamePrefix("The Daily: Episode One", "The Daily"))
    }

    @Test fun `stripShowNamePrefix removes dash-space separator`() {
        assertEquals("Episode One", RadioEsCatalog.stripShowNamePrefix("The Daily - Episode One", "The Daily"))
    }

    @Test fun `stripShowNamePrefix removes pipe-space separator`() {
        assertEquals("Episode One", RadioEsCatalog.stripShowNamePrefix("The Daily | Episode One", "The Daily"))
    }

    @Test fun `stripShowNamePrefix leaves title unchanged when prefix absent`() {
        assertEquals("Episode One", RadioEsCatalog.stripShowNamePrefix("Episode One", "The Daily"))
    }

    @Test fun `stripShowNamePrefix leaves title unchanged when show name is empty`() {
        assertEquals("The Daily: Episode One", RadioEsCatalog.stripShowNamePrefix("The Daily: Episode One", ""))
    }

    @Test fun `stripShowNamePrefix does not strip partial show name match`() {
        assertEquals("The Daily Extra: Episode One", RadioEsCatalog.stripShowNamePrefix("The Daily Extra: Episode One", "The Daily"))
    }

    @Test fun `stripShowNamePrefix strips season-episode number before colon`() {
        assertEquals("Tráiler", RadioEsCatalog.stripShowNamePrefix("El Espacio del espacio 1x01: Tráiler", "El Espacio del espacio"))
    }

    @Test fun `stripShowNamePrefix strips S01E01-style marker before colon`() {
        assertEquals("Tráiler", RadioEsCatalog.stripShowNamePrefix("My Show S01E01: Tráiler", "My Show"))
    }

    @Test fun `stripShowNamePrefix strips bare episode number before colon`() {
        assertEquals("Episode Title", RadioEsCatalog.stripShowNamePrefix("My Show 5: Episode Title", "My Show"))
    }

    @Test fun `stripShowNamePrefix matches show name case-insensitively`() {
        assertEquals("Tráiler", RadioEsCatalog.stripShowNamePrefix("El Espacio del espacio 1x01: Tráiler", "El Espacio del Espacio"))
    }

    @Test fun `stripShowNamePrefix does not false-positive when show name is a prefix of a longer show name`() {
        assertEquals("My Show5: Episode Title", RadioEsCatalog.stripShowNamePrefix("My Show5: Episode Title", "My Show"))
    }
}

/** Inlined copies of the former `src/jvmTest/resources/radioes-*.json` fixtures, verbatim. */
private object Fixtures {
    val TAGS = """
{
  "categories": [
    { "systemName": "CATEGORY_NEWS", "name": "News", "slug": "news" },
    { "systemName": "CATEGORY_TRUE_CRIME", "name": "True Crime", "slug": "true-crime" },
    { "systemName": "CATEGORY_COMEDY", "name": "Comedy", "slug": "comedy" }
  ],
  "languages": [
    { "systemName": "LANGUAGE_ENGLISH", "name": "English", "slug": "english" },
    { "systemName": "LANGUAGE_SPANISH", "name": "Spanish", "slug": "spanish" }
  ]
}
    """.trimIndent()

    val PODCASTS_PAGE1 = """
{
  "totalCount": 52224,
  "count": 2,
  "offset": 0,
  "playables": [
    {
      "id": "the-daily",
      "name": "The Daily",
      "author": "The New York Times",
      "categories": ["News"],
      "logo300x300": "https://podcast-images-prod.radio-assets.com/300/the-daily.jpeg",
      "playable": true
    },
    {
      "id": "serial",
      "name": "Serial",
      "author": "Serial Productions",
      "categories": ["True Crime"],
      "logo300x300": "https://podcast-images-prod.radio-assets.com/300/serial.jpeg",
      "playable": true
    }
  ]
}
    """.trimIndent()

    val DETAIL = """
[
  {
    "id": "the-daily",
    "name": "The Daily",
    "author": "The New York Times",
    "categories": ["News"],
    "logo300x300": "https://podcast-images-prod.radio-assets.com/300/the-daily.jpeg",
    "playable": true,
    "description": "This is what the news should sound like."
  }
]
    """.trimIndent()

    val EPISODES = """
{
  "totalCount": 2,
  "episodes": [
    {
      "id": "the-daily_episode-two_def456",
      "title": "Episode Two",
      "url": "https://dts.podtrac.com/redirect.mp3/traffic.libsyn.com/test/ep2.mp3",
      "duration": 2400,
      "publishDate": 1700086400,
      "contentFormat": "audio/mpeg",
      "description": "<p>Second episode description.</p>"
    },
    {
      "id": "the-daily_episode-one_abc123",
      "title": "Episode One",
      "url": "https://dts.podtrac.com/redirect.mp3/traffic.libsyn.com/test/ep1.mp3",
      "duration": 1800,
      "publishDate": 1700000000,
      "contentFormat": "audio/mpeg",
      "description": "<p>First episode description.</p>"
    }
  ]
}
    """.trimIndent()

    val EPISODES_PREFIXED = """
{
  "totalCount": 2,
  "episodes": [
    {
      "id": "the-daily_episode-two_def456",
      "title": "The Daily 2x01: Episode Two",
      "url": "https://dts.podtrac.com/redirect.mp3/traffic.libsyn.com/test/ep2.mp3",
      "duration": 2400,
      "publishDate": 1700086400,
      "contentFormat": "audio/mpeg",
      "description": "<p>Second episode description.</p>"
    },
    {
      "id": "the-daily_episode-one_abc123",
      "title": "The Daily 1x01: Episode One",
      "url": "https://dts.podtrac.com/redirect.mp3/traffic.libsyn.com/test/ep1.mp3",
      "duration": 1800,
      "publishDate": 1700000000,
      "contentFormat": "audio/mpeg",
      "description": "<p>First episode description.</p>"
    }
  ]
}
    """.trimIndent()

    val STATIONS = """
{
  "totalCount": 2,
  "playables": [
    {
      "id": "cope-madrid",
      "name": "COPE Madrid",
      "description": "Radio informativa de Madrid.",
      "logo300x300": "https://station-images-prod.radio-assets.com/300/cope-madrid.png",
      "topics": ["News"],
      "city": "Madrid",
      "country": "Spain",
      "hasValidStreams": true,
      "streams": [
        { "url": "https://madrid-cope-flucast.flumotion.com/cope/madrid.mp3.m3u", "contentFormat": "audio/aac", "status": "VALID" }
      ],
      "type": "STATION"
    },
    {
      "id": "rock-radio",
      "name": "Rock Radio",
      "description": null,
      "logo300x300": null,
      "topics": ["Rock", "Music"],
      "city": null,
      "country": "Germany",
      "hasValidStreams": true,
      "streams": [
        { "url": "https://streams.rockradio.de/rockradio/mp3-128/stream.mp3", "contentFormat": "audio/mpeg", "status": "VALID" }
      ],
      "type": "STATION"
    }
  ]
}
    """.trimIndent()

    val STATION_DETAIL = """
[
  {
    "id": "cope-madrid",
    "name": "COPE Madrid",
    "description": "Radio informativa de Madrid.",
    "logo300x300": "https://station-images-prod.radio-assets.com/300/cope-madrid.png",
    "topics": ["News"],
    "city": "Madrid",
    "country": "Spain",
    "hasValidStreams": true,
    "streams": [
      { "url": "https://madrid-cope-flucast.flumotion.com/cope/madrid.mp3.m3u", "contentFormat": "audio/aac", "status": "VALID" }
    ],
    "type": "STATION"
  }
]
    """.trimIndent()

    val STATION_TAGS = """
{
  "languages": [
    { "systemName": "English", "name": "English", "slug": "english" },
    { "systemName": "German", "name": "German", "slug": "german" }
  ],
  "topics": [
    { "systemName": "News", "name": "News", "slug": "news" }
  ],
  "genres": [
    { "systemName": "Pop", "name": "Pop", "slug": "pop" }
  ],
  "countries": [
    { "systemName": "Germany", "name": "Germany", "slug": "germany", "count": 1234 },
    { "systemName": "Spain", "name": "Spain", "slug": "spain", "count": 456 },
    { "systemName": "United States", "name": "United States", "slug": "united-states", "count": 789 }
  ]
}
    """.trimIndent()
}
