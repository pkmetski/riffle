package com.riffle.core.data.pdfcover

import com.riffle.core.domain.DispatcherProvider
import com.riffle.core.domain.LibraryObserver
import com.riffle.core.models.Collection
import com.riffle.core.models.EbookFormat
import com.riffle.core.models.Library
import com.riffle.core.models.LibraryItem
import com.riffle.core.models.Series
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert
import org.junit.Test

/**
 * Threading companion to [CoverAwareLibraryObserverTest]: pins that the per-item cover lookup
 * (a blocking disk stat in production) runs on the compute dispatcher via `flowOn`, never on the
 * collector thread — in production the collector is Main, and browsing a large coverless-PDF shelf
 * would otherwise stat the disk per item on every emission. Uses [Thread.currentThread], a JVM
 * primitive with no Kotlin/Native equivalent; the functional behaviour is covered in commonTest.
 */
class CoverAwareLibraryObserverThreadingTest {

    private class RealDispatchers : DispatcherProvider {
        override val main = Dispatchers.Default
        override val mainImmediate = Dispatchers.Default
        override val io = Dispatchers.IO
        override val default = Dispatchers.Default
    }

    private class RecordingStore(private val threads: MutableSet<String>) : GeneratedPdfCoverStore {
        override fun coverUrlIfPresent(sourceId: String, itemId: String): String? {
            threads.add(Thread.currentThread().name)
            return null
        }
        override fun requestGeneration(item: LibraryItem) {}
        override suspend fun generate(item: LibraryItem): Boolean = false
        override val changes: SharedFlow<Unit> = MutableSharedFlow()
    }

    private class OneItemObserver(private val item: LibraryItem) : LibraryObserver {
        override fun observeLibraries(): Flow<List<Library>> = flowOf(emptyList())
        override fun observeLibraries(sourceId: String): Flow<List<Library>> = flowOf(emptyList())
        override fun observeLibraryItems(libraryId: String): Flow<List<LibraryItem>> = flowOf(listOf(item))
        override fun observeUngroupedLibraryItems(libraryId: String): Flow<List<LibraryItem>> = flowOf(listOf(item))
        override fun observeInProgressItems(libraryId: String): Flow<List<LibraryItem>> = flowOf(listOf(item))
        override fun observeFinishedItems(libraryId: String): Flow<List<LibraryItem>> = flowOf(listOf(item))
        override fun observeRecentlyAddedItems(libraryId: String): Flow<List<LibraryItem>> = flowOf(listOf(item))
        override fun observeAllBooks(libraryId: String): Flow<List<LibraryItem>> = flowOf(listOf(item))
        override fun observeSeries(libraryId: String): Flow<List<Series>> = flowOf(emptyList())
        override fun observeCollections(libraryId: String): Flow<List<Collection>> = flowOf(emptyList())
        override fun observeSeriesItems(seriesId: String): Flow<List<LibraryItem>> = flowOf(listOf(item))
        override fun observeContinueSeriesItems(libraryId: String): Flow<List<LibraryItem>> = flowOf(listOf(item))
        override fun observeCollectionItems(collectionId: String): Flow<List<LibraryItem>> = flowOf(listOf(item))
        override suspend fun getItem(itemId: String): LibraryItem? = item
        override fun observeItem(itemId: String): Flow<LibraryItem?> = flowOf(item)
        override suspend fun getItem(sourceId: String, itemId: String): LibraryItem? = item
        override suspend fun getLibrary(libraryId: String): Library? = null
        override suspend fun getSeriesIdForItem(sourceId: String, itemId: String): String? = null
    }

    private fun pdf() = LibraryItem(
        id = "p1", sourceId = "s", libraryId = "lib", title = "t", author = "a",
        coverUrl = null, readingProgress = 0f, isCached = false, isDownloaded = false,
        ebookFormat = EbookFormat.Pdf,
    )

    @Test
    fun `cover lookup runs on the compute dispatcher, never the collector thread`() = runTest {
        val threads = java.util.Collections.synchronizedSet(mutableSetOf<String>())
        val observer = CoverAwareLibraryObserver(OneItemObserver(pdf()), RecordingStore(threads), RealDispatchers())

        val collectorThread = Thread.currentThread().name
        observer.observeAllBooks("lib").first()

        Assert.assertTrue("lookup never ran", threads.isNotEmpty())
        Assert.assertTrue("lookup ran on the collector thread: $threads", threads.none { it == collectorThread })
        Assert.assertTrue("expected Dispatchers.Default workers, got $threads", threads.all { it.contains("DefaultDispatcher") })
    }
}
