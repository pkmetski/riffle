package com.riffle.shared.reader

import com.riffle.core.catalog.LazyPublicationShape
import com.riffle.core.catalog.LazySpineItem
import com.riffle.core.domain.ReadingPositionStore
import com.riffle.feature.reader.NavigatorPosition
import com.riffle.feature.reader.PositionSaveCoordinator
import com.riffle.feature.reader.session.PositionOrchestrator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * iOS routes every navigator position through the shared [PositionOrchestrator] (#1488) — the same
 * canonical stream Android drives. These assertions drive the real iOS code path
 * ([observeReaderPositions] → [PositionOrchestrator] → [PositionSaveCoordinator]) and go red if the
 * hot-path save is removed again: `saved` collapses to empty.
 *
 * The orchestrator treats the FIRST emission as the already-persisted restore position (parity with
 * Android's `initialLocatorSeen` gate) and does not re-save it, so every "persists" scenario seeds a
 * restore emission before the position(s) it asserts on.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class IosReaderPositionObserverTest {

    private fun position(href: String, progression: Float) = NavigatorPosition(
        href = href,
        progression = progression,
        totalProgression = progression,
        locatorJson = """{"href":"$href","locations":{"progression":$progression}}""",
    )

    private fun shape(vararg hrefs: String) = LazyPublicationShape(
        bookId = "book-1",
        identifier = "urn:test",
        title = "T",
        language = "en",
        spine = hrefs.mapIndexed { index, path ->
            LazySpineItem(
                index = index,
                fullPath = path,
                title = "Chapter $index",
                declaredByteSize = 1L,
                mediaType = "application/xhtml+xml",
            )
        },
        absoluteFilesPrefix = "https://host.test/files",
        pathFilesPrefix = "/files",
        cssFullPaths = emptyList(),
    )

    private class NoOpReadingPositionStore : ReadingPositionStore {
        override suspend fun save(sourceId: String, itemId: String, payload: String) { }
        override suspend fun load(sourceId: String, itemId: String): String? = null
        override suspend fun loadLocalUpdatedAt(sourceId: String, itemId: String): Long = 0L
        override suspend fun loadLastSyncedAt(sourceId: String, itemId: String): Long = 0L
        override suspend fun acceptServer(sourceId: String, itemId: String, payload: String, serverStamp: Long) { }
        override suspend fun markSyncedAt(sourceId: String, itemId: String, stamp: Long) { }
        override suspend fun updateLocalTimestamp(sourceId: String, itemId: String, millis: Long) { }
    }

    private class Recorder {
        val saved = mutableListOf<String>()
        val progress = mutableListOf<Float>()
        val coordinator = PositionSaveCoordinator<NavigatorPosition>(
            updateProgress = { progress.add(it) },
            savePosition = { saved.add(it.locatorJson) },
        )
    }

    private fun boundOrchestrator(recorder: Recorder): Pair<PositionOrchestrator, CoroutineScope> {
        val scope = CoroutineScope(UnconfinedTestDispatcher())
        val orchestrator = PositionOrchestrator(scope)
        orchestrator.bindBook(
            itemId = "item1",
            sourceId = "server1",
            positionSaveCoordinator = recorder.coordinator,
            readingPositionStore = NoOpReadingPositionStore(),
            spinePositionCounts = MutableStateFlow(emptyList<String>() to emptyList()),
        )
        return orchestrator to scope
    }

    @Test
    fun everyPositionChangeIsPersistedNotJustTheLast() = runTest {
        val recorder = Recorder()
        val (orchestrator, scope) = boundOrchestrator(recorder)

        observeReaderPositions(
            positions = flowOf(
                position("restore.xhtml", 0.0f), // initial restore — already on disk, not re-saved
                position("ch1.xhtml", 0.1f),
                position("ch2.xhtml", 0.4f),
                position("ch3.xhtml", 0.9f),
            ),
            orchestrator = orchestrator,
            spineCounts = { emptyList<String>() to emptyList() },
            lazyShape = { null },
            prefetchNext = {},
        )

        assertEquals(3, recorder.saved.size, "a force-quit after any change must still find that change on disk")
        assertEquals(position("ch3.xhtml", 0.9f).locatorJson, recorder.saved.last())
        scope.cancel()
    }

    @Test
    fun theHotPathNeverWritesTheReadingProgressFloat() = runTest {
        val recorder = Recorder()
        val (orchestrator, scope) = boundOrchestrator(recorder)

        observeReaderPositions(
            positions = flowOf(position("ch1.xhtml", 0.1f), position("ch1.xhtml", 0.2f)),
            orchestrator = orchestrator,
            spineCounts = { emptyList<String>() to emptyList() },
            lazyShape = { null },
            prefetchNext = {},
        )

        assertEquals(
            emptyList(),
            recorder.progress,
            "readingProgress hits library_items and invalidates every library Flow — close only",
        )
        scope.cancel()
    }

    @Test
    fun aLazyPublicationPrefetchesTheChapterAfterTheCurrentOne() = runTest {
        val recorder = Recorder()
        val (orchestrator, scope) = boundOrchestrator(recorder)
        val prefetched = mutableListOf<Int>()

        observeReaderPositions(
            positions = flowOf(position("ch2.xhtml", 0.4f)),
            orchestrator = orchestrator,
            spineCounts = { emptyList<String>() to emptyList() },
            lazyShape = { shape("ch1.xhtml", "ch2.xhtml", "ch3.xhtml") },
            prefetchNext = { prefetched.add(it) },
        )

        assertEquals(listOf(1), prefetched)
        scope.cancel()
    }

    @Test
    fun anHrefOutsideTheSpineStillPersistsButDoesNotPrefetch() = runTest {
        val recorder = Recorder()
        val (orchestrator, scope) = boundOrchestrator(recorder)
        val prefetched = mutableListOf<Int>()

        observeReaderPositions(
            // Seed an out-of-spine restore, then the out-of-spine cover whose save we assert.
            positions = flowOf(position("front.xhtml", 0.0f), position("cover.xhtml", 0.0f)),
            orchestrator = orchestrator,
            spineCounts = { emptyList<String>() to emptyList() },
            lazyShape = { shape("ch1.xhtml", "ch2.xhtml") },
            prefetchNext = { prefetched.add(it) },
        )

        assertEquals(1, recorder.saved.size)
        assertEquals(emptyList(), prefetched)
        scope.cancel()
    }

    @Test
    fun aNonLazyPublicationPersistsWithoutTouchingThePrefetcher() = runTest {
        val recorder = Recorder()
        val (orchestrator, scope) = boundOrchestrator(recorder)
        var prefetchCalls = 0

        observeReaderPositions(
            positions = flowOf(position("ch0.xhtml", 0.0f), position("ch1.xhtml", 0.5f)),
            orchestrator = orchestrator,
            spineCounts = { emptyList<String>() to emptyList() },
            lazyShape = { null },
            prefetchNext = { prefetchCalls++ },
        )

        assertEquals(1, recorder.saved.size)
        assertEquals(0, prefetchCalls)
        scope.cancel()
    }

    @Test
    fun theOrchestratorStreamReflectsTheLatestPositionDriven() = runTest {
        val recorder = Recorder()
        val (orchestrator, scope) = boundOrchestrator(recorder)

        observeReaderPositions(
            positions = flowOf(position("ch1.xhtml", 0.1f), position("ch2.xhtml", 0.7f)),
            orchestrator = orchestrator,
            spineCounts = { emptyList<String>() to emptyList() },
            lazyShape = { null },
            prefetchNext = {},
        )

        assertEquals("ch2.xhtml", orchestrator.currentLocatorHref.value)
        assertEquals(0.7f, orchestrator.currentLocatorProgression.value)
        assertEquals("ch2.xhtml", orchestrator.snapshotLastLocator()?.href)
        scope.cancel()
    }
}
