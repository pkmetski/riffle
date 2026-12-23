package com.riffle.shared.reader

import com.riffle.core.catalog.LazyPublicationShape
import com.riffle.feature.reader.NavigatorPosition
import com.riffle.feature.reader.session.PositionOrchestrator
import kotlinx.coroutines.flow.Flow

/**
 * What the iOS EPUB reader does with every position the navigator emits.
 *
 * Lives outside the composable so the policy is testable: the composable only supplies the flow,
 * the orchestrator and the lazy-publication accessors.
 *
 * Every position is fed into the shared [PositionOrchestrator] (#1488) — the same canonical stream
 * Android drives from its ViewModel. The orchestrator owns the hot-path save (locator on every
 * change, via the bound `PositionSaveCoordinator`), gates the initial restore emission out of the
 * save so the just-restored position is not needlessly re-written, and serialises saves against
 * sync-cycle reads. iOS used to persist nothing while reading — it wrote the locator once from
 * `onDispose`, so a force-quit or a background kill lost the whole session.
 */
internal suspend fun observeReaderPositions(
    positions: Flow<NavigatorPosition>,
    orchestrator: PositionOrchestrator,
    spineCounts: () -> Pair<List<String>, List<Int>>,
    lazyShape: () -> LazyPublicationShape?,
    prefetchNext: (Int) -> Unit,
) {
    positions.collect { position ->
        val (hrefs, counts) = spineCounts()
        orchestrator.onPositionChanged(position, spineHrefs = hrefs, spineCounts = counts)

        val shape = lazyShape() ?: return@collect
        val currentIndex = shape.spine.indexOfFirst { it.fullPath == position.href }
        if (currentIndex >= 0) prefetchNext(currentIndex)
    }
}
