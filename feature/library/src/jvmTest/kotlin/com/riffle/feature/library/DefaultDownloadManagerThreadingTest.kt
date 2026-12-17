package com.riffle.feature.library

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * Threading-specific test for [DefaultDownloadManager.start] that requires real JVM threads
 * ([CyclicBarrier], [AtomicInteger]) to exercise the compare-and-set claim. It cannot run in
 * commonTest — a single-threaded test scheduler makes the non-atomic check-then-set look safe.
 * The claim lives in commonMain (`_states.getAndUpdate`), so the guarantee transfers to iOS.
 */
class DefaultDownloadManagerThreadingTest {

    @Test
    fun `concurrent start for the same key launches work exactly once`() {
        repeat(300) {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val manager = DefaultDownloadManager(scope)
            val launches = AtomicInteger(0)
            val firstWorkStarted = CountDownLatch(1)
            val keepRunning = CompletableDeferred<Unit>()
            val barrier = CyclicBarrier(2)

            val threads = (1..2).map {
                thread {
                    barrier.await()
                    manager.start("k") {
                        launches.incrementAndGet()
                        firstWorkStarted.countDown()
                        keepRunning.await()
                        DownloadState.Downloaded
                    }
                }
            }
            threads.forEach { it.join() }

            // Deterministic: wait until the single claimant's work has actually started, so the
            // assertion never races the first launch. With an atomic claim `launches` is capped at
            // 1; a non-atomic check-then-set lets a second coroutine launch, which the grace window
            // below gives time to increment.
            assertTrue(firstWorkStarted.await(5, TimeUnit.SECONDS))
            Thread.sleep(10)

            assertEquals(1, launches.get())
            keepRunning.complete(Unit)
            scope.cancel()
        }
    }
}
