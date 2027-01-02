package com.riffle.core.data

import com.riffle.core.domain.CommitSourceResult
import com.riffle.core.domain.PendingSource
import com.riffle.core.domain.ReadingPositionStore
import com.riffle.core.domain.SourceRepository
import com.riffle.core.models.ProgressSyncCycleResult
import com.riffle.core.models.SessionPayload
import com.riffle.core.models.Source
import com.riffle.core.models.SourceUrl
import com.riffle.core.network.AbsSessionApi
import com.riffle.core.network.NetworkAudiobookProgressPayload
import com.riffle.core.network.NetworkEbookProgressPayload
import com.riffle.core.network.NetworkResult
import com.riffle.core.network.NetworkServerProgress
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
private class TestIOException(message: String) : Exception(message)

class ProgressSyncCycleTest {

    // --- fakes ---

    private class FakePositionStore(
        var localUpdatedAt: Long = 0L,
        var lastSyncedAt: Long = localUpdatedAt, // default: clean (in sync with server)
        private var storedCfi: String? = null,
    ) : ReadingPositionStore {
        var updatedTimestamp: Long? = null
        var updatedServerId: String? = null
        var savedPayload: String? = null
        var saveCalled = false
        override suspend fun save(sourceId: String, itemId: String, payload: String) {
            saveCalled = true
            savedPayload = payload
            storedCfi = payload
        }
        override suspend fun load(sourceId: String, itemId: String): String? = storedCfi
        override suspend fun loadLocalUpdatedAt(sourceId: String, itemId: String): Long = localUpdatedAt
        override suspend fun loadLastSyncedAt(sourceId: String, itemId: String): Long = lastSyncedAt
        override suspend fun acceptServer(sourceId: String, itemId: String, payload: String, serverStamp: Long) {
            // Mirror the real store's atomic behavior: write payload + set both stamps clean.
            saveCalled = true
            savedPayload = payload
            storedCfi = payload
            updatedServerId = sourceId
            updatedTimestamp = serverStamp
            localUpdatedAt = serverStamp
            lastSyncedAt = serverStamp
        }
        override suspend fun markSyncedAt(sourceId: String, itemId: String, stamp: Long) {
            updatedServerId = sourceId
            updatedTimestamp = stamp
            localUpdatedAt = stamp
            lastSyncedAt = stamp
        }
        override suspend fun updateLocalTimestamp(sourceId: String, itemId: String, millis: Long) {
            updatedServerId = sourceId
            updatedTimestamp = millis
            localUpdatedAt = millis
        }
    }

    private class FakeSessionApi(
        private val getResult: NetworkResult<NetworkServerProgress>,
        private val patchResult: NetworkResult<Long> = NetworkResult.Success(0L),
    ) : AbsSessionApi {
        var patchCallCount = 0
        var lastEbookPayload: NetworkEbookProgressPayload? = null
        override suspend fun syncEbookProgress(
            baseUrl: String, libraryItemId: String, payload: NetworkEbookProgressPayload,
            token: String, insecureAllowed: Boolean,
        ): NetworkResult<Long> {
            patchCallCount++
            lastEbookPayload = payload
            return patchResult
        }
        override suspend fun syncAudiobookProgress(
            baseUrl: String, libraryItemId: String, payload: NetworkAudiobookProgressPayload,
            token: String, insecureAllowed: Boolean,
        ): NetworkResult<Long> = patchResult
        override suspend fun getProgress(
            baseUrl: String, libraryItemId: String, token: String, insecureAllowed: Boolean,
        ): NetworkResult<NetworkServerProgress> = getResult
    }

    private class FakeAudiobookPositionStore : com.riffle.core.domain.AudiobookPositionStore {
        var savedPayload: Double? = null
        var saveCalled = false

        // Set only by updateLocalTimestamp — a "dirty bump" that leaves localUpdatedAt > lastSyncedAt.
        var updatedTimestamp: Long? = null

