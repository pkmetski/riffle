package com.riffle.core.data.pdfcover

import com.riffle.core.domain.LibraryObserver
import com.riffle.core.models.Collection
import com.riffle.core.models.EbookFormat
import com.riffle.core.models.Library
import com.riffle.core.models.LibraryItem
import com.riffle.core.models.Series
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onStart

internal fun LibraryItem.withGeneratedPdfCover(store: GeneratedPdfCoverStore): LibraryItem {
    if (ebookFormat != EbookFormat.Pdf) return this
    val generated = store.coverUrlIfPresent(sourceId, id)
    if (generated == null) {
        store.requestGeneration(this)
        return this
    }
    return copy(generatedCoverUrl = generated)
}

private fun Flow<List<LibraryItem>>.withGeneratedPdfCovers(store: GeneratedPdfCoverStore): Flow<List<LibraryItem>> =
    combine(store.changes.onStart { emit(Unit) }) { items, _ -> items.map { it.withGeneratedPdfCover(store) } }

private fun Flow<LibraryItem?>.withGeneratedPdfCover(store: GeneratedPdfCoverStore): Flow<LibraryItem?> =
    combine(store.changes.onStart { emit(Unit) }) { item, _ -> item?.withGeneratedPdfCover(store) }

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
) : LibraryObserver {

    override fun observeLibraries(): Flow<List<Library>> = delegate.observeLibraries()
    override fun observeLibraries(sourceId: String): Flow<List<Library>> = delegate.observeLibraries(sourceId)

    override fun observeLibraryItems(libraryId: String): Flow<List<LibraryItem>> =
        delegate.observeLibraryItems(libraryId).withGeneratedPdfCovers(store)

    override fun observeLibraryItemsForSource(sourceId: String, libraryId: String): Flow<List<LibraryItem>> =
        delegate.observeLibraryItemsForSource(sourceId, libraryId).withGeneratedPdfCovers(store)

    override fun observeUngroupedLibraryItems(libraryId: String): Flow<List<LibraryItem>> =
        delegate.observeUngroupedLibraryItems(libraryId).withGeneratedPdfCovers(store)

    override fun observeInProgressItems(libraryId: String): Flow<List<LibraryItem>> =
        delegate.observeInProgressItems(libraryId).withGeneratedPdfCovers(store)

    override fun observeFinishedItems(libraryId: String): Flow<List<LibraryItem>> =
        delegate.observeFinishedItems(libraryId).withGeneratedPdfCovers(store)

    override fun observeRecentlyAddedItems(libraryId: String): Flow<List<LibraryItem>> =
        delegate.observeRecentlyAddedItems(libraryId).withGeneratedPdfCovers(store)

    override fun observeAllBooks(libraryId: String): Flow<List<LibraryItem>> =
        delegate.observeAllBooks(libraryId).withGeneratedPdfCovers(store)

    override fun observeAllItemsForSource(sourceId: String): Flow<List<LibraryItem>> =
        delegate.observeAllItemsForSource(sourceId).withGeneratedPdfCovers(store)

    override fun observeInProgressItemsAllSources(): Flow<List<LibraryItem>> =
        delegate.observeInProgressItemsAllSources().withGeneratedPdfCovers(store)

    override fun observeAllLibraryItemsAllSources(): Flow<List<LibraryItem>> =
        delegate.observeAllLibraryItemsAllSources().withGeneratedPdfCovers(store)

    override fun observeContinueSeriesItemsAllSources(): Flow<List<LibraryItem>> =
        delegate.observeContinueSeriesItemsAllSources().withGeneratedPdfCovers(store)

    override fun observeSeries(libraryId: String): Flow<List<Series>> = delegate.observeSeries(libraryId)
    override fun observeCollections(libraryId: String): Flow<List<Collection>> = delegate.observeCollections(libraryId)

    override fun observeSeriesItems(seriesId: String): Flow<List<LibraryItem>> =
        delegate.observeSeriesItems(seriesId).withGeneratedPdfCovers(store)

    override fun observeContinueSeriesItems(libraryId: String): Flow<List<LibraryItem>> =
        delegate.observeContinueSeriesItems(libraryId).withGeneratedPdfCovers(store)

    override fun observeCollectionItems(collectionId: String): Flow<List<LibraryItem>> =
        delegate.observeCollectionItems(collectionId).withGeneratedPdfCovers(store)

    override suspend fun getItem(itemId: String): LibraryItem? =
        delegate.getItem(itemId)?.withGeneratedPdfCover(store)

    override fun observeItem(itemId: String): Flow<LibraryItem?> =
        delegate.observeItem(itemId).withGeneratedPdfCover(store)

    override suspend fun getItem(sourceId: String, itemId: String): LibraryItem? =
        delegate.getItem(sourceId, itemId)?.withGeneratedPdfCover(store)

    override fun observeItem(sourceId: String, itemId: String): Flow<LibraryItem?> =
        delegate.observeItem(sourceId, itemId).withGeneratedPdfCover(store)

    override suspend fun getLibrary(libraryId: String): Library? = delegate.getLibrary(libraryId)

    override suspend fun getSeriesIdForItem(sourceId: String, itemId: String): String? =
        delegate.getSeriesIdForItem(sourceId, itemId)
}
