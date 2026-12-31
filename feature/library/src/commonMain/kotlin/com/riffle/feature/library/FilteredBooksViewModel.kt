package com.riffle.feature.library

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.riffle.core.domain.LibraryItemOfflineAvailability
import com.riffle.core.domain.LibraryObserver
import com.riffle.core.domain.ReadaloudLinkRepository
import com.riffle.core.domain.SourceReachabilityObserver
import com.riffle.core.domain.SourceRepository
import com.riffle.core.domain.TokenStorage
import com.riffle.core.models.LibraryItem
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class)
class FilteredBooksViewModel constructor(
    savedStateHandle: SavedStateHandle,
    private val libraryObserver: LibraryObserver,
    private val sourceRepository: SourceRepository,
    private val tokenStorage: TokenStorage,
    private val offlineAvailability: LibraryItemOfflineAvailability,
    private val reachabilityObserver: SourceReachabilityObserver,
    readaloudLinkRepository: ReadaloudLinkRepository,
) : ViewModel() {

    private val libraryId: String = savedStateHandle.get<String>(ROUTE_ARG_LIBRARY_ID) ?: ""
    private val sourceId: String = savedStateHandle.get<String>(ROUTE_ARG_SOURCE_ID) ?: ""
    val facetType: FacetType = runCatching {
        FacetType.valueOf(savedStateHandle.get<String>(ROUTE_ARG_FACET_TYPE) ?: "")
    }.getOrDefault(FacetType.AUTHOR)
    val facetValue: String = (savedStateHandle.get<String>(ROUTE_ARG_FACET_VALUE) ?: "").urlDecode()

    // "Offline" = the source owning these facet items is unreachable (server down / captive
    // portal), folded with device transport by the observer. Blank sourceId (legacy single-source
    // entry) falls back to the active source.
    private val sourceReachable: Flow<Boolean> =
        if (sourceId.isNotBlank()) {
            reachabilityObserver.isReachable(sourceId)
        } else {
            sourceRepository.observeAll()
                .map { sources -> sources.firstOrNull { it.isActive }?.id }
                .distinctUntilChanged()
                .flatMapLatest { id -> if (id == null) flowOf(true) else reachabilityObserver.isReachable(id) }
        }

    val isOffline: StateFlow<Boolean> = sourceReachable
        .map { !it }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    private val facetItems: Flow<List<LibraryItem>> =
        if (sourceId.isBlank()) {
            libraryObserver.observeLibraryItems(libraryId)
        } else {
            libraryObserver.observeLibraryItemsForSource(sourceId, libraryId)
        }

    val items: StateFlow<List<LibraryItem>> = combine(
        facetItems,
        readaloudLinkRepository.observeLinkedAbsItemIds(),
        sourceReachable,
    ) { all, linkedIds, reachable ->
        val matched = all.filter { facetMatches(it, facetType, facetValue, linkedIds) }
        if (!reachable) matched.filter { offlineAvailability.isAvailableOffline(it) } else matched
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    var authToken: String by mutableStateOf("")
        private set

    init {
        viewModelScope.launch {
            // Covers in the grid belong to the facet's own Source (the tapped item's), which in the
            // aggregated Riffle view is usually not the active Source — so the token must be that
            // Source's, not the active one's, or cross-Source cover requests 401. Blank sourceId
            // (legacy single-Source entry) falls back to the active Source.
            val tokenSourceId = sourceId.ifBlank { sourceRepository.getActive()?.id ?: "" }
            if (tokenSourceId.isNotBlank()) {
                authToken = tokenStorage.getToken(tokenSourceId) ?: ""
            }
        }
    }

    companion object {
        // The SavedStateHandle keys, owned by the ViewModel so Android's
        // `filtered_books/{libraryId}/{sourceId}/{facetType}/{facetValue}` route and the handle the iOS Koin
        // factory fabricates cannot drift — the same arrangement as
        // UnboundedBrowseViewModel.ROUTE_ARG_LIBRARY_ID.
        const val ROUTE_ARG_LIBRARY_ID: String = "libraryId"
        const val ROUTE_ARG_SOURCE_ID: String = "sourceId"
        const val ROUTE_ARG_FACET_TYPE: String = "facetType"
        const val ROUTE_ARG_FACET_VALUE: String = "facetValue"
    }
}
