package com.riffle.feature.library

import com.riffle.core.domain.ApplicationScope
import com.riffle.core.domain.ConnectivityObserver
import com.riffle.core.domain.EpubLengthPrefetchPreferencesStore
import com.riffle.core.domain.LibraryObserver
import com.riffle.core.logging.LogChannel
import com.riffle.core.logging.Logger
import com.riffle.core.models.LibraryItem
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map

/**
 * Backfills [LibraryItem.pageCount] for EPUBs that have never been opened, so sort-by-length can
 * rank them. Observes [LibraryObserver.observeEpubItemsMissingLength] and feeds each item through
 * [EpubTocExtractor.extractDetails] with `temporary = true` (the fetched file is deleted after the
 * length is read — no persistent space impact on either platform).
 *
 * Gated behind the off-by-default [EpubLengthPrefetchPreferencesStore] and on connectivity:
 * work only runs while online, and metered networks are skipped so nothing downloads on cellular.
 * Runs on [ApplicationScope] so it survives screen navigation and stops only on process death.
 */
class EpubLengthPrefetcher(
    private val libraryObserver: LibraryObserver,
    private val extractor: EpubTocExtractor,
    private val connectivity: ConnectivityObserver,
    private val preferences: EpubLengthPrefetchPreferencesStore,
    private val applicationScope: ApplicationScope,
    private val logger: Logger,
    private val interItemDelayMs: Long = DEFAULT_INTER_ITEM_DELAY_MS,
) {
    private val failedKeys = mutableSetOf<Pair<String, String>>()
    private var job: Job? = null

    fun start() {
        if (job != null) return
        job = applicationScope.launchSurvivable { run() }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    internal suspend fun run() {
        combine(preferences.enabled, connectivity.isOnline) { enabled, online -> enabled && online }
            .distinctUntilChanged()
            .flatMapLatest { active ->
                if (!active) {
                    emptyFlow()
                } else {
                    libraryObserver.observeEpubItemsMissingLength()
                        .map { items -> items.map { it.sourceId to it.id } to items }
                        .distinctUntilChanged { a, b -> a.first == b.first }
                        .map { it.second }
                }
            }
            .collectLatest { items -> processBatch(items) }
    }

    private suspend fun processBatch(items: List<LibraryItem>) {
        for (item in items) {
            val key = item.sourceId to item.id
            if (key in failedKeys) continue
            if (connectivity.isMetered()) return
            val details = runCatching { extractor.extractDetails(item, temporary = true) }
                .onFailure { logger.w(LogChannel.LengthPrefetch, it) { "extract failed for ${item.sourceId}/${item.id}" } }
                .getOrNull()
            if (details?.totalPositions == null) {
                failedKeys += key
            }
            delay(interItemDelayMs)
        }
    }

    companion object {
        const val DEFAULT_INTER_ITEM_DELAY_MS = 2_000L
    }
}
