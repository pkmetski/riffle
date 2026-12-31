package com.riffle.feature.library

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.riffle.core.domain.AnnotatedBook
import com.riffle.core.domain.AnnotationsLibraryRepository
import com.riffle.core.domain.CoverGridDensityStore
import com.riffle.core.domain.LibraryItemOfflineAvailability
import com.riffle.core.domain.LibraryObserver
import com.riffle.core.domain.SourceAuthState
import com.riffle.core.domain.SourceReachabilityObserver
import com.riffle.core.domain.SourceRepository
import com.riffle.core.domain.ToReadRepository
import com.riffle.core.domain.TokenStorage
import com.riffle.core.models.LibraryItem
import com.riffle.core.models.Source
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope

@OptIn(ExperimentalCoroutinesApi::class)
class RiffleViewModel constructor(
    private val libraryObserver: LibraryObserver,
    private val sourceRepository: SourceRepository,
    private val tokenStorage: TokenStorage,
    private val toReadRepository: ToReadRepository,
    private val annotationsLibraryRepository: AnnotationsLibraryRepository,
    private val reachabilityObserver: SourceReachabilityObserver,
    private val offlineAvailability: LibraryItemOfflineAvailability,
    private val coverGridDensityStore: CoverGridDensityStore,
    private val sourceAuthState: SourceAuthState,
    // Token reads call through to Keychain on iOS, blocking for 1-5 s per call on device.
    // Overriding to the test dispatcher in tests keeps authTokenMap population deterministic.
    internal val tokenDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {

    val coverGridScale: StateFlow<Float> = coverGridDensityStore.scale
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 1f)

    private var coverScalePersistJob: Job? = null

    fun setCoverGridScale(value: Float) {
        coverScalePersistJob?.cancel()
        coverScalePersistJob = viewModelScope.launch {
            delay(200)
            coverGridDensityStore.setScale(value)
        }
    }

    // Offline = any configured source's server is unreachable, or the device has no transport.
    // Server reachability is probed per-source by [SourceReachabilityObserver] (which already folds
    // device connectivity in), so a captive-portal WiFi — online transport but no route to the
    // source — correctly reads offline here.
    val isOffline: StateFlow<Boolean> = reachabilityObserver.anyUnreachable
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    // The id of a source whose stored token the server rejected (401) and so needs the user to sign
    // in again — drives the library re-auth banner. Distinct from [isOffline]: an expired token is a
    // reachable server refusing a stale credential, not a down network (ABS 3 invalidated legacy
    // tokens). Null when no source needs re-auth. First match wins — the banner re-auths one at a time.
    val reauthSource: StateFlow<Source?> = combine(
        sourceAuthState.sourcesNeedingReauth,
        sourceRepository.observeAll(),
    ) { needing, sources ->
        sources.firstOrNull { it.id in needing }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val inProgress: StateFlow<List<LibraryItem>> =
        isOffline.flatMapLatest { offline ->
            if (!offline) {
                libraryObserver.observeInProgressItemsAllSources()
            } else {
                libraryObserver.observeAllLibraryItemsAllSources()
                    .map { items -> items.filter { offlineAvailability.isAvailableOffline(it) } }
            }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val continueSeries: StateFlow<List<LibraryItem>> =
        isOffline.flatMapLatest { offline ->
            if (!offline) {
                libraryObserver.observeContinueSeriesItemsAllSources()
            } else {
                flowOf(emptyList())
            }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Aggregated To Read items across all sources and their libraries. */
    val toRead: StateFlow<List<LibraryItem>> =
        sourceRepository.observeAll().flatMapLatest { sources ->
            if (sources.isEmpty()) return@flatMapLatest flowOf(emptyList())
            // Preserve (sourceId, library) pairs so items are queried against their own source's
            // DB rows, not the active source's rows. observeLibraryItems() always scopes to the
            // active source and returns nothing for non-active-source libraries.
            val perSourceLibs = sources.map { source ->
                libraryObserver.observeLibraries(source.id)
                    .map { libs -> libs.map { source.id to it } }
            }
            combine(perSourceLibs) { arrays -> arrays.flatMap { it } }
                .flatMapLatest { sourceLibraryPairs ->
                    if (sourceLibraryPairs.isEmpty()) return@flatMapLatest flowOf(emptyList())
                    val perLibrary = sourceLibraryPairs.map { (sourceId, library) ->
                        combine(
                            toReadRepository.observeToReadItemIds(library.id),
                            libraryObserver.observeLibraryItemsForSource(sourceId, library.id),
                        ) { ids, items -> items.filter { it.id in ids } }
                    }
                    combine(perLibrary) { arrays -> arrays.flatMap { it } }
                }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val annotations: StateFlow<List<AnnotatedBook>> =
        annotationsLibraryRepository.observeAnnotatedBooksAllSources()
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** All configured sources — used by the composable to build the source-name badge map. */
    val sources: StateFlow<List<com.riffle.core.models.Source>> =
        sourceRepository.observeAll()
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Maps sourceId → auth token for authenticated cover image loading. */
    var authTokenMap: Map<String, String> by mutableStateOf(emptyMap())
        private set

    init {
        // Refresh tokens and To Read lists whenever the source list changes. Offline detection is
        // owned entirely by [SourceReachabilityObserver]; this loop only populates data.
        // collectLatest cancels the previous block (and all its children) whenever a new emission
        // arrives, preventing coroutine accumulation across source-list changes.
        viewModelScope.launch {
            sourceRepository.observeAll().distinctUntilChanged().collectLatest { sources ->
                // On iOS, TokenStorage.getToken reads from the system Keychain — a blocking
                // syscall that takes 1–5 s per call on first access. viewModelScope runs on
                // Main; dispatching to Default keeps the UI thread free while tokens load.
                authTokenMap = withContext(tokenDispatcher) {
                    sources.associate { source ->
                        source.id to (tokenStorage.getToken(source.id) ?: "")
                    }
                }
                supervisorScope {
                    // Refresh To Read for all sources, not just ABS. refreshForSource is a no-op
                    // for sources that don't implement PlaylistsCapability (returns true early).
                    sources.forEach { source ->
                        launch {
                            libraryObserver.observeLibraries(source.id).collectLatest { libraries ->
                                coroutineScope {
                                    libraries.forEach { library ->
                                        launch {
                                            runCatching {
                                                toReadRepository.refreshForSource(source.id, library.id)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
