package com.riffle.core.domain

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import com.riffle.core.models.Collection
import com.riffle.core.models.Library
import com.riffle.core.models.LibraryItem
import com.riffle.core.models.Series

sealed class LibraryRefreshResult {
    data object Success : LibraryRefreshResult()
    data class NetworkError(val cause: Throwable) : LibraryRefreshResult()
    data object NoActiveServer : LibraryRefreshResult()
}

/**
 * Read-only view of the local library cache. Resolves the active Server internally and emits an
 * empty list / null when there is none. ViewModels that only show library data depend on this
 * narrow surface — they do not pull in refresh or push concerns.
 */
interface LibraryObserver {
    fun observeLibraries(): Flow<List<Library>>

    /** Libraries for a specific server (active or not). Reads the local DB; does not hit the network. */
    fun observeLibraries(sourceId: String): Flow<List<Library>>

    fun observeLibraryItems(libraryId: String): Flow<List<LibraryItem>>

    /** Library items scoped to a specific Source — for cross-source callers like [Riffle] that
     *  must query items owned by non-active Sources. The unscoped [observeLibraryItems] always uses
     *  the active Source's id and returns nothing for non-active Source libraries. */
    fun observeLibraryItemsForSource(sourceId: String, libraryId: String): Flow<List<LibraryItem>> = flowOf(emptyList())

    fun observeUngroupedLibraryItems(libraryId: String): Flow<List<LibraryItem>>
    fun observeInProgressItems(libraryId: String): Flow<List<LibraryItem>>
    fun observeFinishedItems(libraryId: String): Flow<List<LibraryItem>>
    fun observeRecentlyAddedItems(libraryId: String): Flow<List<LibraryItem>>
    fun observeAllBooks(libraryId: String): Flow<List<LibraryItem>>

    /** All items owned by a specific Source, across every library. Used to check ownership
     *  across server sources when filtering web-source catalogs. */
    fun observeAllItemsForSource(sourceId: String): Flow<List<LibraryItem>> = flowOf(emptyList())

    /** In-progress items across ALL configured Sources and libraries. Drives the [Riffle] screen. */
    fun observeInProgressItemsAllSources(): Flow<List<LibraryItem>> = flowOf(emptyList())

    /** ALL items across every Source and library, with no readingProgress filter.
     *  Used by the Riffle hub offline path to surface locally-cached items regardless of progress. */
    fun observeAllLibraryItemsAllSources(): Flow<List<LibraryItem>> = flowOf(emptyList())

    /** EPUB items across every Source whose length proxy ([LibraryItem.pageCount]) is still null.
     *  Drives the background length prefetcher so sort-by-length can rank never-opened books. */
    fun observeEpubItemsMissingLength(): Flow<List<LibraryItem>> = flowOf(emptyList())

    /** Continue-series items across ALL configured Sources and libraries. Drives the [Riffle] screen. */
    fun observeContinueSeriesItemsAllSources(): Flow<List<LibraryItem>> = flowOf(emptyList())

    fun observeSeries(libraryId: String): Flow<List<Series>>
    fun observeCollections(libraryId: String): Flow<List<Collection>>
    fun observeSeriesItems(seriesId: String): Flow<List<LibraryItem>>

    /** Series items scoped to a specific Source — for cross-source callers like the aggregated
     *  Riffle view, where the tapped series belongs to a non-active Source. The unscoped
     *  [observeSeriesItems] always resolves the active Source and returns nothing for a non-active
     *  Source's series. */
    fun observeSeriesItemsForSource(sourceId: String, seriesId: String): Flow<List<LibraryItem>> = flowOf(emptyList())
    fun observeContinueSeriesItems(libraryId: String): Flow<List<LibraryItem>>
    fun observeCollectionItems(collectionId: String): Flow<List<LibraryItem>>

    /** The active Server's copy of an item (item ids are only unique within a Server, ADR 0031). */
    suspend fun getItem(itemId: String): LibraryItem?

    /**
     * Reactive view of the active Server's copy of an item. Re-emits when the row changes — notably
     * when the reader persists new readingProgress on close — so screens stay current instead of
     * showing a one-shot snapshot taken before the user read.
     */
    fun observeItem(itemId: String): Flow<LibraryItem?>

    /** A specific Source's copy of an item — for cross-Source callers like the Downloads screen. */
    suspend fun getItem(sourceId: String, itemId: String): LibraryItem?

    /** Reactive view of a specific Source's copy of an item. */
    fun observeItem(sourceId: String, itemId: String): Flow<LibraryItem?> = observeItem(itemId)

    suspend fun getLibrary(libraryId: String): Library?

    /** The id of the series the given item belongs to, or null if it is not in any series. */
    suspend fun getSeriesIdForItem(sourceId: String, itemId: String): String?
}

/**
 * Local mutators on the library cache — pure DAO writes against the active Server's copy. The
 * cross-cutting push (sync to ABS / progress reconciliation) belongs in a use-case wrapping this.
 */
interface LibraryMutator {
    /** Bumps lastOpenedAt for the active server's item. No network push. */
    suspend fun markItemOpened(itemId: String)

    /** Returns the persisted readingProgress for the active server's item, or null if not found. */
    suspend fun currentReadingProgress(itemId: String): Float?

    /** Returns the persisted readingProgress for a specific server's item, or null if not found. */
    suspend fun currentReadingProgress(sourceId: String, itemId: String): Float?

    /** Writes the new readingProgress to the active server's local row. No network push. */
    suspend fun updateReadingProgress(itemId: String, progress: Float)

    /** Writes the new readingProgress to a specific server's local row. Cross-server callers. */
    suspend fun updateReadingProgress(sourceId: String, itemId: String, progress: Float)

    /** Removes the item row from the local cache. Safe for web-source items (re-openable from catalog). */
    suspend fun deleteItem(sourceId: String, itemId: String)
}

/**
 * Talks to the network and refreshes the local cache. No matcher/syncer cross-cutting — that
 * choreography lives in [com.riffle.core.domain.usecase.RefreshLibraryItems].
 */
interface LibraryRefresher {
    suspend fun refreshLibraries(): LibraryRefreshResult
    suspend fun refreshLibraryItems(libraryId: String): LibraryRefreshResult
    suspend fun refreshSeries(libraryId: String): LibraryRefreshResult
    suspend fun refreshCollections(libraryId: String): LibraryRefreshResult

    /**
     * Pull one item's server progress and mirror it into `library_items.readingProgress` /
     * `finishedAt`, if the local position row is NOT dirty (a pending offline edit is protected
     * by the same invariant as [refreshLibraryItems]). The details screen calls this on ON_RESUME
     * so a book whose progress advanced on another device shows the fresh % / blue bar without
     * requiring the user to navigate through the library grid first.
     */
    suspend fun refreshItemProgress(sourceId: String, itemId: String): LibraryRefreshResult
}
