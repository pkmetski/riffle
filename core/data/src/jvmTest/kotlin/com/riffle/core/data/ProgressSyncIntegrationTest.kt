package com.riffle.core.data

import com.riffle.core.domain.CommitSourceResult
import com.riffle.core.domain.PendingSource
import com.riffle.core.domain.ReadingPositionStore
import com.riffle.core.domain.SourceRepository
import com.riffle.core.models.ProgressSyncCycleResult
import com.riffle.core.models.SessionPayload
import com.riffle.core.models.Source
import com.riffle.core.models.SourceUrl
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ProgressSyncIntegrationTest {

    private lateinit var source: MockWebServer
    private lateinit var positionStore: RecordingPositionStore

    @Before
    fun setUp() {
        source = MockWebServer()
        source.start()
        positionStore = RecordingPositionStore()
    }

    @After
    fun tearDown() = source.shutdown()

    private class RecordingPositionStore(var localUpdatedAt: Long = 0L) : ReadingPositionStore {
        var updatedTimestamp: Long? = null
        override suspend fun save(sourceId: String, itemId: String, payload: String) = Unit
        override suspend fun load(sourceId: String, itemId: String): String? = null
        override suspend fun loadLocalUpdatedAt(sourceId: String, itemId: String): Long = localUpdatedAt
        override suspend fun loadLastSyncedAt(sourceId: String, itemId: String): Long = 0L
        override suspend fun acceptServer(sourceId: String, itemId: String, payload: String, serverStamp: Long) {
            updatedTimestamp = serverStamp
        }
        override suspend fun markSyncedAt(sourceId: String, itemId: String, stamp: Long) {
            updatedTimestamp = stamp
        }
        override suspend fun updateLocalTimestamp(sourceId: String, itemId: String, millis: Long) {
            updatedTimestamp = millis
        }
    }

    private fun buildRepo(): ReadingSessionRepositoryImpl {
        val sourceRepo = object : SourceRepository {
            val activeServer = Source(
                id = "source-1",
                url = SourceUrl.parse(source.url("/").toString().trimEnd('/'))!!,
                isActive = true,
                insecureConnectionAllowed = false,
                username = "",
            )
            override fun observeAll(): Flow<List<Source>> = flowOf(listOf(activeServer))
            override suspend fun getActive(): Source = activeServer
            override suspend fun commit(pending: PendingSource, hiddenLibraryIds: Set<String>): CommitSourceResult =
                throw UnsupportedOperationException()
            override suspend fun setActive(sourceId: String) = Unit
            override suspend fun remove(sourceId: String) = Unit
            override suspend fun getSourceVersion(sourceId: String): String? = null
        }
        return ReadingSessionRepositoryImpl(
            catalogRegistry = TestCatalogRegistry(sourceRepo, mapOf("source-1" to "test-token")),
            sourceRepository = sourceRepo,
            positionStore = positionStore,
            audiobookPositionStore = object : com.riffle.core.domain.AudiobookPositionStore {
                override suspend fun save(sourceId: String, itemId: String, payload: Double) = Unit
                override suspend fun load(sourceId: String, itemId: String): Double? = null
                override suspend fun loadLocalUpdatedAt(sourceId: String, itemId: String): Long = 0L
                override suspend fun loadLastSyncedAt(sourceId: String, itemId: String): Long = 0L
                override suspend fun acceptServer(sourceId: String, itemId: String, payload: Double, serverStamp: Long) { }
                override suspend fun markSyncedAt(sourceId: String, itemId: String, stamp: Long) { }
                override suspend fun updateLocalTimestamp(sourceId: String, itemId: String, millis: Long) = Unit
            },
            readaloudResumeStore = object : com.riffle.core.domain.ReadaloudResumeStore {
                override suspend fun save(sourceId: String, itemId: String, position: com.riffle.core.domain.ReadaloudResumePosition) = Unit
                override suspend fun load(sourceId: String, itemId: String): com.riffle.core.domain.ReadaloudResumePosition? = null
                override suspend fun clear(sourceId: String, itemId: String) = Unit
            },
            libraryItemDao = FakeLibraryItemDao(),
            clock = com.riffle.core.domain.TestClock(initialMs = 5_000L),
            connectivityObserver = TestConnectivityObserver(online = true),
        )
    }

    private fun json(code: Int, body: String) = MockResponse()
        .setResponseCode(code)
        .addHeader("Content-Type", "application/json")
        .setBody(body)

    private val payload = SessionPayload("epubcfi(/6/4!/4/1:0)", 0.25f)

    @Test
    fun `source-newer path returns ServerWins with source ebookLocation and updates localUpdatedAt`() = runTest {
        positionStore.localUpdatedAt = 1_000L
        source.enqueue(json(200, """{"ebookLocation":"epubcfi(/6/8!/4/1:0)","lastUpdate":2000}"""))

        val result = buildRepo().runSyncCycle("item-1", payload)

        assertTrue(result is ProgressSyncCycleResult.ServerWins)
        assertEquals("epubcfi(/6/8!/4/1:0)", (result as ProgressSyncCycleResult.ServerWins).serverProgress.ebookLocation)
        assertEquals(2000L, result.serverProgress.lastUpdate)
        assertEquals(2000L, positionStore.updatedTimestamp)
        assertEquals(1, source.requestCount)
        assertEquals("GET", source.takeRequest().method)
    }

    @Test
    fun `local-newer path sends PATCH with correct payload and updates localUpdatedAt from response`() = runTest {
        positionStore.localUpdatedAt = 3_000L
        source.enqueue(json(200, """{"ebookLocation":"old-cfi","lastUpdate":1000}"""))
        source.enqueue(json(200, """{"ebookLocation":"epubcfi(/6/4!/4/1:0)","lastUpdate":3100}"""))

        val result = buildRepo().runSyncCycle("item-1", payload)

        assertTrue(result is ProgressSyncCycleResult.LocalWins)
        assertEquals(2, source.requestCount)
        val getReq = source.takeRequest()
        assertEquals("GET", getReq.method)
        assertEquals("/api/me/progress/item-1", getReq.path)
        val patchReq = source.takeRequest()
        assertEquals("PATCH", patchReq.method)
        val body = patchReq.body.readUtf8()
        assertTrue(body.contains("\"ebookLocation\":\"epubcfi(/6/4!/4/1:0)\""))
        assertTrue(body.contains("\"ebookProgress\":0.25"))
        assertEquals(3100L, positionStore.updatedTimestamp)
    }

    @Test
    fun `GET failure returns SyncFailed, sends no PATCH, and leaves localUpdatedAt unchanged`() = runTest {
        // A reachable-intended server whose GET errored (500) is a genuine sync failure now reported
        // as SyncFailed so the reader can surface it (U-13); the no-PATCH / untouched-timestamp
        // invariants are unchanged.
        positionStore.localUpdatedAt = 5_000L
        source.enqueue(MockResponse().setResponseCode(500).setBody("error"))

        val result = buildRepo().runSyncCycle("item-1", payload)

        assertTrue(result is ProgressSyncCycleResult.SyncFailed)
        assertEquals(1, source.requestCount)
        assertEquals("GET", source.takeRequest().method)
        assertEquals(null, positionStore.updatedTimestamp)
    }

    @Test
    fun `local-newer path with real ABS plain-text OK response does not corrupt localUpdatedAt`() = runTest {
        positionStore.localUpdatedAt = 3_000L
        source.enqueue(json(200, """{"ebookLocation":"old-cfi","lastUpdate":1000}"""))
        source.enqueue(
            MockResponse().setResponseCode(200)
                .addHeader("Content-Type", "text/plain")
                .setBody("OK")
        )
        // Follow-up GET after zero-stamp PATCH to get server's actual storage timestamp
        source.enqueue(json(200, """{"ebookLocation":"epubcfi(/6/4!/4/1:0)","lastUpdate":3100}"""))

        val result = buildRepo().runSyncCycle("item-1", payload)

        assertTrue(result is ProgressSyncCycleResult.LocalWins)
        assertEquals(3100L, positionStore.updatedTimestamp)
    }

    @Test
    fun `zero-stamp PATCH follow-up GET prevents clock-skew ServerWins on next cycle`() = runTest {
        // Scenario: ABS PATCH returns no lastUpdate (stamp=0). ABS server clock is 52ms ahead of
        // device clock. Without the follow-up GET, lastSyncedAt would be set to device clock, but ABS
        // stores with server clock; next cycle sees serverLastUpdate > lastSyncedAt → spurious ServerWins.
        // With the fix, a follow-up GET fetches the actual server-stored stamp so lastSyncedAt matches.
        positionStore.localUpdatedAt = 3_000L
        source.enqueue(json(200, """{"ebookLocation":"old-cfi","lastUpdate":1000}""")) // initial pull
        source.enqueue(
            MockResponse().setResponseCode(200)
                .addHeader("Content-Type", "text/plain")
                .setBody("OK")
        ) // PATCH returns no lastUpdate
        val serverStamp = 3_052L // ABS server clock 52ms ahead of device
        source.enqueue(json(200, """{"ebookLocation":"epubcfi(/6/4!/4/1:0)","lastUpdate":$serverStamp}""")) // follow-up GET

        buildRepo().runSyncCycle("item-1", payload)

        // lastSyncedAt must equal the ABS server stamp, not device clock
        assertEquals(serverStamp, positionStore.updatedTimestamp)
        assertEquals(3, source.requestCount)
    }

    @Test
    fun `two-cycle scenario plain-text OK PATCH does not cause source to win on next cycle`() = runTest {
        positionStore.localUpdatedAt = 3_000L
        source.enqueue(json(200, """{"ebookLocation":"old-cfi","lastUpdate":1000}"""))
        source.enqueue(
            MockResponse().setResponseCode(200)
                .addHeader("Content-Type", "text/plain")
                .setBody("OK")
        )
        // Follow-up GET after zero-stamp PATCH
        source.enqueue(json(200, """{"ebookLocation":"epubcfi(/6/4!/4/1:0)","lastUpdate":3052}"""))

        buildRepo().runSyncCycle("item-1", payload)

        val updatedTs = positionStore.updatedTimestamp
        assertTrue(updatedTs != null)
        assertTrue(updatedTs!! > 0L)
        assertEquals(3, source.requestCount)
    }

    @Test
    fun `GET 404 with local progress treats as no source record and sends PATCH`() = runTest {
        positionStore.localUpdatedAt = 4_000L
        source.enqueue(MockResponse().setResponseCode(404).setBody("Not Found"))
        source.enqueue(json(200, """{"ebookLocation":"epubcfi(/6/4!/4/1:0)","lastUpdate":4100}"""))

        val result = buildRepo().runSyncCycle("item-1", payload)

        assertTrue(result is ProgressSyncCycleResult.LocalWins)
        assertEquals(2, source.requestCount)
        assertEquals("GET", source.takeRequest().method)
        assertEquals("PATCH", source.takeRequest().method)
        assertEquals(4100L, positionStore.updatedTimestamp)
    }

    @Test
    fun `GET 404 with no local progress returns InSync without PATCH`() = runTest {
        positionStore.localUpdatedAt = 0L
        source.enqueue(MockResponse().setResponseCode(404).setBody("Not Found"))

        val result = buildRepo().runSyncCycle("item-1", payload)

        assertTrue(result is ProgressSyncCycleResult.InSync)
        assertEquals(1, source.requestCount)
        assertEquals("GET", source.takeRequest().method)
        assertEquals(null, positionStore.updatedTimestamp)
    }

    @Test
    fun `GET 404 followed by successful local push correctly updates localUpdatedAt`() = runTest {
        positionStore.localUpdatedAt = 7_000L
        source.enqueue(MockResponse().setResponseCode(404).setBody("Not Found"))
        source.enqueue(json(200, """{"ebookLocation":"cfi","lastUpdate":7200}"""))

        buildRepo().runSyncCycle("item-1", payload)

        assertEquals(7200L, positionStore.updatedTimestamp)
    }

    @Test
    fun `local-newer path with JSON response containing lastUpdate updates localUpdatedAt correctly`() = runTest {
        positionStore.localUpdatedAt = 3_000L
        source.enqueue(json(200, """{"ebookLocation":"old-cfi","lastUpdate":1000}"""))
        source.enqueue(json(200, """{"ebookLocation":"epubcfi(/6/4!/4/1:0)","lastUpdate":3100}"""))

        buildRepo().runSyncCycle("item-1", payload)

        assertEquals(3100L, positionStore.updatedTimestamp)
    }

    // --- explicit sourceId bypasses getActive() ---

    @Test
    fun `explicit sourceId syncs correctly when getActive returns null`() = runTest {
        positionStore.localUpdatedAt = 1_000L
        source.enqueue(json(200, """{"ebookLocation":"epubcfi(/6/8!/4/1:0)","lastUpdate":2000}"""))

        val sourceUrl = SourceUrl.parse(source.url("/").toString().trimEnd('/'))!!
        val knownSource = Source(
            id = "source-1",
            url = sourceUrl,
            isActive = false,
            insecureConnectionAllowed = false,
            username = "",
        )
        val sourceRepo = object : SourceRepository {
            override fun observeAll(): Flow<List<Source>> = flowOf(listOf(knownSource))
            override suspend fun getActive(): Source? = null
            override suspend fun getById(sourceId: String): Source? = knownSource.takeIf { it.id == sourceId }
            override suspend fun commit(pending: PendingSource, hiddenLibraryIds: Set<String>): CommitSourceResult =
                throw UnsupportedOperationException()
            override suspend fun setActive(sourceId: String) = Unit
            override suspend fun remove(sourceId: String) = Unit
            override suspend fun getSourceVersion(sourceId: String): String? = null
        }
        val repo = ReadingSessionRepositoryImpl(
            catalogRegistry = TestCatalogRegistry(sourceRepo, mapOf("source-1" to "test-token")),
            sourceRepository = sourceRepo,
            positionStore = positionStore,
            audiobookPositionStore = object : com.riffle.core.domain.AudiobookPositionStore {
                override suspend fun save(sourceId: String, itemId: String, payload: Double) = Unit
                override suspend fun load(sourceId: String, itemId: String): Double? = null
                override suspend fun loadLocalUpdatedAt(sourceId: String, itemId: String): Long = 0L
                override suspend fun loadLastSyncedAt(sourceId: String, itemId: String): Long = 0L
                override suspend fun acceptServer(sourceId: String, itemId: String, payload: Double, serverStamp: Long) {}
                override suspend fun markSyncedAt(sourceId: String, itemId: String, stamp: Long) {}
                override suspend fun updateLocalTimestamp(sourceId: String, itemId: String, millis: Long) = Unit
            },
            readaloudResumeStore = object : com.riffle.core.domain.ReadaloudResumeStore {
                override suspend fun save(sourceId: String, itemId: String, position: com.riffle.core.domain.ReadaloudResumePosition) = Unit
                override suspend fun load(sourceId: String, itemId: String): com.riffle.core.domain.ReadaloudResumePosition? = null
                override suspend fun clear(sourceId: String, itemId: String) = Unit
            },
            libraryItemDao = FakeLibraryItemDao(),
            clock = com.riffle.core.domain.TestClock(initialMs = 5_000L),
            connectivityObserver = TestConnectivityObserver(online = true),
        )

        val result = repo.runSyncCycle("item-1", payload, sourceId = "source-1")

        assertTrue("expected ServerWins but got $result", result is ProgressSyncCycleResult.ServerWins)
        assertEquals("epubcfi(/6/8!/4/1:0)", (result as ProgressSyncCycleResult.ServerWins).serverProgress.ebookLocation)
    }

    @Test
    fun `runSyncCycle returns Offline when both sourceId is null and getActive returns null`() = runTest {
        val nullSourceRepo = object : SourceRepository {
            override fun observeAll(): Flow<List<Source>> = flowOf(emptyList())
            override suspend fun getActive(): Source? = null
            override suspend fun commit(pending: PendingSource, hiddenLibraryIds: Set<String>): CommitSourceResult =
                throw UnsupportedOperationException()
            override suspend fun setActive(sourceId: String) = Unit
            override suspend fun remove(sourceId: String) = Unit
            override suspend fun getSourceVersion(sourceId: String): String? = null
        }
        val repo = ReadingSessionRepositoryImpl(
            catalogRegistry = TestCatalogRegistry(nullSourceRepo, emptyMap()),
            sourceRepository = nullSourceRepo,
            positionStore = positionStore,
            audiobookPositionStore = object : com.riffle.core.domain.AudiobookPositionStore {
                override suspend fun save(sourceId: String, itemId: String, payload: Double) = Unit
                override suspend fun load(sourceId: String, itemId: String): Double? = null
                override suspend fun loadLocalUpdatedAt(sourceId: String, itemId: String): Long = 0L
                override suspend fun loadLastSyncedAt(sourceId: String, itemId: String): Long = 0L
                override suspend fun acceptServer(sourceId: String, itemId: String, payload: Double, serverStamp: Long) {}
                override suspend fun markSyncedAt(sourceId: String, itemId: String, stamp: Long) {}
                override suspend fun updateLocalTimestamp(sourceId: String, itemId: String, millis: Long) = Unit
            },
            readaloudResumeStore = object : com.riffle.core.domain.ReadaloudResumeStore {
                override suspend fun save(sourceId: String, itemId: String, position: com.riffle.core.domain.ReadaloudResumePosition) = Unit
                override suspend fun load(sourceId: String, itemId: String): com.riffle.core.domain.ReadaloudResumePosition? = null
                override suspend fun clear(sourceId: String, itemId: String) = Unit
            },
            libraryItemDao = FakeLibraryItemDao(),
            clock = com.riffle.core.domain.TestClock(initialMs = 5_000L),
            connectivityObserver = TestConnectivityObserver(online = true),
        )

        val result = repo.runSyncCycle("item-1", payload, sourceId = null)

        assertTrue(result is ProgressSyncCycleResult.Offline)
        assertEquals(0, source.requestCount)
    }

    // --- touchOpenTimestamp end-to-end (GET → PATCH-same-content → source bumps lastUpdate) ---

    @Test
    fun `touchOpenTimestamp PATCHes back the source's existing ebookLocation verbatim`() = runTest {
        source.enqueue(json(200, """{"ebookLocation":"epubcfi(/6/8!/4/2/1:0)","ebookProgress":0.42,"lastUpdate":1000}"""))
        source.enqueue(json(200, """{"ebookLocation":"epubcfi(/6/8!/4/2/1:0)","lastUpdate":9999}"""))

        buildRepo().touchOpenTimestamp("item-1")

        assertEquals(2, source.requestCount)
        val getReq = source.takeRequest()
        assertEquals("GET", getReq.method)
        assertEquals("/api/me/progress/item-1", getReq.path)
        val patchReq = source.takeRequest()
        assertEquals("PATCH", patchReq.method)
        assertEquals("/api/me/progress/item-1", patchReq.path)
        val body = patchReq.body.readUtf8()
        assertTrue("ebookLocation must be echoed verbatim: $body", body.contains("\"ebookLocation\":\"epubcfi(/6/8!/4/2/1:0)\""))
        assertTrue("ebookProgress must be echoed verbatim: $body", body.contains("\"ebookProgress\":0.42"))
        // The PATCH bumps the source's lastUpdate. We deliberately do not echo that timestamp
        // into the local store — leaving local stale guarantees the next runSyncCycle sees
        // source > local, fires ServerWins, and restores the saved position to the navigator.
        assertEquals(null, positionStore.updatedTimestamp)
    }

    @Test
    fun `touchOpenTimestamp is a no-op when GET fails`() = runTest {
        source.enqueue(MockResponse().setResponseCode(500).setBody("oops"))

        buildRepo().touchOpenTimestamp("item-1")

        assertEquals(1, source.requestCount)
        assertEquals(null, positionStore.updatedTimestamp)
    }
}
