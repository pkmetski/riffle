package com.riffle.feature.library

import com.riffle.core.domain.ApplicationScope
import com.riffle.core.domain.ConnectivityObserver
import com.riffle.core.domain.EpubLengthPrefetchPreferencesStore
import com.riffle.core.domain.LibraryObserver
import com.riffle.core.logging.RecordingLogger
import com.riffle.core.models.LibraryItem
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class EpubLengthPrefetcherTest {

    private class FakePrefetchStore(enabled: Boolean) : EpubLengthPrefetchPreferencesStore {
        val backing = MutableStateFlow(enabled)
        override val enabled: Flow<Boolean> = backing
        override suspend fun setEnabled(value: Boolean) { backing.value = value }
    }

    private class MutableConnectivity(online: Boolean = true, metered: Boolean = false) : ConnectivityObserver {
        val onlineBacking = MutableStateFlow(online)
        val meteredBacking = MutableStateFlow(metered)
        override val isOnline: StateFlow<Boolean> = onlineBacking
        override val meteredState: StateFlow<Boolean> = meteredBacking
        override fun isMetered(): Boolean = meteredBacking.value
    }

    private class MissingLengthObserver(
        initial: List<LibraryItem> = emptyList(),
    ) : LibraryObserver by PrefetchFakeLibraryObserver() {
        val backing = MutableStateFlow(initial)
        override fun observeEpubItemsMissingLength(): Flow<List<LibraryItem>> = backing
    }

    private class RecordingExtractor(
        private val nullPositionKeys: Set<Pair<String, String>> = emptySet(),
        private val throwingKeys: Set<Pair<String, String>> = emptySet(),
    ) : EpubTocExtractor {
        val calls = mutableListOf<Pair<Pair<String, String>, Boolean>>()
        override suspend fun extract(item: LibraryItem) = extractDetails(item).tocEntries
        override suspend fun extractDetails(item: LibraryItem, temporary: Boolean): EpubDetails {
            val key = item.sourceId to item.id
            calls += key to temporary
            if (key in throwingKeys) throw RuntimeException("transient failure for $key")
            val positions = if (key in nullPositionKeys) null else 100
            return EpubDetails(emptyList(), positions)
        }
    }

    private class TestApplicationScope(override val coroutineScope: CoroutineScope) : ApplicationScope {
        override fun launchSurvivable(block: suspend CoroutineScope.() -> Unit): Job =
            coroutineScope.launch(block = block)
        override suspend fun <T> withSurvivable(block: suspend CoroutineScope.() -> T): T =
            block(coroutineScope)
        override fun scopeOn(dispatcher: CoroutineDispatcher): CoroutineScope = coroutineScope
    }

    private fun item(id: String, sourceId: String = "src") = prefetchItem(id = id, sourceId = sourceId)

    private fun prefetcher(
        observer: LibraryObserver,
        extractor: EpubTocExtractor,
        connectivity: ConnectivityObserver,
        store: EpubLengthPrefetchPreferencesStore,
        scope: CoroutineScope,
    ) = EpubLengthPrefetcher(
        libraryObserver = observer,
        extractor = extractor,
        connectivity = connectivity,
        preferences = store,
        applicationScope = TestApplicationScope(scope),
        logger = RecordingLogger(),
        interItemDelayMs = 0L,
    )

    @Test
    fun disabledToggleNeverExtracts() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val extractor = RecordingExtractor()
        val observer = MissingLengthObserver(listOf(item("a"), item("b")))
        prefetcher(observer, extractor, MutableConnectivity(), FakePrefetchStore(false), scope).start()

        testScheduler.advanceUntilIdle()

        assertTrue(extractor.calls.isEmpty(), "disabled toggle must never extract")
        scope.cancel()
    }

    @Test
    fun enabledOnWifiProcessesEachMissingItemTemporarily() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val extractor = RecordingExtractor()
        val observer = MissingLengthObserver(listOf(item("a"), item("b"), item("c")))
        prefetcher(observer, extractor, MutableConnectivity(online = true, metered = false), FakePrefetchStore(true), scope).start()

        testScheduler.advanceUntilIdle()

        assertEquals(listOf("a", "b", "c"), extractor.calls.map { it.first.second })
        assertTrue(extractor.calls.all { it.second }, "every extraction must pass temporary = true")
        scope.cancel()
    }

    @Test
    fun offlinePausesUntilOnline() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val extractor = RecordingExtractor()
        val connectivity = MutableConnectivity(online = false)
        val observer = MissingLengthObserver(listOf(item("a"), item("b")))
        prefetcher(observer, extractor, connectivity, FakePrefetchStore(true), scope).start()

        testScheduler.advanceUntilIdle()
        assertTrue(extractor.calls.isEmpty(), "offline must not extract")

        connectivity.onlineBacking.value = true
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("a", "b"), extractor.calls.map { it.first.second }, "reconnect must resume")
        scope.cancel()
    }

    @Test
    fun meteredPausesUntilUnmeteredReconnect() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val extractor = RecordingExtractor()
        val connectivity = MutableConnectivity(online = true, metered = true)
        val observer = MissingLengthObserver(listOf(item("a"), item("b")))
        prefetcher(observer, extractor, connectivity, FakePrefetchStore(true), scope).start()

        testScheduler.advanceUntilIdle()
        assertTrue(extractor.calls.isEmpty(), "metered network must not download")

        connectivity.meteredBacking.value = false
        testScheduler.advanceUntilIdle()
        assertEquals(
            listOf("a", "b"),
            extractor.calls.map { it.first.second },
            "switching off metered must resume without any online transition",
        )
        scope.cancel()
    }

    @Test
    fun extractionFailureIsSkippedOnLaterEmissionsAndOthersContinue() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val extractor = RecordingExtractor(nullPositionKeys = setOf("src" to "a"))
        val observer = MissingLengthObserver(listOf(item("a"), item("b"), item("c")))
        prefetcher(observer, extractor, MutableConnectivity(), FakePrefetchStore(true), scope).start()

        testScheduler.advanceUntilIdle()
        assertEquals(listOf("a", "b", "c"), extractor.calls.map { it.first.second })

        observer.backing.value = listOf(item("a"), item("d"))
        testScheduler.advanceUntilIdle()

        assertEquals(
            listOf("a", "b", "c", "d"),
            extractor.calls.map { it.first.second },
            "a (failed) must not be retried; d (new) must be processed",
        )
        scope.cancel()
    }

    @Test
    fun transientExtractionExceptionIsRetriedOnLaterEmission() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val extractor = RecordingExtractor(throwingKeys = setOf("src" to "a"))
        val observer = MissingLengthObserver(listOf(item("a"), item("b")))
        prefetcher(observer, extractor, MutableConnectivity(), FakePrefetchStore(true), scope).start()

        testScheduler.advanceUntilIdle()
        assertEquals(listOf("a", "b"), extractor.calls.map { it.first.second })

        observer.backing.value = listOf(item("a"), item("d"))
        testScheduler.advanceUntilIdle()

        assertEquals(
            listOf("a", "b", "a", "d"),
            extractor.calls.map { it.first.second },
            "a thrown (transient) failure must NOT blacklist the item; it is retried on the next emission",
        )
        scope.cancel()
    }

    @Test
    fun identicalReemissionDoesNotReprocess() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val extractor = RecordingExtractor()
        val observer = MissingLengthObserver(listOf(item("a"), item("b")))
        prefetcher(observer, extractor, MutableConnectivity(), FakePrefetchStore(true), scope).start()

        testScheduler.advanceUntilIdle()
        observer.backing.value = listOf(item("a"), item("b"))
        testScheduler.advanceUntilIdle()

        assertEquals(2, extractor.calls.size, "an identical key list must not re-trigger extraction")
        scope.cancel()
    }

    @Test
    fun togglingOffStopsProcessingNewItems() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val extractor = RecordingExtractor()
        val observer = MissingLengthObserver(listOf(item("a"), item("b")))
        val store = FakePrefetchStore(true)
        prefetcher(observer, extractor, MutableConnectivity(), store, scope).start()

        testScheduler.advanceUntilIdle()
        assertEquals(2, extractor.calls.size)

        store.backing.value = false
        testScheduler.advanceUntilIdle()
        observer.backing.value = listOf(item("a"), item("b"), item("c"))
        testScheduler.advanceUntilIdle()

        assertEquals(2, extractor.calls.size, "no new extraction after the toggle is turned off")
        scope.cancel()
    }
}
