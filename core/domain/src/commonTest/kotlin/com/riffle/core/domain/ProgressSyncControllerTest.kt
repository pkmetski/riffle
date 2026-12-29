package com.riffle.core.domain

import com.riffle.core.models.ProgressSyncCycleResult
import com.riffle.core.models.SessionPayload
import com.riffle.core.models.ServerProgress
import com.riffle.core.models.SyncSessionResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ProgressSyncControllerTest {

    private val payload = SessionPayload("epubcfi(/6/4!/4/1:0)", 0.5f)

    private fun fakeRepo(cycleResult: ProgressSyncCycleResult) = object : ReadingSessionRepository {
        override suspend fun syncProgress(itemId: String, payload: SessionPayload): SyncSessionResult = SyncSessionResult.Success
        override suspend fun runSyncCycle(itemId: String, payload: SessionPayload, sourceId: String?): ProgressSyncCycleResult = cycleResult
        override suspend fun markFinished(sourceId: String, itemId: String, finished: Boolean) = Unit
        override suspend fun touchOpenTimestamp(itemId: String) = Unit
    }

    @Test
    fun syncInvokesOnSyncErrorOnSyncFailed() = runTest {
        var errorInvoked = false
        val controller = ProgressSyncController(
            itemId = "item-1",
            repository = fakeRepo(ProgressSyncCycleResult.SyncFailed),
            scope = this,
            onSyncError = { errorInvoked = true },
        )
        controller.sync(payload)
        advanceUntilIdle()
        assertTrue(errorInvoked)
    }

    @Test
    fun syncDoesNotInvokeOnSyncErrorOnOffline() = runTest {
        var errorInvoked = false
        val controller = ProgressSyncController(
            itemId = "item-1",
            repository = fakeRepo(ProgressSyncCycleResult.Offline),
            scope = this,
            onSyncError = { errorInvoked = true },
        )
        controller.sync(payload)
        advanceUntilIdle()
        assertFalse(errorInvoked)
    }

    @Test
    fun syncDoesNotInvokeOnSyncErrorOnInSync() = runTest {
        var errorInvoked = false
        val controller = ProgressSyncController(
            itemId = "item-1",
            repository = fakeRepo(ProgressSyncCycleResult.InSync),
            scope = this,
            onSyncError = { errorInvoked = true },
        )
        controller.sync(payload)
        advanceUntilIdle()
        assertFalse(errorInvoked)
    }

    private fun sequencedRepo(results: List<ProgressSyncCycleResult>): ReadingSessionRepository {
        var index = 0
        return object : ReadingSessionRepository {
            override suspend fun syncProgress(itemId: String, payload: SessionPayload): SyncSessionResult = SyncSessionResult.Success
            override suspend fun runSyncCycle(itemId: String, payload: SessionPayload, sourceId: String?): ProgressSyncCycleResult =
                results[index.coerceAtMost(results.size - 1)].also { index++ }
            override suspend fun markFinished(sourceId: String, itemId: String, finished: Boolean) = Unit
            override suspend fun touchOpenTimestamp(itemId: String) = Unit
        }
    }

    @Test
    fun consecutiveSyncFailuresInvokeOnSyncErrorOnlyOnce() = runTest {
        var errorCount = 0
        val controller = ProgressSyncController(
            itemId = "item-1",
            repository = sequencedRepo(
                listOf(
                    ProgressSyncCycleResult.SyncFailed,
                    ProgressSyncCycleResult.SyncFailed,
                    ProgressSyncCycleResult.SyncFailed,
                ),
            ),
            scope = this,
            onSyncError = { errorCount++ },
        )
        controller.sync(payload)
        advanceUntilIdle()
        controller.sync(payload)
        advanceUntilIdle()
        controller.sync(payload)
        advanceUntilIdle()
        assertEquals(1, errorCount)
    }

    @Test
    fun syncFailureAfterRecoveryReInvokesOnSyncError() = runTest {
        var errorCount = 0
        val controller = ProgressSyncController(
            itemId = "item-1",
            repository = sequencedRepo(
                listOf(
                    ProgressSyncCycleResult.SyncFailed,
                    ProgressSyncCycleResult.InSync,
                    ProgressSyncCycleResult.SyncFailed,
                ),
            ),
            scope = this,
            onSyncError = { errorCount++ },
        )
        controller.sync(payload)
        advanceUntilIdle()
        controller.sync(payload)
        advanceUntilIdle()
        controller.sync(payload)
        advanceUntilIdle()
        assertEquals(2, errorCount)
    }

    @Test
    fun syncEmitsServerPositionOnServerWins() = runTest {
        val server = ServerProgress(ebookLocation = "loc", ebookProgress = 0.9f, lastUpdate = 10L)
        val controller = ProgressSyncController(
            itemId = "item-1",
            repository = fakeRepo(ProgressSyncCycleResult.ServerWins(server)),
            scope = this,
        )
        var received: ServerProgress? = null
        val job = backgroundScope.launch { received = controller.serverPositionEvents.first() }
        controller.sync(payload)
        advanceUntilIdle()
        job.join()
        assertEquals(server, received)
    }
}
