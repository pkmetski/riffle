package com.riffle.feature.library

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.riffle.core.domain.DispatcherProvider
import com.riffle.core.domain.LibraryItemOfflineAvailability
import com.riffle.core.domain.LibraryObserver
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
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class)
class LibrarySectionViewModel constructor(
    private val libraryId: String,
    private val sectionType: LibrarySectionType,
    libraryObserver: LibraryObserver,
    sourceRepository: SourceRepository,
    tokenStorage: TokenStorage,
    private val offlineAvailability: LibraryItemOfflineAvailability,
    reachabilityObserver: SourceReachabilityObserver,
    dispatchers: DispatcherProvider,
) : ViewModel() {

    // "Offline" for this screen means the active source that owns this library is unreachable —
    // its server is down, or a captive portal blocks it, even while the device claims transport.
    // isReachable(sourceId) already folds device transport in. No active source → treated online.
    private val activeSourceReachable: Flow<Boolean> =
        sourceRepository.observeAll()
            .map { sources -> sources.firstOrNull { it.isActive }?.id }
            .distinctUntilChanged()
            .flatMapLatest { sourceId ->
                if (sourceId == null) flowOf(true) else reachabilityObserver.isReachable(sourceId)
            }

    val isOffline: StateFlow<Boolean> = activeSourceReachable
        .map { !it }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    // Mirror the collapsed shelf's offline projection; isAvailableOffline stats the filesystem, so filter off Main.
    val items: StateFlow<List<LibraryItem>> = combine(
        librarySectionItems(
            libraryObserver = libraryObserver,
            libraryId = libraryId,
            sectionType = sectionType,
        ),
        activeSourceReachable,
    ) { items, reachable ->
        if (!reachable) items.filter { offlineAvailability.isAvailableOffline(it) } else items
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
