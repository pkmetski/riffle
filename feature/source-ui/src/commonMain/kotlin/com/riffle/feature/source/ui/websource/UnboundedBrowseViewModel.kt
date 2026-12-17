package com.riffle.feature.source.ui.websource

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.riffle.core.catalog.CatalogFacet
import com.riffle.core.catalog.CatalogItem
import com.riffle.core.catalog.CatalogRegistry
import com.riffle.core.catalog.FacetSelection
import com.riffle.core.catalog.FacetedSearchCapability
import com.riffle.core.data.websource.WebSourceItemGate
import com.riffle.core.data.websource.WebSourceLibraryItemUpserter
import com.riffle.core.domain.ConnectivityObserver
import com.riffle.core.domain.CoverGridDensityStore
import com.riffle.core.domain.DispatcherProvider
import com.riffle.core.domain.LibraryFilterPreferencesStore
import com.riffle.core.domain.LibraryObserver
import com.riffle.core.domain.SourceRepository
import com.riffle.core.models.ScreenDimensionBucket
import com.riffle.core.models.SourceType
import com.riffle.feature.source.websource.NORM_KEY_SEP
import com.riffle.feature.source.websource.OwnedItemIndex
import com.riffle.feature.source.websource.buildOwnedItemIndex
import com.riffle.feature.source.websource.buildProgressByNormKey
import com.riffle.feature.source.websource.normalizeTitle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Shared ViewModel base for the browse screens of every unbounded web source (Chitanka,
 * Gutenberg, and every future `SourceType.isUnboundedCatalog == true` source). Wraps the
 * facet/query/pagination state machine that both `ChitankaBrowseViewModel` and
 * `GutenbergBrowseViewModel` shared before ADR 0053 Phase 5.
 *
 * Adding a new unbounded source is a ~10-line subclass:
 *
 * ```kotlin
 * class FooBrowseViewModel constructor(
 *     savedStateHandle: SavedStateHandle,
 *     sourceRepository: SourceRepository,
 *     catalogRegistry: CatalogRegistry,
 *     libraryItemUpserter: WebSourceLibraryItemUpserter,
 *     webSourceItemGate: WebSourceItemGate,
 *     coverGridDensityStore: CoverGridDensityStore,
 * ) : UnboundedBrowseViewModel(
 *     savedStateHandle, sourceRepository, catalogRegistry, libraryItemUpserter,
 *     webSourceItemGate, coverGridDensityStore,
 *     sourceType = SourceType.FOO,
 *     defaultRootId = FooCatalog.ROOT_BOOKS,
 *     pageSize = 40,
 *     friendlyError = ::fooFriendlyErrorMessage,
 * )
 * ```
 *
 * The subclass carries only its `SourceType` guard and its tuning: the `defaultRootId` used when
 * SavedStateHandle has no `libraryId`, the network page size, and the source-specific
 * error-copy mapper (`"Couldn't reach chitanka.info"` vs `"Couldn't reach gutendex.com"`).
 */
