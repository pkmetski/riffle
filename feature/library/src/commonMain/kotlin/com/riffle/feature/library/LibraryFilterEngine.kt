package com.riffle.feature.library

import com.riffle.core.common.SearchQueryMatcher
import com.riffle.core.domain.AnnotationStore
import com.riffle.core.domain.AudiobookBookmarkStore
import com.riffle.core.domain.LibraryItemOfflineAvailability
import com.riffle.core.domain.LibraryObserver
import com.riffle.core.models.Collection
import com.riffle.core.models.LibraryItem
import com.riffle.core.models.Series
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

private fun sortAllBooks(items: List<LibraryItem>, mode: LibrarySortMode): List<LibraryItem> {
    val byTitle: Comparator<LibraryItem> = compareBy { it.title.lowercase() }
    return when (mode) {
        LibrarySortMode.TITLE_ASC -> items.sortedWith(byTitle)
        LibrarySortMode.TITLE_DESC -> items.sortedWith(byTitle.reversed())
        LibrarySortMode.AUTHOR_ASC -> items.sortedWith(
            compareBy<LibraryItem> { it.author.lowercase() }.then(byTitle),
        )
        // Real timestamps first, then largest addedAt first, tie-break by title.
        LibrarySortMode.ADDED_DESC -> items.sortedWith(
            compareByDescending<LibraryItem> { (it.addedAt ?: 0L) > 0L }
                .thenByDescending { it.addedAt ?: 0L }
                .then(byTitle),
        )
        LibrarySortMode.ADDED_ASC -> items.sortedWith(
            compareByDescending<LibraryItem> { (it.addedAt ?: 0L) > 0L }
                .thenBy { it.addedAt ?: Long.MAX_VALUE }
                .then(byTitle),
        )
        // Items with any lastOpenedAt first (most recent open first); never-opened tail sorted by title.
        LibrarySortMode.RECENTLY_OPENED -> items.sortedWith(
            compareByDescending<LibraryItem> { it.lastOpenedAt != null }
                .thenByDescending { it.lastOpenedAt ?: 0L }
                .then(byTitle),
        )
        // Audiobooks: audioDurationSec. Comics/PDFs: pageCount. EPUBs (no page count): tail.
        // Items without a known length sort to the tail with a title tie-break.
        LibrarySortMode.LENGTH_ASC -> items.sortedWith(
            compareByDescending<LibraryItem> { it.itemLength != null }
                .thenBy { it.itemLength ?: Double.MAX_VALUE }
                .then(byTitle),
        )
        LibrarySortMode.LENGTH_DESC -> items.sortedWith(
            compareByDescending<LibraryItem> { it.itemLength != null }
                .thenByDescending { it.itemLength ?: 0.0 }
                .then(byTitle),
        )
    }
}

private val LibraryItem.itemLength: Double?
    get() {
        // Audiobook-only items: sort by audio duration (seconds).
        // Everything else (EPUBs, PDFs, CBZs, combined ebook+audio): sort by pageCount, which is
        // either a real page count (PDF/CBZ/O'Reilly) or a totalPositions proxy (EPUB). Using
        // audioDurationSec for combined items would mix units (seconds vs positions) when
        // both item types appear in the same Books library, corrupting the sort order.
        if (isAudiobookOnly) return audioDurationSec.takeIf { it > 0.0 }
        val pages = pageCount
        if (pages != null && pages > 0) return pages.toDouble()
        return null
    }