        // Set only by markSyncedAt — a "mark clean" that sets localUpdatedAt == lastSyncedAt so the
        // sweep won't push the row. Kept distinct from updatedTimestamp so a test can tell the two apart.
        var syncedStamp: Long? = null
        override suspend fun save(sourceId: String, itemId: String, payload: Double) {
            saveCalled = true
            savedPayload = payload
        }
        override suspend fun load(sourceId: String, itemId: String): Double? = null
        override suspend fun loadLocalUpdatedAt(sourceId: String, itemId: String): Long = 0L
        override suspend fun loadLastSyncedAt(sourceId: String, itemId: String): Long = 0L
        override suspend fun acceptServer(sourceId: String, itemId: String, payload: Double, serverStamp: Long) { }
        override suspend fun markSyncedAt(sourceId: String, itemId: String, stamp: Long) {
            syncedStamp = stamp
        }
        override suspend fun updateLocalTimestamp(sourceId: String, itemId: String, millis: Long) {
            updatedTimestamp = millis
        }
    }

    private class FakeReadaloudResumeStore : com.riffle.core.domain.ReadaloudResumeStore {
        var clearCalled = false
        override suspend fun save(sourceId: String, itemId: String, position: com.riffle.core.domain.ReadaloudResumePosition) = Unit
        override suspend fun load(sourceId: String, itemId: String): com.riffle.core.domain.ReadaloudResumePosition? = null
        override suspend fun clear(sourceId: String, itemId: String) {
            clearCalled = true
        }
    }

    private fun buildRepo(
        api: AbsSessionApi,
        positionStore: ReadingPositionStore,
        audiobookPositionStore: com.riffle.core.domain.AudiobookPositionStore = FakeAudiobookPositionStore(),
        readaloudResumeStore: com.riffle.core.domain.ReadaloudResumeStore = FakeReadaloudResumeStore(),
    ) =
        ReadingSessionRepositoryImpl(
            catalogRegistry = buildAbsCatalogRegistry(api),
            sourceRepository = object : SourceRepository {
                val source = Source("s1", SourceUrl.parse("http://localhost")!!, true, false, "")
                override fun observeAll(): Flow<List<Source>> = flowOf(listOf(source))
                override suspend fun getActive(): Source = source
                override suspend fun getById(sourceId: String): Source? = if (sourceId == source.id) source else null
                override suspend fun commit(pending: PendingSource, hiddenLibraryIds: Set<String>): CommitSourceResult = throw UnsupportedOperationException()
                override suspend fun setActive(sourceId: String) = Unit
                override suspend fun remove(sourceId: String) = Unit
                override suspend fun getSourceVersion(sourceId: String): String? = null
            },
            positionStore = positionStore,
            audiobookPositionStore = audiobookPositionStore,
            readaloudResumeStore = readaloudResumeStore,
            libraryItemDao = FakeLibraryItemDao(),
            clock = com.riffle.core.domain.TestClock(initialMs = 5_000L),
            connectivityObserver = TestConnectivityObserver(online = true),
        )

    private fun buildAbsCatalogRegistry(api: AbsSessionApi): com.riffle.core.catalog.CatalogRegistry {
        val source = Source("s1", SourceUrl.parse("http://localhost")!!, true, false, "")
        val sourceRepo = object : SourceRepository {
            override fun observeAll(): Flow<List<Source>> = flowOf(listOf(source))
            override suspend fun getActive(): Source = source
            override suspend fun getById(sourceId: String): Source? = if (sourceId == source.id) source else null
            override suspend fun commit(pending: PendingSource, hiddenLibraryIds: Set<String>): CommitSourceResult = throw UnsupportedOperationException()
            override suspend fun setActive(sourceId: String) = Unit
            override suspend fun remove(sourceId: String) = Unit
            override suspend fun getSourceVersion(sourceId: String): String? = null
        }
        return com.riffle.core.catalog.DefaultCatalogRegistry(
            factories = mapOf(
                com.riffle.core.models.SourceType.ABS to com.riffle.core.catalog.abs.AbsCommonCatalogFactory(
                    libraryApi = NoopLibraryApi,
                    sessionApi = api,
                    serverInfoApi = NoopServerInfoApi,
                    playbackApi = NoopPlaybackApi,
                    bookmarkApi = NoopBookmarkApi,
                    tokenStorage = FakeTokenStorage,
                    deviceIdStore = FakeDeviceIdStore,
                    clock = com.riffle.core.domain.TestClock(initialMs = 5_000L),
                    httpClient = HttpClient(MockEngine { respond("") }),
                ),
            ),
            sourceRepository = sourceRepo,
        )
    }

