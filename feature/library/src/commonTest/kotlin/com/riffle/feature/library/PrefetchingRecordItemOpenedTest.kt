package com.riffle.feature.library

import com.riffle.core.domain.ApplicationScope
import com.riffle.core.domain.LibraryMutator
import com.riffle.core.domain.ReadingSessionRepository
import com.riffle.core.models.ProgressSyncCycleResult
import com.riffle.core.models.SessionPayload
import com.riffle.core.models.SyncSessionResult
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

private class RecordingMutator : LibraryMutator {
    val openedIds = mutableListOf<String>()
    override suspend fun markItemOpened(itemId: String) { openedIds += itemId }
    override suspend fun currentReadingProgress(itemId: String): Float? = null
    override suspend fun currentReadingProgress(sourceId: String, itemId: String): Float? = null
    override suspend fun updateReadingProgress(itemId: String, progress: Float) = Unit
    override suspend fun updateReadingProgress(sourceId: String, itemId: String, progress: Float) = Unit
    override suspend fun deleteItem(sourceId: String, itemId: String) = Unit
}

private class RecordingSession : ReadingSessionRepository {
    override suspend fun syncProgress(itemId: String, payload: SessionPayload) = SyncSessionResult.Success
    override suspend fun runSyncCycle(itemId: String, payload: SessionPayload, sourceId: String?) = ProgressSyncCycleResult.InSync
    override suspend fun markFinished(sourceId: String, itemId: String, finished: Boolean) = Unit
    override suspend fun touchOpenTimestamp(itemId: String) = Unit
}

private class ImmediateApplicationScope(private val scope: CoroutineScope) : ApplicationScope {
    override val coroutineScope: CoroutineScope = scope
    override fun launchSurvivable(block: suspend CoroutineScope.() -> Unit): Job = scope.launch(block = block)
    override suspend fun <T> withSurvivable(block: suspend CoroutineScope.() -> T): T = scope.run { block() }
    override fun scopeOn(dispatcher: CoroutineDispatcher): CoroutineScope = scope
}

class PrefetchingRecordItemOpenedTest {

    @Test
    fun recordsOpenThenFiresPrefetch() = runTest {
        val mutator = RecordingMutator()
        val prefetched = mutableListOf<String>()
        val decorator = PrefetchingRecordItemOpened(
            libraryMutator = mutator,
            readingSessionRepository = RecordingSession(),
            prefetch = NextSeriesPrefetcher { prefetched += it },
            applicationScope = ImmediateApplicationScope(this),
        )

        decorator("item-7")
        advanceUntilIdle()

        assertEquals(listOf("item-7"), mutator.openedIds)
        assertEquals(listOf("item-7"), prefetched)
    }
}
