package com.riffle.feature.library

import com.riffle.core.catalog.CatalogImportPhase
import com.riffle.core.catalog.CatalogImportProgress
import com.riffle.core.catalog.CatalogImportResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Moved from app/src/test (issue #1065) together with the manager itself: BookImportManagerImpl is
 * now commonMain, so these three scenarios run on iOS as well as JVM. The two snackbar-message
 * tests stayed behind in app — they assert an Android string resource.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BookImportManagerImplTest {

    @Test
    fun `import remains observable while the originating screen is gone`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val manager = BookImportManagerImpl(CoroutineScope(dispatcher))
        val gate = CompletableDeferred<Unit>()

        manager.start("import:item") { onProgress, _ ->
            onProgress(CatalogImportProgress(CatalogImportPhase.Uploading))
            gate.await()
            CatalogImportResult.Uploaded(destinationItemId = "abs-item")
        }
        testScheduler.advanceUntilIdle()

        assertEquals(
            BookImportState.InProgress(CatalogImportPhase.Uploading),
            manager.states.value["import:item"],
        )

        gate.complete(Unit)
        testScheduler.advanceUntilIdle()

        assertEquals(BookImportState.Completed, manager.states.value["import:item"])
    }

    @Test
    fun `accepted upload is completed before background reconciliation completes`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val manager = BookImportManagerImpl(CoroutineScope(dispatcher))
        val gate = CompletableDeferred<Unit>()

        manager.start("import:item") { onProgress, _ ->
            onProgress(CatalogImportProgress(CatalogImportPhase.Uploaded))
            gate.await()
            CatalogImportResult.Uploaded()
        }
        testScheduler.runCurrent()

        assertTrue(manager.states.value["import:item"] === BookImportState.Completed)

        gate.complete(Unit)
        testScheduler.advanceUntilIdle()
        assertEquals(BookImportState.Completed, manager.states.value["import:item"])
    }

    @Test
    fun `accepted upload remains completed while reconciliation continues`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val manager = BookImportManagerImpl(CoroutineScope(dispatcher))
        val gate = CompletableDeferred<Unit>()

        manager.start("import:item") { onProgress, _ ->
            onProgress(CatalogImportProgress(CatalogImportPhase.Uploaded))
            onProgress(CatalogImportProgress(CatalogImportPhase.Reconciling))
            gate.await()
            CatalogImportResult.Uploaded()
        }
        testScheduler.runCurrent()

        assertTrue(manager.states.value["import:item"] === BookImportState.Completed)

        gate.complete(Unit)
        testScheduler.advanceUntilIdle()
        assertEquals(BookImportState.Completed, manager.states.value["import:item"])
    }

    @Test
    fun `foreground guard is held through reconciliation and released only when work resolves`() = runTest {
        // The cached-app freezer suspends a backgrounded process ~90s after it leaves the foreground.
        // The import must keep the process in the foreground for the WHOLE job — including the
        // post-upload reconcile/enrich that runs after the UI already shows Completed — so the guard
        // must stay acquired until work() resolves, not released early at the Uploaded phase.
        val dispatcher = StandardTestDispatcher(testScheduler)
        val guard = CountingForegroundGuard()
        val manager = BookImportManagerImpl(CoroutineScope(dispatcher), foregroundGuard = guard)
        val gate = CompletableDeferred<Unit>()

        manager.start("import:item") { onProgress, _ ->
            onProgress(CatalogImportProgress(CatalogImportPhase.Uploaded))
            onProgress(CatalogImportProgress(CatalogImportPhase.Reconciling))
            gate.await()
            CatalogImportResult.Uploaded(destinationItemId = "abs-item")
        }
        testScheduler.runCurrent()

        // Upload accepted, UI shows Completed — but reconcile/enrich is still running, so the
        // process must stay foregrounded.
        assertTrue(manager.states.value["import:item"] === BookImportState.Completed)
        assertEquals(1, guard.acquireCount)
        assertEquals(0, guard.releaseCount)
        assertEquals(1, guard.active)

        gate.complete(Unit)
        testScheduler.advanceUntilIdle()

        // Work resolved → guard released exactly once; no leak, no early release.
        assertEquals(1, guard.acquireCount)
        assertEquals(1, guard.releaseCount)
        assertEquals(0, guard.active)
    }

    @Test
    fun `foreground guard is released even when the import fails`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val guard = CountingForegroundGuard()
        val manager = BookImportManagerImpl(CoroutineScope(dispatcher), foregroundGuard = guard)

        manager.start("import:item") { _, _ ->
            CatalogImportResult.Failed(IllegalStateException("boom"))
        }
        testScheduler.advanceUntilIdle()

        assertEquals(1, guard.acquireCount)
        assertEquals(1, guard.releaseCount)
        assertEquals(0, guard.active)
    }

    private class CountingForegroundGuard : ImportForegroundGuard {
        var acquireCount = 0
            private set
        var releaseCount = 0
            private set
        val active: Int get() = acquireCount - releaseCount

        override fun acquire() {
            acquireCount++
        }

        override fun release() {
            releaseCount++
        }
    }
}
