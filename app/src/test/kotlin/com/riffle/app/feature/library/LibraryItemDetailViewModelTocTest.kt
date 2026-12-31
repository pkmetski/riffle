package com.riffle.app.feature.library

import com.riffle.core.data.ToReadRepository
import com.riffle.core.domain.AudiobookChapter
import com.riffle.core.models.EbookFormat
import com.riffle.core.domain.OpenableEpubRepository
import com.riffle.core.domain.JvmPdfRepository
import com.riffle.core.models.Library
import com.riffle.core.models.LibraryItem
import com.riffle.core.domain.LibraryRefreshResult
import com.riffle.core.domain.LibraryObserver
import com.riffle.core.models.Collection
import com.riffle.core.domain.ReadingSessionRepository
import com.riffle.core.models.Series
import com.riffle.core.domain.SourceReachabilityObserver
import com.riffle.core.domain.SourceRepository
import com.riffle.core.models.TocEntry
import com.riffle.feature.library.ChaptersState
import com.riffle.feature.library.EpubDetails
import com.riffle.feature.library.EpubTocExtractor
import com.riffle.feature.library.LibraryItemDetailViewModel
import com.riffle.feature.library.PdfPageCountExtractor
import com.riffle.feature.library.TocState
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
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
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import com.riffle.feature.library.BookImportManager
import com.riffle.feature.library.BookImportManagerImpl

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryItemDetailViewModelTocTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before fun setUp() { Dispatchers.setMain(testDispatcher) }
    @After fun tearDown() { Dispatchers.resetMain() }

    // --- fakes reused from LibraryItemDetailViewModelTest pattern ---

    private fun fakeRepo(item: LibraryItem?): LibraryObserver = object : LibraryObserver {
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
        override fun observeItem(itemId: String): Flow<LibraryItem?> = MutableStateFlow(item)
        override suspend fun getItem(sourceId: String, itemId: String): LibraryItem? = getItem(itemId)
        override fun observeItem(sourceId: String, itemId: String): Flow<LibraryItem?> = MutableStateFlow(item)
        override suspend fun getLibrary(libraryId: String): com.riffle.core.models.Library? = null
        override suspend fun getSeriesIdForItem(sourceId: String, itemId: String): String? = null
    }

    private class FakeReachabilityObserver : SourceReachabilityObserver {
        private val state = MutableStateFlow(true)
        override val reachability: StateFlow<Map<String, Boolean>> = MutableStateFlow(emptyMap())
        override val anyUnreachable: StateFlow<Boolean> = MutableStateFlow(false)
        override fun isReachable(sourceId: String): StateFlow<Boolean> = state
        override fun isReachableNow(sourceId: String): Boolean = state.value
    }

    private val noOpServerRepo = object : SourceRepository {
        override fun observeAll(): Flow<List<com.riffle.core.models.Source>> = MutableStateFlow(emptyList())
        override suspend fun getActive(): com.riffle.core.models.Source? = null
        override suspend fun commit(
            pending: com.riffle.core.domain.PendingSource,
            hiddenLibraryIds: Set<String>,
        ): com.riffle.core.domain.CommitSourceResult = com.riffle.core.domain.CommitSourceResult.Failure(Exception())
        override suspend fun setActive(sourceId: String) {}
        override suspend fun remove(sourceId: String) {}
        override suspend fun getSourceVersion(sourceId: String): String? = null
    }

    private val noOpTokenStorage = object : com.riffle.core.domain.TokenStorage {
        override suspend fun getToken(sourceId: String): String? = null
        override suspend fun saveToken(sourceId: String, token: String) {}
        override suspend fun deleteToken(sourceId: String) {}
    }

    private val noOpPlaylistsRepository = object : com.riffle.core.data.PlaylistsRepository {
        override fun observePlaylists(rootId: String) = flowOf(emptyList<com.riffle.core.catalog.CatalogPlaylist>())
        override suspend fun refresh(rootId: String) = true
        override suspend fun getPlaylist(rootId: String, playlistId: String) = null
        override suspend fun createPlaylist(rootId: String, name: String, initialItemId: String?) = throw UnsupportedOperationException()
        override suspend fun addItemToPlaylist(rootId: String, playlistId: String, itemId: String) = false
        override suspend fun removeItemFromPlaylist(rootId: String, playlistId: String, itemId: String) = false
    }

    private val noOpToReadRepository = object : ToReadRepository {
        override fun observeToReadItemIds(libraryId: String): Flow<Set<String>> = flowOf(emptySet())
        override suspend fun refresh(libraryId: String): Boolean = true
        override suspend fun refreshForSource(sourceId: String, libraryId: String): Boolean = true
        override suspend fun isInToRead(libraryItemId: String, libraryId: String): Boolean = false
        override suspend fun addToToRead(libraryItemId: String, libraryId: String): Boolean = true
        override suspend fun removeFromToRead(libraryItemId: String, libraryId: String): Boolean = true
    }

    private class FakeEpubRepo : OpenableEpubRepository {
        override suspend fun openEpub(item: LibraryItem): com.riffle.core.domain.EpubOpenResult = throw UnsupportedOperationException()
        override suspend fun downloadEpub(item: LibraryItem, onProgress: (Long, Long) -> Unit): com.riffle.core.domain.EpubDownloadResult = com.riffle.core.domain.EpubDownloadResult.Success
        override suspend fun removeDownload(sourceId: String, itemId: String) {}
        override fun isDownloaded(sourceId: String, itemId: String): Boolean = false
        override fun isCached(sourceId: String, itemId: String): Boolean = false
        override suspend fun cacheEpub(sourceId: String, itemId: String, bytes: ByteArray) {}
        override suspend fun saveReadingPosition(sourceId: String, itemId: String, cfi: String) {}
    }

    private class FakePdfRepo : JvmPdfRepository {
        override suspend fun openPdf(item: LibraryItem): com.riffle.core.domain.PdfOpenResult = throw UnsupportedOperationException()
        override suspend fun downloadPdf(item: LibraryItem, onProgress: (Long, Long) -> Unit): com.riffle.core.domain.PdfDownloadResult = com.riffle.core.domain.PdfDownloadResult.Success
        override suspend fun removeDownload(sourceId: String, itemId: String) {}
        override fun isDownloaded(sourceId: String, itemId: String): Boolean = false
        override fun isCached(sourceId: String, itemId: String): Boolean = false
        override suspend fun saveReadingPosition(sourceId: String, itemId: String, locatorJson: String) {}
    }

    private val noOpSessionRepo = object : ReadingSessionRepository {
        override suspend fun syncProgress(itemId: String, payload: com.riffle.core.models.SessionPayload): com.riffle.core.models.SyncSessionResult = com.riffle.core.models.SyncSessionResult.Success
        override suspend fun runSyncCycle(itemId: String, payload: com.riffle.core.models.SessionPayload, sourceId: String?): com.riffle.core.models.ProgressSyncCycleResult = com.riffle.core.models.ProgressSyncCycleResult.InSync
        override suspend fun markFinished(sourceId: String, itemId: String, finished: Boolean) {}
        override suspend fun touchOpenTimestamp(itemId: String) {}
    }

    private fun noOpExtractUseCase(): EpubTocExtractor = mockk<EpubTocExtractor>().also { uc ->
        coEvery { uc.extractDetails(any<LibraryItem>()) } returns
            EpubDetails(emptyList(), null)
    }

    private fun noOpFetchUseCase(): com.riffle.feature.library.FetchAudiobookChaptersUseCase = mockk<com.riffle.feature.library.FetchAudiobookChaptersUseCase>().also { uc ->
        coEvery { uc(any<LibraryItem>()) } returns emptyList<AudiobookChapter>()
    }

    private fun makeVm(
        item: LibraryItem?,
        epubTocExtractor: EpubTocExtractor = noOpExtractUseCase(),
        ebookCfiTranslatorFactory: com.riffle.core.domain.EbookCfiTranslatorFactory = mockk(relaxed = true),
        audiobookPositionStore: com.riffle.core.domain.AudiobookPositionStore = mockk(relaxed = true),
        pdfPageCountExtractor: PdfPageCountExtractor =
            mockk<PdfPageCountExtractor>().also { uc ->
                coEvery { uc.extract(any<LibraryItem>()) } returns null
            },
        fetchAudiobookChaptersUseCase: com.riffle.feature.library.FetchAudiobookChaptersUseCase = noOpFetchUseCase(),
        readingSpeedStore: com.riffle.core.domain.ReadingSpeedStore =
            object : com.riffle.core.domain.ReadingSpeedStore {
                override val speedSecPerPosition = flowOf(63.0)
                override suspend fun updateSpeed(newSecPerPosition: Double) = Unit
            },
    ) = LibraryItemDetailViewModel(
        itemId = item?.id ?: "item-1",
        sourceId = null,
        libraryObserver = fakeRepo(item),
        recordItemOpened = com.riffle.app.testing.NoopRecordItemOpened(),
        updateReadingProgressUseCase = com.riffle.app.testing.NoopUpdateReadingProgress(),
        markReadAcrossDimensions = com.riffle.app.testing.NoopMarkReadAcrossDimensions(),
        sourceRepository = noOpServerRepo,
        tokenStorage = noOpTokenStorage,
        epubRepository = FakeEpubRepo(),
        ebookCfiTranslatorFactory = ebookCfiTranslatorFactory,
        audiobookPositionStore = audiobookPositionStore,
        pdfRepository = FakePdfRepo(),
        cbzRepository = NoopCbzRepository(),
        toReadRepository = noOpToReadRepository,
        playlistsRepository = noOpPlaylistsRepository,
        readaloudLinkRepository = NoopReadaloudLinkRepository,
        readaloudAudioRepository = NoopReadaloudAudioRepository,
        audiobookDownloadRepository = NoopAudiobookDownloadRepository,
        audiobookCacheRepository = NoopAudiobookCacheRepository,
        localAvailabilityEvents = object : com.riffle.core.domain.LocalAvailabilityEvents {
            override val changes = kotlinx.coroutines.flow.MutableSharedFlow<com.riffle.core.domain.StoredItemRef>()
            override fun notifyChanged(sourceId: String, itemId: String) = Unit
        },
        readaloudOfflineDownloader = object : com.riffle.feature.library.ReadaloudOfflineDownloader {
            override suspend fun download(storytellerSourceId: String, storytellerBookId: String, onProgress: (Float) -> Unit): Boolean? = null
        },
        reachabilityObserver = FakeReachabilityObserver(),
        downloadManager = DownloadManager(kotlinx.coroutines.CoroutineScope(testDispatcher)),
        bookImportManager = BookImportManagerImpl(kotlinx.coroutines.CoroutineScope(testDispatcher)),
        crossEpubIndexBuildTrigger = object : com.riffle.core.data.CrossEpubIndexBuildTrigger {
            override fun enqueueBuild(link: com.riffle.core.models.ReadaloudLink) {}
        },
        sidecarPrefetcher = { _, _ -> },
        epubTocExtractor = epubTocExtractor,
        pdfPageCountExtractor = pdfPageCountExtractor,
        fetchAudiobookChaptersUseCase = fetchAudiobookChaptersUseCase,
        catalogRegistry = object : com.riffle.core.catalog.CatalogRegistry {
            override suspend fun forActive(): com.riffle.core.catalog.Catalog? = null
            override suspend fun forSource(source: com.riffle.core.models.Source): com.riffle.core.catalog.Catalog? = null
            override suspend fun forSourceId(sourceId: String): com.riffle.core.catalog.Catalog? = null
        },
        libraryRefresher = com.riffle.app.testing.NoopLibraryRefresher,
        saveLocalFileMetadataOverride = io.mockk.mockk(relaxed = true),
        copyCoverImage = io.mockk.mockk(relaxed = true),
        readingSpeedStore = readingSpeedStore,
        webSourceLibraryItemUpserter = object : com.riffle.feature.library.WebSourceLibraryItemUpserter {
            override suspend fun upsert(sourceId: String, item: com.riffle.core.catalog.CatalogItem) {}
        },
        dispatchers = object : com.riffle.core.domain.DispatcherProvider {
            private val d = kotlinx.coroutines.Dispatchers.Unconfined
            override val main = d; override val mainImmediate = d; override val io = d; override val default = d
        },
    )

    private val epubItem = LibraryItem(
        id = "item-epub",
        libraryId = "lib-1",
        title = "Dune",
        author = "Frank Herbert",
        coverUrl = null,
        readingProgress = 0.0f,
        isCached = true,
        isDownloaded = false,
        ebookFormat = EbookFormat.Epub,
        hasAudio = false,
        sourceId = "srv-1",
    )

    private val audiobookItem = LibraryItem(
        id = "item-audio",
        libraryId = "lib-1",
        title = "Dune (Audio)",
        author = "Frank Herbert",
        coverUrl = null,
        readingProgress = 0.0f,
        isCached = false,
        isDownloaded = false,
        ebookFormat = EbookFormat.Unsupported,
        hasAudio = true,
        sourceId = "srv-1",
    )

    private val audioOnlyItem = audiobookItem // alias for readability

    private val pdfItem = epubItem.copy(
        id = "item-pdf",
        ebookFormat = EbookFormat.Pdf,
    )

    // --- tests ---

    @Test
    fun `tocState transitions to Ready with entries for EPUB item`() = runTest {
        val entries = listOf(TocEntry("Chapter 1", "ch1.html"), TocEntry("Chapter 2", "ch2.html"))
        val extractUseCase = mockk<EpubTocExtractor>().also { uc ->
            coEvery { uc.extractDetails(any<LibraryItem>()) } returns
                EpubDetails(entries, totalPositions = 120)
        }

        val vm = makeVm(item = epubItem, epubTocExtractor = extractUseCase)
        backgroundScope.launch { vm.tocState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(TocState.Ready(entries), vm.tocState.value)
        assertEquals(7_560L, vm.estimatedTotalReadingTimeSec.value)
    }

    @Test
    fun `reading estimate updates when learned reading speed changes`() = runTest {
        val speed = MutableStateFlow(63.0)
        val speedStore = object : com.riffle.core.domain.ReadingSpeedStore {
            override val speedSecPerPosition = speed
            override suspend fun updateSpeed(newSecPerPosition: Double) {
                speed.value = newSecPerPosition
            }
        }
        val extractUseCase = mockk<EpubTocExtractor>().also { useCase ->
            coEvery { useCase.extractDetails(epubItem) } returns
                EpubDetails(emptyList(), totalPositions = 120)
        }
        val vm = makeVm(
            item = epubItem,
            epubTocExtractor = extractUseCase,
            readingSpeedStore = speedStore,
        )
        backgroundScope.launch { vm.estimatedTotalReadingTimeSec.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(7_560L, vm.estimatedTotalReadingTimeSec.value)

        speedStore.updateSpeed(42.0)
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(5_040L, vm.estimatedTotalReadingTimeSec.value)
    }

    @Test
    fun `estimatedTotalReadingTimeSec is null when totalPositions is unknown`() = runTest {
        val extractUseCase = mockk<EpubTocExtractor>().also { useCase ->
            coEvery { useCase.extractDetails(epubItem) } returns
                EpubDetails(emptyList(), totalPositions = null)
        }
        val vm = makeVm(item = epubItem, epubTocExtractor = extractUseCase)
        backgroundScope.launch { vm.estimatedTotalReadingTimeSec.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        assertNull(vm.estimatedTotalReadingTimeSec.value)
    }

    @Test
    fun `chaptersState transitions to Ready for audiobook item`() = runTest {
        val chapters = listOf(
            AudiobookChapter(index = 0, startSec = 0.0, endSec = 300.0, title = "Prologue"),
            AudiobookChapter(index = 1, startSec = 300.0, endSec = 900.0, title = "Chapter 1"),
        )
        val fetchUseCase = mockk<com.riffle.feature.library.FetchAudiobookChaptersUseCase>().also { uc ->
            coEvery { uc(any<LibraryItem>()) } returns chapters
        }

        val vm = makeVm(item = audiobookItem, fetchAudiobookChaptersUseCase = fetchUseCase)
        backgroundScope.launch { vm.chaptersState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(ChaptersState.Ready(chapters), vm.chaptersState.value)
    }

    @Test
    fun `tocState stays Loading for non-EPUB items`() = runTest {
        val extractUseCase = mockk<EpubTocExtractor>()

        val vm = makeVm(item = audioOnlyItem, epubTocExtractor = extractUseCase)
        backgroundScope.launch { vm.tocState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(TocState.Loading, vm.tocState.value)
        coVerify(exactly = 0) { extractUseCase.extractDetails(any<LibraryItem>()) }
    }

    @Test
    fun `chaptersState stays Loading for EPUB-only items`() = runTest {
        val fetchUseCase = mockk<com.riffle.feature.library.FetchAudiobookChaptersUseCase>()

        val vm = makeVm(item = epubItem, fetchAudiobookChaptersUseCase = fetchUseCase)
        backgroundScope.launch { vm.chaptersState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(ChaptersState.Loading, vm.chaptersState.value)
        coVerify(exactly = 0) { fetchUseCase(any<LibraryItem>()) }
    }

    @Test
    fun `pdf page count is extracted for PDF item`() = runTest {
        val extractUseCase = mockk<PdfPageCountExtractor>().also { uc ->
            coEvery { uc.extract(pdfItem) } returns 321
        }

        val vm = makeVm(item = pdfItem, pdfPageCountExtractor = extractUseCase)
        backgroundScope.launch { vm.pdfPageCount.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(321, vm.pdfPageCount.value)
        coVerify(exactly = 1) { extractUseCase.extract(pdfItem) }
    }

    @Test
    fun `epubVersion is exposed after extractDetails completes`() = runTest {
        val extractUseCase = mockk<EpubTocExtractor>().also { uc ->
            coEvery { uc.extractDetails(any<LibraryItem>()) } returns
                EpubDetails(emptyList(), totalPositions = null, epubVersion = "3.0")
        }

        val vm = makeVm(item = epubItem, epubTocExtractor = extractUseCase)
        backgroundScope.launch { vm.epubVersion.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals("3.0", vm.epubVersion.value)
    }

    @Test
    fun `epubVersion sentinel empty string is converted to null before UI exposure`() = runTest {
        // The "" sentinel means "extracted, but <package> had no version attribute". The ViewModel
        // must convert it to null so the UI shows plain "EPUB" rather than "EPUB ".
        val extractUseCase = mockk<EpubTocExtractor>().also { uc ->
            coEvery { uc.extractDetails(any<LibraryItem>()) } returns
                EpubDetails(emptyList(), totalPositions = null, epubVersion = "")
        }

        val vm = makeVm(item = epubItem, epubTocExtractor = extractUseCase)
        backgroundScope.launch { vm.epubVersion.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        assertNull(vm.epubVersion.value)
    }

    @Test
    fun `both tocState and chaptersState transition to Ready for a combined ebook+audiobook item`() = runTest {
        val combinedItem = epubItem.copy(id = "item-combined", hasAudio = true)
        val entries = listOf(TocEntry("Chapter 1", "ch1.html"))
        val chapters = listOf(AudiobookChapter(index = 0, startSec = 0.0, endSec = 600.0, title = "Chapter 1"))
        val extractUseCase = mockk<EpubTocExtractor>().also { uc ->
            coEvery { uc.extractDetails(any<LibraryItem>()) } returns
                EpubDetails(entries, totalPositions = 120)
        }
        val fetchUseCase = mockk<com.riffle.feature.library.FetchAudiobookChaptersUseCase>().also { uc ->
            coEvery { uc(any<LibraryItem>()) } returns chapters
        }

        val vm = makeVm(
            item = combinedItem,
            epubTocExtractor = extractUseCase,
            fetchAudiobookChaptersUseCase = fetchUseCase,
        )
        backgroundScope.launch { vm.tocState.collect {} }
        backgroundScope.launch { vm.chaptersState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(TocState.Ready(entries), vm.tocState.value)
        assertEquals(ChaptersState.Ready(chapters), vm.chaptersState.value)
    }
}
