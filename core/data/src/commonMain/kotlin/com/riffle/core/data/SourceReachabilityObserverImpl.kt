package com.riffle.core.data

import com.riffle.core.catalog.CatalogRegistry
import com.riffle.core.domain.ApplicationScope
import com.riffle.core.domain.ConnectivityObserver
import com.riffle.core.domain.DispatcherProvider
import com.riffle.core.domain.SourceReachabilityObserver
import com.riffle.core.domain.SourceRepository
import com.riffle.core.models.Source
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlin.concurrent.Volatile
import kotlin.coroutines.cancellation.CancellationException

@OptIn(ExperimentalCoroutinesApi::class)
class SourceReachabilityObserverImpl(
    private val sourceRepository: SourceRepository,
    private val catalogRegistry: CatalogRegistry,
    private val connectivityObserver: ConnectivityObserver,
    applicationScope: ApplicationScope,
    private val dispatchers: DispatcherProvider,
    private val probeIntervalMs: Long = DEFAULT_PROBE_INTERVAL_MS,
) : SourceReachabilityObserver {

    private val scope = applicationScope.coroutineScope

    // Eagerly, not WhileSubscribed: isReachableNow reads reachability.value synchronously from an
    // imperative guard (ReadaloudSession download, LibraryItemDetail), so the probe result must be
    // authoritative even when no UI is collecting — otherwise the captive-portal guard silently
    // no-ops in the cold-start-into-reader path. Reactive no-flash is preserved by isReachable's
    // own `true` seed below, independent of this.
    override val reachability: StateFlow<Map<String, Boolean>> =
        combine(sourceRepository.observeAll(), connectivityObserver.isOnline) { sources, online ->
            sources to online
        }
            .flatMapLatest { (sources, online) ->
                if (!online) {
                    flowOf(emptyMap())
                } else {
                    flow {
                        while (true) {
                            emit(probeAll(sources))
                            delay(probeIntervalMs)
                        }
                    }
                }
            }
            .flowOn(dispatchers.default)
            .stateIn(scope, SharingStarted.Eagerly, emptyMap())

    @Volatile
    private var isReachableCache: Map<String, StateFlow<Boolean>> = emptyMap()

    override fun isReachable(sourceId: String): StateFlow<Boolean> {
        isReachableCache[sourceId]?.let { return it }
        val created = combine(reachability, connectivityObserver.isOnline) { map, online ->
            online && (map[sourceId] ?: true)
        }.stateIn(scope, SharingStarted.WhileSubscribed(SUBSCRIPTION_GRACE_MS), isReachableNow(sourceId))
        isReachableCache = isReachableCache + (sourceId to created)
        return isReachableCache[sourceId] ?: created
    }

    override val anyUnreachable: StateFlow<Boolean> =
        combine(
            reachability,
            connectivityObserver.isOnline,
            sourceRepository.observeAll(),
        ) { map, online, sources ->
            !online || sources.any { map[it.id] == false }
        }.stateIn(scope, SharingStarted.WhileSubscribed(SUBSCRIPTION_GRACE_MS), false)

    override fun isReachableNow(sourceId: String): Boolean =
        connectivityObserver.isOnline.value && (reachability.value[sourceId] ?: true)

    private suspend fun probeAll(sources: List<Source>): Map<String, Boolean> =
        coroutineScope {
            sources.map { source -> async { source.id to probe(source) } }.awaitAll().toMap()
        }

    private suspend fun probe(source: Source): Boolean =
        try {
            catalogRegistry.forSource(source)?.connectivityCheck()?.isReachable ?: true
        } catch (e: CancellationException) {
            // flatMapLatest tears probes down on every source-list / transport change; let
            // cooperative cancellation propagate instead of reporting a spurious "unreachable".
            throw e
        } catch (e: Throwable) {
            false
        }

    private companion object {
        const val DEFAULT_PROBE_INTERVAL_MS = 15_000L
        const val SUBSCRIPTION_GRACE_MS = 5_000L
    }
}
