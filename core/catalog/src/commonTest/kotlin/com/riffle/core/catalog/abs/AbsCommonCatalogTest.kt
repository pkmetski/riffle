package com.riffle.core.catalog.abs

import com.riffle.core.catalog.AudiobookProgressPeerCapability
import com.riffle.core.catalog.BookFormat
import com.riffle.core.catalog.BookmarksCapability
import com.riffle.core.catalog.CfiDialect
import com.riffle.core.catalog.CollectionsCapability
import com.riffle.core.catalog.DownloadsCapability
import com.riffle.core.catalog.OfflineBrowseCapability
import com.riffle.core.catalog.PlaylistsCapability
import com.riffle.core.catalog.ProgressPeerCapability
import com.riffle.core.catalog.ReadCapability
import com.riffle.core.catalog.ReadaloudCapability
import com.riffle.core.catalog.ReadingSessionsCapability
import com.riffle.core.catalog.SeriesCapability
import com.riffle.core.catalog.SortKey
import com.riffle.core.catalog.StatsCapability
import com.riffle.core.catalog.ToReadListCapability
import com.riffle.core.common.Clock
import com.riffle.core.domain.DeviceIdStore
import com.riffle.core.domain.TokenStorage
import com.riffle.core.models.EbookFormat
import com.riffle.core.models.Source
import com.riffle.core.models.SourceType
import com.riffle.core.models.SourceUrl
import com.riffle.core.network.AbsBookmarkApi
import com.riffle.core.network.AbsLibraryApi
import com.riffle.core.network.AbsPlaybackApi
import com.riffle.core.network.AbsServerInfoApi
import com.riffle.core.network.AbsSessionApi
import com.riffle.core.network.NetworkAbsBookmark
import com.riffle.core.network.NetworkAudiobookProgressPayload
import com.riffle.core.network.NetworkAudioChapter
import com.riffle.core.network.NetworkAudioTrack
import com.riffle.core.network.NetworkEbookProgressPayload
import com.riffle.core.network.NetworkLibrary
import com.riffle.core.network.NetworkLibraryFolder
import com.riffle.core.network.NetworkLibraryItem
import com.riffle.core.network.NetworkListeningStats
import com.riffle.core.network.NetworkPlaybackSession
import com.riffle.core.network.NetworkPlaylist
import com.riffle.core.network.NetworkResult
import com.riffle.core.network.NetworkSeries
import com.riffle.core.network.NetworkSeriesItem
import com.riffle.core.network.NetworkServerProgress
import com.riffle.core.network.NetworkUserMediaProgress
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.readRemaining
import kotlinx.io.readByteArray
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Pins the ABS Catalog half that every platform runs — the one iOS had no access to at all,
 * because `AbsCatalog` is `jvmMain`-only and iOS registered no ABS `CatalogFactory`
 * (#1071 §P0.1). `AbsCatalogTest` (jvmTest) covers the same contract through `AbsCatalog`, which
 * now delegates these members here; this suite is the counterpart that actually runs on
 * `iosSimulatorArm64Test`.
 *
 * The push assertions below are the ones that flip red if the progress-peer members stop reaching
 * `AbsSessionApi`: they assert the recorded PATCH payload, not just that the call returned.
 */
class AbsCommonCatalogTest {

    private val config = AbsCatalogConfig(
        baseUrl = "http://abs.test",
        token = "tok",
        insecureAllowed = false,
        deviceId = "dev-1",
    )

    private class RecordingSessionApi : AbsSessionApi {
        val ebookPushes = mutableListOf<Triple<String, NetworkEbookProgressPayload, String>>()
        val audiobookPushes = mutableListOf<Triple<String, NetworkAudiobookProgressPayload, String>>()
        var progress: NetworkServerProgress = NetworkServerProgress(ebookLocation = "", lastUpdate = 0L)

        override suspend fun syncEbookProgress(
            baseUrl: String,
            libraryItemId: String,
            payload: NetworkEbookProgressPayload,
            token: String,
            insecureAllowed: Boolean,
        ): NetworkResult<Long> {
            ebookPushes += Triple(libraryItemId, payload, "$baseUrl|$token")
            return NetworkResult.Success(77L)
        }

        override suspend fun syncAudiobookProgress(
            baseUrl: String,
            libraryItemId: String,
            payload: NetworkAudiobookProgressPayload,
            token: String,
            insecureAllowed: Boolean,
        ): NetworkResult<Long> {
            audiobookPushes += Triple(libraryItemId, payload, "$baseUrl|$token")
            return NetworkResult.Success(88L)
        }

        override suspend fun getProgress(
            baseUrl: String,
            libraryItemId: String,
            token: String,
            insecureAllowed: Boolean,
        ): NetworkResult<NetworkServerProgress> = NetworkResult.Success(progress)
    }

    private open class FakeLibraryApi(
        private val libraries: List<NetworkLibrary> = emptyList(),
        private val items: List<NetworkLibraryItem> = emptyList(),
        private val userProgress: Map<String, NetworkUserMediaProgress> = emptyMap(),
    ) : AbsLibraryApi {
        override suspend fun getLibraries(baseUrl: String, token: String, insecureAllowed: Boolean) =
            NetworkResult.Success(libraries)

        override suspend fun getLibraryItems(
            baseUrl: String,
            libraryId: String,
            token: String,
            insecureAllowed: Boolean,
        ) = NetworkResult.Success(items.filter { it.libraryId == libraryId })

        override suspend fun getItem(baseUrl: String, itemId: String, token: String, insecureAllowed: Boolean) =
            NetworkResult.Success(items.firstOrNull { it.id == itemId })

        override suspend fun searchLibrary(
            baseUrl: String,
            libraryId: String,
            query: String,
            limit: Int,
            token: String,
            insecureAllowed: Boolean,
        ) = NetworkResult.Success(items.filter { it.title.contains(query, ignoreCase = true) }.take(limit))

        override suspend fun getUserProgress(baseUrl: String, token: String, insecureAllowed: Boolean) =
            NetworkResult.Success(userProgress)

        override suspend fun getSeries(baseUrl: String, libraryId: String, token: String, insecureAllowed: Boolean) =
            NetworkResult.Success(emptyList<NetworkSeries>())

        override suspend fun getCollections(baseUrl: String, libraryId: String, token: String, insecureAllowed: Boolean) =
            NetworkResult.Success(emptyList<com.riffle.core.network.NetworkCollection>())
    }

    private class FakeServerInfoApi(
        private val version: String?,
        private val listeningStats: NetworkListeningStats = NetworkListeningStats(totalTimeSec = 0.0),
    ) : AbsServerInfoApi {
        override suspend fun getServerInfo(baseUrl: String, token: String, insecureAllowed: Boolean): String? = version
        override suspend fun getCurrentUserId(baseUrl: String, token: String, insecureAllowed: Boolean): String? = null
        override suspend fun getListeningStats(baseUrl: String, token: String, insecureAllowed: Boolean): NetworkResult<NetworkListeningStats> =
            NetworkResult.Success(listeningStats)
    }

    private class RecordingPlaybackApi : AbsPlaybackApi {
        val openedSessions = mutableListOf<String>()
        val syncedSessions = mutableListOf<Triple<String, Double, Double>>()
        val closedSessions = mutableListOf<Triple<String, Double, Double>>()

        override suspend fun openPlaybackSession(
            baseUrl: String,
            libraryItemId: String,
            deviceId: String,
            token: String,
            insecureAllowed: Boolean,
        ): NetworkResult<NetworkPlaybackSession> {
            openedSessions += libraryItemId
            return NetworkResult.Success(
                NetworkPlaybackSession(
                    sessionId = "sess-${libraryItemId}",
                    tracks = listOf(NetworkAudioTrack(index = 0, startOffsetSec = 0.0, durationSec = 100.0, contentUrl = "/track", mimeType = "audio/mp3")),
                    chapters = emptyList(),
                    currentTimeSec = 0.0,
                    durationSec = 100.0,
                ),
            )
        }

        override suspend fun syncPlaybackSession(
            baseUrl: String,
            sessionId: String,
            currentTimeSec: Double,
            timeListenedSec: Double,
            token: String,
            insecureAllowed: Boolean,
        ): NetworkResult<Unit> {
            syncedSessions += Triple(sessionId, currentTimeSec, timeListenedSec)
            return NetworkResult.Success(Unit)
        }

        override suspend fun closePlaybackSession(
            baseUrl: String,
            sessionId: String,
            currentTimeSec: Double,
            timeListenedSec: Double,
            token: String,
            insecureAllowed: Boolean,
        ): NetworkResult<Unit> {
            closedSessions += Triple(sessionId, currentTimeSec, timeListenedSec)
            return NetworkResult.Success(Unit)
        }
    }

    private class RecordingBookmarkApi : AbsBookmarkApi {
        val created = mutableListOf<Triple<String, Int, String>>()
        val deleted = mutableListOf<Pair<String, Int>>()
        val renamed = mutableListOf<Triple<String, Int, String>>()
        var bookmarks: List<NetworkAbsBookmark> = emptyList()

        override suspend fun createBookmark(baseUrl: String, itemId: String, timeSec: Int, title: String, token: String, insecureAllowed: Boolean): NetworkResult<NetworkAbsBookmark> {
            created += Triple(itemId, timeSec, title)
            return NetworkResult.Success(NetworkAbsBookmark(libraryItemId = itemId, title = title, timeSec = timeSec, createdAt = 1L))
        }

        override suspend fun updateBookmark(baseUrl: String, itemId: String, timeSec: Int, title: String, token: String, insecureAllowed: Boolean): NetworkResult<NetworkAbsBookmark> {
            renamed += Triple(itemId, timeSec, title)
            return NetworkResult.Success(NetworkAbsBookmark(libraryItemId = itemId, title = title, timeSec = timeSec, createdAt = 1L))
        }

        override suspend fun deleteBookmark(baseUrl: String, itemId: String, timeSec: Int, token: String, insecureAllowed: Boolean): NetworkResult<NetworkAbsBookmark> {
            deleted += Pair(itemId, timeSec)
            return NetworkResult.Success(NetworkAbsBookmark(libraryItemId = itemId, title = "", timeSec = timeSec, createdAt = 1L))
        }

        override suspend fun listBookmarks(baseUrl: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkAbsBookmark>> =
            NetworkResult.Success(bookmarks)
    }

    private class FixedClock(private val value: Long) : Clock {
        override fun nowMs() = value
        override fun nowNs() = value * 1_000_000L
    }

    private fun item(id: String, title: String, libraryId: String = "lib-1") = NetworkLibraryItem(
        id = id,
        libraryId = libraryId,
        title = title,
        author = "Author",
        readingProgress = null,
        ebookFormat = EbookFormat.Epub,
    )

    private fun catalog(
        sessionApi: AbsSessionApi = RecordingSessionApi(),
        libraryApi: AbsLibraryApi = FakeLibraryApi(),
        serverInfoApi: AbsServerInfoApi = FakeServerInfoApi("2.17.0"),
        playbackApi: AbsPlaybackApi = RecordingPlaybackApi(),
        bookmarkApi: AbsBookmarkApi = RecordingBookmarkApi(),
    ) = AbsCommonCatalog(
        config = config,
        libraryApi = libraryApi,
        sessionApi = sessionApi,
        serverInfoApi = serverInfoApi,
        playbackApi = playbackApi,
        bookmarkApi = bookmarkApi,
        clock = FixedClock(5_000L),
        httpClient = HttpClient(MockEngine { respond("") }),
    )

    // iOS counterpart to AbsCatalogTest's streaming regression: the shared withFileStream path hands
    // the live response channel straight through, so a large ebook is never buffered whole.
    @Test
    fun withFileStreamDeliversBodyThroughStreamingChannel() = runTest {
        val payload = ByteArray(4096) { (it % 251).toByte() }
        val streamingCatalog = AbsCommonCatalog(
            config = config,
            libraryApi = FakeLibraryApi(),
            sessionApi = RecordingSessionApi(),
            serverInfoApi = FakeServerInfoApi("2.17.0"),
            playbackApi = RecordingPlaybackApi(),
            bookmarkApi = RecordingBookmarkApi(),
            clock = FixedClock(5_000L),
            httpClient = HttpClient(
                MockEngine {
                    respond(
                        content = payload,
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentLength, payload.size.toString()),
                    )
                },
            ),
        )

        var observedLength = -1L
        val received = streamingCatalog.withFileStream("item-1", BookFormat.Epub, handleHint = "ino-1") { stream ->
            observedLength = stream.contentLength
            stream.channel.readRemaining().readByteArray()
        }

        assertEquals(payload.size.toLong(), observedLength)
        assertContentEquals(payload, received)
    }

    @Test
    fun isAnAudiobookProgressPeerSoTheRegistryRoutesBothMediaToIt() {
        val c = catalog()
        assertEquals(SourceType.ABS, c.sourceType)
        // Both repository call sites cast to these: ReadingSessionRepositoryImpl to
        // ProgressPeerCapability, AudiobookRepositoryImpl.saveProgress to the audiobook one.
        assertTrue(c is ProgressPeerCapability)
        assertTrue(c is AudiobookProgressPeerCapability)
        assertEquals(CfiDialect.EPUB_JS, c.cfiDialect)
    }

    @Test
    fun isADownloadsCapabilitySoNavigationDrawerShowsDownloadsLinkOnIOS() {
        // Regression: AbsCommonCatalog (the iOS-registered catalog) did not implement
        // DownloadsCapability, so NavigationDrawerViewModel.showDownloadsLink emitted false on iOS.
        assertTrue(catalog() is DownloadsCapability)
    }

    @Test
    fun pushEbookProgressPatchesTheSourceWithTheLocatorAndFraction() = runTest {
        val session = RecordingSessionApi()
        val stamp = catalog(sessionApi = session).pushEbookProgress(
            itemId = "item-1",
            location = "epubcfi(/6/4!/4/2)",
            progress = 0.42f,
            isFinished = null,
            lastUpdateEpochMs = 123L,
        )
        assertEquals(1, session.ebookPushes.size, "the reader's position never reached the source")
        val (itemId, payload, target) = session.ebookPushes.single()
        assertEquals("item-1", itemId)
        assertEquals("epubcfi(/6/4!/4/2)", payload.ebookLocation)
        assertEquals(0.42f, payload.ebookProgress)
        // null must stay null: a routine position save may not touch the audio dimension of ABS's
        // shared media-progress record.
        assertNull(payload.isFinished)
        assertEquals("http://abs.test|tok", target)
        assertEquals(77L, stamp)
    }

    @Test
    fun pushEbookProgressForwardsAnExplicitFinishedFlag() = runTest {
        val session = RecordingSessionApi()
        catalog(sessionApi = session).pushEbookProgress("item-1", "", 1f, isFinished = true, lastUpdateEpochMs = 1L)
        assertEquals(true, session.ebookPushes.single().second.isFinished)
    }

    @Test
    fun pushAudiobookProgressPatchesCurrentTimeAndDuration() = runTest {
        val session = RecordingSessionApi()
        val stamp = catalog(sessionApi = session).pushAudiobookProgress(
            itemId = "item-9",
            currentTimeSec = 640.5,
            durationSec = 3_600.0,
            isFinished = null,
            lastUpdateEpochMs = 1L,
        )
        assertEquals(1, session.audiobookPushes.size, "the player's position never reached the source")
        val (itemId, payload, _) = session.audiobookPushes.single()
        assertEquals("item-9", itemId)
        assertEquals(640.5, payload.currentTime)
        assertEquals(3_600.0, payload.duration)
        assertEquals(88L, stamp)
    }

    @Test
    fun pullProgressReturnsAReachableEmptyRecordRatherThanNull() = runTest {
        val session = RecordingSessionApi()
        val progress = catalog(sessionApi = session).pullProgress("item-1")
        assertEquals(0L, progress?.lastUpdate)
        assertNull(progress?.ebookLocation)
    }

    @Test
    fun pullProgressMapsANonEmptyRecordAndDerivesFinished() = runTest {
        val session = RecordingSessionApi().apply {
            progress = NetworkServerProgress(
                ebookLocation = "epubcfi(/6/2)",
                ebookProgress = 1f,
                currentTime = 10.0,
                duration = 20.0,
                lastUpdate = 999L,
            )
        }
        val progress = catalog(sessionApi = session).pullProgress("item-1")!!
        assertEquals("epubcfi(/6/2)", progress.ebookLocation)
        assertEquals(1f, progress.ebookProgress)
        assertEquals(999L, progress.lastUpdate)
        assertTrue(progress.isFinished)
    }

    @Test
    fun pullAllProgressCarriesAudioPositionAndFinishedState() = runTest {
        val c = catalog(
            libraryApi = FakeLibraryApi(
                userProgress = mapOf(
                    "a" to NetworkUserMediaProgress(
                        ebookProgress = 0.5f,
                        lastUpdate = 10L,
                        currentTime = 30.0,
                        duration = 60.0,
                    ),
                    "b" to NetworkUserMediaProgress(ebookProgress = null, lastUpdate = 20L, finishedAt = 5L),
                ),
            ),
        )
        val all = c.pullAllProgress().associateBy { it.itemId }
        assertEquals(30.0, all.getValue("a").audioCurrentTime)
        assertEquals(60.0, all.getValue("a").audioDuration)
        assertTrue(all.getValue("b").isFinished)
        assertEquals(0f, all.getValue("b").ebookProgress)
    }

    @Test
    fun pullAllProgressDerivesIsFinishedFromPositionNotStickyFlag() = runTest {
        // Regression: ABS's isFinished/finishedAt are sticky and are NOT cleared when another
        // device advances the reading position. pullAllProgress must derive isFinished from
        // position data so unifiedLibraryFraction() returns the actual progress, not 1f.
        val c = catalog(
            libraryApi = FakeLibraryApi(
                userProgress = mapOf(
                    // Ebook at 60%: sticky isFinished=true should NOT override the real position.
                    "ebook-in-progress" to NetworkUserMediaProgress(
                        ebookProgress = 0.6f,
                        lastUpdate = 100L,
                        isFinished = true,
                        finishedAt = 50L,
                    ),
                    // Audio at 60%: same — sticky flag must not pin fraction to 1f.
                    "audio-in-progress" to NetworkUserMediaProgress(
                        ebookProgress = null,
                        lastUpdate = 200L,
                        currentTime = 36.0,
                        duration = 60.0,
                        isFinished = true,
                        finishedAt = 50L,
                    ),
                    // Book at 100%: genuinely finished — isFinished should remain true.
                    "ebook-done" to NetworkUserMediaProgress(
                        ebookProgress = 1.0f,
                        lastUpdate = 300L,
                        isFinished = true,
                        finishedAt = 300L,
                    ),
                    // Book marked finished with no position data: trust the explicit flag.
                    "marked-no-position" to NetworkUserMediaProgress(
                        ebookProgress = null,
                        lastUpdate = 400L,
                        isFinished = true,
                        finishedAt = 400L,
                    ),
                ),
            ),
        )
        val all = c.pullAllProgress().associateBy { it.itemId }

        val ebookInProgress = all.getValue("ebook-in-progress")
        assertFalse(ebookInProgress.isFinished)
        assertEquals(0.6f, ebookInProgress.unifiedLibraryFraction())

        val audioInProgress = all.getValue("audio-in-progress")
        assertFalse(audioInProgress.isFinished)
        assertEquals(0.6f, audioInProgress.unifiedLibraryFraction())

        assertTrue(all.getValue("ebook-done").isFinished)
        assertEquals(1f, all.getValue("ebook-done").unifiedLibraryFraction())

        assertTrue(all.getValue("marked-no-position").isFinished)
        assertEquals(1f, all.getValue("marked-no-position").unifiedLibraryFraction())
    }

    @Test
    fun perItemAndBulkPullsAgreeOnFinishedForAMatchedBookReadPartlyButListenedToTheEnd() = runTest {
        // Regression (library-vs-detail disagreement): a matched book read to 60% but listened to the
        // end. The per-item pull (toCatalogProgress, OR-logic) reported finished while the old bulk
        // pull used ebook-priority — "ebookProgress > 0 → only ebook decides" — and reported NOT
        // finished. The two screens then disagreed on Finished state and, via unifiedLibraryFraction
        // pinning finished to 1f, on the progress bar. Both must now derive identically.
        val session = RecordingSessionApi().apply {
            progress = NetworkServerProgress(
                ebookLocation = "epubcfi(/6/2)",
                ebookProgress = 0.6f,
                currentTime = 60.0,
                duration = 60.0,
                lastUpdate = 100L,
            )
        }
        val c = catalog(
            sessionApi = session,
            libraryApi = FakeLibraryApi(
                userProgress = mapOf(
                    "matched" to NetworkUserMediaProgress(
                        ebookProgress = 0.6f,
                        currentTime = 60.0,
                        duration = 60.0,
                        lastUpdate = 100L,
                    ),
                ),
            ),
        )
        val perItem = c.pullProgress("matched")!!
        val bulk = c.pullAllProgress().single()
        assertEquals(perItem.isFinished, bulk.isFinished, "per-item and bulk pulls must agree on Finished")
        assertTrue(perItem.isFinished, "audio listened to the end means finished")
        assertEquals(perItem.unifiedLibraryFraction(), bulk.unifiedLibraryFraction())
    }

    @Test
    fun listRootsAndBrowseAreServedOverAbsLibraryApi() = runTest {
        val c = catalog(
            libraryApi = FakeLibraryApi(
                libraries = listOf(
                    NetworkLibrary(
                        id = "lib-1",
                        name = "Books",
                        mediaType = "book",
                        audiobooksOnly = false,
                        folders = listOf(NetworkLibraryFolder(id = "folder-1", fullPath = "/books")),
                    ),
                ),
                items = listOf(item("i2", "Zeta"), item("i1", "Alpha")),
            ),
        )
        val roots = c.listRoots()
        assertEquals(listOf("lib-1"), roots.map { it.id })
        assertEquals("folder-1", roots.single().importFolderId)

        val browsed = c.browse("lib-1", SortKey.TITLE)
        assertEquals(listOf("Alpha", "Zeta"), browsed.map { it.title })
        assertEquals(BookFormat.Epub, browsed.first().ebookFormat)
        assertTrue(browsed.first().coverUrl!!.startsWith("http://abs.test"))

        assertEquals(listOf("i1"), c.search("lib-1", "Alph").map { it.id })
        assertEquals("Zeta", c.getItem("i2")?.title)
        assertNull(c.getItem("nope"))
    }

    @Test
    fun browseRefusesTheLocalOnlyRecentlyOpenedOrderingInsteadOfSilentlySortingByTitle() = runTest {
        assertFailsWith<CatalogException.UnsupportedFormat> {
            catalog().browse("lib-1", SortKey.RECENTLY_OPENED)
        }
    }

    @Test
    fun connectivityCheckReportsTheSourceVersion() = runTest {
        assertTrue(catalog().connectivityCheck().isReachable)
        assertEquals("2.17.0", catalog().connectivityCheck().serverVersion)
        assertTrue(catalog(serverInfoApi = FakeServerInfoApi(null)).connectivityCheck().isReachable.not())
    }

    @Test
    fun fetchFileResolvesInodeFromLibraryApiAndBuildsTheCorrectUrl() = runTest {
        // fetchFile must call libraryApi.getItemEbookFileIno when no handleHint is provided,
        // then build the /api/items/{id}/file/{ino} URL — this is the behaviour that was absent
        // on iOS (AbsCommonCatalog previously threw UnsupportedOperation here).
        val libraryApiWithIno = object : AbsLibraryApi {
            override suspend fun getLibraries(baseUrl: String, token: String, insecureAllowed: Boolean) =
                NetworkResult.Success(emptyList<NetworkLibrary>())
            override suspend fun getLibraryItems(baseUrl: String, libraryId: String, token: String, insecureAllowed: Boolean) =
                NetworkResult.Success(emptyList<NetworkLibraryItem>())
            override suspend fun searchLibrary(baseUrl: String, libraryId: String, query: String, limit: Int, token: String, insecureAllowed: Boolean) =
                NetworkResult.Success(emptyList<NetworkLibraryItem>())
            override suspend fun getSeries(baseUrl: String, libraryId: String, token: String, insecureAllowed: Boolean) =
                NetworkResult.Success(emptyList<com.riffle.core.network.NetworkSeries>())
            override suspend fun getCollections(baseUrl: String, libraryId: String, token: String, insecureAllowed: Boolean) =
                NetworkResult.Success(emptyList<com.riffle.core.network.NetworkCollection>())
            override suspend fun getItemEbookFileIno(baseUrl: String, itemId: String, token: String, insecureAllowed: Boolean) =
                NetworkResult.Success("2348")
        }
        val handle = catalog(libraryApi = libraryApiWithIno).fetchFile("item-1", BookFormat.Epub)
        assertTrue(
            handle is com.riffle.core.catalog.CatalogFileHandle.Stream,
            "fetchFile must return a Stream handle, got $handle",
        )
        assertTrue(
            (handle as com.riffle.core.catalog.CatalogFileHandle.Stream).url.endsWith("/api/items/item-1/file/2348"),
            "handle URL must reference the resolved inode; was ${handle.url}",
        )
    }

    @Test
    fun factoryBuildsAnAudiobookProgressPeerAndReturnsNullWithoutAToken() = runTest {
        val source = Source(
            id = "src-1",
            url = SourceUrl.parse("http://abs.test")!!,
            isActive = true,
            insecureConnectionAllowed = false,
            username = "u",
            type = SourceType.ABS,
        )
        val withToken = factory(FakeTokenStorage("tok")).create(source)
        assertTrue(withToken is AudiobookProgressPeerCapability)
        assertEquals(SourceType.ABS, withToken.sourceType)
        assertNull(factory(FakeTokenStorage(null)).create(source))
    }

    private fun factory(tokenStorage: TokenStorage) = AbsCommonCatalogFactory(
        libraryApi = FakeLibraryApi(),
        sessionApi = RecordingSessionApi(),
        serverInfoApi = FakeServerInfoApi("2.17.0"),
        playbackApi = RecordingPlaybackApi(),
        bookmarkApi = RecordingBookmarkApi(),
        tokenStorage = tokenStorage,
        deviceIdStore = object : DeviceIdStore {
            override suspend fun getOrCreate() = "dev-1"
        },
        clock = FixedClock(1L),
        httpClient = HttpClient(MockEngine { respond("") }),
    )

    private class FakeTokenStorage(private val token: String?) : TokenStorage {
        override suspend fun saveToken(sourceId: String, token: String) {}
        override suspend fun getToken(sourceId: String): String? = token
        override suspend fun deleteToken(sourceId: String) {}
    }

    private class RecordingPlaylistApi(
        private val playlists: List<NetworkPlaylist> = emptyList(),
    ) : AbsLibraryApi {
        val createdPlaylists = mutableListOf<Triple<String, String, String?>>() // rootId, name, initialItemId
        val addedItems = mutableListOf<Pair<String, String>>() // playlistId, itemId
        val removedItems = mutableListOf<Pair<String, String>>() // playlistId, itemId

        override suspend fun getLibraries(baseUrl: String, token: String, insecureAllowed: Boolean) =
            NetworkResult.Success(emptyList<NetworkLibrary>())
        override suspend fun getLibraryItems(baseUrl: String, libraryId: String, token: String, insecureAllowed: Boolean) =
            NetworkResult.Success(emptyList<NetworkLibraryItem>())
        override suspend fun searchLibrary(baseUrl: String, libraryId: String, query: String, limit: Int, token: String, insecureAllowed: Boolean) =
            NetworkResult.Success(emptyList<NetworkLibraryItem>())
        override suspend fun getSeries(baseUrl: String, libraryId: String, token: String, insecureAllowed: Boolean) =
            NetworkResult.Success(emptyList<com.riffle.core.network.NetworkSeries>())
        override suspend fun getCollections(baseUrl: String, libraryId: String, token: String, insecureAllowed: Boolean) =
            NetworkResult.Success(emptyList<com.riffle.core.network.NetworkCollection>())

        override suspend fun getPlaylists(baseUrl: String, libraryId: String, token: String, insecureAllowed: Boolean) =
            NetworkResult.Success(playlists.filter { it.libraryId == libraryId })

        override suspend fun createPlaylist(baseUrl: String, libraryId: String, name: String, initialBookId: String?, token: String, insecureAllowed: Boolean): NetworkResult<NetworkPlaylist?> {
            createdPlaylists += Triple(libraryId, name, initialBookId)
            return NetworkResult.Success(NetworkPlaylist(id = "pl-new", libraryId = libraryId, name = name, items = emptyList(), bookIds = emptySet()))
        }

        override suspend fun addBookToPlaylist(baseUrl: String, playlistId: String, libraryItemId: String, token: String, insecureAllowed: Boolean): NetworkResult<NetworkPlaylist?> {
            addedItems += Pair(playlistId, libraryItemId)
            return NetworkResult.Success(null)
        }

        override suspend fun removeBookFromPlaylist(baseUrl: String, playlistId: String, libraryItemId: String, token: String, insecureAllowed: Boolean): NetworkResult<NetworkPlaylist?> {
            removedItems += Pair(playlistId, libraryItemId)
            return NetworkResult.Success(null)
        }
    }

    @Test
    fun isAPlaylistsCapabilitySoAddToPlaylistButtonAndPlaylistTabAppearOnIOS() {
        // Regression: AbsCommonCatalog (the iOS-registered catalog) did not implement
        // PlaylistsCapability, so LibraryItemDetailViewModel.hasAddToPlaylist was always false on
        // iOS and LibraryItemsViewModel.playlists tab was never populated.
        assertTrue(catalog() is PlaylistsCapability)
    }

    @Test
    fun listPlaylistsMapsNetworkPlaylistsToCatalogPlaylists() = runTest {
        val playlist = NetworkPlaylist(
            id = "pl-1",
            libraryId = "lib-1",
            name = "To Listen",
            items = listOf(item("i1", "Book A")),
            bookIds = setOf("i1"),
        )
        val c = catalog(libraryApi = RecordingPlaylistApi(playlists = listOf(playlist)))
        val result = (c as PlaylistsCapability).listPlaylists("lib-1")
        assertEquals(1, result.size)
        assertEquals("pl-1", result.single().id)
        assertEquals("lib-1", result.single().rootId)
        assertEquals("To Listen", result.single().name)
        assertEquals(1, result.single().bookCount)
        assertEquals(listOf("i1"), result.single().itemIds)
    }

    @Test
    fun findPlaylistReturnsByNameAndNullWhenAbsent() = runTest {
        val playlists = listOf(
            NetworkPlaylist(id = "pl-a", libraryId = "lib-1", name = "Alpha", items = emptyList(), bookIds = emptySet()),
            NetworkPlaylist(id = "pl-b", libraryId = "lib-1", name = "Beta", items = emptyList(), bookIds = emptySet()),
        )
        val c = catalog(libraryApi = RecordingPlaylistApi(playlists = playlists)) as PlaylistsCapability
        assertEquals("pl-b", c.findPlaylist("lib-1", "Beta")?.id)
        assertNull(c.findPlaylist("lib-1", "Gamma"))
    }

    @Test
    fun createPlaylistForwardsToApiAndReturnsNewPlaylist() = runTest {
        val recording = RecordingPlaylistApi()
        val c = catalog(libraryApi = recording) as PlaylistsCapability
        val created = c.createPlaylist("lib-1", "Summer Reads", initialItemId = "i99")
        assertEquals(1, recording.createdPlaylists.size)
        val (rootId, name, seed) = recording.createdPlaylists.single()
        assertEquals("lib-1", rootId)
        assertEquals("Summer Reads", name)
        assertEquals("i99", seed)
        assertEquals("pl-new", created.id)
    }

    @Test
    fun addAndRemoveItemReachThePlaylistApi() = runTest {
        val recording = RecordingPlaylistApi()
        val c = catalog(libraryApi = recording) as PlaylistsCapability
        c.addItemToPlaylist("pl-1", "item-5")
        c.removeItemFromPlaylist("pl-1", "item-5")
        assertEquals(listOf(Pair("pl-1", "item-5")), recording.addedItems)
        assertEquals(listOf(Pair("pl-1", "item-5")), recording.removedItems)
    }

    @Test
    fun implementsAllMigratedMarkerAndFullCapabilities() {
        val c = catalog()
        assertTrue(c is SeriesCapability)
        assertTrue(c is CollectionsCapability)
        assertTrue(c is ReadingSessionsCapability)
        assertTrue(c is StatsCapability)
        assertTrue(c is BookmarksCapability)
        assertTrue(c is ReadCapability)
        assertTrue(c is OfflineBrowseCapability)
        assertTrue(c is ReadaloudCapability)
        assertTrue(c is ToReadListCapability)
    }

    @Test
    fun listSeriesMapsNetworkSeriesToCatalogSeries() = runTest {
        val seriesItem = NetworkSeriesItem(
            id = "book-1",
            libraryId = "lib-1",
            title = "Book One",
            author = "Author",
            sequence = "1",
            readingProgress = null,
            ebookFormat = com.riffle.core.models.EbookFormat.Epub,
        )
        val series = NetworkSeries(id = "s-1", libraryId = "lib-1", name = "My Series", items = listOf(seriesItem))
        val fakeLibrary = object : FakeLibraryApi() {
            override suspend fun getSeries(baseUrl: String, libraryId: String, token: String, insecureAllowed: Boolean) =
                NetworkResult.Success(listOf(series))
        }
        val result = (catalog(libraryApi = fakeLibrary) as SeriesCapability).listSeries("lib-1")
        assertEquals(1, result.size)
        assertEquals("s-1", result.single().id)
        assertEquals("My Series", result.single().name)
        assertEquals(1, result.single().bookCount)
        assertEquals(listOf("book-1"), result.single().items.map { it.itemId })
        assertEquals("1", result.single().items.single().sequence)
    }

    @Test
    fun listItemsInSeriesReturnsEmptyWhenSeriesNotFound() = runTest {
        val result = (catalog() as SeriesCapability).listItemsInSeries("lib-1", "no-such-series")
        assertTrue(result.isEmpty())
    }

    @Test
    fun listCollectionsMapsNetworkCollectionsToCatalogCollections() = runTest {
        val collection = com.riffle.core.network.NetworkCollection(
            id = "col-1",
            libraryId = "lib-1",
            name = "Favourites",
            items = listOf(item("book-a", "Book A")),
        )
        val fakeLibrary = object : FakeLibraryApi() {
            override suspend fun getCollections(baseUrl: String, libraryId: String, token: String, insecureAllowed: Boolean) =
                NetworkResult.Success(listOf(collection))
        }
        val result = (catalog(libraryApi = fakeLibrary) as CollectionsCapability).listCollections("lib-1")
        assertEquals(1, result.size)
        assertEquals("col-1", result.single().id)
        assertEquals("Favourites", result.single().name)
        assertEquals(listOf("book-a"), result.single().itemIds)
    }

    @Test
    fun openSessionCreatesASessionHandleWithCorrectIds() = runTest {
        val recording = RecordingPlaybackApi()
        val handle = (catalog(playbackApi = recording) as ReadingSessionsCapability).openSession("item-7", "iPhone")
        assertEquals("item-7", handle.itemId)
        assertEquals("sess-item-7", handle.sessionId)
        assertEquals(5_000L, handle.startedAtEpochMs)
        assertEquals(listOf("item-7"), recording.openedSessions)
    }

    @Test
    fun syncAndCloseSessionForwardToPlaybackApi() = runTest {
        val recording = RecordingPlaybackApi()
        val c = catalog(playbackApi = recording) as ReadingSessionsCapability
        val handle = c.openSession("item-8", "iPad")
        c.syncSession(handle, currentTimeSec = 42.0, timeListenedSec = 5.0)
        c.closeSession(handle, currentTimeSec = 50.0, timeListenedSec = 8.0)
        assertEquals(listOf(Triple("sess-item-8", 42.0, 5.0)), recording.syncedSessions)
        assertEquals(listOf(Triple("sess-item-8", 50.0, 8.0)), recording.closedSessions)
    }

    @Test
    fun getStatsAggregatesListeningTimeAndProgressCounts() = runTest {
        val fakeInfo = FakeServerInfoApi("2.17.0", NetworkListeningStats(totalTimeSec = 3600.0))
        val fakeLibrary = FakeLibraryApi(
            userProgress = mapOf(
                "a" to NetworkUserMediaProgress(ebookProgress = 0.5f, lastUpdate = 1L),
                "b" to NetworkUserMediaProgress(ebookProgress = 1f, lastUpdate = 2L, finishedAt = 10L),
            ),
        )
        val stats = (catalog(libraryApi = fakeLibrary, serverInfoApi = fakeInfo) as StatsCapability).getStats()
        assertEquals(3600.0, stats.totalSecondsListened)
        assertEquals(1, stats.totalItemsInProgress)
        assertEquals(1, stats.totalItemsFinished)
    }

    @Test
    fun listAllBookmarksMapsNetworkBookmarksToCatalogBookmarks() = runTest {
        val recording = RecordingBookmarkApi().apply {
            bookmarks = listOf(
                NetworkAbsBookmark(libraryItemId = "item-1", title = "Chapter 3", timeSec = 120, createdAt = 999L),
            )
        }
        val result = (catalog(bookmarkApi = recording) as BookmarksCapability).listAllBookmarks()
        assertEquals(1, result.size)
        assertEquals("item-1", result.single().itemId)
        assertEquals("Chapter 3", result.single().title)
        assertEquals(120, result.single().timeSec)
        assertEquals(999L, result.single().createdAt)
    }

    @Test
    fun createAndDeleteBookmarkForwardToBookmarkApi() = runTest {
        val recording = RecordingBookmarkApi()
        val c = catalog(bookmarkApi = recording) as BookmarksCapability
        val created = c.createBookmark("item-2", 60, "Start of Act 2")
        assertEquals("item-2", created.itemId)
        assertEquals(60, created.timeSec)
        assertEquals(1, recording.created.size)
        c.deleteBookmark("item-2", 60)
        assertEquals(listOf(Pair("item-2", 60)), recording.deleted)
    }

    @Test
    fun renameBookmarkForwardsToBookmarkApi() = runTest {
        val recording = RecordingBookmarkApi()
        val c = catalog(bookmarkApi = recording) as BookmarksCapability
        val renamed = c.renameBookmark("item-3", 30, "New Title")
        assertEquals("New Title", renamed.title)
        assertEquals(listOf(Triple("item-3", 30, "New Title")), recording.renamed)
    }
}
