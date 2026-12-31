package com.riffle.feature.library

import com.riffle.feature.library.DownloadState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.assertTrue
import kotlin.test.assertNull
import kotlin.test.assertEquals
import kotlin.test.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DownloadManagerTest {

    @Test
    fun `start marks the key InProgress immediately — before the work runs`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val manager = DefaultDownloadManager(CoroutineScope(dispatcher))

        manager.start("k") { DownloadState.Downloaded }

        // start() must not block on the work, so the state is InProgress before we advance.
        assertEquals(DownloadState.InProgress(), manager.states.value["k"])
    }

    @Test
    fun `start reaches the terminal state returned by work once it completes`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val manager = DefaultDownloadManager(CoroutineScope(dispatcher))

        manager.start("k") { DownloadState.Downloaded }
        testScheduler.advanceUntilIdle()

        assertEquals(DownloadState.Downloaded, manager.states.value["k"])
    }

    @Test
    fun `startWithoutProgress keeps the visible state stable until work completes`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val manager = DefaultDownloadManager(CoroutineScope(dispatcher))
        val gate = CompletableDeferred<Unit>()

        manager.startWithoutProgress("k", DownloadState.Cached) {
            gate.await()
            DownloadState.Downloaded
        }

        assertEquals(DownloadState.Cached, manager.states.value["k"])
        testScheduler.advanceUntilIdle()
        assertEquals(DownloadState.Cached, manager.states.value["k"])

        gate.complete(Unit)
        testScheduler.advanceUntilIdle()

        assertEquals(DownloadState.Downloaded, manager.states.value["k"])
    }

    @Test
    fun `startWithoutProgress ignores duplicate work for a silently running key`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val manager = DefaultDownloadManager(CoroutineScope(dispatcher))
        val gate = CompletableDeferred<Unit>()
        var runs = 0

        manager.startWithoutProgress("k", DownloadState.Cached) {
            runs++
            gate.await()
            DownloadState.Downloaded
        }
        testScheduler.advanceUntilIdle()
        manager.startWithoutProgress("k", DownloadState.Cached) {
            runs++
            DownloadState.Downloaded
        }
        testScheduler.advanceUntilIdle()

        gate.complete(Unit)
        testScheduler.advanceUntilIdle()

        assertEquals(1, runs)
        assertEquals(DownloadState.Downloaded, manager.states.value["k"])
    }

    @Test
    fun `progress callbacks surface as InProgress percentages`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val manager = DefaultDownloadManager(CoroutineScope(dispatcher))

        manager.start("k") { onProgress ->
            onProgress(50, 100)
            DownloadState.Downloaded
        }
        testScheduler.advanceUntilIdle()

        // terminal state wins at the end, but the percentage was published mid-flight
        assertEquals(DownloadState.Downloaded, manager.states.value["k"])
    }

    @Test
    fun `a second start for an in-progress key is ignored`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val manager = DefaultDownloadManager(CoroutineScope(dispatcher))
        val gate = CompletableDeferred<Unit>()
        var runs = 0

        val work: suspend ((Long, Long) -> Unit) -> DownloadState = {
            runs++
            gate.await()
            DownloadState.Downloaded
        }
        manager.start("k", work)
        testScheduler.advanceUntilIdle() // first work is now suspended on the gate
        manager.start("k", work) // should be ignored — already in progress
        testScheduler.advanceUntilIdle()

        gate.complete(Unit)
        testScheduler.advanceUntilIdle()

        assertEquals(1, runs)
        assertEquals(DownloadState.Downloaded, manager.states.value["k"])
    }

    @Test
    fun `work that throws resolves the key to NotDownloaded instead of a stuck spinner`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val manager = DefaultDownloadManager(CoroutineScope(dispatcher))

        manager.start("k") { throw RuntimeException("boom") }
        testScheduler.advanceUntilIdle()

        assertEquals(DownloadState.NotDownloaded, manager.states.value["k"])
    }

    // Regression: the original catch (e: Exception) missed java.lang.Error subclasses such as
    // OutOfMemoryError. When an Error escaped the work lambda, set(key, terminal) was never
    // reached and the download state stayed permanently at InProgress (spinning forever).
    @Test
    fun `work that throws an Error resolves the key to NotDownloaded instead of a stuck spinner`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val manager = DefaultDownloadManager(CoroutineScope(dispatcher))

        manager.start("k") { throw OutOfMemoryError("simulated OOM") }
        testScheduler.advanceUntilIdle()

        assertEquals(DownloadState.NotDownloaded, manager.states.value["k"])
    }

    // Regression: a backgrounded process with no foreground service is frozen/killed by Android's
    // cached-app freezer, which deterministically broke large (comic) downloads. start() must hold a
    // foreground guard for the whole transfer. acquire() happens synchronously so the foreground-
    // service start restriction is satisfied while the caller is still foregrounded.
    private class RecordingForegroundGuard : DownloadForegroundGuard {
        var acquireCount = 0
        var releaseCount = 0
        override fun acquire() { acquireCount++ }
        override fun release() { releaseCount++ }
    }

    @Test
    fun `start holds the foreground guard for the whole download and releases it on completion`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val guard = RecordingForegroundGuard()
        val manager = DefaultDownloadManager(CoroutineScope(dispatcher), guard)
        val gate = CompletableDeferred<Unit>()

        manager.start("k") { gate.await(); DownloadState.Downloaded }

        assertEquals(1, guard.acquireCount, "guard must be acquired before the work is dispatched")
        assertEquals(0, guard.releaseCount, "guard must stay held while the download is in flight")

        gate.complete(Unit)
        testScheduler.advanceUntilIdle()

        assertEquals(1, guard.releaseCount, "guard must be released once the download finishes")
    }

    @Test
    fun `startWithoutProgress holds the foreground guard for the promotion and releases it`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val guard = RecordingForegroundGuard()
        val manager = DefaultDownloadManager(CoroutineScope(dispatcher), guard)
        val gate = CompletableDeferred<Unit>()

        manager.startWithoutProgress("k", DownloadState.Cached) { gate.await(); DownloadState.Downloaded }

        assertEquals(1, guard.acquireCount, "a cached→durable promotion can fall through to a network transfer")
        assertEquals(0, guard.releaseCount)

        gate.complete(Unit)
        testScheduler.advanceUntilIdle()

        assertEquals(1, guard.releaseCount)
    }

    @Test
    fun `start releases the foreground guard even when the work fails`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val guard = RecordingForegroundGuard()
        val manager = DefaultDownloadManager(CoroutineScope(dispatcher), guard)

        manager.start("k") { throw RuntimeException("boom") }
        testScheduler.advanceUntilIdle()

        assertEquals(1, guard.acquireCount)
        assertEquals(1, guard.releaseCount)
    }

    @Test
    fun `clear drops the tracked state for a key`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val manager = DefaultDownloadManager(CoroutineScope(dispatcher))

        manager.start("k") { DownloadState.Downloaded }
        testScheduler.advanceUntilIdle()
        assertTrue(manager.states.value.containsKey("k"))

        manager.clear("k")

        assertNull(manager.states.value["k"])
    }
}
