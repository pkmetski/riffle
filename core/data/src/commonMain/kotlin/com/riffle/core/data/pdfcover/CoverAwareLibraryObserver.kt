package com.riffle.core.data.pdfcover

import com.riffle.core.domain.DispatcherProvider
import com.riffle.core.domain.LibraryObserver
import com.riffle.core.models.Collection
import com.riffle.core.models.EbookFormat
import com.riffle.core.models.Library
import com.riffle.core.models.LibraryItem
import com.riffle.core.models.Series
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.withContext

internal fun LibraryItem.withGeneratedPdfCover(store: GeneratedPdfCoverStore): LibraryItem {
    if (ebookFormat != EbookFormat.Pdf) return this
    val generated = store.coverUrlIfPresent(sourceId, id)
    if (generated != null) return copy(generatedCoverUrl = generated)
    if (coverUrl.isNullOrBlank()) store.requestGeneration(this)
    return this
}

private fun Flow<List<LibraryItem>>.withGeneratedPdfCovers(
    store: GeneratedPdfCoverStore,
    dispatchers: DispatcherProvider,
): Flow<List<LibraryItem>> =
    combine(store.changes.onStart { emit(Unit) }) { items, _ -> items.map { it.withGeneratedPdfCover(store) } }
        .flowOn(dispatchers.default)

private fun Flow<LibraryItem?>.withGeneratedPdfCover(
    store: GeneratedPdfCoverStore,
    dispatchers: DispatcherProvider,
): Flow<LibraryItem?> =
    combine(store.changes.onStart { emit(Unit) }) { item, _ -> item?.withGeneratedPdfCover(store) }
        .flowOn(dispatchers.default)

/**
 * Wraps a [LibraryObserver] so every emitted PDF item carries a [LibraryItem.generatedCoverUrl]
 * when a first-page cover has been generated, and requests generation (lazily, once) for coverless
 * PDFs that are available locally. Non-PDF items pass through untouched. This is the single place
 * browse-time cover generation and the display fallback URL are wired in for every consumer —
 * grid, detail, and series.
 */
class CoverAwareLibraryObserver(
    private val delegate: LibraryObserver,
    private val store: GeneratedPdfCoverStore,
    private val dispatchers: DispatcherProvider,
) : LibraryObserver {

    override fun observeLibraries(): Flow<List<Library>> = delegate.observeLibraries()
    override fun observeLibraries(sourceId: String): Flow<List<Library>> = delegate.observeLibraries(sourceId)

    override fun observeLibraryItems(libraryId: String): Flow<List<LibraryItem>> =
        delegate.observeLibraryItems(libraryId).withGeneratedPdfCovers(store, dispatchers)

    override fun observeLibraryItemsForSource(sourceId: String, libraryId: String): Flow<List<LibraryItem>> =
        delegate.observeLibraryItemsForSource(sourceId, libraryId).withGeneratedPdfCovers(store, dispatchers)

    override fun observeUngroupedLibraryItems(libraryId: String): Flow<List<LibraryItem>> =
        delegate.observeUngroupedLibraryItems(libraryId).withGeneratedPdfCovers(store, dispatchers)

    override fun observeInProgressItems(libraryId: String): Flow<List<LibraryItem>> =
        delegate.observeInProgressItems(libraryId).withGeneratedPdfCovers(store, dispatchers)

    override fun observeFinishedItems(libraryId: String): Flow<List<LibraryItem>> =
        delegate.observeFinishedItems(libraryId).withGeneratedPdfCovers(store, dispatchers)

    override fun observeRecentlyAddedItems(libraryId: String): Flow<List<LibraryItem>> =
        delegate.observeRecentlyAddedItems(libraryId).withGeneratedPdfCovers(store, dispatchers)

    override fun observeAllBooks(libraryId: String): Flow<List<LibraryItem>> =
        delegate.observeAllBooks(libraryId).withGeneratedPdfCovers(store, dispatchers)

    override fun observeAllItemsForSource(sourceId: String): Flow<List<LibraryItem>> =
        delegate.observeAllItemsForSource(sourceId).withGeneratedPdfCovers(store, dispatchers)

    override fun observeInProgressItemsAllSources(): Flow<List<LibraryItem>> =
        delegate.observeInProgressItemsAllSources().withGeneratedPdfCovers(store, dispatchers)

    override fun observeAllLibraryItemsAllSources(): Flow<List<LibraryItem>> =
        delegate.observeAllLibraryItemsAllSources().withGeneratedPdfCovers(store, dispatchers)

    override fun observeContinueSeriesItemsAllSources(): Flow<List<LibraryItem>> =
        delegate.observeContinueSeriesItemsAllSources().withGeneratedPdfCovers(store, dispatchers)

    override fun observeSeries(libraryId: String): Flow<List<Series>> = delegate.observeSeries(libraryId)
    override fun observeCollections(libraryId: String): Flow<List<Collection>> = delegate.observeCollections(libraryId)

    override fun observeSeriesItems(seriesId: String): Flow<List<LibraryItem>> =
        delegate.observeSeriesItems(seriesId).withGeneratedPdfCovers(store, dispatchers)

    override fun observeContinueSeriesItems(libraryId: String): Flow<List<LibraryItem>> =
        delegate.observeContinueSeriesItems(libraryId).withGeneratedPdfCovers(store, dispatchers)

    override fun observeCollectionItems(collectionId: String): Flow<List<LibraryItem>> =
        delegate.observeCollectionItems(collectionId).withGeneratedPdfCovers(store, dispatchers)

    override suspend fun getItem(itemId: String): LibraryItem? {
        val item = delegate.getItem(itemId) ?: return null
        return withContext(dispatchers.default) { item.withGeneratedPdfCover(store) }
    }

    override fun observeItem(itemId: String): Flow<LibraryItem?> =
        delegate.observeItem(itemId).withGeneratedPdfCover(store, dispatchers)

    override suspend fun getItem(sourceId: String, itemId: String): LibraryItem? {
        val item = delegate.getItem(sourceId, itemId) ?: return null
        return withContext(dispatchers.default) { item.withGeneratedPdfCover(store) }
    }

    override fun observeItem(sourceId: String, itemId: String): Flow<LibraryItem?> =
        delegate.observeItem(sourceId, itemId).withGeneratedPdfCover(store, dispatchers)

    override suspend fun getLibrary(libraryId: String): Library? = delegate.getLibrary(libraryId)

    override suspend fun getSeriesIdForItem(sourceId: String, itemId: String): String? =
        delegate.getSeriesIdForItem(sourceId, itemId)
}