/**
 * Combines a library's source flows + UI filters into a single [LibraryProjection].
 *
 * Source flows are passed in (not observed from the repository here) so that the ViewModel's
 * existing `stateIn(WhileSubscribed)` caches are reused instead of duplicating Room cursors.
 * [libraryObserver] is only kept for the per-group offline filter, which needs to observe each
 * series'/collection's items to decide whether to drop empty groups when offline.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LibraryFilterEngine(
    private val libraryObserver: LibraryObserver,
    private val annotationStore: AnnotationStore,
    private val audiobookBookmarkStore: AudiobookBookmarkStore,
    private val offlineAvailability: LibraryItemOfflineAvailability,
    seriesSource: Flow<List<Series>>,
    collectionsSource: Flow<List<Collection>>,
    ungroupedSource: Flow<List<LibraryItem>>,
    inProgressSource: Flow<List<LibraryItem>>,
    finishedSource: Flow<List<LibraryItem>>,
    recentlyAddedSource: Flow<List<LibraryItem>>,
    continueSeriesSource: Flow<List<LibraryItem>>,
    allBooksSource: Flow<List<LibraryItem>>,
    allItemsSource: Flow<List<LibraryItem>>,
    toReadIdsSource: Flow<Set<String>>,
    isOffline: Flow<Boolean>,
    searchQuery: Flow<String>,
    notStartedFilterActive: Flow<Boolean>,
    librarySortMode: Flow<LibrarySortMode>,
    /** Off-Main dispatcher for the projection graph — production passes DispatcherProvider.default. */
    private val computeDispatcher: kotlinx.coroutines.CoroutineDispatcher,
) {

    private val seriesProjection: Flow<List<Series>> =
        combine(seriesSource, searchQuery, isOffline) { list, query, offline ->
            Triple(list, query, offline)
        }.flatMapLatest { (list, query, offline) ->
            val words = SearchQueryMatcher.words(query)
            val queryFiltered = if (words.isEmpty()) list else list.filter { SearchQueryMatcher.matchesAllWords(words, listOf(it.name)) }
            filterSeriesOffline(queryFiltered, offline)
        }

    private val collectionsProjection: Flow<List<Collection>> =
        combine(collectionsSource, searchQuery, isOffline) { list, query, offline ->
            Triple(list, query, offline)
        }.flatMapLatest { (list, query, offline) ->
            val words = SearchQueryMatcher.words(query)
            val queryFiltered = if (words.isEmpty()) list else list.filter { SearchQueryMatcher.matchesAllWords(words, listOf(it.name)) }
            filterCollectionsOffline(queryFiltered, offline)
        }

    // When a query is active, search all items (including those in series/collections) so that
    // books are findable by title/author regardless of grouping.
    // When offline, only items available locally (downloaded or cached) are shown.
    private val ungroupedProjection: Flow<List<LibraryItem>> =
        combine(ungroupedSource, allItemsSource, searchQuery, isOffline) { ungrouped, all, query, offline ->
            val words = SearchQueryMatcher.words(query)
            val base = if (words.isEmpty()) {
                ungrouped
            } else {
                all.filter { SearchQueryMatcher.matchesAllWords(words, listOf(it.title, it.author, it.seriesName, it.description)) }
            }
            if (offline) base.filter { offlineAvailability.isAvailableOffline(it) } else base
        }

    private val inProgressProjection: Flow<List<LibraryItem>> =
        combine(inProgressSource, isOffline) { items, offline ->
            if (offline) items.filter { offlineAvailability.isAvailableOffline(it) } else items
        }

    private val finishedProjection: Flow<List<LibraryItem>> =
        combine(finishedSource, isOffline) { items, offline ->
            if (offline) items.filter { offlineAvailability.isAvailableOffline(it) } else items
        }

    private val recentlyAddedProjection: Flow<List<LibraryItem>> =
        combine(recentlyAddedSource, isOffline) { items, offline ->
            val filtered = if (offline) items.filter { offlineAvailability.isAvailableOffline(it) } else items
            filtered.take(50)
        }

    private val continueSeriesProjection: Flow<List<LibraryItem>> =
        combine(continueSeriesSource, isOffline) { items, offline ->
            val filtered = if (offline) items.filter { offlineAvailability.isAvailableOffline(it) } else items
            filtered.take(20)
        }

    private val allBooksProjection: Flow<List<LibraryItem>> =
        combine(allBooksSource, isOffline, notStartedFilterActive, librarySortMode) { items, offline, notStartedOnly, sort ->
            val afterOffline = if (offline) items.filter { offlineAvailability.isAvailableOffline(it) } else items
            val afterNotStarted = if (notStartedOnly) afterOffline.filter { it.readingProgress == 0f } else afterOffline
            sortAllBooks(afterNotStarted, sort)
        }

    private val toReadProjection: Flow<List<LibraryItem>> =
        combine(toReadIdsSource, allBooksSource, isOffline, librarySortMode) { ids, all, offline, sort ->
            val byId = all.associateBy { it.id }
            val items = ids.mapNotNull { byId[it] }
            val filtered = if (offline) items.filter { offlineAvailability.isAvailableOffline(it) } else items
            sortAllBooks(filtered, sort)
        }

    /**
     * Annotations matching the current *search query*. The blank-query gate below is deliberate:
     * this feeds the search-results surface only (Android's `SearchResultsContent`), which must
     * stay empty until the user types.
     *
     * It is therefore **not** a data source for the Annotations tab. The tab's content comes from
     * [AnnotationsListViewModel], which runs the same `observeAnnotatedBooks(sourceId, libraryId)`
     * query that tab *visibility* is computed from. Wiring the tab here made it permanently read
     * "No annotations" on iOS, which has no search field (#1071 §9).
     */
    private val annotationsProjection: Flow<List<AnnotationSearchResult>> =
        combine(allItemsSource, searchQuery) { items, query -> items to query }
            .flatMapLatest { (items, query) ->
                val sourceId = items.firstOrNull()?.sourceId
                if (query.isBlank() || sourceId.isNullOrEmpty()) {
                    flowOf(emptyList())
                } else {
                    annotationStore.observeAnnotationsForSource(sourceId)
                        .map { annotations -> searchAnnotations(annotations, items, query) }
                }
            }

    /**
     * Audiobook bookmarks matching the current *search query* — same search-only contract as
     * [annotationsProjection]. The player's own bookmark list reads [AudiobookBookmarkStore]
     * directly and is unaffected by this gate.
     */
    private val audiobookBookmarksProjection: Flow<List<AudiobookBookmarkSearchResult>> =
        combine(allItemsSource, searchQuery) { items, query -> items to query }
            .flatMapLatest { (items, query) ->
                val sourceId = items.firstOrNull()?.sourceId
                if (query.isBlank() || sourceId.isNullOrEmpty()) {
                    flowOf(emptyList())
                } else {
                    audiobookBookmarkStore.observeForSource(sourceId)
                        .map { bookmarks -> searchAudiobookBookmarks(bookmarks, items, query) }
                }
            }

    @Suppress("UNCHECKED_CAST")
    val projection: Flow<LibraryProjection> = combine(
        seriesProjection,
        collectionsProjection,
        ungroupedProjection,
        inProgressProjection,
        finishedProjection,
        recentlyAddedProjection,
        continueSeriesProjection,
        allBooksProjection,
        toReadProjection,
        annotationsProjection,
        audiobookBookmarksProjection,
    ) { values ->
        LibraryProjection(
            series = values[0] as List<Series>,
            collections = values[1] as List<Collection>,
            ungrouped = values[2] as List<LibraryItem>,
            inProgress = values[3] as List<LibraryItem>,
            finished = values[4] as List<LibraryItem>,
            recentlyAdded = values[5] as List<LibraryItem>,
            continueSeries = values[6] as List<LibraryItem>,
            allBooks = values[7] as List<LibraryItem>,
            toRead = values[8] as List<LibraryItem>,
            annotations = values[9] as List<AnnotationSearchResult>,
            audiobookBookmarks = values[10] as List<AudiobookBookmarkSearchResult>,
        )
    }.flowOn(computeDispatcher)

    private fun filterCollectionsOffline(collections: List<Collection>, offline: Boolean): Flow<List<Collection>> {
        if (!offline || collections.isEmpty()) return flowOf(collections)
        return combine(collections.map { col -> libraryObserver.observeCollectionItems(col.id) }) { itemArrays ->
            collections.zip(itemArrays.toList())
                .filter { (_, items) -> items.any { offlineAvailability.isAvailableOffline(it) } }
                .map { (col, _) -> col }
        }
    }

    private fun filterSeriesOffline(series: List<Series>, offline: Boolean): Flow<List<Series>> {
        if (!offline || series.isEmpty()) return flowOf(series)
        return combine(series.map { s -> libraryObserver.observeSeriesItems(s.id) }) { itemArrays ->
            series.zip(itemArrays.toList())
                .filter { (_, items) -> items.any { offlineAvailability.isAvailableOffline(it) } }
                .map { (s, _) -> s }
        }
    }
}
