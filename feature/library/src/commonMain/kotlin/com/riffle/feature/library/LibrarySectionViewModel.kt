package com.riffle.feature.library

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.riffle.core.domain.ConnectivityObserver
import com.riffle.core.domain.DispatcherProvider
import com.riffle.core.domain.LibraryItemOfflineAvailability
import com.riffle.core.domain.LibraryObserver
import com.riffle.core.domain.SourceRepository
import com.riffle.core.domain.TokenStorage
import com.riffle.core.models.LibraryItem
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class LibrarySectionViewModel constructor(
    private val libraryId: String,
    private val sectionType: LibrarySectionType,
    libraryObserver: LibraryObserver,
    sourceRepository: SourceRepository,
    tokenStorage: TokenStorage,
    private val offlineAvailability: LibraryItemOfflineAvailability,
    connectivityObserver: ConnectivityObserver,
    dispatchers: DispatcherProvider,
) : ViewModel() {

    val isOffline: StateFlow<Boolean> = connectivityObserver.isOnline
        .map { !it }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    // The expanded "See all" screen must hide items unavailable offline just like the collapsed
    // shelf's offline projection (LibraryFilterEngine.inProgressProjection) — otherwise "+N more"
    // reveals unopenable items offline. isAvailableOffline stats the filesystem, so filter off Main.
    val items: StateFlow<List<LibraryItem>> = combine(
        librarySectionItems(
            libraryObserver = libraryObserver,
            libraryId = libraryId,
            sectionType = sectionType,
        ),
        connectivityObserver.isOnline,
    ) { items, online ->
        if (!online) items.filter { offlineAvailability.isAvailableOffline(it) } else items
    }
        .flowOn(dispatchers.default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val coversAreSquare: StateFlow<Boolean> = libraryObserver.observeLibraryItems(libraryId)
        .map { items -> items.isNotEmpty() && items.all { it.isListenable && !it.isReadable } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    var authToken: String by mutableStateOf("")
        private set

    init {
        viewModelScope.launch {
            val source = sourceRepository.getActive()
            if (source != null) {
                authToken = tokenStorage.getToken(source.id) ?: ""
            }
        }
    }
}