    private object NoopLibraryApi : com.riffle.core.network.AbsLibraryApi {
        override suspend fun getLibraries(baseUrl: String, token: String, insecureAllowed: Boolean) =
            NetworkResult.Success(emptyList<com.riffle.core.network.NetworkLibrary>())
        override suspend fun getLibraryItems(baseUrl: String, libraryId: String, token: String, insecureAllowed: Boolean) =
            NetworkResult.Success(emptyList<com.riffle.core.network.NetworkLibraryItem>())
        override suspend fun getSeries(baseUrl: String, libraryId: String, token: String, insecureAllowed: Boolean) =
            NetworkResult.Success(emptyList<com.riffle.core.network.NetworkSeries>())
        override suspend fun getCollections(baseUrl: String, libraryId: String, token: String, insecureAllowed: Boolean) =
            NetworkResult.Success(emptyList<com.riffle.core.network.NetworkCollection>())
    }

    private object NoopServerInfoApi : com.riffle.core.network.AbsServerInfoApi {
        override suspend fun getServerInfo(baseUrl: String, token: String, insecureAllowed: Boolean): String? = null
        override suspend fun getCurrentUserId(baseUrl: String, token: String, insecureAllowed: Boolean): String? = null
    }

    private object NoopPlaybackApi : com.riffle.core.network.AbsPlaybackApi {
        override suspend fun openPlaybackSession(
            baseUrl: String,
            libraryItemId: String,
            deviceId: String,
            token: String,
            insecureAllowed: Boolean,
        ): NetworkResult<com.riffle.core.network.NetworkPlaybackSession> =
            NetworkResult.Success(
                com.riffle.core.network.NetworkPlaybackSession(
                    sessionId = null, tracks = emptyList(), chapters = emptyList(), currentTimeSec = 0.0, durationSec = 0.0,
                ),
            )
    }

    private object NoopBookmarkApi : com.riffle.core.network.AbsBookmarkApi {
        override suspend fun createBookmark(baseUrl: String, itemId: String, timeSec: Int, title: String, token: String, insecureAllowed: Boolean) =
            NetworkResult.Success(com.riffle.core.network.NetworkAbsBookmark(libraryItemId = itemId, title = title, timeSec = timeSec, createdAt = 0L))
        override suspend fun updateBookmark(baseUrl: String, itemId: String, timeSec: Int, title: String, token: String, insecureAllowed: Boolean) =
            NetworkResult.Success(com.riffle.core.network.NetworkAbsBookmark(libraryItemId = itemId, title = title, timeSec = timeSec, createdAt = 0L))
        override suspend fun deleteBookmark(baseUrl: String, itemId: String, timeSec: Int, token: String, insecureAllowed: Boolean) =
            NetworkResult.Success(com.riffle.core.network.NetworkAbsBookmark(libraryItemId = itemId, title = "", timeSec = timeSec, createdAt = 0L))
        override suspend fun listBookmarks(baseUrl: String, token: String, insecureAllowed: Boolean) =
            NetworkResult.Success(emptyList<com.riffle.core.network.NetworkAbsBookmark>())
    }

    private object FakeTokenStorage : com.riffle.core.domain.TokenStorage {
        override suspend fun saveToken(sourceId: String, token: String) {}
        override suspend fun getToken(sourceId: String): String = "tok"
        override suspend fun deleteToken(sourceId: String) {}
    }

    private object FakeDeviceIdStore : com.riffle.core.domain.DeviceIdStore {
        override suspend fun getOrCreate(): String = "test-device"
    }

    private val payload = SessionPayload("epubcfi(/6/4!/4/1:0)", 0.25f)

    // --- tests ---

