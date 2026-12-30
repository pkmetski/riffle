package com.riffle.feature.library

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.riffle.core.domain.ConnectivityObserver
import com.riffle.core.domain.LibraryItemOfflineAvailability
import com.riffle.core.domain.LibraryObserver
import com.riffle.core.domain.LibraryRefreshResult
import com.riffle.core.domain.SourceRepository
import com.riffle.core.domain.TokenStorage
import com.riffle.core.domain.usecase.RefreshSeries
import com.riffle.core.models.LibraryItem
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SeriesDetailViewModel constructor(
    val seriesId: String,
    private val libraryId: String,
    private val sourceId: String = "",
    private val libraryObserver: LibraryObserver,
    private val refreshSeriesUseCase: RefreshSeries,
    private val sourceRepository: SourceRepository,
    private val tokenStorage: TokenStorage,
    private val offlineAvailability: LibraryItemOfflineAvailability,
    private val connectivityObserver: ConnectivityObserver,
) : ViewModel() {

    private val allItems: StateFlow<List<LibraryItem>> =
        if (sourceId.isBlank()) {
            libraryObserver.observeSeriesItems(seriesId)
        } else {
            libraryObserver.observeSeriesItemsForSource(sourceId, seriesId)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // The refresher pulls only the ACTIVE Source's series. In the aggregated Riffle view the tapped
    // series usually belongs to a non-active Source it cannot fetch, so refreshing there would hit
    // the wrong backend and flip the grid offline — re-hiding the cached cross-Source items. Confine
    // refresh (and its offline-marking) to the active-Source path; cross-Source series render from
    // the local cache the aggregated view already populated. Blank sourceId = legacy active-Source entry.
    private var refreshAllowed: Boolean = sourceId.isBlank()

    private val _refreshFailed = MutableStateFlow(false)

    val isOffline: StateFlow<Boolean> = combine(
        connectivityObserver.isOnline,
        _refreshFailed,
    ) { online, refreshFailed ->
        !online || refreshFailed
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    val items: StateFlow<List<LibraryItem>> = combine(allItems, isOffline) { items, offline ->
        if (offline) items.filter { offlineAvailability.isAvailableOffline(it) } else items
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    var authToken: String by mutableStateOf("")
        private set

    init {
        viewModelScope.launch {
            val activeSourceId = sourceRepository.getActive()?.id
            refreshAllowed = sourceId.isBlank() || sourceId == activeSourceId
            // Covers in the grid belong to the series' own Source (the tapped item's), which in the
            // aggregated Riffle view is usually not the active Source — so the token must be that
            // Source's, or cross-Source cover requests 401. Blank sourceId falls back to the active Source.
            val tokenSourceId = sourceId.ifBlank { activeSourceId ?: "" }
            if (tokenSourceId.isNotBlank()) {
                authToken = tokenStorage.getToken(tokenSourceId) ?: ""
            }
            if (refreshAllowed) refresh()
        }
        viewModelScope.launch {
            connectivityObserver.isOnline
                .drop(1)
                .filter { it }
                .collect { if (refreshAllowed) refresh() }
        }
        viewModelScope.launch {
            combine(_refreshFailed, connectivityObserver.isOnline) { failed, online -> failed && online }
                .collectLatest { shouldPoll ->
                    if (shouldPoll) {
                        while (true) {
                            delay(FAILED_REFRESH_RETRY_INTERVAL_MS)
                            runRefresh()
                        }
                    }
                }
        }
    }

    fun refresh() {
        viewModelScope.launch { runRefresh() }
    }

    private suspend fun runRefresh() {
        _refreshFailed.value = refreshSeriesUseCase(libraryId) is LibraryRefreshResult.NetworkError
    }

    private companion object {
        const val FAILED_REFRESH_RETRY_INTERVAL_MS = 10_000L
    }
}
