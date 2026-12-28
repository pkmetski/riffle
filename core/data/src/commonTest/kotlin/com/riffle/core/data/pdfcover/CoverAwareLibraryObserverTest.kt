package com.riffle.core.data.pdfcover

import com.riffle.core.domain.DispatcherProvider
import com.riffle.core.domain.LibraryObserver
import com.riffle.core.models.Collection
import com.riffle.core.models.EbookFormat
import com.riffle.core.models.Library
import com.riffle.core.models.LibraryItem
import com.riffle.core.models.Series
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CoverAwareLibraryObserverTest {

    private class SameDispatchers(private val d: CoroutineDispatcher = Dispatchers.Unconfined) : DispatcherProvider {
        override val main = d
        override val mainImmediate = d
        override val io = d
        override val default = d
    }

    private val dispatchers = SameDispatchers()

    private class ConfigurableStore(private val covers: MutableMap<Pair<String, String>, String> = mutableMapOf()) :
        GeneratedPdfCoverStore {
        val requested = mutableListOf<Pair<String, String>>()
        fun put(sourceId: String, itemId: String, url: String) {
            covers[sourceId to itemId] = url
        }
        override fun coverUrlIfPresent(sourceId: String, itemId: String): String? = covers[sourceId to itemId]
        override fun requestGeneration(item: LibraryItem) {
            requested += item.sourceId to item.id
        }
        override suspend fun generate(item: LibraryItem): Boolean = false
        override val changes: SharedFlow<Unit> = MutableSharedFlow()
    }

    private class FakeObserver(private val items: List<LibraryItem>) : LibraryObserver {
        override fun observeLibraries(): Flow<List<Library>> = flowOf(emptyList())
        override fun observeLibraries(sourceId: String): Flow<List<Library>> = flowOf(emptyList())
        override fun observeLibraryItems(libraryId: String): Flow<List<LibraryItem>> = flowOf(items)
        override fun observeUngroupedLibraryItems(libraryId: String): Flow<List<LibraryItem>> = flowOf(items)
        override fun observeInProgressItems(libraryId: String): Flow<List<LibraryItem>> = flowOf(items)
        override fun observeFinishedItems(libraryId: String): Flow<List<LibraryItem>> = flowOf(items)
        override fun observeRecentlyAddedItems(libraryId: String): Flow<List<LibraryItem>> = flowOf(items)
        override fun observeAllBooks(libraryId: String): Flow<List<LibraryItem>> = flowOf(items)
        override fun observeSeries(libraryId: String): Flow<List<Series>> = flowOf(emptyList())
        override fun observeCollections(libraryId: String): Flow<List<Collection>> = flowOf(emptyList())
        override fun observeSeriesItems(seriesId: String): Flow<List<LibraryItem>> = flowOf(items)
        override fun observeContinueSeriesItems(libraryId: String): Flow<List<LibraryItem>> = flowOf(items)
        override fun observeCollectionItems(collectionId: String): Flow<List<LibraryItem>> = flowOf(items)
        override suspend fun getItem(itemId: String): LibraryItem? = items.firstOrNull { it.id == itemId }
        override fun observeItem(itemId: String): Flow<LibraryItem?> = flowOf(items.firstOrNull { it.id == itemId })
        override suspend fun getItem(sourceId: String, itemId: String): LibraryItem? =
            items.firstOrNull { it.sourceId == sourceId && it.id == itemId }
        override suspend fun getLibrary(libraryId: String): Library? = null
        override suspend fun getSeriesIdForItem(sourceId: String, itemId: String): String? = null
    }

    private fun pdf(id: String, source: String = "s", cover: String? = null) = LibraryItem(
        id = id, sourceId = source, libraryId = "lib", title = "t", author = "a",
        coverUrl = cover, readingProgress = 0f, isCached = false, isDownloaded = false,
        ebookFormat = EbookFormat.Pdf,
    )

    @Test
    fun setsGeneratedCoverWhenPresent() = runTest {
        val store = ConfigurableStore().apply { put("s", "p1", "file:///covers/s/p1.jpg") }
        val observer = CoverAwareLibraryObserver(FakeObserver(listOf(pdf("p1"))), store, dispatchers)

        val result = observer.observeAllBooks("lib").first()

        assertEquals("file:///covers/s/p1.jpg", result.single().generatedCoverUrl)
    }

    @Test
    fun requestsGenerationWhenAbsent() = runTest {
        val store = ConfigurableStore()
        val observer = CoverAwareLibraryObserver(FakeObserver(listOf(pdf("p1"))), store, dispatchers)

        val result = observer.observeAllBooks("lib").first()

        assertNull(result.single().generatedCoverUrl)
        assertEquals(listOf("s" to "p1"), store.requested)
    }

    @Test
    fun doesNotRequestGenerationWhenSourceCoverPresent() = runTest {
        val store = ConfigurableStore()
        val withCover = pdf("p1", cover = "https://example/cover.jpg")
        val observer = CoverAwareLibraryObserver(FakeObserver(listOf(withCover)), store, dispatchers)

        val result = observer.observeAllBooks("lib").first()

        assertNull(result.single().generatedCoverUrl)
        assertTrue(store.requested.isEmpty(), "must not generate when source cover is usable")
    }

    @Test
    fun leavesNonPdfItemsUntouched() = runTest {
        val store = ConfigurableStore().apply { put("s", "e1", "file:///covers/s/e1.jpg") }
        val epub = pdf("e1").copy(ebookFormat = EbookFormat.Epub)
        val observer = CoverAwareLibraryObserver(FakeObserver(listOf(epub)), store, dispatchers)

        val result = observer.observeAllBooks("lib").first()

        assertNull(result.single().generatedCoverUrl)
        assertTrue(store.requested.isEmpty())
    }

    @Test
    fun resolvesObserveItemFlow() = runTest {
        val store = ConfigurableStore().apply { put("s", "p1", "file:///covers/s/p1.jpg") }
        val observer = CoverAwareLibraryObserver(FakeObserver(listOf(pdf("p1"))), store, dispatchers)

        assertEquals("file:///covers/s/p1.jpg", observer.observeItem("p1").first()?.generatedCoverUrl)
    }
}