    @Test
    fun `source-newer returns ServerWins with source ebookLocation and updates localUpdatedAt`() = runTest {
        val localTs = 1_000L
        val serverTs = 2_000L
        val positionStore = FakePositionStore(localUpdatedAt = localTs, storedCfi = "old-local-87pct")
        val api = FakeSessionApi(
            getResult = NetworkResult.Success(
                NetworkServerProgress("epubcfi(/6/8!/4/1:0)", lastUpdate = serverTs)
            )
        )

        val result = buildRepo(api, positionStore).runSyncCycle("item-1", payload)

        assertTrue(result is ProgressSyncCycleResult.ServerWins)
        assertEquals("epubcfi(/6/8!/4/1:0)", (result as ProgressSyncCycleResult.ServerWins).serverProgress.ebookLocation)
        assertEquals(serverTs, result.serverProgress.lastUpdate)
        assertEquals(serverTs, positionStore.updatedTimestamp)
        // ServerWins must ALSO persist the server locator, not just the timestamp — prior code
        // left the store's payload stale, so a fast reader-close after ServerWins pushed the
        // stale local back over the fresh server value (#528).
        assertEquals("epubcfi(/6/8!/4/1:0)", positionStore.savedPayload)
        assertEquals(0, api.patchCallCount)
    }

    @Test
    fun `ServerWins does not overwrite the store's payload when the server has no locator never-opened peer`() = runTest {
        // A never-opened item on the server returns an empty ebookLocation. Don't wipe the
        // locally-persisted locator with an empty string just to adopt the newer stamp — leave
        // the local payload untouched (the sync only cares about timestamps to compare).
        val positionStore = FakePositionStore(localUpdatedAt = 1_000L, storedCfi = "local-cfi")
        val api = FakeSessionApi(
            getResult = NetworkResult.Success(NetworkServerProgress("", lastUpdate = 2_000L))
        )

        buildRepo(api, positionStore).runSyncCycle("item-1", payload)

        assertEquals(null, positionStore.savedPayload) // save was NOT called with empty
        assertEquals(2_000L, positionStore.updatedTimestamp) // stamp still adopted
    }

    @Test
    fun `local-newer sends PATCH and returns LocalWins and updates localUpdatedAt from response`() = runTest {
        val localTs = 3_000L
        val serverTs = 1_000L
        val patchResponseTs = 3_100L
        // Row is dirty: localUpdatedAt (3000) advanced past lastSyncedAt (1000) — a real local
        // edit is pending. LocalWins is only reachable when the row is dirty (#528).
        val positionStore = FakePositionStore(localUpdatedAt = localTs, lastSyncedAt = 1_000L)
        val api = FakeSessionApi(
            getResult = NetworkResult.Success(NetworkServerProgress("old-cfi", lastUpdate = serverTs)),
            patchResult = NetworkResult.Success(patchResponseTs),
        )

        val result = buildRepo(api, positionStore).runSyncCycle("item-1", payload)

        assertTrue(result is ProgressSyncCycleResult.LocalWins)
        assertEquals(1, api.patchCallCount)
        assertEquals(patchResponseTs, positionStore.updatedTimestamp)
    }

    @Test
    fun `LocalWins marks the row clean so the sweep does not re-push indefinitely issue 528`() = runTest {
        // After a successful LocalWins, lastSyncedAt must advance to the push-returned stamp so
        // the row is no longer classified as dirty by DaoDirtyProgressLedger (localUpdatedAt >
        // lastSyncedAt). Prior code only touched localUpdatedAt, leaving lastSyncedAt stale, so
        // the durable sweep re-picked the row every tick and re-PATCHed indefinitely. Also
        // breaks the dirty-aware runSyncCycle invariant for subsequent cross-device pushes.
        val positionStore = FakePositionStore(localUpdatedAt = 3_000L, lastSyncedAt = 1_000L)
        val api = FakeSessionApi(
            getResult = NetworkResult.Success(NetworkServerProgress("old-cfi", lastUpdate = 500L)),
            patchResult = NetworkResult.Success(3_100L),
        )

        buildRepo(api, positionStore).runSyncCycle("item-1", payload)

        assertEquals(3_100L, positionStore.localUpdatedAt)
        assertEquals(3_100L, positionStore.lastSyncedAt)
    }

