package com.riffle.feature.library

import com.riffle.core.domain.AutoDownloadNextInSeriesPreferencesStore
import com.riffle.core.domain.CbzDownloadResult
import com.riffle.core.domain.CbzLocalSource
import com.riffle.core.domain.CbzOpenResult
import com.riffle.core.domain.CbzRepository
import com.riffle.core.domain.ConnectivityObserver
import com.riffle.core.domain.EpubDownloadResult
import com.riffle.core.domain.EpubRepository
import com.riffle.core.domain.LibraryObserver
import com.riffle.core.domain.PdfDownloadResult
import com.riffle.core.domain.PdfRepository
import com.riffle.core.models.Collection
import com.riffle.core.models.Library
import com.riffle.core.models.LibraryItem
import com.riffle.core.models.Series
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf

internal fun prefetchItem(
    id: String,
    sourceId: String = "src",
    format: com.riffle.core.models.EbookFormat = com.riffle.core.models.EbookFormat.Epub,
    isDownloaded: Boolean = false,
) = LibraryItem(
    id = id,
    libraryId = "lib",
    title = id,
    author = "",
    coverUrl = null,
    readingProgress = 0f,
    isCached = false,
    isDownloaded = isDownloaded,
    ebookFormat = format,
    sourceId = sourceId,
)

internal class FakeAutoDownloadStore(enabled: Boolean) : AutoDownloadNextInSeriesPreferencesStore {
    private val backing = MutableStateFlow(enabled)
    override val enabled: Flow<Boolean> = backing
    override suspend fun setEnabled(value: Boolean) { backing.value = value }
}

internal class FakeConnectivity(
    online: Boolean = true,
    private val metered: Boolean = false,
) : ConnectivityObserver {
    override val isOnline: StateFlow<Boolean> = MutableStateFlow(online)
    override fun isMetered(): Boolean = metered
}

internal class RecordingDownloadManager : DownloadManager {
    val startedKeys = mutableListOf<String>()
    private val _states = MutableStateFlow<Map<String, DownloadState>>(emptyMap())
    override val states: StateFlow<Map<String, DownloadState>> = _states
    fun seedState(key: String, state: DownloadState) { _states.value = _states.value + (key to state) }
    override fun start(key: String, work: suspend (onProgress: (Long, Long) -> Unit) -> DownloadState) {
        startedKeys += key
    }
    override fun startWithoutProgress(key: String, stateWhileRunning: DownloadState, work: suspend () -> DownloadState) {
        startedKeys += key
    }
    override fun cancel(key: String) = Unit
    override fun clear(key: String) = Unit
}

internal class FakeEpubRepo(private val result: EpubDownloadResult = EpubDownloadResult.Success) : EpubRepository {
    override suspend fun downloadEpub(item: LibraryItem, onProgress: (Long, Long) -> Unit) = result
    override suspend fun removeDownload(sourceId: String, itemId: String) = Unit
    override fun isDownloaded(sourceId: String, itemId: String) = false
    override fun isCached(sourceId: String, itemId: String) = false
    override suspend fun saveReadingPosition(sourceId: String, itemId: String, cfi: String) = Unit
}

internal class FakePdfRepo(private val result: PdfDownloadResult = PdfDownloadResult.Success) : PdfRepository {
    override suspend fun downloadPdf(item: LibraryItem, onProgress: (Long, Long) -> Unit) = result
    override suspend fun removeDownload(sourceId: String, itemId: String) = Unit
    override fun isDownloaded(sourceId: String, itemId: String) = false
    override fun isCached(sourceId: String, itemId: String) = false
    override suspend fun saveReadingPosition(sourceId: String, itemId: String, locatorJson: String) = Unit
}

internal class FakeCbzRepo(private val result: CbzDownloadResult = CbzDownloadResult.Success) : CbzRepository {
    override suspend fun openCbz(item: LibraryItem): CbzOpenResult = error("unused")
    override suspend fun downloadCbz(item: LibraryItem, onProgress: (Long, Long) -> Unit) = result
    override suspend fun removeDownload(sourceId: String, itemId: String) = Unit
    override fun isDownloaded(sourceId: String, itemId: String) = false
    override fun isCached(sourceId: String, itemId: String) = false
    override suspend fun saveReadingPosition(sourceId: String, itemId: String, locatorJson: String) = Unit
    override suspend fun supportsStreaming(sourceId: String) = false
    override suspend fun fetchStreamingPageImage(sourceId: String, itemId: String, pageIndex: Int, maxWidth: Int?): ByteArray = error("unused")
    override suspend fun awaitCachedSource(item: LibraryItem): CbzLocalSource? = null
}

internal class PrefetchFakeLibraryObserver(
    private val itemsBySourceAndId: Map<Pair<String, String>, LibraryItem> = emptyMap(),
    private val seriesIdByItem: Map<Pair<String, String>, String> = emptyMap(),
    private val seriesItems: Map<String, List<LibraryItem>> = emptyMap(),
) : LibraryObserver {
    override fun observeLibraries(): Flow<List<Library>> = flowOf(emptyList())
    override fun observeLibraries(sourceId: String): Flow<List<Library>> = flowOf(emptyList())
    override fun observeLibraryItems(libraryId: String): Flow<List<LibraryItem>> = flowOf(emptyList())
    override fun observeUngroupedLibraryItems(libraryId: String): Flow<List<LibraryItem>> = flowOf(emptyList())
    override fun observeInProgressItems(libraryId: String): Flow<List<LibraryItem>> = flowOf(emptyList())
    override fun observeFinishedItems(libraryId: String): Flow<List<LibraryItem>> = flowOf(emptyList())
    override fun observeRecentlyAddedItems(libraryId: String): Flow<List<LibraryItem>> = flowOf(emptyList())
    override fun observeAllBooks(libraryId: String): Flow<List<LibraryItem>> = flowOf(emptyList())
    override fun observeSeries(libraryId: String): Flow<List<Series>> = flowOf(emptyList())
    override fun observeCollections(libraryId: String): Flow<List<Collection>> = flowOf(emptyList())
    override fun observeSeriesItems(seriesId: String): Flow<List<LibraryItem>> = flowOf(seriesItems[seriesId] ?: emptyList())
    override fun observeContinueSeriesItems(libraryId: String): Flow<List<LibraryItem>> = flowOf(emptyList())
    override fun observeCollectionItems(collectionId: String): Flow<List<LibraryItem>> = flowOf(emptyList())
    override suspend fun getItem(itemId: String): LibraryItem? = itemsBySourceAndId.values.firstOrNull { it.id == itemId }
    override fun observeItem(itemId: String): Flow<LibraryItem?> = flowOf(getItemBlocking(itemId))
    override suspend fun getItem(sourceId: String, itemId: String): LibraryItem? = itemsBySourceAndId[sourceId to itemId]
    override suspend fun getLibrary(libraryId: String): Library? = null
    override suspend fun getSeriesIdForItem(sourceId: String, itemId: String): String? = seriesIdByItem[sourceId to itemId]
    private fun getItemBlocking(itemId: String): LibraryItem? = itemsBySourceAndId.values.firstOrNull { it.id == itemId }
}