abstract class UnboundedBrowseViewModel(
    private val savedStateHandle: SavedStateHandle,
    private val sourceRepository: SourceRepository,
    private val catalogRegistry: CatalogRegistry,
    private val libraryItemUpserter: WebSourceLibraryItemUpserter,
    private val webSourceItemGate: WebSourceItemGate,
    private val coverGridDensityStore: CoverGridDensityStore,
    private val libraryFilterPreferencesStore: LibraryFilterPreferencesStore,
    private val libraryObserver: LibraryObserver,
    private val connectivityObserver: ConnectivityObserver,
    private val sourceType: SourceType,
    defaultRootId: String,
    private val pageSize: Int,
    private val friendlyError: (Throwable) -> String,
    /**
     * Delay between a facet-chip tap and firing the network fetch. Rapid taps within the window
     * coalesce into a single request, so cycling through chips doesn't saturate the source's
     * per-host HTTP connection budget (e.g. Cloudflare's 5-per-host cap in front of Gutendex).
     * Default 250 ms; subclasses override if their source doesn't share the constraint.
     */
    private val facetDebounceMs: Long = 250L,
    /** Off-Main dispatcher for ownership/progress index builds and the filtered-items combine. */
    private val dispatchers: DispatcherProvider,
) : ViewModel() {

    val isOffline: StateFlow<Boolean> = connectivityObserver.isOnline
        .map { !it }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    // The unbounded browse route uses the Riffle `libraryId` as the Catalog `rootId` — each of
    // the source's Riffle "libraries" (e.g. Chitanka's Books + Audiobooks) maps 1:1 to a Catalog
    // root. Reading the route arg as `libraryId` keeps this SavedStateHandle compatible with
    // AnnotationsListViewModel (which looks for a `libraryId` key) when we embed it in the
    // source screen's Annotations tab.
    val rootId: String = savedStateHandle.get<String>(ROUTE_ARG_LIBRARY_ID) ?: defaultRootId

    private val screenDimensionBucketState = MutableStateFlow<ScreenDimensionBucket?>(null)

    private val activeSourceId: StateFlow<String?> = sourceRepository.observeAll()
        .map { sources -> sources.firstOrNull { it.type == sourceType }?.id }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    // Synthetic key for the Home tab's independent zoom — mirrors LibraryItemsViewModel's ":home" suffix.
    private val homeRootKey = "$rootId:home"

    /** Per-source per-device cover density for the browse/catalog tab. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val coverGridScale: StateFlow<Float> = combine(activeSourceId, screenDimensionBucketState) { sourceId, bucket ->
        if (sourceId != null && bucket != null) {
            coverGridDensityStore.scale(sourceId, rootId, bucket)
        } else {
            coverGridDensityStore.scale
        }
    }
        .flatMapLatest { it }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 1f)

    /** Per-source per-device cover density for the Home tab — independent of [coverGridScale]. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val homeCoverGridScale: StateFlow<Float> = combine(activeSourceId, screenDimensionBucketState) { sourceId, bucket ->
        if (sourceId != null && bucket != null) {
            coverGridDensityStore.scale(sourceId, homeRootKey, bucket)
        } else {
            coverGridDensityStore.homeScale
        }
    }
        .flatMapLatest { it }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 1f)

    fun setScreenDimensionBucket(bucket: ScreenDimensionBucket) {
        screenDimensionBucketState.value = bucket
    }

    private var coverScalePersistJob: Job? = null

    fun setCoverGridScale(value: Float) {
        coverScalePersistJob?.cancel()
        coverScalePersistJob = viewModelScope.launch {
            delay(200)
            val sourceId = activeSourceId.filterNotNull().first()
            val bucket = screenDimensionBucketState.value
            if (bucket != null) {
                coverGridDensityStore.setScale(sourceId, rootId, bucket, value)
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
            val sourceId = activeSourceId.filterNotNull().first()
            val bucket = screenDimensionBucketState.value
            if (bucket != null) {
                coverGridDensityStore.setScale(sourceId, homeRootKey, bucket, value)
            } else {
                coverGridDensityStore.setHomeScale(value)
            }
        }
    }

    /**
     * Emitted once the tapped [CatalogItem] has been upserted into `library_items` and the
     * standard item-detail screen can safely resolve it via `LibraryObserver.getItem`. The
     * screen collects this and routes to `library_item_detail/{id}` (see MainScreen).
     */
    data class OpenDetailEvent(val itemId: String)

    private val _openDetailEvents = MutableSharedFlow<OpenDetailEvent>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val openDetailEvents: SharedFlow<OpenDetailEvent> = _openDetailEvents.asSharedFlow()

    private val _facets = MutableStateFlow<List<CatalogFacet>>(emptyList())
    val facets: StateFlow<List<CatalogFacet>> = _facets.asStateFlow()

    private val _selectedFacet = MutableStateFlow<String?>(savedStateHandle["facetKey"])
    val selectedFacet: StateFlow<String?> = _selectedFacet.asStateFlow()
    private var libraryFilterSourceId: String? = null

    private val _items = MutableStateFlow<List<CatalogItem>>(emptyList())
    val items: StateFlow<List<CatalogItem>> = _items.asStateFlow()

    // Catalog items are only meaningful when online — hide them while offline so the Library tab
    // doesn't show a stale list of items the user can't actually open without a network connection.
    private val onlineItems: StateFlow<List<CatalogItem>> =
        combine(_items, connectivityObserver.isOnline) { items, online ->
            if (online) items else emptyList()
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _notStartedFilterActive = MutableStateFlow(false)
    val notStartedFilterActive: StateFlow<Boolean> = _notStartedFilterActive.asStateFlow()

    fun toggleNotStartedFilter() {
        val active = !_notStartedFilterActive.value
        _notStartedFilterActive.value = active
        persistNotStartedFilter(active)
    }

    private val _unownedFilterActive = MutableStateFlow(false)
    val unownedFilterActive: StateFlow<Boolean> = _unownedFilterActive.asStateFlow()

    fun toggleUnownedFilter() {
        val active = !_unownedFilterActive.value
        _unownedFilterActive.value = active
        persistUnownedFilter(active)
    }

    /** True when at least one non-web source (e.g. ABS) is configured. Controls chip visibility. */
    val hasServerSources: StateFlow<Boolean> =
        sourceRepository.observeAll()
            .map { sources -> sources.any { !it.type.isWebSource } }
            .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    // Ownership index built from all configured server-source libraries. Used by the "Unowned"
    // filter to exclude items the user already has on their ABS/Komga server.
    //
    // Gated on _unownedFilterActive: when the filter is off, the index is empty and no DB query
    // is issued. This avoids loading thousands of library items and running buildOwnedItemIndex()
    // on every VM creation regardless of whether the user ever uses the filter.
    @OptIn(ExperimentalCoroutinesApi::class)
    private val ownedItemIndex: StateFlow<OwnedItemIndex> =
        _unownedFilterActive
            .flatMapLatest { active ->
                if (!active) return@flatMapLatest flowOf(buildOwnedItemIndex(emptyList()))
                sourceRepository.observeAll()
                    .map { sources -> sources.filter { !it.type.isWebSource }.map { it.id } }
                    .flatMapLatest { serverSourceIds ->
                        if (serverSourceIds.isEmpty()) {
                            flowOf(buildOwnedItemIndex(emptyList()))
                        } else {
                            val perSourceFlows = serverSourceIds.map { sourceId ->
                                libraryObserver.observeAllItemsForSource(sourceId)
                            }
                            combine(perSourceFlows) { arrays -> buildOwnedItemIndex(arrays.flatMap { it }) }
                        }
                    }
            }
            .flowOn(dispatchers.default)
            .stateIn(viewModelScope, SharingStarted.Eagerly, buildOwnedItemIndex(emptyList()))

    // Local progress for Room-backed web-source items. Items absent from Room have no progress
    // and are treated as not-started by the filter.
    private val localReadingProgressByItemId: StateFlow<Map<String, Float>> =
        libraryObserver.observeAllBooks(rootId)
            .map { books -> books.associate { it.id to it.readingProgress } }
            .flowOn(dispatchers.default)
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    // Progress from server-source items (e.g. ABS), keyed by normalised title+author. Used as a
    // fallback when the Chitanka item has no local progress — covers items the user uploaded to ABS
    // via the in-app import or an external script and then listened to entirely on the server side.
    // Loaded eagerly (not gated on _unownedFilterActive) because the progress indicator must appear
    // regardless of whether the Unowned filter is on. buildProgressByNormKey() is much lighter than
    // buildOwnedItemIndex() — it only filters items with progress > 0 — so the per-item regex work
    // is still pushed off Main via flowOn.
    @OptIn(ExperimentalCoroutinesApi::class)
    private val serverSourceProgressByNormKey: StateFlow<Map<String, Float>> =
        sourceRepository.observeAll()
            .map { sources -> sources.filter { !it.type.isWebSource }.map { it.id } }
            .flatMapLatest { serverSourceIds ->
                if (serverSourceIds.isEmpty()) {
                    flowOf(emptyMap())
                } else {
                    val perSourceFlows = serverSourceIds.map { sourceId ->
                        libraryObserver.observeAllItemsForSource(sourceId)
                    }
                    combine(perSourceFlows) { arrays -> buildProgressByNormKey(arrays.flatMap { it }) }
                }
            }
            .flowOn(dispatchers.default)
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    // Merged progress lookup — local Chitanka progress by item id (primary source, highest
    // fidelity), falling back to server-source progress keyed by normalised title+author. Combining
    // both into one StateFlow keeps the filteredItems combine at 5 parameters (the typed overload
    // limit for kotlinx.coroutines combine).
    private data class ProgressLookup(
        val byItemId: Map<String, Float>,
        val byNormKey: Map<String, Float>,
    ) {
        fun progressFor(item: CatalogItem): Float? {
            val local = byItemId[item.id]
            if (local != null) return local
            if (byNormKey.isEmpty()) return null
            val normTitle = normalizeTitle(item.title)
            val normAuthor = normalizeTitle(item.author)
            return byNormKey["$normTitle$NORM_KEY_SEP$normAuthor"] ?: byNormKey[normTitle]
        }
    }

    private val progressLookup: StateFlow<ProgressLookup> =
        combine(localReadingProgressByItemId, serverSourceProgressByNormKey) { local, server ->
            ProgressLookup(local, server)
        }.stateIn(viewModelScope, SharingStarted.Eagerly, ProgressLookup(emptyMap(), emptyMap()))

    val filteredItems: StateFlow<List<CatalogItem>> =
        combine(
            onlineItems,
            progressLookup,
            _notStartedFilterActive,
            ownedItemIndex,
            _unownedFilterActive,
        ) { catalog, progress, notStartedActive, index, unownedActive ->
            catalog
                .map { item ->
                    val p = progress.progressFor(item)
                    if (p != null) item.copy(readingProgress = p) else item
                }
                .filter { item -> !notStartedActive || (item.readingProgress ?: 0f) <= 0f }
                .filter { item -> !unownedActive || !index.isOwned(item) }
        }
            .flowOn(dispatchers.default)
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> =
        combine(_isLoading, connectivityObserver.isOnline) { loading, online -> loading && online }
            .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private val _error = MutableStateFlow<String?>(null)

    // Suppress the network error while offline — the banner already explains the situation and
    // a red "You appear to be offline" message below it is redundant noise.
    val error: StateFlow<String?> =
        combine(_error, connectivityObserver.isOnline) { err, online -> if (online) err else null }
            .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    /**
     * True while a next-page fetch is in flight. Distinct from [isLoading] (whole-list refresh)
     * so the UI can show a small footer spinner without pulling the whole grid into a loading
     * state.
     */
    private val _isPaging = MutableStateFlow(false)
    val isPaging: StateFlow<Boolean> = _isPaging.asStateFlow()

    /**
     * False once a page came back with fewer items than [pageSize] — the catalogue is exhausted
     * for the current (facet, query, rootId) tuple. The grid stops calling [loadMore] to avoid
     * hammering the server with empty pages.
     */
    private val _hasMore = MutableStateFlow(true)
    val hasMore: StateFlow<Boolean> = _hasMore.asStateFlow()

    private var currentPage = 0
    private var searchDebounceJob: Job? = null
    private var facetDebounceJob: Job? = null
    private var refreshJob: Job? = null
    private var loadMoreJob: Job? = null

    init {
        viewModelScope.launch {
            launch { loadFacets() }
            val source = sourceRepository.getActive()?.takeIf { it.type == sourceType }
            if (source != null) {
                libraryFilterSourceId = source.id
                val prefs = libraryFilterPreferencesStore.preferences(source.id, rootId).first()
                _selectedFacet.value = prefs.selectedFacetKey
                savedStateHandle["facetKey"] = prefs.selectedFacetKey
                _notStartedFilterActive.value = prefs.notStartedFilterActive
                _unownedFilterActive.value = prefs.unownedFilterActive
            }
            refresh()
        }
    }

    private suspend fun activeCatalog() =
        sourceRepository.getActive()
            ?.takeIf { it.type == sourceType }
            ?.let { catalogRegistry.forSource(it) }

    private suspend fun loadFacets() {
        val catalog = activeCatalog() ?: return
        _facets.value = runCatching { catalog.listFacets(rootId) }.getOrElse { emptyList() }
    }

    fun selectFacet(key: String?) {
        _selectedFacet.value = key
        savedStateHandle["facetKey"] = key
        persistSelectedFacet(key)
        facetDebounceJob?.cancel()
        facetDebounceJob = viewModelScope.launch {
            delay(facetDebounceMs)
            refresh()
        }
    }

    private fun persistSelectedFacet(key: String?) {
        val sourceId = libraryFilterSourceId ?: return
        viewModelScope.launch {
            libraryFilterPreferencesStore.setSelectedFacetKey(sourceId, rootId, key)
        }
    }

    private fun persistNotStartedFilter(active: Boolean) {
        val sourceId = libraryFilterSourceId ?: return
        viewModelScope.launch {
            libraryFilterPreferencesStore.setNotStartedFilterActive(sourceId, rootId, active)
        }
    }

    private fun persistUnownedFilter(active: Boolean) {
        val sourceId = libraryFilterSourceId ?: return
        viewModelScope.launch {
            libraryFilterPreferencesStore.setUnownedFilterActive(sourceId, rootId, active)
        }
    }

    fun onQueryChange(q: String) {
        _query.value = q
        searchDebounceJob?.cancel()
        searchDebounceJob = viewModelScope.launch {
            delay(300)
            refresh()
        }
    }

    // Seeds _query synchronously (called from remember{}); init coroutine's refresh() runs after.
    fun setInitialQuery(q: String) {
        _query.value = q
    }

    fun refresh() {
        // Cancel any in-flight refresh before starting a new one. Without this a slow response
        // from a previous facet/query can arrive after a newer one and overwrite _items with
        // stale results (chip strip shows B, grid shows A's late-arriving items).
        refreshJob?.cancel()
        loadMoreJob?.cancel()
        // Reset pagination cursor on refresh so the next loadMore starts from page 1 rather
        // than whatever the previous (facet, query) tuple was at.
        currentPage = 0
        _hasMore.value = true
        refreshJob = viewModelScope.launch { refreshOnce() }
    }

    /**
     * Fetch the next page and append. No-op when a whole-list refresh is still in flight, when
     * a previous loadMore hasn't finished yet, or when [hasMore] has already been flipped to
     * false (last page returned short). The grid drives this on end-of-list scroll.
     */
    fun loadMore() {
        if (refreshJob?.isActive == true) return
        if (loadMoreJob?.isActive == true) return
        if (!_hasMore.value) return
        if (_items.value.isEmpty()) return // nothing to append to — a real refresh handles page 1
        loadMoreJob = viewModelScope.launch { loadMoreOnce() }
    }

    /**
     * Open the tapped item's detail. Routes through [WebSourceItemGate] which enforces the
     * ADR-0052 caching policy. See ChitankaBrowseViewModel's inline comment on `openDetail` for
     * the state-machine notes — same behaviour for every unbounded source.
     */
    fun openDetail(item: CatalogItem) {
        viewModelScope.launch {
            val source = sourceRepository.getActive()
                ?.takeIf { it.type == sourceType }
                ?: return@launch
            val catalog = activeCatalog()
            if (catalog != null) {
                webSourceItemGate.openItem(
                    sourceId = source.id,
                    listing = item,
                    catalog = catalog,
                )
            } else {
                // CatalogRegistry couldn't build a catalog for the active source — should never
                // happen in practice, but if it does, at least keep tap → detail navigable.
                libraryItemUpserter.upsert(source.id, item)
            }
            _openDetailEvents.emit(OpenDetailEvent(itemId = item.id))
        }
    }

    private suspend fun fetchSearchPage(
        catalog: com.riffle.core.catalog.Catalog,
        query: String,
        serverPage: Int,
    ): List<CatalogItem> {
        val facet = _selectedFacet.value?.let { FacetSelection(it) }
        return if (catalog is FacetedSearchCapability) {
            catalog.search(rootId = rootId, query = query, page = serverPage, pageSize = pageSize, facet = facet)
        } else {
            catalog.search(rootId = rootId, query = query, page = serverPage, pageSize = pageSize)
        }
    }

    private suspend fun refreshOnce() {
        val catalog = activeCatalog() ?: return
        _isLoading.value = true
        _error.value = null
        try {
            val q = _query.value.trim()
            if (q.isNotEmpty()) {
                val page = accumulateFilteredSearchPage(
                    query = q,
                    pageSize = pageSize,
                    startPage = 0,
                    excludeIds = emptySet(),
                ) { serverPage -> fetchSearchPage(catalog, q, serverPage) }
                _items.value = page.items
                currentPage = page.lastServerPage
                _hasMore.value = page.hasMore
            } else {
                val facet = _selectedFacet.value?.let { FacetSelection(it) }
                val result = catalog.browse(rootId = rootId, page = 0, pageSize = pageSize, facet = facet)
                _items.value = result
                currentPage = 0
                // A short first page IS the last page — nothing left to fetch. Flip hasMore so the
                // grid stops calling loadMore.
                _hasMore.value = result.size >= pageSize
            }
        } catch (ce: CancellationException) {
            // The successor refresh() cancelled us mid-fetch — leave state alone so the
            // predecessor's coroutine doesn't clobber the newer one's _items/_error/_hasMore
            // as we unwind. Rethrow so structured concurrency treats the cancel as such.
            throw ce
        } catch (t: Throwable) {
            _error.value = friendlyError(t)
            _items.value = emptyList()
            _hasMore.value = false
        } finally {
            _isLoading.value = false
        }
    }

    private suspend fun loadMoreOnce() {
        val catalog = activeCatalog() ?: return
        _isPaging.value = true
        try {
            val nextPage = currentPage + 1
            val q = _query.value.trim()
            if (q.isNotEmpty()) {
                val existingIds = _items.value.mapTo(HashSet()) { it.id }
                val page = accumulateFilteredSearchPage(
                    query = q,
                    pageSize = pageSize,
                    startPage = nextPage,
                    excludeIds = existingIds,
                ) { serverPage -> fetchSearchPage(catalog, q, serverPage) }
                if (page.items.isNotEmpty()) {
                    _items.value = _items.value + page.items
                }
                currentPage = page.lastServerPage
                _hasMore.value = page.hasMore
                return
            }
            val facet = _selectedFacet.value?.let { FacetSelection(it) }
            val next = catalog.browse(rootId = rootId, page = nextPage, pageSize = pageSize, facet = facet)
            if (next.isEmpty()) {
                _hasMore.value = false
                return
            }
            // De-dup on id in case the catalogue returned overlapping pages (some sources'
            // paged views occasionally repeat the tail of the previous page).
            val existingIds = _items.value.mapTo(HashSet()) { it.id }
            val appended = next.filter { it.id !in existingIds }
            if (appended.isNotEmpty()) {
                _items.value = _items.value + appended
            }
            currentPage = nextPage
            _hasMore.value = next.size >= pageSize
        } catch (ce: CancellationException) {
            // See refreshOnce — don't let a cancelled loadMore overwrite hasMore/currentPage.
            throw ce
        } catch (_: Throwable) {
            // A pagination failure isn't fatal — the user still sees the pages already loaded.
            // Leave hasMore true so a subsequent scroll retries the same page.
        } finally {
            _isPaging.value = false
        }
    }

    companion object {
        /**
         * SavedStateHandle key the Catalog rootId arrives under.
         *
         * Android's nav route names it `libraryId`; iOS's Koin factory packs the drawer-selected
         * library under the same key (`Koin.kt`'s `browseSavedStateHandle`). Named so neither
         * host can drift onto a different literal and silently browse [defaultRootId] instead of
         * the library the user tapped.
         */
        const val ROUTE_ARG_LIBRARY_ID = "libraryId"
    }
}