    @Test
    fun `ServerWins with empty server ebookLocation still marks row clean issue 528`() = runTest {
        // Fresh Device 2 with local=0, lastSyncedAt=0; server has lastUpdate=100 but no locator
        // (never-opened peer). Adopt the timestamp AND set both stamps so the row is clean —
        // prior code called updateLocalTimestamp which only advanced localUpdatedAt, leaving
        // lastSyncedAt=0 and the row permanently marked dirty on the very cycle whose purpose
        // was to adopt the server side.
        val positionStore = FakePositionStore(localUpdatedAt = 0L, lastSyncedAt = 0L, storedCfi = "local-cfi")
        val api = FakeSessionApi(
            getResult = NetworkResult.Success(NetworkServerProgress("", lastUpdate = 100L))
        )

        buildRepo(api, positionStore).runSyncCycle("item-1", payload)

        assertEquals(100L, positionStore.localUpdatedAt)
        assertEquals(100L, positionStore.lastSyncedAt)
        assertEquals(null, positionStore.savedPayload) // locally-persisted locator NOT clobbered
    }

    @Test
    fun `clean local adopts fresh server even when local stamp is greater cross-device downgrade fixed issue 528`() = runTest {
        // Device 2 is CLEAN — previously synced 87% at server-time 1000; hasn't been touched
        // since (localUpdatedAt == lastSyncedAt == 1000). Server has since moved to 91% at
        // server-time 1500. Sync-cycle sees the server has advanced past our last-known-sync
        // stamp, adopts the fresh server value. Prior code with only `local vs server` timestamp
        // comparison would have decided InSync here (both stamps equal) or (in the device-clock-
        // skew variant where a touch re-stamp inflated localUpdatedAt) LocalWins → cross-device
        // downgrade. The dirty-aware comparison correctly picks ServerWins in both cases.
        val positionStore = FakePositionStore(
            localUpdatedAt = 1_000L,
            lastSyncedAt = 1_000L, // clean
            storedCfi = "old-local-87pct",
        )
        val api = FakeSessionApi(
            getResult = NetworkResult.Success(NetworkServerProgress("server-91pct-cfi", lastUpdate = 1_500L)),
        )

        val result = buildRepo(api, positionStore).runSyncCycle("item-1", payload)

        assertTrue(result is ProgressSyncCycleResult.ServerWins)
        assertEquals(0, api.patchCallCount)
        assertEquals(1_500L, positionStore.updatedTimestamp)
        assertEquals("server-91pct-cfi", positionStore.savedPayload)
    }

    @Test
    fun `equal timestamps returns InSync without PATCH`() = runTest {
        val ts = 2_000L
        val positionStore = FakePositionStore(localUpdatedAt = ts)
        val api = FakeSessionApi(
            getResult = NetworkResult.Success(NetworkServerProgress("cfi", lastUpdate = ts))
        )

        val result = buildRepo(api, positionStore).runSyncCycle("item-1", payload)

        assertTrue(result is ProgressSyncCycleResult.InSync)
        assertEquals(0, api.patchCallCount)
    }

    @Test
    fun `GET failure returns SyncFailed without PATCH and leaves localUpdatedAt unchanged`() = runTest {
        // A configured peer whose GET threw is now SyncFailed (surfaced to the user) rather than
        // Offline (U-13). The invariants that matter — no PATCH, local timestamp untouched — are
        // unchanged; only the result label distinguishes a failed sync from a no-server state.
        val positionStore = FakePositionStore(localUpdatedAt = 5_000L, lastSyncedAt = 0L)
        val api = FakeSessionApi(
            getResult = NetworkResult.Offline(TestIOException("unreachable"))
        )

        val result = buildRepo(api, positionStore).runSyncCycle("item-1", payload)

        assertTrue(result is ProgressSyncCycleResult.SyncFailed)
        assertEquals(0, api.patchCallCount)
        assertEquals(null, positionStore.updatedTimestamp)
    }

    @Test
    fun `local-newer with PATCH returning zero lastUpdate does NOT corrupt localUpdatedAt to zero`() = runTest {
        val localTs = 3_000L
        val positionStore = FakePositionStore(localUpdatedAt = localTs, lastSyncedAt = 500L)
        val api = FakeSessionApi(
            getResult = NetworkResult.Success(NetworkServerProgress("old-cfi", lastUpdate = 1_000L)),
            patchResult = NetworkResult.Success(0L),
        )

        buildRepo(api, positionStore).runSyncCycle("item-1", payload)

        assertTrue(positionStore.updatedTimestamp != null)
        assertTrue(positionStore.updatedTimestamp!! > 0L)
    }

