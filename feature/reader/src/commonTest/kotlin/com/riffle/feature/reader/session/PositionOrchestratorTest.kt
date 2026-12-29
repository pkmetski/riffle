package com.riffle.feature.reader.session

import com.riffle.core.domain.ReadingPositionStore
import com.riffle.feature.reader.NavigatorPosition
import com.riffle.feature.reader.PositionSaveCoordinator
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class PositionOrchestratorTest {

    private val testDispatcher = UnconfinedTestDispatcher()

    // --- Fakes ---

    private class FakeReadingPositionStore : ReadingPositionStore {
        val savedTimestamps = mutableListOf<Pair<Long, String>>()
        var localUpdatedAt: Long = 100L
        override suspend fun save(sourceId: String, itemId: String, payload: String) { }
        override suspend fun load(sourceId: String, itemId: String): String? = null
        override suspend fun loadLocalUpdatedAt(sourceId: String, itemId: String): Long = localUpdatedAt
        override suspend fun loadLastSyncedAt(sourceId: String, itemId: String): Long = 0L
        override suspend fun acceptServer(sourceId: String, itemId: String, payload: String, serverStamp: Long) { }
        override suspend fun markSyncedAt(sourceId: String, itemId: String, stamp: Long) { }
        override suspend fun updateLocalTimestamp(sourceId: String, itemId: String, millis: Long) {
            savedTimestamps.add(millis to itemId)
        }
    }

    private class FakePositionSaveCoordinator {
        val saved = mutableListOf<String>()
        val coordinator = PositionSaveCoordinator<NavigatorPosition>(
            savePosition = { pos -> saved.add(pos.locatorJson) },
            updateProgress = { },
        )
    }

    // The platform-neutral position currency the orchestrator speaks: no Readium Locator, no
    // android.net.Uri, no sun.misc.Unsafe. The host builds these at its own navigator boundary.
    private fun locatorJson(href: String, progression: Float): String =
        """{"href":"$href","type":"application/xhtml+xml","locations":{"progression":$progression}}"""

    private fun pos(
        href: String,
        progression: Float = 0f,
        totalProgression: Float? = null,
    ): NavigatorPosition = NavigatorPosition(
        href = href,
        progression = progression,
        totalProgression = totalProgression,
        locatorJson = locatorJson(href, progression),
    )

    private fun makeOrchestrator(
        itemId: String = "item1",
        sourceId: String = "server1",
    ): Triple<PositionOrchestrator, FakePositionSaveCoordinator, FakeReadingPositionStore> {
        val fakeSave = FakePositionSaveCoordinator()
        val fakeStore = FakeReadingPositionStore()
        val scope = CoroutineScope(testDispatcher)
        val orchestrator = PositionOrchestrator(scope)
        orchestrator.bindBook(
            itemId = itemId,
            sourceId = sourceId,
            positionSaveCoordinator = fakeSave.coordinator,
            readingPositionStore = fakeStore,
            spinePositionCounts = MutableStateFlow(emptyList<String>() to emptyList()),
        )
        return Triple(orchestrator, fakeSave, fakeStore)
    }

    // --- Tests ---

    /** (1) onPositionChanged updates currentLocator, href, progression, totalProgression in one tick */
    @Test
    fun `onPositionChanged updates all position state flows`() = runTest(testDispatcher) {
        val (orchestrator, _, _) = makeOrchestrator()
        // First emission is swallowed by the initialLocatorSeen gate; fire a "seed" first.
        orchestrator.onPositionChanged(pos("ch1.html", 0f))
        // Second emission is the real one
        orchestrator.onPositionChanged(pos("ch2.html", 0.5f, totalProgression = 0.3f))

        assertEquals("ch2.html", orchestrator.currentLocator.value?.href)
        assertEquals("ch2.html", orchestrator.currentLocatorHref.value)
        assertEquals(0.5f, orchestrator.currentLocatorProgression.value)
        assertEquals(0.3f, orchestrator.currentLocatorTotalProgression.value)
    }

    /** (2) onPositionChanged saves position to coordinator after the initial-locator gate */
    @Test
    fun `onPositionChanged saves position to coordinator after initial locator seen`() = runTest(testDispatcher) {
        val (orchestrator, fakeSave, _) = makeOrchestrator()
        // First emission — triggers initialLocatorSeen guard and returns early (no save)
        orchestrator.onPositionChanged(pos("ch1.html", 0f))
        assertEquals(0, fakeSave.saved.size)
        // Second emission — saves
        orchestrator.onPositionChanged(pos("ch1.html", 0.5f))
        assertEquals(1, fakeSave.saved.size)
    }

    /** (3) requestServerJump emits to serverLocatorEvents */
    @Test
    fun `requestServerJump emits locator to serverLocatorEvents`() = runTest(testDispatcher) {
        val (orchestrator, _, _) = makeOrchestrator()
        val jump = pos("ch3.html", 0.1f)
        val received = mutableListOf<NavigatorPosition>()
        val job = launch { orchestrator.serverLocatorEvents.collect { received.add(it) } }
        orchestrator.requestServerJump(jump)
        job.cancel()
        assertTrue(received.isNotEmpty(), "Expected at least one event")
        assertEquals("ch3.html", received.first().href)
    }

    /** (4) markSuppressNextServerLocator causes the next requestServerJumpWithSuppressCheck to be dropped */
    @Test
    fun `markSuppressNextServerLocator drops next requestServerJumpWithSuppressCheck`() = runTest(testDispatcher) {
        val scope = CoroutineScope(testDispatcher)
        val orchestrator = PositionOrchestrator(scope)
        orchestrator.bindBook(
            itemId = "item1",
            sourceId = "server1",
            positionSaveCoordinator = FakePositionSaveCoordinator().coordinator,
            readingPositionStore = FakeReadingPositionStore(),
            spinePositionCounts = MutableStateFlow(emptyList<String>() to emptyList()),
        )
        orchestrator.markSuppressNextServerLocator()

        val received = mutableListOf<NavigatorPosition>()
        val job = launch { orchestrator.serverLocatorEvents.collect { received.add(it) } }

        // This jump should be suppressed
        orchestrator.requestServerJumpWithSuppressCheck(pos("ch1.html", 0f))
        assertEquals(0, received.size, "Suppressed jump should not be emitted")

        // Next jump should go through (suppression consumed)
        orchestrator.requestServerJumpWithSuppressCheck(pos("ch2.html", 0.5f))
        assertEquals(1, received.size, "Next jump should be emitted")
        job.cancel()
    }

    /** (5) setReturnAnchor + consumeReturnAnchor round-trip; consume clears the value */
    @Test
    fun `setReturnAnchor and consumeReturnAnchor round-trip`() = runTest(testDispatcher) {
        val (orchestrator, _, _) = makeOrchestrator()
        orchestrator.setReturnAnchor(pos("ch5.html", 0.4f))
        val consumed = orchestrator.consumeReturnAnchor()
        assertEquals("ch5.html", consumed?.href)
        assertNull(orchestrator.consumeReturnAnchor(), "consumeReturnAnchor should clear the value")
    }

    /** (6) bindBook re-initialises all state for a new book */
    @Test
    fun `bindBook resets state for a new book`() = runTest(testDispatcher) {
        val (orchestrator, _, _) = makeOrchestrator()
        orchestrator.onPositionChanged(pos("ch1.html", 0.5f))
        orchestrator.onPositionChanged(pos("ch1.html", 0.7f))

        // Bind a new book
        orchestrator.bindBook(
            itemId = "item2",
            sourceId = "server1",
            positionSaveCoordinator = FakePositionSaveCoordinator().coordinator,
            readingPositionStore = FakeReadingPositionStore(),
            spinePositionCounts = MutableStateFlow(emptyList<String>() to emptyList()),
        )

        assertNull(orchestrator.currentLocator.value, "currentLocator should reset after bindBook")
        assertNull(orchestrator.currentLocatorHref.value)
        assertNull(orchestrator.currentLocatorProgression.value)
    }

    /** (7) initialLocatorSeen skips save on first onPositionChanged and allows on second */
    @Test
    fun `initialLocatorSeen skips save on first onPositionChanged and allows on second`() = runTest(testDispatcher) {
        val (orchestrator, fakeSave, _) = makeOrchestrator()
        // First emission must not save (it's the navigator restore, not user progress)
        orchestrator.onPositionChanged(pos("ch1.html", 0f))
        assertTrue(fakeSave.saved.isEmpty(), "No save on first emission")
        // Subsequent emission saves
        orchestrator.onPositionChanged(pos("ch1.html", 0.3f))
        assertEquals(1, fakeSave.saved.size)
    }

    /** (8) snapshotLastLocator returns the last reported position after onPositionChanged */
    @Test
    fun `snapshotLastLocator returns last known locator`() = runTest(testDispatcher) {
        val (orchestrator, _, _) = makeOrchestrator()
        assertNull(orchestrator.snapshotLastLocator())
        orchestrator.onPositionChanged(pos("ch8.html", 0.6f))
        assertEquals("ch8.html", orchestrator.snapshotLastLocator()?.href)
    }

    /** (9) pendingServerJumpStamp causes onPositionChanged to record the adopted server timestamp */
    @Test
    fun `pendingServerJumpStamp is recorded to ReadingPositionStore on next onPositionChanged`() = runTest(testDispatcher) {
        val (orchestrator, _, fakeStore) = makeOrchestrator()
        // Arm initial locator seen
        orchestrator.onPositionChanged(pos("ch1.html", 0f))
        // Set a pending stamp as if a sync cycle adopted a server timestamp
        orchestrator.setPendingServerJumpStamp(999L)
        orchestrator.onPositionChanged(pos("ch1.html", 0.5f))
        assertTrue(fakeStore.savedTimestamps.any { it.first == 999L }, "Stamp should be recorded")
    }

    @Test
    fun serverJumpKeepsTheServerTimestampWhenTheReaderSettlesOnIt() = runTest(testDispatcher) {
        val (orchestrator, _, fakeStore) = makeOrchestrator()
        orchestrator.onPositionChanged(pos("ch1.html", 0f))

        orchestrator.requestServerJumpWithSuppressCheck(pos("ch2.html", 0.4f), serverStamp = 1_234L)
        orchestrator.onPositionChanged(pos("ch2.html", 0.39f))

        assertEquals(listOf(1_234L to "item1"), fakeStore.savedTimestamps)
    }

    @Test
    fun newerServerPositionOnResumeWinsOverTheBackgroundRestore() = runTest(testDispatcher) {
        val (orchestrator, _, fakeStore) = makeOrchestrator()
        val navigations = mutableListOf<NavigatorPosition>()
        val job = launch { orchestrator.serverLocatorEvents.collect { navigations += it } }
        val beforeSleep = pos("ch02.xhtml", 0.35f)
        val serverPosition = pos("ch02.xhtml", 0.02f)
        orchestrator.onPositionChanged(beforeSleep)

        orchestrator.resetInitialLocatorSeen()
        orchestrator.armReturnRestore(beforeSleep)
        orchestrator.onPositionChanged(beforeSleep)
        orchestrator.requestServerJumpWithSuppressCheck(serverPosition, serverStamp = 1_234L)
        orchestrator.onPositionChanged(serverPosition)
        orchestrator.onPositionChanged(pos("ch02.xhtml", 0.021f))
        job.cancel()

        assertEquals(listOf(beforeSleep, serverPosition), navigations, "the restore must not pull the reader back")
        assertEquals("ch02.xhtml", orchestrator.snapshotLastLocator()?.href)
        assertEquals(0.021f, orchestrator.snapshotLastLocator()?.progression)
        assertTrue(1_234L to "item1" in fakeStore.savedTimestamps)
    }

    @Test
    fun restoreArmedAfterAServerJumpIsSkipped() = runTest(testDispatcher) {
        val (orchestrator, _, _) = makeOrchestrator()
        val navigations = mutableListOf<NavigatorPosition>()
        val job = launch { orchestrator.serverLocatorEvents.collect { navigations += it } }
        orchestrator.onPositionChanged(pos("ch02.xhtml", 0.35f))

        orchestrator.resetInitialLocatorSeen()
        orchestrator.requestServerJumpWithSuppressCheck(pos("ch02.xhtml", 0.02f), serverStamp = 1_234L)
        orchestrator.armReturnRestore(pos("ch02.xhtml", 0.35f))
        job.cancel()

        assertEquals(listOf(pos("ch02.xhtml", 0.02f)), navigations)
    }

    @Test
    fun restoreStillRunsWhenTheServerHasNothingNewer() = runTest(testDispatcher) {
        val (orchestrator, _, _) = makeOrchestrator()
        val navigations = mutableListOf<NavigatorPosition>()
        val job = launch { orchestrator.serverLocatorEvents.collect { navigations += it } }
        val beforeSleep = pos("ch02.xhtml", 0.35f)
        orchestrator.onPositionChanged(beforeSleep)

        orchestrator.resetInitialLocatorSeen()
        orchestrator.armReturnRestore(beforeSleep)
        orchestrator.onPositionChanged(pos("ch02.xhtml", 0f))
        job.cancel()

        assertEquals(listOf(beforeSleep, beforeSleep), navigations, "a Readium chapter-top reset is still undone")
    }

    @Test
    fun touchAfterResumeBeatsALateServerAnswer() = runTest(testDispatcher) {
        val (orchestrator, _, fakeStore) = makeOrchestrator()
        val navigations = mutableListOf<NavigatorPosition>()
        val job = launch { orchestrator.serverLocatorEvents.collect { navigations += it } }
        orchestrator.onPositionChanged(pos("ch02.xhtml", 0.35f))

        orchestrator.resetInitialLocatorSeen()
        orchestrator.onUserInteracted()
        orchestrator.requestServerJumpWithSuppressCheck(pos("ch02.xhtml", 0.02f), serverStamp = 1_234L)
        job.cancel()

        assertTrue(navigations.isEmpty(), "the user's page stays")
        assertTrue(fakeStore.savedTimestamps.isEmpty())
    }

    @Test
    fun serverJumpsAreFollowedAgainAfterTheNextResume() = runTest(testDispatcher) {
        val (orchestrator, _, _) = makeOrchestrator()
        val navigations = mutableListOf<NavigatorPosition>()
        val job = launch { orchestrator.serverLocatorEvents.collect { navigations += it } }
        orchestrator.onPositionChanged(pos("ch02.xhtml", 0.35f))
        orchestrator.onUserInteracted()

        orchestrator.resetInitialLocatorSeen()
        orchestrator.requestServerJumpWithSuppressCheck(pos("ch02.xhtml", 0.02f), serverStamp = 1_234L)
        job.cancel()

        assertEquals(listOf(pos("ch02.xhtml", 0.02f)), navigations)
    }

    @Test
    fun suppressedServerJumpDoesNotAdoptItsTimestamp() = runTest(testDispatcher) {
        val (orchestrator, _, fakeStore) = makeOrchestrator()
        orchestrator.onPositionChanged(pos("ch1.html", 0f))
        orchestrator.markSuppressNextServerLocator()

        orchestrator.requestServerJumpWithSuppressCheck(pos("ch2.html", 0.4f), serverStamp = 1_234L)
        orchestrator.onPositionChanged(pos("ch3.html", 0.1f))

        assertTrue(fakeStore.savedTimestamps.isEmpty(), "an explicit open-at navigation is a local move")
    }

    /**
     * Regression: the periodic sync tick reads `localUpdatedAt` from the store to decide dirty vs
     * server-wins. Before the [PositionOrchestrator.withSaveLock] gate existed, that read could
     * race the in-flight `scope.launch` save from a fresh `onPositionChanged`, see stale disk
     * state, and yank the reader back to the pre-scroll locator. Assert that a save queued from
     * `onPositionChanged` completes before a subsequently-called `withSaveLock` block runs.
     */
    @Test
    fun `withSaveLock waits for a queued onPositionChanged save`() = runTest(testDispatcher) {
        val order = mutableListOf<String>()
        val gate = CompletableDeferred<Unit>()
        val saveCoordinator = PositionSaveCoordinator<NavigatorPosition>(
            savePosition = { pos ->
                gate.await() // Hold the save open until we release it
                order.add("save:${pos.locatorJson}")
            },
            updateProgress = { },
        )
        val fakeStore = FakeReadingPositionStore()
        val scope = CoroutineScope(testDispatcher)
        val orchestrator = PositionOrchestrator(scope)
        orchestrator.bindBook(
            itemId = "item1",
            sourceId = "server1",
            positionSaveCoordinator = saveCoordinator,
            readingPositionStore = fakeStore,
            spinePositionCounts = MutableStateFlow(emptyList<String>() to emptyList()),
        )
        // Consume initialLocatorSeen so the next onPositionChanged actually schedules a save.
        orchestrator.onPositionChanged(pos("ch1.html", 0f))
        // Queue a save that is currently stuck on `gate`.
        orchestrator.onPositionChanged(pos("ch1.html", 0.5f))

        // Launch a withSaveLock that mimics the sync tick. It must NOT run until the save unblocks.
        val syncJob = launch {
            orchestrator.withSaveLock { order.add("sync-read") }
        }
        // Sanity: sync hasn't taken the lock yet because save is holding it.
        assertTrue(order.isEmpty(), "sync must not run while save is in flight; order=$order")

        // Release the save; sync then proceeds.
        gate.complete(Unit)
        syncJob.join()

        assertEquals(listOf("save:${locatorJson("ch1.html", 0.5f)}", "sync-read"), order)
    }

    /** (10) armReturnRestore re-fires server locator on spurious chapter-top clobber */
    @Test
    fun `armReturnRestore re-fires server locator on spurious chapter-top clobber`() = runTest(testDispatcher) {
        val (orchestrator, _, _) = makeOrchestrator()
        val origin = pos("ch10.html", 0.5f)
        // Arm the restore
        orchestrator.armReturnRestore(origin)

        val received = mutableListOf<NavigatorPosition>()
        val job = launch { orchestrator.serverLocatorEvents.collect { received.add(it) } }

        // Emit a spurious chapter-top (progression = 0, below origin - 0.01 = 0.49)
        orchestrator.onPositionChanged(pos("ch10.html", 0f))

        // Should have re-fired the origin locator (progression >= 0.5)
        assertTrue(
            received.any { it.href == "ch10.html" && it.progression >= 0.5f },
            "Re-fire expected on spurious clobber; received=$received",
        )
        job.cancel()
    }
}
