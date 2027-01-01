package com.riffle.feature.reader

import com.riffle.core.catalog.AudiobookProgressPeerCapability
import com.riffle.core.catalog.CatalogProgress
import com.riffle.core.catalog.ProgressPeerCapability
import com.riffle.core.domain.ApplicationScope
import com.riffle.core.domain.BookSyncState
import com.riffle.core.domain.ChapterCharMap
import com.riffle.core.domain.ChapterProgression
import com.riffle.core.common.Clock
import com.riffle.core.domain.CrossEpubIndex
import com.riffle.core.domain.DefaultPositionTranslator
import com.riffle.core.domain.MediaOverlayClip
import com.riffle.core.domain.KsoupEpubCfiOps
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ReaderSyncCoordinatorTest {

    private val absHtml = "<html><body><p>${"x".repeat(100)}</p></body></html>"
    private val translator = DefaultPositionTranslator(
        smilClips = listOf(
            MediaOverlayClip("f1", "a.mp3", clipBeginSec = 5.0, clipEndSec = 10.0),
            MediaOverlayClip("f9", "a.mp3", clipBeginSec = 90.0, clipEndSec = 100.0),
        ),
        crossEpubIndex = CrossEpubIndex(listOf(ChapterCharMap(absChars = 100, storytellerChars = 100))),
        fragmentProgressions = mapOf("f1" to ChapterProgression(0, 0.2), "f9" to ChapterProgression(0, 0.9)),
        absSpineHrefs = listOf("c1.xhtml"),
        absChapterHtml = { if (it == 0) absHtml else null },
        storytellerSpineHrefs = listOf("c1.xhtml"),
        storytellerChapterHtml = { if (it == 0) absHtml else null },
        cfiOps = KsoupEpubCfiOps,
    )

    private val state = BookSyncState(
        isMatched = true, hasEbookPeer = true, hasAudioPeer = true, prerequisitesCached = true,
    )

    private fun locator(progression: Double) = buildJsonObject {
        put("href", "c1.xhtml")
        put("locations", buildJsonObject { put("progression", progression) })
    }.toString()

    private fun progressionOf(json: String): Double =
        Json.parseToJsonElement(json).jsonObject.getValue("locations").jsonObject.getValue("progression").jsonPrimitive.double

    /**
     * An in-memory Catalog peer that mimics ABS's PATCH semantics: writes bump a monotonic server
     * `lastUpdate` and pushEbook/pushAudio return that fresh stamp — the same shape the ABS session
     * API returns in production after PR #434.
     */
    private class FakePeer(initial: CatalogProgress) : ProgressPeerCapability, AudiobookProgressPeerCapability {
        var progress = initial
        private var clock = initial.lastUpdate
        var ebookLocation: String? = null
        var ebookProgress: Float? = null
        var audioCurrentTime: Double? = null
        var audioDuration: Double? = null

        private fun nextStamp(): Long { clock += 1_000; return clock }

        override suspend fun pushEbookProgress(
            itemId: String, location: String, progress: Float, isFinished: Boolean?, lastUpdateEpochMs: Long,
        ): Long {
            ebookLocation = location
            ebookProgress = progress
            val stamp = nextStamp()
            this.progress = this.progress.copy(ebookLocation = location, ebookProgress = progress, lastUpdate = stamp)
            return stamp
        }

        override suspend fun pushAudiobookProgress(
            itemId: String, currentTimeSec: Double, durationSec: Double, isFinished: Boolean?, lastUpdateEpochMs: Long,
        ): Long {
            audioCurrentTime = currentTimeSec
            audioDuration = durationSec
            val stamp = nextStamp()
            this.progress = this.progress.copy(audioCurrentTime = currentTimeSec, audioDuration = durationSec, lastUpdate = stamp)
            return stamp
        }

        override suspend fun pullProgress(itemId: String): CatalogProgress? = progress
        override suspend fun pullAllProgress(): List<CatalogProgress> = emptyList()
    }

    private val clock = object : Clock {
        override fun nowMs() = 0L
        override fun nowNs() = 0L
    }

    private class TestApplicationScope(private val scope: CoroutineScope) : ApplicationScope {
        override val coroutineScope: CoroutineScope = scope
        override fun launchSurvivable(block: suspend CoroutineScope.() -> Unit): Job =
            scope.launch(block = block)
        override suspend fun <T> withSurvivable(block: suspend CoroutineScope.() -> T): T =
            scope.async(block = block).await()
    }

    private fun coordinator(
        peer: FakePeer,
        ebookEp: CatalogEbookEndpoint = CatalogEbookEndpoint(peer, "abs-item"),
        audioEp: CatalogAudioEndpoint? = CatalogAudioEndpoint(peer = peer, itemId = "abs-item", durationSec = 100.0),
    ) = ReaderSyncCoordinator(state, translator, clock, ebookEp, audioEp)

    @Test
    fun `a newer audiobook position wins the cycle and the reader jumps to it`() = runTest {
        val peer = FakePeer(CatalogProgress("abs-item", ebookLocation = "", audioCurrentTime = 95.0, audioDuration = 100.0, lastUpdate = 5_000L))
        val result = coordinator(peer).runCycle(locator(0.2), localUpdatedAt = 1_000L)

        assertNotNull(result.jumpLocatorJson)
        assertEquals(0.9, progressionOf(result.jumpLocatorJson!!), 1e-9)
        assertTrue(result.canonicalLastUpdate >= 5_000L)
    }

    @Test
    fun `when local is newest there is no jump and every peer gets the reading position`() = runTest {
        val peer = FakePeer(CatalogProgress("abs-item", ebookLocation = "", lastUpdate = 0L))
        val result = coordinator(peer).runCycle(locator(0.3), localUpdatedAt = 9_000L)

        assertNull(result.jumpLocatorJson)
        assertNotNull(peer.ebookLocation, "ebook peer received a write")
        assertTrue(peer.ebookLocation!!.startsWith("epubcfi("))
        assertNotNull(peer.audioCurrentTime, "the cycle writes the audiobook from the page")
        assertEquals(5.0, peer.audioCurrentTime!!, 1e-9)
    }

    @Test
    fun `a genuinely newer audiobook listened elsewhere wins and jumps the reader to the bundle page`() = runTest {
        val peer = FakePeer(CatalogProgress("abs-item", ebookLocation = "", audioCurrentTime = 95.0, audioDuration = 100.0, lastUpdate = 9_999L))
        val result = coordinator(peer).runCycle(locator(0.0), localUpdatedAt = 1_000L)

        assertNotNull(result.jumpLocatorJson, "a newer audiobook must move the reader")
        assertEquals(0.9, progressionOf(result.jumpLocatorJson!!), 1e-9)
        assertTrue(result.canonicalLastUpdate >= 9_999L, "the winning timestamp is at least the audiobook's")
        assertNotNull(peer.ebookLocation, "the ebook is moved to the listened position")
        assertEquals(0.9, peer.ebookProgress?.toDouble() ?: 0.0, 1e-6, "ebook progress must not be cleared")
    }

    @Test
    fun `our own audiobook push does not read back as a newer remote — feedback loop closed`() = runTest {
        val peer = FakePeer(CatalogProgress("abs-item", ebookLocation = "", lastUpdate = 1_000L))
        val coordinator = coordinator(peer)

        val pushStamp = coordinator.pushAudiobookProgress(locator(0.9))
        assertNotNull(pushStamp)
        val result = coordinator.runCycle(locator(0.0), localUpdatedAt = pushStamp!!)

        assertNull(result.jumpLocatorJson, "our own push must not jump the reader")
        assertEquals(0.0, peer.ebookProgress?.toDouble() ?: 0.0, 1e-9, "ebook stays at the reading position")
    }

    @Test
    fun `a page written outbound must not read back as a newer position next cycle`() = runTest {
        val peer = FakePeer(CatalogProgress("abs-item", ebookLocation = "", lastUpdate = 0L))
        val coordinator = coordinator(peer)

        val r1 = coordinator.runCycle(locator(0.3), localUpdatedAt = 500L)
        assertNull(r1.jumpLocatorJson)

        val newLocal = maxOf(500L, r1.canonicalLastUpdate)
        val r2 = coordinator.runCycle(locator(0.3), localUpdatedAt = newLocal)
        assertNull(r2.jumpLocatorJson, "the just-written ebook must not read back as newer and bounce the reader")
    }

    @Test
    fun `pushAudiobookProgress writes only the audiobook item from the page and returns the source stamp`() = runTest {
        val peer = FakePeer(CatalogProgress("abs-item", ebookLocation = "", lastUpdate = 0L))
        val ebookEp = CatalogEbookEndpoint(peer, "ebook-item")
        val audioEp = CatalogAudioEndpoint(peer = peer, itemId = "audiobook-item", durationSec = 39214.0)
        val coordinator = coordinator(peer, ebookEp, audioEp)

        val stamp = coordinator.pushAudiobookProgress(locator(0.9))

        assertNotNull(stamp, "a successful push returns the server timestamp")
        assertEquals(90.0, peer.audioCurrentTime!!, 1e-9)
        assertEquals(39214.0, peer.audioDuration!!, 1e-9)
        assertNull(peer.ebookLocation)
    }

    @Test
    fun `pushAudiobookProgress is a no-op when there is no matched audiobook`() = runTest {
        val peer = FakePeer(CatalogProgress("abs-item", ebookLocation = "", lastUpdate = 0L))
        val ebookEp = CatalogEbookEndpoint(peer, "ebook-item")
        val coordinator = coordinator(peer, ebookEp, audioEp = null)

        assertNull(coordinator.pushAudiobookProgress(locator(0.9)))
        assertNull(peer.audioCurrentTime)
    }

    @Test
    fun `audio-led — a newer position elsewhere wins and the player seeks to its audio second`() = runTest {
        val peer = FakePeer(CatalogProgress("abs-item", ebookLocation = "", audioCurrentTime = 95.0, audioDuration = 100.0, lastUpdate = 9_999L))
        val coordinator = coordinator(peer)

        val r = coordinator.runAudioLedCycle(currentAudioSec = 5.0, localUpdatedAt = 1_000L)

        assertNotNull(r.jumpToAudioSec, "a newer remote must seek the player")
        assertEquals(90.0, r.jumpToAudioSec!!, 1e-9)
        assertTrue(r.canonicalLastUpdate >= 9_999L)
    }

    @Test
    fun `audio-led — when the listen is newest there is no seek and both peers get the listen position`() = runTest {
        val peer = FakePeer(CatalogProgress("abs-item", ebookLocation = "", lastUpdate = 0L))
        val coordinator = coordinator(peer)

        val r = coordinator.runAudioLedCycle(currentAudioSec = 90.0, localUpdatedAt = 9_000L)

        assertNull(r.jumpToAudioSec, "our own listen must not seek the player")
        assertNotNull(peer.ebookLocation, "the ebook is advanced from the listen position")
        assertTrue(peer.ebookLocation!!.startsWith("epubcfi("))
        assertNotNull(peer.audioCurrentTime, "the audiobook is written from the listen position")
        assertEquals(90.0, peer.audioCurrentTime!!, 1e-9)
    }

    @Test
    fun `audio-led — our own write does not read back as newer and re-seek next cycle — feedback closed`() = runTest {
        val peer = FakePeer(CatalogProgress("abs-item", ebookLocation = "", lastUpdate = 0L))
        val coordinator = coordinator(peer)

        val r1 = coordinator.runAudioLedCycle(currentAudioSec = 90.0, localUpdatedAt = 500L)
        assertNull(r1.jumpToAudioSec)
        val r2 = coordinator.runAudioLedCycle(currentAudioSec = 90.0, localUpdatedAt = maxOf(500L, r1.canonicalLastUpdate))
        assertNull(r2.jumpToAudioSec, "our own just-written position must not re-seek the player")
    }

    @Test
    fun `closing readaloud flushes the exact narrated sentence to the source even when the reader is torn down at once`() = runTest {
        val peer = FakePeer(CatalogProgress("abs-item", ebookLocation = "", lastUpdate = 0L))
        val coordinator = coordinator(peer)
        val flusher = ProgressFlushScope(TestApplicationScope(CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())))

        val viewModelScope = CoroutineScope(StandardTestDispatcher(testScheduler) + Job())
        viewModelScope.launch { flusher.flush { coordinator.pushAudiobookForFragment("f9", null) } }
        advanceTimeBy(1)
        viewModelScope.cancel()

        advanceUntilIdle()
        assertNotNull(peer.audioCurrentTime, "the audiobook position must reach the source despite teardown")
        assertEquals(90.0, peer.audioCurrentTime!!, 1e-9, "the precise narrated sentence (f9 clip start) is synced")
    }

    @Test
    fun `the audiobook player's stop flush reaches the source through the survivable scope after onCleared`() = runTest {
        val peer = FakePeer(CatalogProgress("abs-item", ebookLocation = "", lastUpdate = 0L))
        val coordinator = coordinator(peer)
        val flusher = ProgressFlushScope(TestApplicationScope(CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())))

        val viewModelScope = CoroutineScope(StandardTestDispatcher(testScheduler) + Job())
        viewModelScope.launch { flusher.flush { coordinator.runAudioLedCycle(currentAudioSec = 90.0, localUpdatedAt = 9_000L) } }
        advanceTimeBy(1)
        viewModelScope.cancel()

        advanceUntilIdle()
        assertNotNull(peer.audioCurrentTime, "the listen position must reach the source despite teardown")
        assertEquals(90.0, peer.audioCurrentTime!!, 1e-9)
    }
}