    @Test
    fun `local-newer with PATCH returning positive lastUpdate sets localUpdatedAt correctly`() = runTest {
        val localTs = 3_000L
        val patchResponseTs = 3_100L
        val positionStore = FakePositionStore(localUpdatedAt = localTs, lastSyncedAt = 500L)
        val api = FakeSessionApi(
            getResult = NetworkResult.Success(NetworkServerProgress("old-cfi", lastUpdate = 1_000L)),
            patchResult = NetworkResult.Success(patchResponseTs),
        )

        buildRepo(api, positionStore).runSyncCycle("item-1", payload)

        assertEquals(patchResponseTs, positionStore.updatedTimestamp)
    }

    @Test
    fun `local-newer with zero PATCH lastUpdate still returns LocalWins`() = runTest {
        val positionStore = FakePositionStore(localUpdatedAt = 3_000L, lastSyncedAt = 500L)
        val api = FakeSessionApi(
            getResult = NetworkResult.Success(NetworkServerProgress("old-cfi", lastUpdate = 1_000L)),
            patchResult = NetworkResult.Success(0L),
        )

        val result = buildRepo(api, positionStore).runSyncCycle("item-1", payload)

        assertTrue(result is ProgressSyncCycleResult.LocalWins)
    }

    @Test
    fun `markFinished true PATCHes ebookProgress 1 and isFinished true and clears saved position`() = runTest {
        // Read = mark complete on BOTH dimensions. isFinished=true is what flips the audio
        // `progress` to 100% (bug 1: "marking read doesn't mark the related audiobook").
        // Location is always empty on mark-as-read so the reader opens from the start.
        val positionStore = FakePositionStore(localUpdatedAt = 1_000L, storedCfi = "epubcfi(/6/8!/4/1:0)")
        val api = FakeSessionApi(
            getResult = NetworkResult.Offline(TestIOException("unused")),
            patchResult = NetworkResult.Success(2_000L),
        )
        val repo = buildRepo(api, positionStore)

        repo.markFinished("s1", "item-1", finished = true)

        assertEquals(1, api.patchCallCount)
        assertEquals(1.0f, api.lastEbookPayload?.ebookProgress)
        assertEquals(true, api.lastEbookPayload?.isFinished)
        // Mark-as-read sends empty location so ABS resets the page reference and the reader
        // opens from the beginning on the next open.
        assertEquals("", api.lastEbookPayload?.ebookLocation)
        assertTrue(positionStore.saveCalled)
        assertEquals("", positionStore.savedPayload)
        assertNotNull(positionStore.updatedTimestamp)
        assertTrue(positionStore.updatedTimestamp!! > 0L)
    }

    @Test
    fun `markFinished false PATCHes ebookProgress 0 and isFinished false and clears the saved position`() = runTest {
        // Unread = reset BOTH dimensions to 0. isFinished=false zeroes the audio currentTime/progress
        // on the source so it can't re-shadow the 0 ebookProgress on the next refresh (bug 2:
        // "marking unread restores an old progress").
        val positionStore = FakePositionStore(localUpdatedAt = 1_000L, storedCfi = "epubcfi(/6/8!/4/1:0)")
        val audiobookStore = FakeAudiobookPositionStore()
        val resumeStore = FakeReadaloudResumeStore()
        val api = FakeSessionApi(
            getResult = NetworkResult.Offline(TestIOException("unused")),
            patchResult = NetworkResult.Success(2_000L),
        )
        val repo = buildRepo(api, positionStore, audiobookStore, resumeStore)

        repo.markFinished("s1", "item-1", finished = false)

        assertEquals(1, api.patchCallCount)
        assertEquals(0.0f, api.lastEbookPayload?.ebookProgress)
        assertEquals(false, api.lastEbookPayload?.isFinished)
        assertEquals("", api.lastEbookPayload?.ebookLocation)
        // Unread clears the local saved position so the reader reopens at the start.
        assertTrue(positionStore.saveCalled)
        assertEquals("", positionStore.savedPayload)
        assertNotNull(positionStore.updatedTimestamp)
        assertTrue(positionStore.updatedTimestamp!! > 0L)
        // ...and wipes the other stores that could otherwise restore the position on open.
        assertTrue(audiobookStore.saveCalled)
        assertEquals(0.0, audiobookStore.savedPayload)
        assertNotNull(audiobookStore.updatedTimestamp)
        assertTrue(resumeStore.clearCalled)
    }

