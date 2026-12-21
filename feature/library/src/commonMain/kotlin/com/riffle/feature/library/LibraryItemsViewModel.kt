package com.riffle.feature.library

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.riffle.core.domain.AnnotationStore
import com.riffle.core.domain.AnnotationsLibraryRepository
import com.riffle.core.domain.AudiobookBookmarkStore
import com.riffle.core.domain.ConnectivityObserver
import com.riffle.core.domain.CoverGridDensityStore
import com.riffle.core.domain.DispatcherProvider
import com.riffle.core.domain.LibraryFilterPreferencesStore
import com.riffle.core.domain.LibraryItemOfflineAvailability
import com.riffle.core.domain.LibraryObserver
import com.riffle.core.domain.LibraryRefreshResult
import com.riffle.core.domain.PlaylistsRepository
import com.riffle.core.domain.ReadaloudLinkRepository
import com.riffle.core.domain.SourceAuthState
import com.riffle.core.domain.SourceRepository
import com.riffle.core.domain.ToReadRepository
import com.riffle.core.domain.TokenStorage
import com.riffle.core.domain.collectReconnects
import com.riffle.core.domain.usecase.RefreshCollections
import com.riffle.core.domain.usecase.RefreshLibraryItems
import com.riffle.core.domain.usecase.RefreshSeries
import com.riffle.core.models.CatalogPlaylist
import com.riffle.core.models.Collection
import com.riffle.core.models.LibraryItem
import com.riffle.core.models.ScreenDimensionBucket
import com.riffle.core.models.Series
import com.riffle.core.models.Source
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryItemsViewModel constructor(
    val libraryId: String,
    private val libraryObserver: LibraryObserver,
    private val refreshLibraryItemsUseCase: RefreshLibraryItems,
    private val refreshSeriesUseCase: RefreshSeries,
    private val refreshCollectionsUseCase: RefreshCollections,
    private val sourceRepository: SourceRepository,
    private val tokenStorage: TokenStorage,
    private val offlineAvailability: LibraryItemOfflineAvailability,
    private val connectivityObserver: ConnectivityObserver,
    private val toReadRepository: ToReadRepository,
    private val playlistsRepository: PlaylistsRepository,
    private val readaloudLinkRepository: ReadaloudLinkRepository,
    private val coverGridDensityStore: CoverGridDensityStore,
    private val libraryFilterPreferencesStore: LibraryFilterPreferencesStore,
    private val annotationStore: AnnotationStore,
    private val audiobookBookmarkStore: AudiobookBookmarkStore,
    private val annotationsLibraryRepository: AnnotationsLibraryRepository,
    private val dispatchers: DispatcherProvider,
    private val tabVisibilityCache: LibraryTabVisibilityCache,
    private val sourceAuthState: SourceAuthState,
) : ViewModel() {

    private val _activeSourceId = MutableStateFlow<String?>(null)
    private val _screenDimensionBucket = MutableStateFlow<ScreenDimensionBucket?>(null)

    val activeSource: StateFlow<Source?> = sourceRepository.observeAll()
        .flatMapLatest { sources ->
            if (sources.isEmpty()) return@flatMapLatest flowOf(null)
            combine(sources.map { source ->
                libraryObserver.observeLibraries(source.id).map { libs ->
                    source.takeIf { libs.any { it.id == libraryId } }
                }
            }) { results -> results.firstNotNullOfOrNull { it } }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    // The source owning this library when its stored token was rejected (401) and so needs the user
    // to sign in again — drives the library re-auth banner. Distinct from [isOffline]: an expired
    // token is a reachable server refusing a stale credential (ABS 3 invalidated legacy tokens), not
    // a down network. Null when this library's source is authenticated.
    val reauthSource: StateFlow<Source?> = combine(
        sourceAuthState.sourcesNeedingReauth,
        activeSource,
    ) { needing, active ->
        active?.takeIf { it.id in needing }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    // Synthetic key for the Home tab's independent zoom — uses a ":home" suffix that cannot
    // collide with real server-assigned library IDs (UUIDs / alphanumeric slugs).
    private val homeLibraryKey = "$libraryId:home"

    /** User's persisted pinch-to-zoom multiplier for the All Books grid (1.0 = defaults). */
    val coverGridScale: StateFlow<Float> = combine(_activeSourceId, _screenDimensionBucket) { sourceId, bucket ->
            if (sourceId != null && bucket != null) {
                coverGridDensityStore.scale(sourceId, libraryId, bucket)
            } else {
                coverGridDensityStore.scale
            }
        }
        .flatMapLatest { it }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 1f)

    /** User's persisted pinch-to-zoom multiplier for the Home tab cover grids (independent of [coverGridScale]). */
    val homeCoverGridScale: StateFlow<Float> = combine(_activeSourceId, _screenDimensionBucket) { sourceId, bucket ->
            if (sourceId != null && bucket != null) {
                coverGridDensityStore.scale(sourceId, homeLibraryKey, bucket)
            } else {
                coverGridDensityStore.scale
            }
        }
        .flatMapLatest { it }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 1f)

    private var coverScalePersistJob: Job? = null

    fun setCoverGridScale(value: Float) {
        // A pinch fires many events per gesture. Debounce the DataStore write so we
        // persist once the gesture settles instead of hammering it on every frame —
        // this also stops the persisted-scale flow from re-emitting mid-gesture and
        // clobbering the live scale the UI is being driven from.
        coverScalePersistJob?.cancel()
        coverScalePersistJob = viewModelScope.launch {
            delay(200)
            val sourceId = _activeSourceId.filterNotNull().first()
            val bucket = _screenDimensionBucket.value
            if (bucket != null) {
                coverGridDensityStore.setScale(sourceId, libraryId, bucket, value)
            } else {
                coverGridDensityStore.setScale(value)
            }
        }
    }

    private var homeCoverScalePersistJob: Job? = null

    fun setHomeCoverGridScale(value: Float) {
        homeCoverScalePersistJob?.cancel()
        homeCoverScalePersistJob = viewModelScope.launch {
            delay(200)
            val sourceId = _activeSourceId.filterNotNull().first()
            val bucket = _screenDimensionBucket.value
            if (bucket != null) {
                coverGridDensityStore.setScale(sourceId, homeLibraryKey, bucket, value)
            } else {
                coverGridDensityStore.setHomeScale(value)
            }
        }
    }

    fun setScreenDimensionBucket(bucket: ScreenDimensionBucket) {
        _screenDimensionBucket.value = bucket
    }

    val series: StateFlow<List<Series>> = libraryObserver.observeSeries(libraryId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val collections: StateFlow<List<Collection>> = libraryObserver.observeCollections(libraryId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * Up to 4 representative cover URLs per Collection, used by [CollectionCoverTile] for a 2×2
     * mosaic. Keyed off the collection-id list (not the full Collection objects) so renames or
     * other field changes on existing collections don't restart every member-items flow.
     */
    val collectionCoverUrls: StateFlow<Map<String, List<String>>> = collections
        .map { cols -> cols.map { it.id } }
        .distinctUntilChanged()
        .flatMapLatest { ids ->
            if (ids.isEmpty()) {
                flowOf(emptyMap())
            } else {
                combine(
                    ids.map { id ->
                        libraryObserver.observeCollectionItems(id).map { items ->
                            id to items.take(4).mapNotNull { it.coverUrl?.takeIf { url -> url.isNotBlank() } }
                        }
                    },
                ) { pairs -> pairs.toMap() }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    val ungroupedItems: StateFlow<List<LibraryItem>> = libraryObserver.observeUngroupedLibraryItems(libraryId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val inProgress: StateFlow<List<LibraryItem>> = libraryObserver.observeInProgressItems(libraryId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val finished: StateFlow<List<LibraryItem>> = libraryObserver.observeFinishedItems(libraryId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val recentlyAdded: StateFlow<List<LibraryItem>> = libraryObserver.observeRecentlyAddedItems(libraryId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val continueSeriesBase: StateFlow<List<LibraryItem>> = libraryObserver.observeContinueSeriesItems(libraryId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val allBooks: StateFlow<List<LibraryItem>> = libraryObserver.observeAllBooks(libraryId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val toReadItemIds: StateFlow<Set<String>> = toReadRepository.observeToReadItemIds(libraryId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    /**
     * Set of ABS Library Item ids in this library that have a Readaloud↔ABS link — drives the
     * small readaloud badge on each LibraryItemCard (ADR 0032: readalouds surface only on ABS
     * items).
     */
    val linkedItemIds: StateFlow<Set<String>> = readaloudLinkRepository.observeLinkedAbsItemIds()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    private val allItems: StateFlow<List<LibraryItem>> = libraryObserver.observeLibraryItems(libraryId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // An audiobooks-only library: every item is a listen-only Audiobook. Drives square covers across
    // every tile in the library — including Series / Collection / "+ N more" tiles that carry no
    // per-item audio signal of their own (ADR 0035). Also gates the Playlists tab (audiobook root
    // only, per the audiobook-playlists design).
    val isAudiobooksOnlyLibrary: StateFlow<Boolean> = allItems
        .map { items -> items.isNotEmpty() && items.all { it.isListenable && !it.isReadable } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    val coversAreSquare: StateFlow<Boolean> get() = isAudiobooksOnlyLibrary

    /** Playlists for this library, filtered by [PlaylistsRepository] to hide the reserved "To Read". */
    val playlists: StateFlow<List<CatalogPlaylist>> = playlistsRepository.observePlaylists(libraryId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // The search query survives config changes and book-detail round-trips because the ViewModel
    // instance outlives them. (Process-death restoration is not preserved — the shared, KMP-safe
    // VM does not depend on Android's SavedStateHandle; see the parity audit.)
    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    internal val _refreshFailed = MutableStateFlow(false)

    private val _isLoading = MutableStateFlow(true)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()
    private var refreshJob: Job? = null

    // The banner appears when the device has no network or when the last server refresh failed.
    // Eagerly started so _refreshFailed writes immediately propagate to isOffline.value without
    // waiting for a UI subscriber — required for the retry-poll loop (which reads _refreshFailed
    // directly) to observe consistent state, and for unit tests to assert the value synchronously.
    val isOffline: StateFlow<Boolean> = combine(
        connectivityObserver.isOnline,
        _refreshFailed,
    ) { online, refreshFailed ->
        !online || refreshFailed
    }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /**
     * Representative member cover per Series. The persisted `series.coverUrl` can point at a
     * source-specific series-thumbnail endpoint that was never cached; member item rows are the
     * same source of cover URLs used by the series-detail grid, so they survive stale series rows.
     * Offline mode prefers a locally-available member so the chosen URL is the one most likely to
     * already exist in Coil's disk cache.
     */
    val seriesCoverUrls: StateFlow<Map<String, String>> = series
        .map { rows -> rows.map { it.id } }
        .distinctUntilChanged()
        .flatMapLatest { ids ->
            if (ids.isEmpty()) {
                flowOf(emptyMap())
            } else {
                combine(
                    ids.map { id ->
                        combine(libraryObserver.observeSeriesItems(id), isOffline) { items, offline ->
                            id to representativeSeriesCoverUrl(items, offline)
                        }
                    },
                ) { pairs ->
                    pairs.mapNotNull { (id, coverUrl) -> coverUrl?.let { id to it } }.toMap()
                }
            }
        }
        // representativeSeriesCoverUrl runs isAvailableOffline over series members when offline —
        // filesystem stats that must not run on Main (see LibraryFilterEngine.projection).
        .flowOn(dispatchers.default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    private val _notStartedFilterActive = MutableStateFlow(false)
    val notStartedFilterActive: StateFlow<Boolean> = _notStartedFilterActive.asStateFlow()
    private var libraryFilterSourceId: String? = null

    fun toggleNotStartedFilter() {
        val active = !_notStartedFilterActive.value
        _notStartedFilterActive.value = active
        persistNotStartedFilter(active)
    }

    private val _librarySortMode = MutableStateFlow(LibrarySortMode.ADDED_DESC)
    val librarySortMode: StateFlow<LibrarySortMode> = _librarySortMode.asStateFlow()

    fun setLibrarySortMode(mode: LibrarySortMode) {
        _librarySortMode.value = mode
        persistLibrarySortMode(mode)
    }

    // Share the VM's already-stateIn'd source flows with the engine so we don't open a second
    // set of Room cursors for the same observe* calls. libraryObserver is still passed through
    // for the per-group offline filter, which needs to observe each series'/collection's items.
    private val filterEngine = LibraryFilterEngine(
        libraryObserver = libraryObserver,
        annotationStore = annotationStore,
        audiobookBookmarkStore = audiobookBookmarkStore,
        offlineAvailability = offlineAvailability,
        seriesSource = series,
        collectionsSource = collections,
        ungroupedSource = ungroupedItems,
        inProgressSource = inProgress,
        finishedSource = finished,
        recentlyAddedSource = recentlyAdded,
        continueSeriesSource = continueSeriesBase,
        allBooksSource = allBooks,
        allItemsSource = allItems,
        toReadIdsSource = toReadItemIds,
        isOffline = isOffline,
        searchQuery = searchQuery,
        notStartedFilterActive = _notStartedFilterActive,
        librarySortMode = _librarySortMode,
        computeDispatcher = dispatchers.default,
    )

    val projection: StateFlow<LibraryProjection> = filterEngine.projection
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LibraryProjection.Empty)

    // Books with at least one live highlight in THIS library — the same query the Annotations tab
    // content uses (AnnotationsListViewModel), so tab visibility can't disagree with what the tab
    // would render.
    private val annotatedBooksInLibrary: Flow<List<com.riffle.core.domain.AnnotatedBook>> =
        sourceRepository.observeAll()
            .map { servers -> servers.firstOrNull { it.isActive }?.id }
            .distinctUntilChanged()
            .flatMapLatest { sourceId ->
                if (sourceId == null) flowOf(emptyList())
                else annotationsLibraryRepository.observeAnnotatedBooks(sourceId, libraryId)
            }

    /**
     * Which optional Library tabs are visible. Home and All Books are unconditional; every other
     * tab is shown iff the exact list the tab would render is non-empty. Backed by the same
     * [LibraryProjection] the UI already reads (mapping stale To-Read IDs through the library's
     * items, applying the offline filter, etc.) plus the same annotated-books query
     * `AnnotationsListViewModel` renders — so tab visibility cannot disagree with what the tab
     * content would show.
     *
     * Null while the library hasn't loaded any items yet ([allItems] empty is treated as "not yet
     * settled") — Room's initial `emptyList()` tick from every projection sub-flow would otherwise
     * fire the tab-bar clamp before real data lands and wipe a `rememberSaveable`-restored tab.
     * When a cached value exists from a previous visit, it is returned during the unsettled window
     * so the tab bar renders immediately on reopen instead of flashing in from empty.
     */
    val tabVisibility: StateFlow<LibraryTabVisibility?> = combine(
        projection,
        annotatedBooksInLibrary,
        allItems,
        playlists,
        isAudiobooksOnlyLibrary,
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val p = values[0] as LibraryProjection
        @Suppress("UNCHECKED_CAST")
        val annotated = values[1] as List<com.riffle.core.domain.AnnotatedBook>
        @Suppress("UNCHECKED_CAST")
        val items = values[2] as List<LibraryItem>
        @Suppress("UNCHECKED_CAST")
        val pls = values[3] as List<CatalogPlaylist>
        val audiobookOnly = values[4] as Boolean
        if (items.isEmpty()) {
            tabVisibilityCache.get(libraryId)
        } else {
            LibraryTabVisibility(
                toRead = p.toRead.isNotEmpty(),
                series = p.series.isNotEmpty(),
                collections = p.collections.isNotEmpty(),
                annotations = annotated.isNotEmpty(),
                // ABS audiobook root only. The gate is (audiobook library) AND (at least one
                // non-reserved playlist) — the "To Read" filter lives inside PlaylistsRepository so
                // a lib whose only playlist is "To Read" correctly reports playlists=false here.
                playlists = audiobookOnly && pls.isNotEmpty(),
            )
        }
    }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    var authToken: String by mutableStateOf("")
        private set

    init {
        viewModelScope.launch {
            tabVisibility.filterNotNull().collect { tabVisibilityCache.put(libraryId, it) }
        }
        // Loading gate: unblocks the UI as soon as Room has cached content, or the network
        // refresh completes (for a genuinely empty first-open). Runs independently of the
        // prefs/token read below so the DataStore round-trip (~200ms) never blocks the spinner.
        val refreshJob = launchRefresh()
        viewModelScope.launch {
            val anyCachedData = merge(
                inProgress.filter { it.isNotEmpty() },
                finished.filter { it.isNotEmpty() },
                allBooks.filter { it.isNotEmpty() },
                series.filter { it.isNotEmpty() },
                collections.filter { it.isNotEmpty() },
            )
            val hasCached = withTimeoutOrNull(500L) { anyCachedData.first() } != null
            if (!hasCached) refreshJob.join()
            _isLoading.value = false
        }
        // Prefs/token read: applies saved sort mode and filter state. Runs in parallel with
        // the loading gate so a slow DataStore read doesn't delay the initial content render.
        viewModelScope.launch {
            val source = sourceRepository.getActive()
            if (source != null) {
                val tokenDeferred = async { tokenStorage.getToken(source.id) ?: "" }
                val prefsDeferred = async { libraryFilterPreferencesStore.preferences(source.id, libraryId).first() }
                authToken = tokenDeferred.await()
                libraryFilterSourceId = source.id
                _activeSourceId.value = source.id
                val prefs = prefsDeferred.await()
                _notStartedFilterActive.value = prefs.notStartedFilterActive
                _librarySortMode.value = prefs.sortModeName
                    ?.let { runCatching { LibrarySortMode.valueOf(it) }.getOrNull() }
                    ?: LibrarySortMode.ADDED_DESC
            }
        }
        // Auto-refresh whenever the device returns to online so cached data is refreshed
        // and the offline banner clears without requiring a manual lifecycle resume.
        viewModelScope.launch {
            connectivityObserver.isOnline.collectReconnects {
                launchRefresh(clearStaleFailureIfOnline = true).join()
            }
        }
        // While a refresh is failing AND the device is online (i.e. server unreachable on an
        // otherwise-healthy network), retry periodically so the banner clears on its own once
        // the server returns. We do NOT poll when the device itself is offline — the
        // on-reconnect listener above already triggers a refresh when connectivity returns —
        // and we do NOT poll in the healthy state, since stale data on screen is still
        // accurate until the user next interacts.
        viewModelScope.launch {
            combine(_refreshFailed, connectivityObserver.isOnline) { failed, online -> failed && online }
                .collectLatest { shouldPoll ->
                    if (shouldPoll) {
                        // Immediate retry covers cold-start transient failures (fast-fail
                        // "network unreachable" clears within milliseconds). Subsequent
                        // retries use the full interval for genuine server-down scenarios.
                        launchRefresh().join()
                        while (true) {
                            delay(FAILED_REFRESH_RETRY_INTERVAL_MS)
                            launchRefresh().join()
                        }
                    }
                }
        }
    }

    private fun persistNotStartedFilter(active: Boolean) {
        val sourceId = libraryFilterSourceId ?: return
        viewModelScope.launch {
            libraryFilterPreferencesStore.setNotStartedFilterActive(sourceId, libraryId, active)
        }
    }

    private fun persistLibrarySortMode(mode: LibrarySortMode) {
        val sourceId = libraryFilterSourceId ?: return
        viewModelScope.launch {
            libraryFilterPreferencesStore.setSortModeName(sourceId, libraryId, mode.name)
        }
    }

    fun onSearchQueryChange(query: String) {
        _searchQuery.value = query
    }

    /** Called from ON_RESUME. Refreshes so `_refreshFailed` clears the moment the library screen
     * returns to the foreground if the server is back. ConnectivityObserver self-heals its own
     * doze/wake drift on ProcessLifecycleOwner ON_START (see ConnectivityObserverImpl) — no
     * explicit poke needed here. */
    fun onScreenResumed() {
        launchRefresh(clearStaleFailureIfOnline = true)
    }

    fun refresh() {
        launchRefresh()
    }

    private fun launchRefresh(clearStaleFailureIfOnline: Boolean = false): Job {
        if (clearStaleFailureIfOnline && connectivityObserver.isOnline.value) {
            _refreshFailed.value = false
        }
        refreshJob?.takeIf { it.isActive }?.let { return it }
        val job = viewModelScope.launch { runRefresh() }
        refreshJob = job
        job.invokeOnCompletion {
            if (refreshJob === job) {
                refreshJob = null
            }
        }
        return job
    }

    private suspend fun runRefresh() {
        try {
            coroutineScope {
                // Each dependency is guarded so a genuine throw from one is captured as a failed
                // Result instead of cancelling its siblings inside this coroutineScope. Without the
                // guard, a thrown dependency cancels the scope and a sibling `await()` can surface a
                // CancellationException that the outer catch below rethrows — silently swallowing the
                // failure so the offline banner never appears (platform-dependent race; see
                // LibraryItemsViewModelRefreshCrashTest). Cooperative cancellation still propagates.
                val itemsDeferred = async { guardedRefresh { refreshLibraryItemsUseCase(libraryId) } }
                val seriesDeferred = async { guardedRefresh { refreshSeriesUseCase(libraryId) } }
                val collectionsDeferred = async { guardedRefresh { refreshCollectionsUseCase(libraryId) } }
                // ToRead / Playlists refresh runs alongside. A soft failure (a `false` return) must
                // NOT flip the offline banner; only a genuine throw counts as a refresh failure.
                val toReadDeferred = async { guardedRefresh { toReadRepository.refresh(libraryId) } }
                val playlistsDeferred = async { guardedRefresh { playlistsRepository.refresh(libraryId) } }
                val coreResults = listOf(itemsDeferred.await(), seriesDeferred.await(), collectionsDeferred.await())
                val secondaryResults = listOf(toReadDeferred.await(), playlistsDeferred.await())
                val anyThrew = (coreResults + secondaryResults).any { it.isFailure }
                val anyNetworkError = coreResults.any { it.getOrNull() is LibraryRefreshResult.NetworkError }
                _refreshFailed.value = anyThrew || anyNetworkError
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            _refreshFailed.value = true
        }
    }

    /**
     * Runs [block], capturing a genuine failure as [Result.failure] while letting cooperative
     * cancellation propagate (never swallow a [CancellationException]).
     */
    private suspend fun <T> guardedRefresh(block: suspend () -> T): Result<T> =
        try {
            Result.success(block())
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            Result.failure(e)
        }

    private fun representativeSeriesCoverUrl(
        items: List<LibraryItem>,
        offline: Boolean,
    ): String? {
        val preferred = if (offline) {
            items.filter { offlineAvailability.isAvailableOffline(it) }
        } else {
            items
        }
        return firstNonBlankCoverUrl(preferred) ?: firstNonBlankCoverUrl(items)
    }

    private companion object {
        const val FAILED_REFRESH_RETRY_INTERVAL_MS = 10_000L
    }
}

private fun firstNonBlankCoverUrl(items: List<LibraryItem>): String? =
    items.firstNotNullOfOrNull { it.coverUrl?.takeIf { url -> url.isNotBlank() } }
