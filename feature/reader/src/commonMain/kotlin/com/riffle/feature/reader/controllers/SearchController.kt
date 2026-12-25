package com.riffle.feature.reader.controllers

import com.riffle.feature.reader.EpubNavigatorInterface
import com.riffle.feature.reader.LocatorJson
import com.riffle.feature.reader.NavigatorSearchMatch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

/**
 * Owns search execution, debounce, and result navigation for both platform hosts.
 *
 * Navigator-agnostic by construction: queries run through [EpubNavigatorInterface.search] and
 * results cross the seam as [NavigatorSearchMatch] (a [LocatorJson] + snippet), so no Readium
 * `Locator`/`Publication` type appears in this class's API. That is what lets it live in
 * `commonMain` and be driven by [com.riffle.shared.reader.ReadiumSwiftNavigator] on iOS and
 * [AndroidEpubNavigator] on Android alike. MUST NOT import android.webkit.* or any Readium/host type.
 */
class SearchController(
    private val scope: CoroutineScope,
) {

    fun interface Factory {
        fun create(scope: CoroutineScope): SearchController
    }

    private val _isSearchActive = MutableStateFlow(false)
    val isSearchActive: StateFlow<Boolean> = _isSearchActive

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery

    private val _searchResults = MutableStateFlow<List<NavigatorSearchMatch>>(emptyList())
    val searchResults: StateFlow<List<NavigatorSearchMatch>> = _searchResults

    private val _currentSearchIndex = MutableStateFlow(-1)
    val currentSearchIndex: StateFlow<Int> = _currentSearchIndex

    private val _searchNavigationChannel = Channel<LocatorJson>(Channel.BUFFERED)

    /** Emits the [LocatorJson] of the result the host should scroll to, on each next/prev and the first hit. */
    val searchNavigationEvents: Flow<LocatorJson> = _searchNavigationChannel.receiveAsFlow()

    private var navigator: EpubNavigatorInterface? = null
    private var searchJob: Job? = null
    private var debounceJob: Job? = null

    /**
     * Bind to the open navigator. Passing null is safe (search produces empty results).
     *
     * May be called more than once on the same controller: the Android host rebuilds its navigator on
     * every reading-mode flip (paginated↔continuous) and re-binds the same per-book controller. A
     * re-bind only repoints the navigator for subsequent queries — it deliberately does NOT reset the
     * query, results or index, so an active search survives a mode flip (matching the pre-refactor
     * behaviour, where search was bound to the mode-stable Publication). A new book always gets a
     * freshly constructed controller on both hosts, so there is no stale state to clear here.
     */
    fun bind(navigator: EpubNavigatorInterface?) {
        this.navigator = navigator
        if (debounceJob != null) return

        @OptIn(FlowPreview::class)
        debounceJob = scope.launch {
            _searchQuery
                .debounce(300)
                .collect { query ->
                    searchJob?.cancel()
                    if (query.length < 2) {
                        _searchResults.value = emptyList()
                        _currentSearchIndex.value = -1
                        return@collect
                    }
                    searchJob = launch { performSearch(query) }
                }
        }
    }

    fun openSearch() {
        _isSearchActive.value = true
    }

    fun closeSearch() {
        _isSearchActive.value = false
        _searchQuery.value = ""
        _searchResults.value = emptyList()
        _currentSearchIndex.value = -1
        searchJob?.cancel()
    }

    fun onSearchQueryChanged(query: String) {
        _searchQuery.value = query
    }

    fun nextSearchResult() {
        val results = _searchResults.value
        if (results.isEmpty()) return
        val next = (_currentSearchIndex.value + 1).coerceAtMost(results.size - 1)
        _currentSearchIndex.value = next
        _searchNavigationChannel.trySend(results[next].locatorJson)
    }

    fun prevSearchResult() {
        val results = _searchResults.value
        if (results.isEmpty()) return
        val prev = (_currentSearchIndex.value - 1).coerceAtLeast(0)
        _currentSearchIndex.value = prev
        _searchNavigationChannel.trySend(results[prev].locatorJson)
    }

    // ---- Internal test helper ------------------------------------------------------------------

    /**
     * Test-only: directly injects results + index, bypassing [EpubNavigatorInterface.search].
     * Not part of the public contract — only visible within the module and tests.
     */
    internal fun setResultsForTest(results: List<NavigatorSearchMatch>, startIndex: Int) {
        _searchResults.value = results
        _currentSearchIndex.value = startIndex
        if (results.isNotEmpty()) _searchNavigationChannel.trySend(results[startIndex].locatorJson)
    }

    // ---- Private -------------------------------------------------------------------------------

    private suspend fun performSearch(query: String) {
        // Drain any pending navigation events buffered from the previous search.
        while (_searchNavigationChannel.tryReceive().isSuccess) { /* drain */ }
        val nav = navigator ?: run {
            _searchResults.value = emptyList()
            _currentSearchIndex.value = -1
            return
        }
        _searchResults.value = emptyList()
        _currentSearchIndex.value = -1
        val acc = mutableListOf<NavigatorSearchMatch>()
        nav.search(query).collect { batch ->
            if (batch.isEmpty()) return@collect
            val wasEmpty = acc.isEmpty()
            acc.addAll(batch)
            _searchResults.value = acc.toList()
            if (wasEmpty) {
                _currentSearchIndex.value = 0
                _searchNavigationChannel.trySend(acc[0].locatorJson)
            }
        }
    }
}