    @Test
    fun `markFinished true wipes audiobook and readaloud-resume stores so reader reopens at start`() = runTest {
        // Regression: mark-as-read previously preserved the audio position and readaloud-resume
        // store. On the next open the book would resume from the old position (e.g. 47%) rather
        // than from the beginning, and the detail screen showed the stale audio position instead
        // of the server's finished state.
        val positionStore = FakePositionStore(localUpdatedAt = 1_000L, storedCfi = "epubcfi(/6/8!/4/1:0)")
        val audiobookStore = FakeAudiobookPositionStore()
        val resumeStore = FakeReadaloudResumeStore()
        val api = FakeSessionApi(
            getResult = NetworkResult.Offline(TestIOException("unused")),
            patchResult = NetworkResult.Success(2_000L),
        )
        val repo = buildRepo(api, positionStore, audiobookStore, resumeStore)

        repo.markFinished("s1", "item-1", finished = true)

        assertTrue(audiobookStore.saveCalled)
        assertEquals(0.0, audiobookStore.savedPayload)
        // The audio row must NOT be dirty-bumped for mark-as-read (no updateLocalTimestamp):
        // pushEbookProgress(isFinished=true) already conveys finished state to the server.
        assertNull(audiobookStore.updatedTimestamp)
        // But the unconditional save(0.0) above marks the row dirty whenever the prior position was
        // non-zero, so mark-as-read must mark the audio row CLEAN at the ebook push stamp. Without
        // this, the durable sweep would see a dirty currentTime=0 row and push it with
        // isFinished=false, un-finishing the book the user just marked read.
        assertNotNull(audiobookStore.syncedStamp)
        assertTrue(resumeStore.clearCalled)
    }

    // --- 404-equivalent (source has no progress record) ---

    @Test
    fun `source returns no-progress lastUpdate 0 with no local data returns InSync`() = runTest {
        // Both local and source have lastUpdate=0 — nothing to push or pull.
        val positionStore = FakePositionStore(localUpdatedAt = 0L)
        val api = FakeSessionApi(
            getResult = NetworkResult.Success(NetworkServerProgress("", lastUpdate = 0L))
        )

        val result = buildRepo(api, positionStore).runSyncCycle("item-1", payload)

        assertTrue(result is ProgressSyncCycleResult.InSync)
        assertEquals(0, api.patchCallCount)
    }

    @Test
    fun `source returns no-progress lastUpdate 0 with local data returns LocalWins and sends PATCH`() = runTest {
        // Source has no record (mapped 404), local has been read — must push.
        val positionStore = FakePositionStore(localUpdatedAt = 5_000L, lastSyncedAt = 0L)
        val patchResponseTs = 5_100L
        val api = FakeSessionApi(
            getResult = NetworkResult.Success(NetworkServerProgress("", lastUpdate = 0L)),
            patchResult = NetworkResult.Success(patchResponseTs),
        )

        val result = buildRepo(api, positionStore).runSyncCycle("item-1", payload)

        assertTrue(result is ProgressSyncCycleResult.LocalWins)
        assertEquals(1, api.patchCallCount)
        assertEquals(patchResponseTs, positionStore.updatedTimestamp)
    }

    @Test
    fun `source returns no-progress and ServerWins result carries ebookProgress field`() = runTest {
        val positionStore = FakePositionStore(localUpdatedAt = 0L)
        val api = FakeSessionApi(
            getResult = NetworkResult.Success(
                NetworkServerProgress("epubcfi(/6/4!/4/2/1:5)", ebookProgress = 0.42f, lastUpdate = 9_000L)
            )
        )

        val result = buildRepo(api, positionStore).runSyncCycle("item-1", payload)

        assertTrue(result is ProgressSyncCycleResult.ServerWins)
        val serverProgress = (result as ProgressSyncCycleResult.ServerWins).serverProgress
        assertEquals("epubcfi(/6/4!/4/2/1:5)", serverProgress.ebookLocation)
        assertEquals(0.42f, serverProgress.ebookProgress, 0.001f)
        assertEquals(9_000L, serverProgress.lastUpdate)
    }

