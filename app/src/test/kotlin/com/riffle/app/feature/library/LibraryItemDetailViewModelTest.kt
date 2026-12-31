package com.riffle.app.feature.library

import com.riffle.feature.library.DetailCapabilities
import com.riffle.feature.library.DownloadState
import com.riffle.feature.library.EpubDetails
import com.riffle.feature.library.EpubTocExtractor
import com.riffle.feature.library.LibraryItemDetailUiState
import com.riffle.feature.library.LibraryItemDetailUiState.Ready
import com.riffle.feature.library.LibraryItemDetailViewModel
import com.riffle.feature.library.LocalFileMetadataOverrideSaver
import com.riffle.feature.library.CoverImageCopier
import com.riffle.feature.library.PdfPageCountExtractor
import com.riffle.feature.library.BookImportState
import com.riffle.feature.library.UploadDestination
import com.riffle.core.data.ToReadRepository
import com.riffle.core.domain.AuthenticateResult
import com.riffle.core.domain.AudiobookCacheRepository
import com.riffle.core.domain.AudiobookDownloadRepository
import com.riffle.core.domain.JvmAudiobookCacheRepository
import com.riffle.core.domain.JvmAudiobookDownloadRepository
import com.riffle.core.domain.OpenableEpubRepository
import com.riffle.core.domain.JvmPdfRepository
import com.riffle.core.domain.AudiobookDownloadResult
import com.riffle.core.domain.AudiobookSession
import com.riffle.core.domain.CommitSourceResult
import com.riffle.core.models.Collection
import com.riffle.core.domain.PendingSource
import com.riffle.core.domain.SourceReachabilityObserver
import java.io.IOException
import com.riffle.core.models.EbookFormat
import com.riffle.core.domain.EpubDownloadResult
import com.riffle.core.domain.EpubOpenResult
import com.riffle.core.domain.EpubRepository
import com.riffle.core.models.Library
import com.riffle.core.models.LibraryItem
import com.riffle.core.domain.LibraryRefreshResult
import com.riffle.core.domain.LibraryObserver
import com.riffle.core.domain.LocalAvailabilityEvents
import com.riffle.core.domain.PdfDownloadResult
import com.riffle.core.domain.PdfOpenResult
import com.riffle.core.domain.PdfRepository
import com.riffle.core.models.Series
import com.riffle.core.models.Source
import com.riffle.core.domain.SourceRepository
import com.riffle.core.models.SourceUrl
import com.riffle.core.models.ProgressSyncCycleResult
import com.riffle.core.data.websource.WebSourceLibraryItemUpserter
import com.riffle.core.database.LibraryItemDao
import com.riffle.core.database.LibraryItemEntity
import com.riffle.core.database.LibraryItemMetadata
import com.riffle.core.domain.ReadingSessionRepository
import com.riffle.core.domain.StoredItemRef
import com.riffle.core.models.SessionPayload
import com.riffle.core.models.SyncSessionResult
import com.riffle.core.domain.TokenStorage
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import com.riffle.feature.library.BookImportManager
import com.riffle.feature.library.BookImportManagerImpl

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryItemDetailViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before fun setUp() { Dispatchers.setMain(testDispatcher) }
    @After fun tearDown() { Dispatchers.resetMain() }

    private val knownItem = LibraryItem(
        id = "item-1",
        libraryId = "lib-1",
        title = "Dune",
        author = "Frank Herbert",
        coverUrl = null,
        readingProgress = 0.5f,
        isCached = false,
        isDownloaded = false,
        ebookFormat = EbookFormat.Epub,
    )

    private fun fakeRepo(
        item: LibraryItem? = null,
        itemFlow: MutableStateFlow<LibraryItem?> = MutableStateFlow(item),
        sourceItem: LibraryItem? = item,
        sourceItemFlow: MutableStateFlow<LibraryItem?> = MutableStateFlow(sourceItem),
    ): LibraryObserver = object : LibraryObserver {
        override fun observeLibraries(): Flow<List<Library>> = MutableStateFlow(emptyList())
        override fun observeLibraries(sourceId: String): Flow<List<Library>> = observeLibraries()
        override fun observeLibraryItems(libraryId: String): Flow<List<LibraryItem>> = MutableStateFlow(emptyList())
        override fun observeUngroupedLibraryItems(libraryId: String): Flow<List<LibraryItem>> = MutableStateFlow(emptyList())
        override fun observeInProgressItems(libraryId: String): Flow<List<LibraryItem>> = MutableStateFlow(emptyList())
        override fun observeFinishedItems(libraryId: String): Flow<List<LibraryItem>> = MutableStateFlow(emptyList())
        override fun observeRecentlyAddedItems(libraryId: String): Flow<List<LibraryItem>> = MutableStateFlow(emptyList())
        override fun observeContinueSeriesItems(libraryId: String): Flow<List<LibraryItem>> = MutableStateFlow(emptyList())
        override fun observeAllBooks(libraryId: String): Flow<List<LibraryItem>> = MutableStateFlow(emptyList())
        override fun observeSeries(libraryId: String): Flow<List<Series>> = MutableStateFlow(emptyList())
        override fun observeCollections(libraryId: String): Flow<List<Collection>> = MutableStateFlow(emptyList())
        override fun observeSeriesItems(seriesId: String): Flow<List<LibraryItem>> = MutableStateFlow(emptyList())
        override fun observeCollectionItems(collectionId: String): Flow<List<LibraryItem>> = MutableStateFlow(emptyList())
        override suspend fun getItem(itemId: String): LibraryItem? = item
        override fun observeItem(itemId: String): Flow<LibraryItem?> = itemFlow
        override suspend fun getItem(sourceId: String, itemId: String): LibraryItem? = sourceItem
        override fun observeItem(sourceId: String, itemId: String): Flow<LibraryItem?> = sourceItemFlow
        override suspend fun getLibrary(libraryId: String): com.riffle.core.models.Library? = null
        override suspend fun getSeriesIdForItem(sourceId: String, itemId: String): String? = null
    }

    private fun throwingRepo(): LibraryObserver = object : LibraryObserver {
        override fun observeLibraries(): Flow<List<Library>> = MutableStateFlow(emptyList())
        override fun observeLibraries(sourceId: String): Flow<List<Library>> = observeLibraries()
        override fun observeLibraryItems(libraryId: String): Flow<List<LibraryItem>> = MutableStateFlow(emptyList())
        override fun observeUngroupedLibraryItems(libraryId: String): Flow<List<LibraryItem>> = MutableStateFlow(emptyList())
        override fun observeInProgressItems(libraryId: String): Flow<List<LibraryItem>> = MutableStateFlow(emptyList())
        override fun observeFinishedItems(libraryId: String): Flow<List<LibraryItem>> = MutableStateFlow(emptyList())
        override fun observeRecentlyAddedItems(libraryId: String): Flow<List<LibraryItem>> = MutableStateFlow(emptyList())
        override fun observeContinueSeriesItems(libraryId: String): Flow<List<LibraryItem>> = MutableStateFlow(emptyList())
        override fun observeAllBooks(libraryId: String): Flow<List<LibraryItem>> = MutableStateFlow(emptyList())
        override fun observeSeries(libraryId: String): Flow<List<Series>> = MutableStateFlow(emptyList())
        override fun observeCollections(libraryId: String): Flow<List<Collection>> = MutableStateFlow(emptyList())
        override fun observeSeriesItems(seriesId: String): Flow<List<LibraryItem>> = MutableStateFlow(emptyList())
        override fun observeCollectionItems(collectionId: String): Flow<List<LibraryItem>> = MutableStateFlow(emptyList())
        override suspend fun getItem(itemId: String): LibraryItem? = throw RuntimeException("DB unavailable")
        override fun observeItem(itemId: String): Flow<LibraryItem?> = MutableStateFlow(null)
        override suspend fun getItem(sourceId: String, itemId: String): LibraryItem? = getItem(itemId)
        override suspend fun getLibrary(libraryId: String): com.riffle.core.models.Library? = null
        override suspend fun getSeriesIdForItem(sourceId: String, itemId: String): String? = null
    }

    private val noOpServerRepo = object : SourceRepository {
        override fun observeAll(): Flow<List<Source>> = MutableStateFlow(emptyList())
        override suspend fun getActive(): Source? = null
        override suspend fun commit(pending: PendingSource, hiddenLibraryIds: Set<String>): CommitSourceResult =
            CommitSourceResult.Failure(IOException())
        override suspend fun setActive(sourceId: String) {}
        override suspend fun remove(sourceId: String) {}
        override suspend fun getSourceVersion(sourceId: String): String? = null
    }

    private val noOpTokenStorage = object : TokenStorage {
        override suspend fun getToken(sourceId: String): String? = null
        override suspend fun saveToken(sourceId: String, token: String) {}
        override suspend fun deleteToken(sourceId: String) {}
    }

    private class FakeEpubRepository(
        var downloadResult: EpubDownloadResult = EpubDownloadResult.Success,
        private val initialDownloaded: Boolean = false,
        cachedIds: Set<String> = emptySet(),
        // When set, downloadEpub suspends on this gate before completing — models an in-flight
        // download so a test can observe InProgress and then release it.
        private val gate: kotlinx.coroutines.CompletableDeferred<Unit>? = null,
    ) : OpenableEpubRepository {
        private var downloaded = initialDownloaded
        private val cached = cachedIds.toMutableSet()
        override suspend fun openEpub(item: LibraryItem): EpubOpenResult = throw UnsupportedOperationException()
        override suspend fun downloadEpub(item: LibraryItem, onProgress: (Long, Long) -> Unit): EpubDownloadResult {
            gate?.await()
            if (downloadResult is EpubDownloadResult.Success) {
                downloaded = true
                cached -= item.id
            }
            return downloadResult
        }
        override suspend fun removeDownload(sourceId: String, itemId: String) {
            downloaded = false
            cached -= itemId
        }
        override fun isDownloaded(sourceId: String, itemId: String): Boolean = downloaded
        override fun isCached(sourceId: String, itemId: String): Boolean = itemId in cached
        override suspend fun cacheEpub(sourceId: String, itemId: String, bytes: ByteArray) {}
        override suspend fun saveReadingPosition(sourceId: String, itemId: String, cfi: String) {}
        fun cache(itemId: String) {
            cached += itemId
        }
    }

    private class FakeReachabilityObserver(reachable: Boolean = true) : SourceReachabilityObserver {
        val state = MutableStateFlow(reachable)
        override val reachability: StateFlow<Map<String, Boolean>> = MutableStateFlow(emptyMap())
        override val anyUnreachable: StateFlow<Boolean> = MutableStateFlow(!reachable)
        override fun isReachable(sourceId: String): StateFlow<Boolean> = state
        override fun isReachableNow(sourceId: String): Boolean = state.value
    }

    private class FakePdfRepository(
        private val initialDownloaded: Boolean = false,
        cachedIds: Set<String> = emptySet(),
    ) : JvmPdfRepository {
        private var downloaded = initialDownloaded
        private val cached = cachedIds.toMutableSet()
        override suspend fun openPdf(item: LibraryItem): PdfOpenResult = throw UnsupportedOperationException()
        override suspend fun downloadPdf(item: LibraryItem, onProgress: (Long, Long) -> Unit): PdfDownloadResult {
            downloaded = true
            cached -= item.id
            return PdfDownloadResult.Success
        }
        override suspend fun removeDownload(sourceId: String, itemId: String) {
            downloaded = false
            cached -= itemId
        }
        override fun isDownloaded(sourceId: String, itemId: String): Boolean = downloaded
        override fun isCached(sourceId: String, itemId: String): Boolean = itemId in cached
        override suspend fun saveReadingPosition(sourceId: String, itemId: String, locatorJson: String) {}
    }

    private class FakeAudiobookDownloadRepository(
        private val initialDownloaded: Boolean = false,
        private val gate: kotlinx.coroutines.CompletableDeferred<Unit>? = null,
    ) : JvmAudiobookDownloadRepository {
        private var downloaded = initialDownloaded
        override fun isDownloaded(sourceId: String, itemId: String): Boolean = downloaded
        override fun localSession(sourceId: String, itemId: String): AudiobookSession? = null
        override suspend fun download(
            sourceId: String,
            itemId: String,
            onProgress: (downloaded: Long, total: Long) -> Unit,
        ): AudiobookDownloadResult {
            gate?.await()
            downloaded = true
            return AudiobookDownloadResult.Success
        }
        override suspend fun remove(sourceId: String, itemId: String): Long {
            downloaded = false
            return 0L
        }
    }

    private class FakeAudiobookCacheRepository(
        cachedIds: Set<String> = emptySet(),
    ) : JvmAudiobookCacheRepository {
        private val cached = cachedIds.toMutableSet()
        override fun isCached(sourceId: String, itemId: String): Boolean = itemId in cached
        override fun localSession(sourceId: String, itemId: String): AudiobookSession? = null
        override suspend fun awaitCachedAudiobook(sourceId: String, itemId: String, session: AudiobookSession) {
            cached += itemId
        }
        override suspend fun remove(sourceId: String, itemId: String): Long {
            cached -= itemId
            return 0L
        }
        fun cache(itemId: String) {
            cached += itemId
        }
    }

    private class FakeLocalAvailabilityEvents : LocalAvailabilityEvents {
        private val _changes = MutableSharedFlow<StoredItemRef>(extraBufferCapacity = 16)
        override val changes: Flow<StoredItemRef> = _changes

        override fun notifyChanged(sourceId: String, itemId: String) {
            _changes.tryEmit(StoredItemRef(sourceId, itemId))
        }
    }

    private val noOpSessionRepository = object : ReadingSessionRepository {
        override suspend fun syncProgress(itemId: String, payload: SessionPayload): SyncSessionResult = SyncSessionResult.Success
        override suspend fun runSyncCycle(itemId: String, payload: SessionPayload, sourceId: String?): ProgressSyncCycleResult = ProgressSyncCycleResult.InSync
        override suspend fun markFinished(sourceId: String, itemId: String, finished: Boolean) = Unit
        override suspend fun touchOpenTimestamp(itemId: String) = Unit
    }

    /** Records every (itemId, finished) handed to markFinished so a test can assert the fan-out. */
    private class RecordingSessionRepository : ReadingSessionRepository {
        val markFinishedCalls = mutableListOf<Pair<String, Boolean>>()
        override suspend fun syncProgress(itemId: String, payload: SessionPayload): SyncSessionResult = SyncSessionResult.Success
        override suspend fun runSyncCycle(itemId: String, payload: SessionPayload, sourceId: String?): ProgressSyncCycleResult = ProgressSyncCycleResult.InSync
        override suspend fun markFinished(sourceId: String, itemId: String, finished: Boolean) { markFinishedCalls += itemId to finished }
        override suspend fun touchOpenTimestamp(itemId: String) = Unit
    }

    private class NoopPlaylistsRepository : com.riffle.core.data.PlaylistsRepository {
        override fun observePlaylists(rootId: String) = flowOf(emptyList<com.riffle.core.catalog.CatalogPlaylist>())
        override suspend fun refresh(rootId: String) = true
        override suspend fun getPlaylist(rootId: String, playlistId: String) = null
        override suspend fun createPlaylist(rootId: String, name: String, initialItemId: String?) = throw UnsupportedOperationException()
        override suspend fun addItemToPlaylist(rootId: String, playlistId: String, itemId: String) = false
        override suspend fun removeItemFromPlaylist(rootId: String, playlistId: String, itemId: String) = false
    }

    private class FakePlaylistsRepository(
        initial: List<com.riffle.core.models.CatalogPlaylist> = emptyList(),
    ) : com.riffle.core.data.PlaylistsRepository {
        val flow = MutableStateFlow(initial)
        override fun observePlaylists(rootId: String): Flow<List<com.riffle.core.models.CatalogPlaylist>> = flow
        override suspend fun refresh(rootId: String) = true
        override suspend fun getPlaylist(rootId: String, playlistId: String) = null
        override suspend fun createPlaylist(rootId: String, name: String, initialItemId: String?) = throw UnsupportedOperationException()
        override suspend fun addItemToPlaylist(rootId: String, playlistId: String, itemId: String) = false
        override suspend fun removeItemFromPlaylist(rootId: String, playlistId: String, itemId: String) = false
    }

    private class FakeToReadRepository(
        initial: Set<String> = emptySet(),
        var addResult: Boolean = true,
        var removeResult: Boolean = true,
    ) : ToReadRepository {
        val state = mutableSetOf<String>().also { it += initial }
        val addCalls = mutableListOf<Pair<String, String>>()
        val removeCalls = mutableListOf<Pair<String, String>>()
        val callLog = mutableListOf<String>()

        override fun observeToReadItemIds(libraryId: String): Flow<Set<String>> = flowOf(state.toSet())

        override suspend fun refresh(libraryId: String): Boolean {
            callLog += "refresh"
            return true
        }

        override suspend fun refreshForSource(sourceId: String, libraryId: String): Boolean {
            callLog += "refreshForSource"
            return true
        }

        override suspend fun isInToRead(libraryItemId: String, libraryId: String): Boolean {
            callLog += "isInToRead"
            return libraryItemId in state
        }

        override suspend fun isInToReadForSource(sourceId: String, libraryItemId: String, libraryId: String): Boolean {
            callLog += "isInToRead"
            return libraryItemId in state
        }

        override suspend fun addToToRead(libraryItemId: String, libraryId: String): Boolean {
            addCalls += libraryItemId to libraryId
            if (addResult) state += libraryItemId
            return addResult
        }

        override suspend fun addToToReadForSource(sourceId: String, libraryItemId: String, libraryId: String): Boolean {
            addCalls += libraryItemId to libraryId
            if (addResult) state += libraryItemId
            return addResult
        }

        override suspend fun removeFromToRead(libraryItemId: String, libraryId: String): Boolean {
            removeCalls += libraryItemId to libraryId
            if (removeResult) state -= libraryItemId
            return removeResult
        }

        override suspend fun removeFromToReadForSource(sourceId: String, libraryItemId: String, libraryId: String): Boolean {
            removeCalls += libraryItemId to libraryId
            if (removeResult) state -= libraryItemId
            return removeResult
        }
    }

    /** refreshForSource() suspends forever, modelling a slow/unreachable server. */
    private class BlockingRefreshToReadRepository : ToReadRepository {
        override fun observeToReadItemIds(libraryId: String): Flow<Set<String>> = flowOf(emptySet())
        override suspend fun refresh(libraryId: String): Boolean = kotlinx.coroutines.awaitCancellation()
        override suspend fun refreshForSource(sourceId: String, libraryId: String): Boolean = kotlinx.coroutines.awaitCancellation()
        override suspend fun isInToRead(libraryItemId: String, libraryId: String): Boolean = false
        override suspend fun addToToRead(libraryItemId: String, libraryId: String): Boolean = true
        override suspend fun removeFromToRead(libraryItemId: String, libraryId: String): Boolean = true
    }

    private fun makeVm(
        repo: LibraryObserver,
        itemId: String = "item-1",
        epubRepository: EpubRepository = FakeEpubRepository(),
        ebookCfiTranslatorFactory: com.riffle.core.domain.EbookCfiTranslatorFactory = io.mockk.mockk(relaxed = true),
        audiobookPositionStore: com.riffle.core.domain.AudiobookPositionStore = io.mockk.mockk(relaxed = true),
        pdfRepository: PdfRepository = FakePdfRepository(),
        cbzRepository: com.riffle.core.domain.CbzRepository = NoopCbzRepository(),
        toReadRepo: ToReadRepository = FakeToReadRepository(),
        playlistsRepository: com.riffle.core.data.PlaylistsRepository = NoopPlaylistsRepository(),
        sourceRepository: SourceRepository = noOpServerRepo,
        reachabilityObserver: SourceReachabilityObserver = FakeReachabilityObserver(),
        downloadManager: DownloadManager = DownloadManager(kotlinx.coroutines.CoroutineScope(testDispatcher)),
        bookImportManager: BookImportManager = BookImportManagerImpl(kotlinx.coroutines.CoroutineScope(testDispatcher)),
        sessionRepository: ReadingSessionRepository = noOpSessionRepository,
        readaloudLinkRepository: com.riffle.core.domain.ReadaloudLinkRepository = NoopReadaloudLinkRepository,
        readaloudAudioRepository: com.riffle.core.domain.ReadaloudAudioRepository = NoopReadaloudAudioRepository,
        audiobookDownloadRepository: AudiobookDownloadRepository = NoopAudiobookDownloadRepository,
        audiobookCacheRepository: AudiobookCacheRepository = NoopAudiobookCacheRepository,
        localAvailabilityEvents: LocalAvailabilityEvents = FakeLocalAvailabilityEvents(),
        crossEpubIndexBuildTrigger: com.riffle.core.data.CrossEpubIndexBuildTrigger = RecordingBuildTrigger(),
        epubTocExtractor: EpubTocExtractor = io.mockk.mockk<EpubTocExtractor>().also { uc ->
            io.mockk.coEvery { uc.extractDetails(any<com.riffle.core.models.LibraryItem>()) } returns
                EpubDetails(emptyList(), null)
        },
        pdfPageCountExtractor: PdfPageCountExtractor =
            io.mockk.mockk<PdfPageCountExtractor>().also { uc ->
                io.mockk.coEvery { uc.extract(any<com.riffle.core.models.LibraryItem>()) } returns null
            },
        fetchAudiobookChaptersUseCase: com.riffle.feature.library.FetchAudiobookChaptersUseCase = io.mockk.mockk<com.riffle.feature.library.FetchAudiobookChaptersUseCase>().also { uc ->
            io.mockk.coEvery { uc(any<com.riffle.core.models.LibraryItem>()) } returns emptyList<com.riffle.core.domain.AudiobookChapter>()
        },
        catalogRegistryOverride: com.riffle.core.catalog.CatalogRegistry = detailFakeCatalogRegistry(),
        libraryRefresher: com.riffle.core.domain.LibraryRefresher = com.riffle.app.testing.NoopLibraryRefresher,
        saveLocalFileMetadataOverride: LocalFileMetadataOverrideSaver = io.mockk.mockk(relaxed = true),
        copyCoverImage: CoverImageCopier = io.mockk.mockk(relaxed = true),
        webSourceLibraryItemUpserter: com.riffle.feature.library.WebSourceLibraryItemUpserter = noopWebSourceUpserter(),
        sourceId: String? = null,
    ) = LibraryItemDetailViewModel(
        itemId = itemId,
        sourceId = sourceId,
        libraryObserver = repo,
        recordItemOpened = com.riffle.app.testing.NoopRecordItemOpened(),
        updateReadingProgressUseCase = com.riffle.app.testing.NoopUpdateReadingProgress(),
        markReadAcrossDimensions = com.riffle.core.domain.usecase.MarkReadAcrossDimensions(
            libraryMutator = com.riffle.app.testing.NoopLibraryMutator,
            readingSessionRepository = sessionRepository,
            readaloudLinkRepository = readaloudLinkRepository,
            sourceRepository = sourceRepository,
        ),
        sourceRepository = sourceRepository,
        tokenStorage = noOpTokenStorage,
        epubRepository = epubRepository,
        ebookCfiTranslatorFactory = ebookCfiTranslatorFactory,
        audiobookPositionStore = audiobookPositionStore,
        pdfRepository = pdfRepository,
        cbzRepository = cbzRepository,
        toReadRepository = toReadRepo,
        playlistsRepository = playlistsRepository,
        readaloudLinkRepository = readaloudLinkRepository,
        readaloudAudioRepository = readaloudAudioRepository,
        audiobookDownloadRepository = audiobookDownloadRepository,
        audiobookCacheRepository = audiobookCacheRepository,
        localAvailabilityEvents = localAvailabilityEvents,
        readaloudOfflineDownloader = object : com.riffle.feature.library.ReadaloudOfflineDownloader {
            // Not streaming-eligible in these tests → null routes to the bundle download path.
            override suspend fun download(storytellerSourceId: String, storytellerBookId: String, onProgress: (Float) -> Unit): Boolean? = null
        },
        reachabilityObserver = reachabilityObserver,
        downloadManager = downloadManager,
        bookImportManager = bookImportManager,
        crossEpubIndexBuildTrigger = crossEpubIndexBuildTrigger,
        sidecarPrefetcher = { _, _ -> },
        epubTocExtractor = epubTocExtractor,
        pdfPageCountExtractor = pdfPageCountExtractor,
        fetchAudiobookChaptersUseCase = fetchAudiobookChaptersUseCase,
        catalogRegistry = catalogRegistryOverride,
        libraryRefresher = libraryRefresher,
        saveLocalFileMetadataOverride = saveLocalFileMetadataOverride,
        copyCoverImage = copyCoverImage,
        readingSpeedStore = object : com.riffle.core.domain.ReadingSpeedStore {
            override val speedSecPerPosition = flowOf(63.0)
            override suspend fun updateSpeed(newSecPerPosition: Double) = Unit
        },
        webSourceLibraryItemUpserter = webSourceLibraryItemUpserter,
        dispatchers = object : com.riffle.core.domain.DispatcherProvider {
            private val d = kotlinx.coroutines.Dispatchers.Unconfined
            override val main = d; override val mainImmediate = d; override val io = d; override val default = d
        },
    )

    private fun adaptingSaveLocalFileMetadataOverride(dao: com.riffle.core.database.LocalFileMetadataOverrideDao): LocalFileMetadataOverrideSaver {
        val concrete = com.riffle.core.data.localfiles.SaveLocalFileMetadataOverrideUseCase(dao)
        return object : LocalFileMetadataOverrideSaver {
            override suspend fun invoke(sourceId: String, sourceItemId: String, title: String?, author: String?, seriesName: String?, seriesIndex: Double?, coverUrl: String?) =
                concrete(sourceId, sourceItemId, title, author, seriesName, seriesIndex, coverUrl)
        }
    }

    private fun noopWebSourceUpserter(): com.riffle.feature.library.WebSourceLibraryItemUpserter =
        object : com.riffle.feature.library.WebSourceLibraryItemUpserter {
            override suspend fun upsert(sourceId: String, item: com.riffle.core.catalog.CatalogItem) {}
        }

    private fun adaptingWebSourceLibraryItemUpserter(dao: LibraryItemDao): com.riffle.feature.library.WebSourceLibraryItemUpserter {
        val concrete = com.riffle.core.data.websource.WebSourceLibraryItemUpserter(dao)
        return object : com.riffle.feature.library.WebSourceLibraryItemUpserter {
            override suspend fun upsert(sourceId: String, item: com.riffle.core.catalog.CatalogItem) =
                concrete.upsert(sourceId, item)
        }
    }

    // These tests exercise ViewModel state and side-effects; none read Ready.capabilities.
    // Returning null keeps the fake tiny.
    private fun detailFakeCatalogRegistry(): com.riffle.core.catalog.CatalogRegistry =
        object : com.riffle.core.catalog.CatalogRegistry {
            override suspend fun forActive(): com.riffle.core.catalog.Catalog? = null
            override suspend fun forSource(source: com.riffle.core.models.Source): com.riffle.core.catalog.Catalog? = null
            override suspend fun forSourceId(sourceId: String): com.riffle.core.catalog.Catalog? = null
        }

    /** Records the links handed to the index-build trigger (the download-complete trigger, ADR 0037). */
    private class RecordingBuildTrigger : com.riffle.core.data.CrossEpubIndexBuildTrigger {
        val enqueued = mutableListOf<com.riffle.core.models.ReadaloudLink>()
        override fun enqueueBuild(link: com.riffle.core.models.ReadaloudLink) { enqueued += link }
    }

    private fun linkRepoReturning(link: com.riffle.core.models.ReadaloudLink) =
        object : com.riffle.core.domain.ReadaloudLinkRepository {
            override fun observeAll() = flowOf(listOf(link))
            override fun observeLinkedAbsItemIds() = flowOf(setOf(link.absLibraryItemId))
            override suspend fun findByAbsItem(absSourceId: String, absLibraryItemId: String) = link
            override suspend fun findByStorytellerBook(storytellerSourceId: String, storytellerBookId: String) = listOf(link)
            override suspend fun unlinkAbsItem(absSourceId: String, absLibraryItemId: String) = Unit
            override suspend fun countForSource(sourceId: String) = 1
        }

    /**
     * A link repo where the opened item and [allLinks] all share one Storyteller book — models a
     * readaloud's ebook + audiobook as two coupled ABS items.
     */
    private fun linkRepoCoupling(allLinks: List<com.riffle.core.models.ReadaloudLink>) =
        object : com.riffle.core.domain.ReadaloudLinkRepository {
            override fun observeAll() = flowOf(allLinks)
            override fun observeLinkedAbsItemIds() = flowOf(allLinks.map { it.absLibraryItemId }.toSet())
            override suspend fun findByAbsItem(absSourceId: String, absLibraryItemId: String) =
                allLinks.firstOrNull { it.absSourceId == absSourceId && it.absLibraryItemId == absLibraryItemId }
            override suspend fun findByStorytellerBook(storytellerSourceId: String, storytellerBookId: String) =
                allLinks.filter { it.storytellerSourceId == storytellerSourceId && it.storytellerBookId == storytellerBookId }
            override suspend fun unlinkAbsItem(absSourceId: String, absLibraryItemId: String) = Unit
            override suspend fun countForSource(sourceId: String) = allLinks.size
        }

    private fun serverRepoReturning(server: Source) = object : SourceRepository {
        override fun observeAll(): Flow<List<Source>> = MutableStateFlow(listOf(server))
        override suspend fun getActive(): Source? = server
        override suspend fun commit(pending: PendingSource, hiddenLibraryIds: Set<String>): CommitSourceResult =
            CommitSourceResult.Failure(IOException())
        override suspend fun setActive(sourceId: String) {}
        override suspend fun remove(sourceId: String) {}
        override suspend fun getSourceVersion(sourceId: String): String? = null
    }

    // --- isInAnyPlaylist ---

    @Test
    fun `isInAnyPlaylist is false when no playlist contains the item`() = runTest(testDispatcher) {
        val playlists = FakePlaylistsRepository(
            initial = listOf(
                com.riffle.core.models.CatalogPlaylist(id = "pl-1", rootId = "lib-1", name = "Q", bookCount = 1, itemIds = listOf("other-item")),
            ),
        )
        val vm = makeVm(fakeRepo(knownItem), playlistsRepository = playlists)
        backgroundScope.launch { vm.uiState.collect {} }
        backgroundScope.launch { vm.isInAnyPlaylist.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        assertFalse(vm.isInAnyPlaylist.value)
    }

    @Test
    fun `isInAnyPlaylist is true when a playlist contains the item`() = runTest(testDispatcher) {
        val playlists = FakePlaylistsRepository(
            initial = listOf(
                com.riffle.core.models.CatalogPlaylist(id = "pl-1", rootId = "lib-1", name = "Q", bookCount = 1, itemIds = listOf("item-1")),
            ),
        )
        val vm = makeVm(fakeRepo(knownItem), playlistsRepository = playlists)
        backgroundScope.launch { vm.uiState.collect {} }
        backgroundScope.launch { vm.isInAnyPlaylist.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue(vm.isInAnyPlaylist.value)
    }

    @Test
    fun `isInAnyPlaylist updates reactively when playlist membership changes`() = runTest(testDispatcher) {
        val playlists = FakePlaylistsRepository()
        val vm = makeVm(fakeRepo(knownItem), playlistsRepository = playlists)
        backgroundScope.launch { vm.uiState.collect {} }
        backgroundScope.launch { vm.isInAnyPlaylist.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()
        assertFalse(vm.isInAnyPlaylist.value)

        playlists.flow.value = listOf(
            com.riffle.core.models.CatalogPlaylist(id = "pl-1", rootId = "lib-1", name = "Q", bookCount = 1, itemIds = listOf("item-1")),
        )
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue(vm.isInAnyPlaylist.value)
    }

    // --- existing uiState tests ---

    @Test
    fun `uiState is Loading before repository responds`() = runTest {
        val vm = makeVm(fakeRepo(knownItem))
        assertEquals(LibraryItemDetailUiState.Loading, vm.uiState.value)
    }

    @Test
    fun `uiState is Ready with the item when repository returns it`() = runTest {
        val vm = makeVm(fakeRepo(knownItem))
        backgroundScope.launch { vm.uiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        // hasPlaylists is now universally true because ToReadRepository has a local fallback for
        // Sources without a server-side PlaylistsCapability (see LocalToReadStore).
        assertEquals(
            LibraryItemDetailUiState.Ready(
                knownItem,
                capabilities = DetailCapabilities(hasSeries = false, hasPlaylists = true, hasAudiobookMedia = false),
            ),
            vm.uiState.value,
        )
    }

    @Test
    fun `uiState uses explicit source id when details are opened from cross-source downloads`() = runTest {
        val downloadedItem = knownItem.copy(
            id = "downloaded-1",
            sourceId = "other-source",
            libraryId = "other-library",
        )
        val vm = makeVm(
            fakeRepo(item = null, sourceItem = downloadedItem),
            itemId = downloadedItem.id,
            sourceId = downloadedItem.sourceId,
        )
        backgroundScope.launch { vm.uiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        val ready = vm.uiState.value as? LibraryItemDetailUiState.Ready
        assertEquals(downloadedItem, ready?.item)
    }

    @Test
    fun `uiState is Error when repository returns null`() = runTest {
        val vm = makeVm(fakeRepo(item = null))
        backgroundScope.launch { vm.uiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(LibraryItemDetailUiState.Error, vm.uiState.value)
    }

    @Test
    fun `uiState is Error when repository throws`() = runTest {
        val vm = makeVm(throwingRepo())
        backgroundScope.launch { vm.uiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(LibraryItemDetailUiState.Error, vm.uiState.value)
    }

    // Regression for "book details shows a different (stale) progress than the reader." The screen
    // is retained on the back stack while the user reads; the reader persists new readingProgress to
    // the DB on close. A one-shot getItem snapshot would keep showing the pre-reading value, so the
    // VM observes the item row and patches the live progress into the Ready state.
    @Test
    fun `readingProgress updates reactively when the item row changes after reading`() = runTest {
        val itemFlow = MutableStateFlow<LibraryItem?>(knownItem) // starts at 0.5
        val vm = makeVm(fakeRepo(knownItem, itemFlow))
        backgroundScope.launch { vm.uiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(0.5f, (vm.uiState.value as Ready).item.readingProgress)

        // Reader closes and writes 0.8 to the DB; the observed row re-emits.
        itemFlow.value = knownItem.copy(readingProgress = 0.8f)
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(0.8f, (vm.uiState.value as Ready).item.readingProgress)
    }

    /**
     * Records refreshItemProgress calls so the test can pin that VM.refreshItemProgress() actually
     * dispatches. Without this pin, a refactor that no-ops the VM method body would keep tests
     * green while silently breaking the details-ON_RESUME sync feature.
     */
    private class RecordingLibraryRefresher : com.riffle.core.domain.LibraryRefresher {
        val refreshItemProgressCalls = mutableListOf<Pair<String, String>>()
        override suspend fun refreshLibraries() = LibraryRefreshResult.Success
        override suspend fun refreshLibraryItems(libraryId: String) = LibraryRefreshResult.Success
        override suspend fun refreshSeries(libraryId: String) = LibraryRefreshResult.Success
        override suspend fun refreshCollections(libraryId: String) = LibraryRefreshResult.Success
        override suspend fun refreshItemProgress(sourceId: String, itemId: String): LibraryRefreshResult {
            refreshItemProgressCalls += sourceId to itemId
            return LibraryRefreshResult.Success
        }
    }

    @Test
    fun `refreshItemProgress dispatches to the LibraryRefresher with the active source id and vm item id`() = runTest {
        val recorder = RecordingLibraryRefresher()
        val serverSource = Source(
            id = "srv-1",
            url = SourceUrl.parse("https://abs.example.com")!!,
            isActive = true,
            insecureConnectionAllowed = false,
            username = "u",
        )
        val vm = makeVm(
            fakeRepo(knownItem),
            sourceRepository = serverRepoReturning(serverSource),
            libraryRefresher = recorder,
        )
        backgroundScope.launch { vm.uiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        vm.refreshItemProgress()
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(listOf("srv-1" to "item-1"), recorder.refreshItemProgressCalls)
    }

    /**
     * Regression pin for the cold-open / deep-link case: ON_RESUME can fire while uiState is still
     * Loading (init's async item fetch hasn't completed). The refresh MUST still dispatch, or the
     * whole details-ON_RESUME sync silently drops for the case it was added to cover.
     */
    @Test
    fun `refreshItemProgress dispatches even when uiState is still Loading (cold-open race)`() = runTest {
        val recorder = RecordingLibraryRefresher()
        val serverSource = Source(
            id = "srv-1",
            url = SourceUrl.parse("https://abs.example.com")!!,
            isActive = true,
            insecureConnectionAllowed = false,
            username = "u",
        )
        val vm = makeVm(
            fakeRepo(knownItem),
            sourceRepository = serverRepoReturning(serverSource),
            libraryRefresher = recorder,
        )
        // Deliberately do NOT advanceUntilIdle before calling — mirrors ON_RESUME firing before the
        // async init has settled Ready.
        assertEquals(LibraryItemDetailUiState.Loading, vm.uiState.value)
        vm.refreshItemProgress()
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(listOf("srv-1" to "item-1"), recorder.refreshItemProgressCalls)
    }

    // --- downloadState tests ---

    @Test
    fun `downloadState is NotDownloaded when item is not in downloads store`() = runTest {
        val vm = makeVm(fakeRepo(knownItem), epubRepository = FakeEpubRepository(initialDownloaded = false))
        backgroundScope.launch { vm.downloadState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(DownloadState.NotDownloaded, vm.downloadState.value)
    }

    @Test
    fun `downloadState is Downloaded when item is already in downloads store`() = runTest {
        val vm = makeVm(fakeRepo(knownItem), epubRepository = FakeEpubRepository(initialDownloaded = true))
        backgroundScope.launch { vm.downloadState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(DownloadState.Downloaded, vm.downloadState.value)
    }

    @Test
    fun `downloadState is Cached when epub is only in cache store`() = runTest {
        val vm = makeVm(
            fakeRepo(knownItem),
            epubRepository = FakeEpubRepository(cachedIds = setOf(knownItem.id)),
        )
        backgroundScope.launch { vm.downloadState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(DownloadState.Cached, vm.downloadState.value)
    }

    @Test
    fun `downloadState is Cached when pdf is only in cache store`() = runTest {
        val pdfItem = knownItem.copy(ebookFormat = EbookFormat.Pdf)
        val vm = makeVm(
            fakeRepo(pdfItem),
            pdfRepository = FakePdfRepository(cachedIds = setOf(pdfItem.id)),
        )
        backgroundScope.launch { vm.downloadState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(DownloadState.Cached, vm.downloadState.value)
    }

    @Test
    fun `downloadState is Cached when comic is only in cache store`() = runTest {
        val comicItem = knownItem.copy(ebookFormat = EbookFormat.Cbz)
        val vm = makeVm(
            fakeRepo(comicItem),
            cbzRepository = NoopCbzRepository(cached = true),
        )
        backgroundScope.launch { vm.downloadState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(DownloadState.Cached, vm.downloadState.value)
    }

    @Test
    fun `audiobookDownloadState is Cached when audiobook is only in cache store`() = runTest {
        val audiobookItem = knownItem.copy(ebookFormat = EbookFormat.Unsupported, hasAudio = true)
        val vm = makeVm(
            fakeRepo(audiobookItem),
            audiobookCacheRepository = FakeAudiobookCacheRepository(cachedIds = setOf(audiobookItem.id)),
        )
        backgroundScope.launch { vm.audiobookDownloadState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(DownloadState.Cached, vm.audiobookDownloadState.value)
    }

    @Test
    fun `startDownload transitions NotDownloaded to InProgress then Downloaded`() = runTest {
        val fakeEpub = FakeEpubRepository()
        val vm = makeVm(fakeRepo(knownItem), epubRepository = fakeEpub)
        backgroundScope.launch { vm.downloadState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        vm.startDownload()
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(DownloadState.Downloaded, vm.downloadState.value)
    }

    @Test
    fun `startDownload promotes cached readable item without showing download progress`() = runTest {
        val manager = DownloadManager(kotlinx.coroutines.CoroutineScope(testDispatcher))
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val fakeEpub = FakeEpubRepository(cachedIds = setOf(knownItem.id), gate = gate)
        val vm = makeVm(fakeRepo(knownItem), epubRepository = fakeEpub, downloadManager = manager)
        backgroundScope.launch { vm.downloadState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(DownloadState.Cached, vm.downloadState.value)

        vm.startDownload()
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(DownloadState.Cached, vm.downloadState.value)
        gate.complete(Unit)
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(DownloadState.Downloaded, vm.downloadState.value)
    }

    @Test
    fun `onDownloadAudiobook promotes cached audiobook without showing download progress`() = runTest {
        val audiobookItem = knownItem.copy(ebookFormat = EbookFormat.Unsupported, hasAudio = true)
        val manager = DownloadManager(kotlinx.coroutines.CoroutineScope(testDispatcher))
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val downloadRepository = FakeAudiobookDownloadRepository(gate = gate)
        val cacheRepository = FakeAudiobookCacheRepository(cachedIds = setOf(audiobookItem.id))
        val vm = makeVm(
            fakeRepo(audiobookItem),
            downloadManager = manager,
            audiobookDownloadRepository = downloadRepository,
            audiobookCacheRepository = cacheRepository,
        )
        backgroundScope.launch { vm.audiobookDownloadState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(DownloadState.Cached, vm.audiobookDownloadState.value)

        vm.onDownloadAudiobook()
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(DownloadState.Cached, vm.audiobookDownloadState.value)
        gate.complete(Unit)
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(DownloadState.Downloaded, vm.audiobookDownloadState.value)
    }

    @Test
    fun `removeDownload after cached item was downloaded does not reveal cached state again`() = runTest {
        val fakeEpub = FakeEpubRepository(cachedIds = setOf(knownItem.id))
        val vm = makeVm(fakeRepo(knownItem), epubRepository = fakeEpub)
        backgroundScope.launch { vm.downloadState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(DownloadState.Cached, vm.downloadState.value)

        vm.startDownload()
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(DownloadState.Downloaded, vm.downloadState.value)

        vm.removeDownload()
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(DownloadState.NotDownloaded, vm.downloadState.value)
        assertFalse((vm.uiState.value as Ready).isCachedOrDownloaded)
    }

    @Test
    fun `remove audiobook download after cached audiobook was downloaded does not reveal cached state again`() = runTest {
        val audiobookItem = knownItem.copy(ebookFormat = EbookFormat.Unsupported, hasAudio = true)
        val downloadRepository = FakeAudiobookDownloadRepository()
        val cacheRepository = FakeAudiobookCacheRepository(cachedIds = setOf(audiobookItem.id))
        val vm = makeVm(
            fakeRepo(audiobookItem),
            audiobookDownloadRepository = downloadRepository,
            audiobookCacheRepository = cacheRepository,
        )
        backgroundScope.launch { vm.audiobookDownloadState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(DownloadState.Cached, vm.audiobookDownloadState.value)

        vm.onDownloadAudiobook()
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(DownloadState.Downloaded, vm.audiobookDownloadState.value)

        vm.onRemoveAudiobook()
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(DownloadState.NotDownloaded, vm.audiobookDownloadState.value)
    }

    @Test
    fun `removeDownload emits download removed snackbar`() = runTest(testDispatcher) {
        val fakeEpub = FakeEpubRepository(initialDownloaded = true)
        val vm = makeVm(fakeRepo(knownItem), epubRepository = fakeEpub)
        val snackbarMessages = mutableListOf<String>()
        val collectorJob = launch(start = CoroutineStart.UNDISPATCHED) {
            vm.snackbarEvents.collect { snackbarMessages += it }
        }
        backgroundScope.launch { vm.uiState.collect {} }
        backgroundScope.launch { vm.downloadState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        vm.removeDownload()
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(listOf("Download removed"), snackbarMessages)
        collectorJob.cancel()
    }

    @Test
    fun `onRemoveAudiobook emits download removed snackbar`() = runTest(testDispatcher) {
        val audiobookItem = knownItem.copy(ebookFormat = EbookFormat.Unsupported, hasAudio = true)
        val vm = makeVm(
            fakeRepo(audiobookItem),
            audiobookDownloadRepository = FakeAudiobookDownloadRepository(initialDownloaded = true),
        )
        val snackbarMessages = mutableListOf<String>()
        val collectorJob = launch(start = CoroutineStart.UNDISPATCHED) {
            vm.snackbarEvents.collect { snackbarMessages += it }
        }
        backgroundScope.launch { vm.uiState.collect {} }
        backgroundScope.launch { vm.audiobookDownloadState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        vm.onRemoveAudiobook()
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(listOf("Download removed"), snackbarMessages)
        collectorJob.cancel()
    }

    @Test
    fun `refreshLocalAvailability updates downloadState when reader has cached the epub`() = runTest {
        val fakeEpub = FakeEpubRepository()
        val vm = makeVm(fakeRepo(knownItem), epubRepository = fakeEpub)
        backgroundScope.launch { vm.downloadState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(DownloadState.NotDownloaded, vm.downloadState.value)

        fakeEpub.cache(knownItem.id)
        vm.refreshLocalAvailability()
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(DownloadState.Cached, vm.downloadState.value)
        assertTrue((vm.uiState.value as Ready).isCachedOrDownloaded)
    }

    @Test
    fun `refreshLocalAvailability updates audiobookDownloadState when player has cached the audiobook`() = runTest {
        val audiobookItem = knownItem.copy(ebookFormat = EbookFormat.Unsupported, hasAudio = true)
        val cacheRepository = FakeAudiobookCacheRepository()
        val vm = makeVm(
            fakeRepo(audiobookItem),
            audiobookCacheRepository = cacheRepository,
        )
        backgroundScope.launch { vm.audiobookDownloadState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(DownloadState.NotDownloaded, vm.audiobookDownloadState.value)

        cacheRepository.cache(audiobookItem.id)
        vm.refreshLocalAvailability()
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(DownloadState.Cached, vm.audiobookDownloadState.value)
    }

    @Test
    fun `audiobookDownloadState updates when player cache completes while details is still open`() = runTest {
        val audiobookItem = knownItem.copy(ebookFormat = EbookFormat.Unsupported, hasAudio = true)
        val cacheRepository = FakeAudiobookCacheRepository()
        val localAvailabilityEvents = FakeLocalAvailabilityEvents()
        val vm = makeVm(
            fakeRepo(audiobookItem),
            audiobookCacheRepository = cacheRepository,
            localAvailabilityEvents = localAvailabilityEvents,
        )
        backgroundScope.launch { vm.audiobookDownloadState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(DownloadState.NotDownloaded, vm.audiobookDownloadState.value)

        cacheRepository.cache(audiobookItem.id)
        localAvailabilityEvents.notifyChanged(audiobookItem.sourceId, audiobookItem.id)
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(DownloadState.Cached, vm.audiobookDownloadState.value)
    }

    @Test
    fun `downloadState updates when readable item cache completes while details is still open`() = runTest {
        val epubRepository = FakeEpubRepository()
        val localAvailabilityEvents = FakeLocalAvailabilityEvents()
        val vm = makeVm(
            fakeRepo(knownItem),
            epubRepository = epubRepository,
            localAvailabilityEvents = localAvailabilityEvents,
        )
        backgroundScope.launch { vm.downloadState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(DownloadState.NotDownloaded, vm.downloadState.value)

        epubRepository.cache(knownItem.id)
        localAvailabilityEvents.notifyChanged(knownItem.sourceId, knownItem.id)
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(DownloadState.Cached, vm.downloadState.value)
    }

    @Test
    fun `refreshLocalAvailability keeps an in-progress download instead of replacing it with Cached`() = runTest {
        val manager = DownloadManager(kotlinx.coroutines.CoroutineScope(testDispatcher))
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val fakeEpub = FakeEpubRepository(gate = gate)
        val vm = makeVm(fakeRepo(knownItem), epubRepository = fakeEpub, downloadManager = manager)
        backgroundScope.launch { vm.downloadState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        vm.startDownload()
        testDispatcher.scheduler.advanceUntilIdle()
        fakeEpub.cache(knownItem.id)
        vm.refreshLocalAvailability()
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue(vm.downloadState.value is DownloadState.InProgress)
        gate.complete(Unit)
        testDispatcher.scheduler.advanceUntilIdle()
    }

    @Test
    fun `removeDownload transitions Downloaded back to NotDownloaded`() = runTest {
        val fakeEpub = FakeEpubRepository(initialDownloaded = true)
        val vm = makeVm(fakeRepo(knownItem), epubRepository = fakeEpub)
        backgroundScope.launch { vm.downloadState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        vm.removeDownload()
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(DownloadState.NotDownloaded, vm.downloadState.value)
    }

    // The reported bug: starting a download then navigating away (which clears the ViewModel and its
    // viewModelScope) killed the download. Downloads now run on the app-scoped DownloadManager, so a
    // freshly recreated VM for the same item must still observe the in-flight download and its
    // completion.
    @Test
    fun `a download survives navigation - a recreated VM still sees it in progress then completing`() = runTest {
        val manager = DownloadManager(kotlinx.coroutines.CoroutineScope(testDispatcher))
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val epub = FakeEpubRepository(gate = gate)

        val vm1 = makeVm(fakeRepo(knownItem), epubRepository = epub, downloadManager = manager)
        backgroundScope.launch { vm1.downloadState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()
        vm1.startDownload()
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue("download should be in progress", vm1.downloadState.value is DownloadState.InProgress)

        // User navigates away; a new VM is created for the same item, sharing the singleton manager.
        val vm2 = makeVm(fakeRepo(knownItem), epubRepository = epub, downloadManager = manager)
        backgroundScope.launch { vm2.downloadState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(
            "recreated VM should observe the still-running download",
            vm2.downloadState.value is DownloadState.InProgress,
        )

        // The download finishes while we're on the recreated screen.
        gate.complete(Unit)
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(DownloadState.Downloaded, vm2.downloadState.value)
    }

    @Test
    fun `startDownload reverts to NotDownloaded when download fails`() = runTest {
        val fakeEpub = FakeEpubRepository(downloadResult = EpubDownloadResult.NetworkError(RuntimeException("network")))
        val vm = makeVm(fakeRepo(knownItem), epubRepository = fakeEpub)
        backgroundScope.launch { vm.downloadState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        vm.startDownload()
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(DownloadState.NotDownloaded, vm.downloadState.value)
    }

    // Regression: a failed ebook (comic) download must surface exactly one message. The detail
    // screen already shows a localized "download failed" on the download-state transition, so the
    // ViewModel must not also emit its own non-localized English snackbar — doing both showed the
    // failure in two languages at once on a non-English (e.g. Bulgarian) UI.
    @Test
    fun `failed ebook download emits no ViewModel snackbar so only the localized screen message shows`() = runTest(testDispatcher) {
        val comicItem = knownItem.copy(ebookFormat = EbookFormat.Cbz)
        val vm = makeVm(
            fakeRepo(comicItem),
            cbzRepository = NoopCbzRepository(
                downloadResult = com.riffle.core.domain.CbzDownloadResult.NetworkError(RuntimeException("network")),
            ),
        )
        val snackbarMessages = mutableListOf<String>()
        val collectorJob = launch(start = CoroutineStart.UNDISPATCHED) {
            vm.snackbarEvents.collect { snackbarMessages += it }
        }
        backgroundScope.launch { vm.downloadState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        vm.startDownload()
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(DownloadState.NotDownloaded, vm.downloadState.value)
        assertEquals(emptyList<String>(), snackbarMessages)
        collectorJob.cancel()
    }

    @Test
    fun `init shows local To Read state immediately then refreshes from the server`() = runTest {
        // Local cache says the book is in To Read; the server refresh will confirm it.
        val toRead = FakeToReadRepository(initial = setOf(knownItem.id))
        val vm = makeVm(repo = fakeRepo(knownItem), toReadRepo = toRead)
        backgroundScope.launch { vm.uiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        // The first isInToRead read happens before the refreshForSource — Ready is not gated on the network.
        val firstIsIn = toRead.callLog.indexOf("isInToRead")
        val refreshIdx = toRead.callLog.indexOf("refreshForSource")
        assertTrue("expected isInToRead before refreshForSource, got ${toRead.callLog}", firstIsIn in 0 until refreshIdx)
        assertTrue((vm.uiState.value as Ready).isInToRead)
    }

    @Test
    fun `uiState reaches Ready without waiting for the To Read server refresh`() = runTest {
        // refresh() never completes — simulates a slow/unreachable ABS server. The detail screen
        // must still render from local data instead of sitting in Loading for the network timeout.
        val toRead = BlockingRefreshToReadRepository()
        val vm = makeVm(repo = fakeRepo(knownItem), toReadRepo = toRead)
        backgroundScope.launch { vm.uiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue("expected Ready while refresh is still in flight", vm.uiState.value is Ready)
    }

    // --- toggleToRead tests ---

    @Test
    fun `toggleToRead optimistically flips state and persists on success`() = runTest {
        val toRead = FakeToReadRepository()
        val vm = makeVm(repo = fakeRepo(knownItem), toReadRepo = toRead)
        backgroundScope.launch { vm.uiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()
        assertFalse((vm.uiState.value as Ready).isInToRead)

        vm.toggleToRead()
        assertTrue((vm.uiState.value as Ready).isInToRead)

        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue((vm.uiState.value as Ready).isInToRead)
        assertEquals(listOf(knownItem.id to knownItem.libraryId), toRead.addCalls)
    }

    @Test
    fun `toggleToRead reverts state and emits snackbar on failure`() = runTest(testDispatcher) {
        val toRead = FakeToReadRepository(addResult = false)
        val vm = makeVm(repo = fakeRepo(knownItem), toReadRepo = toRead)
        val snackbarMessages = mutableListOf<String>()
        val collectorJob = launch(start = CoroutineStart.UNDISPATCHED) {
            vm.snackbarEvents.collect { snackbarMessages += it }
        }
        backgroundScope.launch { vm.uiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        vm.toggleToRead()
        testDispatcher.scheduler.advanceUntilIdle()

        assertFalse((vm.uiState.value as Ready).isInToRead)
        assertEquals(1, snackbarMessages.size)
        assertTrue(snackbarMessages.single().contains("To Read", ignoreCase = true))
        collectorJob.cancel()
    }

    @Test
    fun `toggleToRead emits success snackbar on add and remove`() = runTest(testDispatcher) {
        val toRead = FakeToReadRepository()
        val vm = makeVm(repo = fakeRepo(knownItem), toReadRepo = toRead)
        val snackbarMessages = mutableListOf<String>()
        val collectorJob = launch(start = CoroutineStart.UNDISPATCHED) {
            vm.snackbarEvents.collect { snackbarMessages += it }
        }
        backgroundScope.launch { vm.uiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        vm.toggleToRead()
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf("Added to To Read"), snackbarMessages)

        vm.toggleToRead()
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf("Added to To Read", "Removed from To Read"), snackbarMessages)

        collectorJob.cancel()
    }

    @Test
    fun `toggleToRead removes book when already in To Read`() = runTest {
        val toRead = FakeToReadRepository(initial = setOf(knownItem.id))
        val vm = makeVm(repo = fakeRepo(knownItem), toReadRepo = toRead)
        backgroundScope.launch { vm.uiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue((vm.uiState.value as Ready).isInToRead)

        vm.toggleToRead()
        assertFalse((vm.uiState.value as Ready).isInToRead)
        testDispatcher.scheduler.advanceUntilIdle()
        assertFalse((vm.uiState.value as Ready).isInToRead)
        assertEquals(listOf(knownItem.id to knownItem.libraryId), toRead.removeCalls)
    }

    // --- markAsRead / markAsUnread coupling to To Read (ADR 0018) ---

    @Test
    fun `markAsRead also removes the book from To Read`() = runTest {
        val toRead = FakeToReadRepository(initial = setOf(knownItem.id))
        val vm = makeVm(repo = fakeRepo(knownItem), toReadRepo = toRead)
        backgroundScope.launch { vm.uiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        vm.markAsRead()
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(listOf(knownItem.id to knownItem.libraryId), toRead.removeCalls)
        assertFalse((vm.uiState.value as Ready).isInToRead)
    }

    // Bug 1: marking the ebook read must also mark its readaloud-coupled audiobook (a separate ABS
    // item) finished, so the two don't disagree.
    @Test
    fun `markAsRead marks every readaloud-coupled item finished`() = runTest {
        val ebookLink = com.riffle.core.models.ReadaloudLink(
            storytellerSourceId = "st-1", storytellerBookId = "book-1",
            absSourceId = "abs-1", absLibraryItemId = "item-1", userConfirmed = true,
        )
        val audiobookLink = ebookLink.copy(absLibraryItemId = "audio-2")
        val session = RecordingSessionRepository()
        val vm = makeVm(
            repo = fakeRepo(knownItem),
            sourceRepository = serverRepoReturning(activeServer()),
            sessionRepository = session,
            readaloudLinkRepository = linkRepoCoupling(listOf(ebookLink, audiobookLink)),
            sourceId = "abs-1",
        )
        backgroundScope.launch { vm.uiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        vm.markAsRead()
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(
            setOf("item-1" to true, "audio-2" to true),
            session.markFinishedCalls.toSet(),
        )
    }

    @Test
    fun `markAsRead shows Ko-fi nudge`() = runTest {
        val vm = makeVm(repo = fakeRepo(knownItem))
        backgroundScope.launch { vm.uiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        assertFalse(vm.showKoFiNudge.value)
        vm.markAsRead()
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue(vm.showKoFiNudge.value)
    }

    @Test
    fun `dismissKoFiNudge hides Ko-fi nudge shown by markAsRead`() = runTest {
        val vm = makeVm(repo = fakeRepo(knownItem))
        backgroundScope.launch { vm.uiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        vm.markAsRead()
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(vm.showKoFiNudge.value)

        vm.dismissKoFiNudge()

        assertFalse(vm.showKoFiNudge.value)
    }

    // Bug 2: marking unread must reset BOTH coupled items to 0 so a surviving audiobook progress
    // can't reappear as ghost progress.
    @Test
    fun `markAsUnread marks every readaloud-coupled item not finished`() = runTest {
        val ebookLink = com.riffle.core.models.ReadaloudLink(
            storytellerSourceId = "st-1", storytellerBookId = "book-1",
            absSourceId = "abs-1", absLibraryItemId = "item-1", userConfirmed = true,
        )
        val audiobookLink = ebookLink.copy(absLibraryItemId = "audio-2")
        val session = RecordingSessionRepository()
        val vm = makeVm(
            repo = fakeRepo(knownItem.copy(readingProgress = 1.0f)),
            sourceRepository = serverRepoReturning(activeServer()),
            sessionRepository = session,
            readaloudLinkRepository = linkRepoCoupling(listOf(ebookLink, audiobookLink)),
            sourceId = "abs-1",
        )
        backgroundScope.launch { vm.uiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        vm.markAsUnread()
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(
            setOf("item-1" to false, "audio-2" to false),
            session.markFinishedCalls.toSet(),
        )
    }

    @Test
    fun `markAsUnread does not touch To Read`() = runTest {
        val toRead = FakeToReadRepository(initial = setOf(knownItem.id))
        val vm = makeVm(repo = fakeRepo(knownItem.copy(readingProgress = 1.0f)), toReadRepo = toRead)
        backgroundScope.launch { vm.uiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        vm.markAsUnread()
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue(toRead.removeCalls.isEmpty())
        assertTrue((vm.uiState.value as Ready).isInToRead)
    }

    @Test
    fun `toggleToRead on a Read book does not clear the Read flag`() = runTest {
        val readItem = knownItem.copy(readingProgress = 1.0f)
        val toRead = FakeToReadRepository()
        val vm = makeVm(repo = fakeRepo(readItem), toReadRepo = toRead)
        backgroundScope.launch { vm.uiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        vm.toggleToRead()
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(1.0f, (vm.uiState.value as Ready).item.readingProgress, 0.0001f)
        assertTrue((vm.uiState.value as Ready).isInToRead)
    }

    // --- Ready.isCachedOrDownloaded / Ready.isOffline ---

    // ADR 0037: downloading the readaloud bundle is the deterministic moment the cross-EPUB index's
    // only un-fetchable prerequisite (the bundle) arrives — so a successful download enqueues the build.
    @Test
    fun `a successful readaloud download enqueues a cross-EPUB index build for the link`() = runTest {
        val link = com.riffle.core.models.ReadaloudLink(
            storytellerSourceId = "st-1", storytellerBookId = "book-1",
            absSourceId = "abs-1", absLibraryItemId = "item-1", userConfirmed = true,
        )
        val trigger = RecordingBuildTrigger()
        val vm = makeVm(
            repo = fakeRepo(knownItem),
            sourceRepository = serverRepoReturning(activeServer()),
            readaloudLinkRepository = linkRepoReturning(link),
            crossEpubIndexBuildTrigger = trigger,
        )
        backgroundScope.launch { vm.uiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle() // load resolves readaloudLink

        vm.onDownloadReadaloud()
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(listOf(link), trigger.enqueued)
    }

    // A failed download must NOT enqueue a build (the bundle isn't present, so the build would defer).
    @Test
    fun `a failed readaloud download does not enqueue an index build`() = runTest {
        val link = com.riffle.core.models.ReadaloudLink(
            storytellerSourceId = "st-1", storytellerBookId = "book-1",
            absSourceId = "abs-1", absLibraryItemId = "item-1", userConfirmed = true,
        )
        val trigger = RecordingBuildTrigger()
        val failingAudio = object : com.riffle.core.domain.ReadaloudAudioRepository by NoopReadaloudAudioRepository {
            override suspend fun downloadAudio(sourceId: String, bookId: String, onProgress: (Long, Long) -> Unit) =
                com.riffle.core.domain.AudioDownloadResult.NoBundle
        }
        val vm = makeVm(
            repo = fakeRepo(knownItem),
            sourceRepository = serverRepoReturning(activeServer()),
            readaloudLinkRepository = linkRepoReturning(link),
            readaloudAudioRepository = failingAudio,
            crossEpubIndexBuildTrigger = trigger,
        )
        backgroundScope.launch { vm.uiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        vm.onDownloadReadaloud()
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue(trigger.enqueued.isEmpty())
    }

    private fun activeServer() = Source(
        id = "abs-1",
        url = com.riffle.core.models.SourceUrl.parse("http://media-server:13378")!!,
        isActive = true,
        insecureConnectionAllowed = false,
        username = "plamen",
        serverType = com.riffle.core.models.ServerType.AUDIOBOOKSHELF,
    )

    @Test
    fun `Ready state exposes isCachedOrDownloaded true when epub is cached`() = runTest {
        val fakeEpub = FakeEpubRepository(cachedIds = setOf(knownItem.id))
        val vm = makeVm(
            repo = fakeRepo(knownItem),
            epubRepository = fakeEpub,
            sourceRepository = serverRepoReturning(activeServer()),
        )
        backgroundScope.launch { vm.uiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        val state = vm.uiState.value as Ready
        assertTrue(state.isCachedOrDownloaded)
    }

    @Test
    fun `Ready state exposes isCachedOrDownloaded true when epub is downloaded`() = runTest {
        val fakeEpub = FakeEpubRepository(initialDownloaded = true)
        val vm = makeVm(
            repo = fakeRepo(knownItem),
            epubRepository = fakeEpub,
            sourceRepository = serverRepoReturning(activeServer()),
        )
        backgroundScope.launch { vm.uiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        val state = vm.uiState.value as Ready
        assertTrue(state.isCachedOrDownloaded)
    }

    @Test
    fun `Ready state exposes isCachedOrDownloaded false when epub is neither cached nor downloaded`() = runTest {
        val fakeEpub = FakeEpubRepository()
        val vm = makeVm(
            repo = fakeRepo(knownItem),
            epubRepository = fakeEpub,
            sourceRepository = serverRepoReturning(activeServer()),
        )
        backgroundScope.launch { vm.uiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        val state = vm.uiState.value as Ready
        assertFalse(state.isCachedOrDownloaded)
    }

    @Test
    fun `Ready state exposes isOffline false when device is online`() = runTest {
        val reachability = FakeReachabilityObserver(reachable = true)
        val vm = makeVm(
            repo = fakeRepo(knownItem),
            sourceRepository = serverRepoReturning(activeServer()),
            reachabilityObserver = reachability,
        )
        backgroundScope.launch { vm.uiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        assertFalse((vm.uiState.value as Ready).isOffline)
    }

    @Test
    fun `Ready state exposes isOffline true when device is offline`() = runTest {
        val reachability = FakeReachabilityObserver(reachable = false)
        val vm = makeVm(
            repo = fakeRepo(knownItem),
            sourceRepository = serverRepoReturning(activeServer()),
            reachabilityObserver = reachability,
        )
        backgroundScope.launch { vm.uiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue((vm.uiState.value as Ready).isOffline)
    }

    @Test
    fun `isOffline in Ready state updates reactively when connectivity changes`() = runTest {
        val reachability = FakeReachabilityObserver(reachable = true)
        val vm = makeVm(
            repo = fakeRepo(knownItem),
            sourceRepository = serverRepoReturning(activeServer()),
            reachabilityObserver = reachability,
        )
        backgroundScope.launch { vm.uiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        assertFalse((vm.uiState.value as Ready).isOffline)

        reachability.state.value = false
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue((vm.uiState.value as Ready).isOffline)
    }

    // --- isCachedOrDownloaded refresh after download/remove (#35) ---

    @Test
    fun `Ready isCachedOrDownloaded refreshes after startDownload succeeds`() = runTest {
        val fakeEpub = FakeEpubRepository() // not downloaded initially
        val vm = makeVm(repo = fakeRepo(knownItem), epubRepository = fakeEpub)
        backgroundScope.launch { vm.uiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        val before = vm.uiState.value as Ready
        assertFalse(before.isCachedOrDownloaded)

        vm.startDownload()
        testDispatcher.scheduler.advanceUntilIdle()

        val after = vm.uiState.value as Ready
        assertTrue(after.isCachedOrDownloaded)
    }

    @Test
    fun `Ready isCachedOrDownloaded refreshes after removeDownload`() = runTest {
        val fakeEpub = FakeEpubRepository(initialDownloaded = true)
        val vm = makeVm(repo = fakeRepo(knownItem), epubRepository = fakeEpub)
        backgroundScope.launch { vm.uiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        val before = vm.uiState.value as Ready
        assertTrue(before.isCachedOrDownloaded)

        vm.removeDownload()
        testDispatcher.scheduler.advanceUntilIdle()

        val after = vm.uiState.value as Ready
        assertFalse(after.isCachedOrDownloaded)
    }

    // Regression for "LocalFiles item shows a Download button." A LocalFiles item lives on the
    // device already — its Catalog omits DownloadsCapability, so the detail screen must not surface
    // the download affordances (ebook, audiobook, readaloud bundle).
    @Test
    fun `capabilities hasDownloads is false when the item's Catalog lacks DownloadsCapability`() = runTest {
        val localItem = knownItem.copy(sourceId = "local-source")
        val vm = makeVm(
            fakeRepo(localItem),
            catalogRegistryOverride = fakeCatalogRegistry(NonDownloadsCatalog),
        )
        backgroundScope.launch { vm.uiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        val ready = vm.uiState.value as Ready
        assertFalse(
            "Source without DownloadsCapability must not flag hasDownloads — the detail screen would render dead download buttons.",
            ready.capabilities.hasDownloads,
        )
        assertFalse(
            "No readaloud link for the item must not flag hasReadaloud.",
            ready.capabilities.hasReadaloud,
        )
    }

    // Companion: an ABS item's Catalog declares DownloadsCapability and the item has a readaloud
    // link, so the detail screen surfaces all download affordances including the readaloud badge.
    @Test
    fun `capabilities hasDownloads is true when the item's Catalog declares DownloadsCapability`() = runTest {
        val server = activeServer()
        val absItem = knownItem.copy(sourceId = server.id)
        val link = com.riffle.core.models.ReadaloudLink(
            storytellerSourceId = "st-source",
            storytellerBookId = "st-book",
            absSourceId = server.id,
            absLibraryItemId = absItem.id,
            userConfirmed = false,
        )
        val vm = makeVm(
            fakeRepo(absItem),
            sourceRepository = serverRepoReturning(server),
            readaloudLinkRepository = linkRepoReturning(link),
            catalogRegistryOverride = fakeCatalogRegistry(DownloadsAndReadaloudCatalog),
        )
        backgroundScope.launch { vm.uiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        val ready = vm.uiState.value as Ready
        assertTrue(ready.capabilities.hasDownloads)
        assertTrue(ready.capabilities.hasReadaloud)
    }

    // Regression: hasReadaloud must reflect the per-item link, not the source-level capability.
    // A source that supports readaloud (ReadaloudCapability) must not show the badge on books
    // that have no readaloud link — that was the bug that caused the badge to appear on every
    // book and the "No books found" message when users tapped it.
    @Test
    fun `capabilities hasReadaloud is false for a ReadaloudCapability source when the item has no link`() = runTest {
        val server = activeServer()
        val absItem = knownItem.copy(sourceId = server.id)
        val vm = makeVm(
            fakeRepo(absItem),
            sourceRepository = serverRepoReturning(server),
            readaloudLinkRepository = NoopReadaloudLinkRepository,
            catalogRegistryOverride = fakeCatalogRegistry(DownloadsAndReadaloudCatalog),
        )
        backgroundScope.launch { vm.uiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        val ready = vm.uiState.value as Ready
        assertFalse(
            "hasReadaloud must be false when the item has no readaloud link, even if the source supports readaloud.",
            ready.capabilities.hasReadaloud,
        )
    }

    // -------------------------------------------------------------------------
    // saveMetadataOverride / originalItem
    // -------------------------------------------------------------------------

    private class LocalFilesCatalogStub(
        private val originalCoverUrl: String?,
    ) : com.riffle.core.catalog.Catalog by NoopCatalog,
        com.riffle.core.catalog.OriginalCoverCapability {
        override val sourceType: com.riffle.core.models.SourceType = com.riffle.core.models.SourceType.LOCAL_FILES
        override suspend fun originalCoverUrl(itemId: String): String? = originalCoverUrl
    }

    private fun localFilesCatalogRegistry(originalCoverUrl: String? = null) =
        fakeCatalogRegistry(LocalFilesCatalogStub(originalCoverUrl))

    @Test
    fun `originalItem equals scanner item when catalog sourceType is LOCAL_FILES`() = runTest {
        val item = knownItem.copy(coverUrl = "file:///scan-cover.jpg")
        val vm = makeVm(
            fakeRepo(item),
            catalogRegistryOverride = localFilesCatalogRegistry(item.coverUrl),
        )
        backgroundScope.launch { vm.uiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        val ready = vm.uiState.value as Ready
        assertEquals(item, ready.originalItem)
        assertTrue(ready.capabilities.canEditMetadata)
    }

    @Test
    fun `originalItem is null when catalog sourceType is not LOCAL_FILES`() = runTest {
        val vm = makeVm(fakeRepo(knownItem), catalogRegistryOverride = fakeCatalogRegistry(NonDownloadsCatalog))
        backgroundScope.launch { vm.uiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        val ready = vm.uiState.value as Ready
        assertFalse(ready.capabilities.canEditMetadata)
        assertTrue(ready.originalItem == null)
    }

    @Test
    fun `saveMetadataOverride with clearCoverOverride patches coverUrl to originalItem coverUrl`() = runTest {
        val scannerCoverUrl = "file:///scan-cover.jpg"
        val item = knownItem.copy(coverUrl = scannerCoverUrl)
        val recordingDao = RecordingOverrideDao()
        val vm = makeVm(
            fakeRepo(item),
            catalogRegistryOverride = localFilesCatalogRegistry(scannerCoverUrl),
            saveLocalFileMetadataOverride = adaptingSaveLocalFileMetadataOverride(recordingDao),
        )
        backgroundScope.launch { vm.uiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        vm.saveMetadataOverride("Title", "Author", "", null, coverContentUri = null, clearCoverOverride = true)
        testDispatcher.scheduler.advanceUntilIdle()

        val ready = vm.uiState.value as Ready
        // UI shows the scanner cover after the user restores from metadata.
        assertEquals(scannerCoverUrl, ready.item.coverUrl)
        // The override row stores null so the catalog falls back to the embedded cover.
        assertEquals(null, recordingDao.lastUpsertedCoverUrl)
    }

    @Test
    fun `restore uses scanner cover when loaded item already contains a cover override`() = runTest {
        val scannerCoverUrl = "file:///scanner-covers/item-1.jpg"
        val overrideCoverUrl = "file:///local_covers/item-1.jpg"
        val item = knownItem.copy(coverUrl = overrideCoverUrl)
        val recordingDao = RecordingOverrideDao()
        val vm = makeVm(
            fakeRepo(item),
            catalogRegistryOverride = localFilesCatalogRegistry(scannerCoverUrl),
            saveLocalFileMetadataOverride = adaptingSaveLocalFileMetadataOverride(recordingDao),
        )
        backgroundScope.launch { vm.uiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        vm.saveMetadataOverride(
            "Title",
            "Author",
            "",
            null,
            coverContentUri = null,
            clearCoverOverride = true,
        )
        testDispatcher.scheduler.advanceUntilIdle()

        val ready = vm.uiState.value as Ready
        assertEquals(scannerCoverUrl, ready.item.coverUrl)
        assertEquals(null, recordingDao.lastUpsertedCoverUrl)
    }

    @Test
    fun `saveMetadataOverride without clearCoverOverride keeps current coverUrl`() = runTest {
        val currentCoverUrl = "file:///local_covers/override.jpg"
        val item = knownItem.copy(coverUrl = currentCoverUrl)
        val recordingDao = RecordingOverrideDao()
        val vm = makeVm(
            fakeRepo(item),
            catalogRegistryOverride = localFilesCatalogRegistry(),
            saveLocalFileMetadataOverride = adaptingSaveLocalFileMetadataOverride(recordingDao),
        )
        backgroundScope.launch { vm.uiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        vm.saveMetadataOverride("New Title", "Author", "", null, coverContentUri = null, clearCoverOverride = false)
        testDispatcher.scheduler.advanceUntilIdle()

        val ready = vm.uiState.value as Ready
        assertEquals(currentCoverUrl, ready.item.coverUrl)
        assertEquals(currentCoverUrl, recordingDao.lastUpsertedCoverUrl)
    }

    private class RecordingOverrideDao : com.riffle.core.database.LocalFileMetadataOverrideDao {
        var lastUpsertedCoverUrl: String? = "UNSET"
        override suspend fun upsert(entity: com.riffle.core.database.LocalFileMetadataOverrideEntity) {
            lastUpsertedCoverUrl = entity.coverUrl
        }
        override fun observe(sourceId: String, sourceItemId: String): kotlinx.coroutines.flow.Flow<com.riffle.core.database.LocalFileMetadataOverrideEntity?> =
            kotlinx.coroutines.flow.MutableStateFlow(null)
        override suspend fun getForItems(sourceId: String, sourceItemIds: List<String>) =
            emptyList<com.riffle.core.database.LocalFileMetadataOverrideEntity>()
        override suspend fun getForItem(sourceId: String, sourceItemId: String): com.riffle.core.database.LocalFileMetadataOverrideEntity? = null
        override suspend fun delete(sourceId: String, sourceItemId: String) {}
    }

    private object NonDownloadsCatalog : com.riffle.core.catalog.Catalog by NoopCatalog

    private object DownloadsAndReadaloudCatalog :
        com.riffle.core.catalog.Catalog by NoopCatalog,
        com.riffle.core.catalog.DownloadsCapability,
        com.riffle.core.catalog.ReadaloudCapability

    private object NoopCatalog : com.riffle.core.catalog.Catalog {
        override val sourceType: com.riffle.core.models.SourceType = com.riffle.core.models.SourceType.ABS
        override suspend fun listRoots(): List<com.riffle.core.catalog.CatalogRoot> = emptyList()
        override suspend fun browse(
            rootId: String,
            sort: com.riffle.core.catalog.SortKey,
            page: Int,
            pageSize: Int,
            facet: com.riffle.core.catalog.FacetSelection?,
        ): List<com.riffle.core.catalog.CatalogItem> = emptyList()
        override suspend fun search(rootId: String, query: String, page: Int, pageSize: Int) = emptyList<com.riffle.core.catalog.CatalogItem>()
        override suspend fun getItem(itemId: String): com.riffle.core.catalog.CatalogItem? = null
        override suspend fun fetchFile(itemId: String, format: com.riffle.core.catalog.BookFormat) =
            throw UnsupportedOperationException()
        override suspend fun <T> withFileStream(itemId: String, format: com.riffle.core.catalog.BookFormat, handleHint: String?, block: suspend (com.riffle.core.catalog.CatalogFileStream) -> T): T =
            throw UnsupportedOperationException()
        override suspend fun connectivityCheck() = com.riffle.core.catalog.CatalogHealth(isReachable = true)
    }

    private fun fakeCatalogRegistry(catalog: com.riffle.core.catalog.Catalog): com.riffle.core.catalog.CatalogRegistry =
        object : com.riffle.core.catalog.CatalogRegistry {
            override suspend fun forActive(): com.riffle.core.catalog.Catalog = catalog
            override suspend fun forSource(source: com.riffle.core.models.Source): com.riffle.core.catalog.Catalog = catalog
            override suspend fun forSourceId(sourceId: String): com.riffle.core.catalog.Catalog = catalog
        }

    // ── importToDestination upsert regression ────────────────────────────────────────────────────

    @Test
    fun `importToDestination upserts uploaded item into Room under destination sourceId`() = runTest {
        val destinationSourceId = "abs-source-1"
        val absItemId = "abs-item-123"
        val dao = RecordingLibraryItemDao()

        val sourceCatalogItem = com.riffle.core.catalog.CatalogItem(
            id = knownItem.id,
            rootId = "chitanka-root",
            title = knownItem.title,
            author = knownItem.author,
            coverUrl = null,
            ebookFormat = com.riffle.core.catalog.BookFormat.Epub,
        )
        val sourceCatalog = object : com.riffle.core.catalog.Catalog by NoopCatalog {
            override suspend fun getItem(itemId: String) = sourceCatalogItem
        }
        val importCatalog = object : com.riffle.core.catalog.Catalog by NoopCatalog,
            com.riffle.core.catalog.BookImportCapability {
            override suspend fun importBook(request: com.riffle.core.catalog.CatalogImportRequest) =
                com.riffle.core.catalog.CatalogImportResult.Uploaded(destinationItemId = absItemId)
            override suspend fun listRoots() = listOf(
                com.riffle.core.catalog.CatalogRoot(id = "lib-abs", name = "ABS Library", mediaType = "book", importFolderId = "folder-1")
            )
        }
        val registry = object : com.riffle.core.catalog.CatalogRegistry {
            override suspend fun forActive() = sourceCatalog
            override suspend fun forSource(source: com.riffle.core.models.Source) = sourceCatalog
            override suspend fun forSourceId(sourceId: String) =
                if (sourceId == destinationSourceId) importCatalog else sourceCatalog
        }

        val vm = makeVm(
            repo = fakeRepo(knownItem),
            catalogRegistryOverride = registry,
            webSourceLibraryItemUpserter = adaptingWebSourceLibraryItemUpserter(dao),
        )
        backgroundScope.launch { vm.uiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        val destination = UploadDestination(sourceId = destinationSourceId, label = "ABS", username = "test", libraries = emptyList())
        val library = com.riffle.core.catalog.CatalogRoot(
            id = "lib-abs",
            name = "ABS Library",
            mediaType = "book",
            importFolderId = "folder-1",
        )
        vm.importToDestination(destination, library)
        testDispatcher.scheduler.advanceUntilIdle()

        // The uploaded item must appear in Room under the ABS sourceId with the ABS item ID so the
        // "Unowned" filter can see it without waiting for the next full ABS library sync.
        val upserted = dao.insertedItems.firstOrNull { it.sourceId == destinationSourceId }
        assertTrue("Item was not upserted under destination sourceId", upserted != null)
        assertEquals(absItemId, upserted!!.id)
        assertEquals(knownItem.title, upserted.title)
    }

    @Test
    fun `importToDestination falls back to source item id when destinationItemId is null`() = runTest {
        val destinationSourceId = "abs-source-1"
        val dao = RecordingLibraryItemDao()

        val sourceCatalogItem = com.riffle.core.catalog.CatalogItem(
            id = knownItem.id,
            rootId = "chitanka-root",
            title = knownItem.title,
            author = knownItem.author,
            coverUrl = null,
            ebookFormat = com.riffle.core.catalog.BookFormat.Epub,
        )
        val sourceCatalog = object : com.riffle.core.catalog.Catalog by NoopCatalog {
            override suspend fun getItem(itemId: String) = sourceCatalogItem
        }
        val importCatalog = object : com.riffle.core.catalog.Catalog by NoopCatalog,
            com.riffle.core.catalog.BookImportCapability {
            override suspend fun importBook(request: com.riffle.core.catalog.CatalogImportRequest) =
                com.riffle.core.catalog.CatalogImportResult.Uploaded(destinationItemId = null)
        }
        val registry = object : com.riffle.core.catalog.CatalogRegistry {
            override suspend fun forActive() = sourceCatalog
            override suspend fun forSource(source: com.riffle.core.models.Source) = sourceCatalog
            override suspend fun forSourceId(sourceId: String) =
                if (sourceId == destinationSourceId) importCatalog else sourceCatalog
        }

        val vm = makeVm(
            repo = fakeRepo(knownItem),
            catalogRegistryOverride = registry,
            webSourceLibraryItemUpserter = adaptingWebSourceLibraryItemUpserter(dao),
        )
        backgroundScope.launch { vm.uiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        val destination = UploadDestination(sourceId = destinationSourceId, label = "ABS", username = "test", libraries = emptyList())
        val library = com.riffle.core.catalog.CatalogRoot(
            id = "lib-abs",
            name = "ABS Library",
            mediaType = "book",
            importFolderId = "folder-1",
        )
        vm.importToDestination(destination, library)
        testDispatcher.scheduler.advanceUntilIdle()

        val upserted = dao.insertedItems.firstOrNull { it.sourceId == destinationSourceId }
        assertTrue("Item was not upserted under destination sourceId", upserted != null)
        assertEquals(knownItem.id, upserted!!.id)
    }

    // ── upload confirmation snackbar ──────────────────────────────────────────────────────────────

    @Test
    fun `importToDestination sets bookImportState to Completed when CatalogImportPhase Uploaded fires not after reconciliation`() = runTest(testDispatcher) {
        val destinationSourceId = "abs-source-1"
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()

        val sourceCatalogItem = com.riffle.core.catalog.CatalogItem(
            id = knownItem.id,
            rootId = "chitanka-root",
            title = knownItem.title,
            author = knownItem.author,
            coverUrl = null,
            ebookFormat = com.riffle.core.catalog.BookFormat.Epub,
        )
        val sourceCatalog = object : com.riffle.core.catalog.Catalog by NoopCatalog {
            override suspend fun getItem(itemId: String) = sourceCatalogItem
        }
        val importCatalog = object : com.riffle.core.catalog.Catalog by NoopCatalog,
            com.riffle.core.catalog.BookImportCapability {
            override suspend fun importBook(request: com.riffle.core.catalog.CatalogImportRequest): com.riffle.core.catalog.CatalogImportResult {
                request.onProgress(com.riffle.core.catalog.CatalogImportProgress(com.riffle.core.catalog.CatalogImportPhase.Uploaded))
                gate.await()
                return com.riffle.core.catalog.CatalogImportResult.Uploaded()
            }
            override suspend fun listRoots() = listOf(
                com.riffle.core.catalog.CatalogRoot(id = "lib-abs", name = "ABS Library", mediaType = "book", importFolderId = "folder-1")
            )
        }
        val registry = object : com.riffle.core.catalog.CatalogRegistry {
            override suspend fun forActive() = sourceCatalog
            override suspend fun forSource(source: com.riffle.core.models.Source) = sourceCatalog
            override suspend fun forSourceId(sourceId: String) =
                if (sourceId == destinationSourceId) importCatalog else sourceCatalog
        }

        val vm = makeVm(repo = fakeRepo(knownItem), catalogRegistryOverride = registry)
        backgroundScope.launch { vm.uiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        vm.importToDestination(
            destination = UploadDestination(sourceId = destinationSourceId, label = "ABS", username = "test", libraries = emptyList()),
            library = com.riffle.core.catalog.CatalogRoot(id = "lib-abs", name = "ABS Library", mediaType = "book", importFolderId = "folder-1"),
        )
        // Advance until the import coroutine reaches gate.await() — reconciliation has not completed yet.
        testDispatcher.scheduler.advanceUntilIdle()

        // Regression: bookImportState must be Completed at CatalogImportPhase.Uploaded (files
        // accepted by the server), not after importBook() returns (post-reconciliation, up to 90 s
        // later). The screen observes this state transition to show the upload-complete snackbar.
        assertEquals(BookImportState.Completed, vm.bookImportState.value)

        gate.complete(Unit)
        testDispatcher.scheduler.advanceUntilIdle()
    }

    @Test
    fun `importToDestination uses loadedItem directly for audiobook items without calling getItem`() = runTest(testDispatcher) {
        val destinationSourceId = "abs-source-1"
        val audiobookItem = knownItem.copy(
            id = "9781491973899AU",
            ebookFormat = EbookFormat.Unsupported,
            hasAudio = true,
            audioDurationSec = 3600.0,
        )
        var getItemCalled = false
        var capturedDurationSec = -1.0

        val sourceCatalog = object : com.riffle.core.catalog.Catalog by NoopCatalog,
            com.riffle.core.catalog.AudiobookMediaCapability {
            override suspend fun getItem(itemId: String): com.riffle.core.catalog.CatalogItem? {
                getItemCalled = true
                return null
            }
            override suspend fun getTracks(itemId: String) = emptyList<com.riffle.core.catalog.CatalogAudioTrack>()
            override suspend fun getAudiobookChapters(itemId: String) = emptyList<com.riffle.core.catalog.CatalogAudiobookChapter>()
            override suspend fun getFingerprint(itemId: String): com.riffle.core.catalog.CatalogAudioFingerprint? = null
            override fun buildStreamUrl(itemId: String, trackIno: String): String = ""
            override suspend fun openAudiobook(itemId: String, deviceLabel: String): com.riffle.core.catalog.CatalogAudiobookStream? = null
        }
        val importCatalog = object : com.riffle.core.catalog.Catalog by NoopCatalog,
            com.riffle.core.catalog.BookImportCapability {
            override suspend fun importBook(request: com.riffle.core.catalog.CatalogImportRequest): com.riffle.core.catalog.CatalogImportResult {
                capturedDurationSec = request.audioDurationSec
                return com.riffle.core.catalog.CatalogImportResult.Uploaded()
            }
            override suspend fun listRoots() = listOf(
                com.riffle.core.catalog.CatalogRoot(id = "lib-abs", name = "ABS Library", mediaType = "book", importFolderId = "folder-1")
            )
        }
        val registry = object : com.riffle.core.catalog.CatalogRegistry {
            override suspend fun forActive() = sourceCatalog
            override suspend fun forSource(source: com.riffle.core.models.Source) = sourceCatalog
            override suspend fun forSourceId(sourceId: String): com.riffle.core.catalog.Catalog? =
                if (sourceId == destinationSourceId) importCatalog else sourceCatalog
        }

        val audiobookPositionStore = io.mockk.mockk<com.riffle.core.domain.AudiobookPositionStore>().also {
            io.mockk.coEvery { it.load(any(), any()) } returns null
        }
        val vm = makeVm(repo = fakeRepo(audiobookItem), catalogRegistryOverride = registry, audiobookPositionStore = audiobookPositionStore)
        backgroundScope.launch { vm.uiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        vm.importToDestination(
            destination = UploadDestination(sourceId = destinationSourceId, label = "ABS", username = "test", libraries = emptyList()),
            library = com.riffle.core.catalog.CatalogRoot(id = "lib-abs", name = "ABS Library", mediaType = "book", importFolderId = "folder-1"),
        )
        testDispatcher.scheduler.advanceUntilIdle()

        assertFalse("getItem() must not be called for hasAudio=true items — the EPUB endpoint returns stale format", getItemCalled)
        assertEquals(BookImportState.Completed, vm.bookImportState.value)
    }

    private object NoopLibraryItemDao : LibraryItemDao {
        override fun observeByLibraryId(sourceId: String, libraryId: String) = flowOf(emptyList<LibraryItemEntity>())
        override suspend fun listByLibraryId(sourceId: String, libraryId: String) = emptyList<LibraryItemEntity>()
        override fun observeBySource(sourceId: String) = flowOf(emptyList<LibraryItemEntity>())
        override fun observeUngroupedByLibraryId(sourceId: String, libraryId: String) = flowOf(emptyList<LibraryItemEntity>())
        override suspend fun upsertAll(items: List<LibraryItemEntity>) = Unit
        override suspend fun insertOrIgnore(items: List<LibraryItemEntity>) = Unit
        override suspend fun updateMetadata(sourceId: String, id: String, libraryId: String, title: String, author: String, coverUrl: String?, ebookFileIno: String?, ebookFormat: String, hasAudio: Boolean, audioDurationSec: Double, description: String?, seriesName: String?, publishedYear: String?, genres: String, publisher: String?, language: String?, lastOpenedAt: Long?, addedAt: Long, isbn: String?, asin: String?, finishedAt: Long?, pageCount: Int?) = Unit
        override suspend fun deleteByIds(sourceId: String, itemIds: List<String>) = Unit
        override suspend fun idsForLibrary(sourceId: String, libraryId: String) = emptyList<String>()
        override suspend fun getById(sourceId: String, itemId: String): LibraryItemEntity? = null
        override suspend fun listByIds(sourceId: String, itemIds: List<String>) = emptyList<LibraryItemEntity>()
        override fun observeById(sourceId: String, itemId: String) = flowOf<LibraryItemEntity?>(null)
        override suspend fun findSourceIdForItem(itemId: String): String? = null
        override suspend fun deleteByLibraryId(sourceId: String, libraryId: String) = Unit
        override suspend fun deleteById(sourceId: String, itemId: String) = Unit
        override fun observeInProgress(sourceId: String, libraryId: String) = flowOf(emptyList<LibraryItemEntity>())
        override fun observeFinished(sourceId: String, libraryId: String) = flowOf(emptyList<LibraryItemEntity>())
        override fun observeRecentlyAdded(sourceId: String, libraryId: String) = flowOf(emptyList<LibraryItemEntity>())
        override fun observeAllBooks(sourceId: String, libraryId: String) = flowOf(emptyList<LibraryItemEntity>())
        override suspend fun updateLastOpenedAt(sourceId: String, itemId: String, timestamp: Long) = Unit
        override suspend fun updateReadingProgress(sourceId: String, itemId: String, progress: Float) = Unit
        override suspend fun updateReadingProgressStamped(sourceId: String, itemId: String, progress: Float, updatedAt: Long) = Unit
        override suspend fun updateReadingProgressFromServer(sourceId: String, itemId: String, progress: Float, serverUpdatedAt: Long) = Unit
        override suspend fun updateLibraryId(sourceId: String, itemId: String, libraryId: String) = Unit
        override suspend fun updateFinishedAt(sourceId: String, itemId: String, finishedAt: Long?) = Unit
        override suspend fun backfillPageCountFromMetricsCache() = Unit
        override suspend fun updatePageCountIfNull(sourceId: String, itemId: String, pageCount: Int) = Unit
        override suspend fun getLastOpenedAtMap(sourceId: String, libraryId: String) = emptyList<com.riffle.core.database.LastOpenedAtRow>()
        override suspend fun getReadingProgressMap(sourceId: String, libraryId: String) = emptyList<com.riffle.core.database.ReadingProgressRow>()
        override suspend fun listMatchableBySourceType(serverType: String) = emptyList<com.riffle.core.database.MatchableItemRow>()
        override fun observeInProgressAllSources() = flowOf(emptyList<LibraryItemEntity>())
        override fun observeAllSources() = flowOf(emptyList<LibraryItemEntity>())
        override fun observeItemsMissingPageCount(ebookFormat: String) = flowOf(emptyList<LibraryItemEntity>())
    }

    private class RecordingLibraryItemDao : LibraryItemDao by NoopLibraryItemDao {
        val insertedItems = mutableListOf<LibraryItemEntity>()
        override suspend fun insertOrIgnore(items: List<LibraryItemEntity>) { insertedItems += items }
    }
}