    @Test
    fun `markFinished bumps localUpdatedAt even when PATCH fails`() = runTest {
        val positionStore = FakePositionStore(localUpdatedAt = 1_000L)
        val api = FakeSessionApi(
            getResult = NetworkResult.Offline(TestIOException("unused")),
            patchResult = NetworkResult.Offline(TestIOException("network down")),
        )
        val repo = buildRepo(api, positionStore)

        repo.markFinished("s1", "item-1", finished = true)

        assertEquals(1, api.patchCallCount)
        assertNotNull(positionStore.updatedTimestamp)
        assertTrue(positionStore.updatedTimestamp!! > 0L)
    }

    // --- touchOpenTimestamp ---

    @Test
    fun `touchOpenTimestamp PATCHes back the source's current ebookLocation without writing local timestamp`() = runTest {
        val positionStore = FakePositionStore(localUpdatedAt = 0L)
        val recording = object : AbsSessionApi {
            var patchPayload: NetworkEbookProgressPayload? = null
            override suspend fun syncEbookProgress(
                baseUrl: String, libraryItemId: String, payload: NetworkEbookProgressPayload,
                token: String, insecureAllowed: Boolean,
            ): NetworkResult<Long> {
                patchPayload = payload
                return NetworkResult.Success(7_777L)
            }
            override suspend fun syncAudiobookProgress(
                baseUrl: String, libraryItemId: String, payload: NetworkAudiobookProgressPayload,
                token: String, insecureAllowed: Boolean,
            ): NetworkResult<Long> = NetworkResult.Success(0L)
            override suspend fun getProgress(
                baseUrl: String,
                libraryItemId: String,
                token: String,
                insecureAllowed: Boolean,
            ): NetworkResult<NetworkServerProgress> =
                NetworkResult.Success(NetworkServerProgress("source-cfi", ebookProgress = 0.42f, lastUpdate = 3_000L))
        }

        buildRepo(recording, positionStore).touchOpenTimestamp("item-1")

        assertEquals("source-cfi", recording.patchPayload?.ebookLocation)
        assertEquals(0.42f, recording.patchPayload?.ebookProgress)
        // Local timestamps stay untouched — this is what allows the next sync cycle to
        // recognise the source as the source of truth and pull the saved position.
        assertEquals(null, positionStore.updatedTimestamp)
        assertEquals(0L, positionStore.localUpdatedAt)
    }

    @Test
    fun `touchOpenTimestamp leaves localUpdatedAt untouched so the next sync cycle pulls source progress`() = runTest {
        // Regression: touchOpenTimestamp used to bump local's updatedAt to the source's new
        // lastUpdate without writing the source's cfi/progress locally. The empty local cfi
        // + matching timestamp made the next runSyncCycle return InSync — the reader opened
        // at page 1 and any subsequent local save overwrote the real source position.
        // The contract is now: touchOpenTimestamp doesn't touch local timestamps, so the
        // first sync cycle after it sees source > local and ServerWins fires, restoring the
        // saved position.
        val positionStore = FakePositionStore(localUpdatedAt = 0L)
        val api = FakeSessionApi(
            getResult = NetworkResult.Success(
                NetworkServerProgress("source-cfi", ebookProgress = 0.42f, lastUpdate = 3_000L)
            ),
            patchResult = NetworkResult.Success(7_777L),
        )
        val repo = buildRepo(api, positionStore)

        repo.touchOpenTimestamp("item-1")
        val result = repo.runSyncCycle("item-1", payload = SessionPayload("", 0f))

        assertTrue(result is ProgressSyncCycleResult.ServerWins)
        assertEquals("source-cfi", (result as ProgressSyncCycleResult.ServerWins).serverProgress.ebookLocation)
    }

    @Test
    fun `touchOpenTimestamp is a no-op when getProgress fails`() = runTest {
        val positionStore = FakePositionStore(localUpdatedAt = 1_000L)
        val api = FakeSessionApi(
            getResult = NetworkResult.Offline(TestIOException("offline")),
        )

        buildRepo(api, positionStore).touchOpenTimestamp("item-1")

        assertEquals(0, api.patchCallCount)
        assertEquals(null, positionStore.updatedTimestamp)
    }
}
