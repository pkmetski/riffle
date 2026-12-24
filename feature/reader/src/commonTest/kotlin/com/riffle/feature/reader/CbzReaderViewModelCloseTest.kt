package com.riffle.feature.reader

import com.riffle.core.domain.ApplicationScope
import com.riffle.core.domain.COVER_PROGRESS_EPSILON
import com.riffle.core.domain.CbzRepository
import com.riffle.core.domain.DispatcherProvider
import com.riffle.core.domain.LibraryObserver
import com.riffle.core.models.Library
import com.riffle.core.domain.ReadingSessionRepository
import com.riffle.core.domain.VolumeKeyPreferencesStore
import com.riffle.core.domain.WakeLockPreferencesStore
import com.riffle.core.domain.appearance.AppearanceCoordinator
import com.riffle.core.domain.appearance.ChromeTheme
import com.riffle.core.domain.appearance.ConcreteReaderTheme
import com.riffle.core.domain.appearance.ResolvedAppearance
import com.riffle.core.domain.comic.BookComicFormattingOverrides
import com.riffle.core.domain.comic.BookComicFormattingPreferencesStore
import com.riffle.core.domain.comic.ComicFormattingPreferences
import com.riffle.core.domain.comic.ComicFormattingPreferencesStore
import com.riffle.core.domain.comic.panel.ColorPageDecoder
import com.riffle.core.domain.comic.panel.PagePanels
import com.riffle.core.domain.comic.panel.PanelBinaryMask
import com.riffle.core.domain.comic.panel.PanelEngine
import com.riffle.core.domain.comic.panel.PanelMaskService
import com.riffle.core.domain.comic.panel.PanelReportRepository
import com.riffle.core.domain.comic.panel.PanelSource
import com.riffle.core.domain.comic.panel.PanelViewPreferencesStore
import com.riffle.core.domain.developer.DeveloperOptionsRepository
import com.riffle.core.domain.LibraryMutator
import com.riffle.core.domain.ReadingSessionCoordinator
import com.riffle.core.domain.SourceRepository
import com.riffle.core.domain.CommitSourceResult
import com.riffle.core.domain.PendingSource
import com.riffle.core.models.Source
import com.riffle.core.models.SourceType
import com.riffle.core.models.SourceUrl
import com.riffle.core.domain.usecase.UpdateReadingProgress
import com.riffle.core.domain.CbzDownloadResult
import com.riffle.core.domain.CbzLocalSource
import com.riffle.core.domain.CbzOpenResult
import com.riffle.core.models.EbookFormat
import com.riffle.core.models.LibraryItem
import com.riffle.core.models.ProgressSyncCycleResult
import com.riffle.core.models.Series
import com.riffle.core.models.SessionPayload
import com.riffle.core.models.SyncSessionResult
import com.riffle.core.domain.comic.ComicPageSource
import com.riffle.core.models.Collection
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Regression test: [CbzReaderViewModel.onReaderClosed] must flush the current reading position
 * via [ApplicationScope.launchSurvivable] so the save persists even when [viewModelScope] is
 * cancelled immediately after (which happens when Android destroys the ViewModel the instant the
 * user backs out of the reader — `onCleared()` calls `super.onCleared()` first, cancelling
 * `viewModelScope` before any in-flight `viewModelScope.launch` save can execute).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CbzReaderViewModelCloseTest {

    private val testDispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() { Dispatchers.setMain(testDispatcher) }

    @AfterTest
    fun tearDown() { Dispatchers.resetMain() }

    @Test
    fun `onReaderClosed flushes position via applicationScope`() = runTest(testDispatcher) {
        var appScopeLaunches = 0
        var inSurvivable = false

        val fakeAppScope = object : ApplicationScope {
            private val inner = CoroutineScope(testDispatcher + SupervisorJob())
            override val coroutineScope: CoroutineScope = inner
            override fun launchSurvivable(block: suspend CoroutineScope.() -> Unit): Job {
                appScopeLaunches++
                return inner.launch {
                    inSurvivable = true
                    try {
                        block()
                    } finally {
                        inSurvivable = false
                    }
                }
            }
            override suspend fun <T> withSurvivable(block: suspend CoroutineScope.() -> T): T = block(inner)
        }

        // Records the scope from which each readingProgress write originated: true = the survivable
        // applicationScope, false = the cancellable viewModelScope. The close fraction write MUST
        // come from the survivable scope, else a quick back-out cancels it and a marked-read comic
        // read past the cover stays pinned at 100%.
        val progressWritesInSurvivable = mutableListOf<Boolean>()

        val savedPositions = mutableListOf<Triple<String, String, String>>()
        val fakeCbzRepo = object : FakeNullCbzRepository() {
            override suspend fun openCbz(item: LibraryItem): CbzOpenResult = CbzOpenResult.Success(
                imageSource = object : ComicPageSource {
                    override val pageCount = 5
                    override fun imageBytes(pageIndex: Int) = ByteArray(0)
                    override fun mediaType(pageIndex: Int) = "image/jpeg"
                },
                pageCount = 5,
                lastPosition = null,
            )
            override suspend fun saveReadingPosition(sourceId: String, itemId: String, locatorJson: String) {
                savedPositions += Triple(sourceId, itemId, locatorJson)
            }
        }

        val fakeItem = LibraryItem(
            id = "item1", libraryId = "lib1", title = "Comic", author = "Author",
            coverUrl = null, readingProgress = 0f, isCached = true, isDownloaded = true,
            ebookFormat = EbookFormat.Cbz, sourceId = "src1", pageCount = 5,
        )

        val vm = CbzReaderViewModel(
            itemId = "item1",
            sourceId = "src1",
            libraryObserver = FakeLibraryObserver(fakeItem),
            sourceRepository = FakeSourceRepository(),
            cbzRepository = fakeCbzRepo,
            readingSessionRepository = FakeReadingSessionRepository(),
            updateReadingProgressUseCase = object : UpdateReadingProgress(object : LibraryMutator {
                override suspend fun markItemOpened(itemId: String) {}
                override suspend fun currentReadingProgress(itemId: String): Float? = null
                override suspend fun currentReadingProgress(sourceId: String, itemId: String): Float? = null
                override suspend fun updateReadingProgress(itemId: String, progress: Float) {
                    progressWritesInSurvivable += inSurvivable
                }
                override suspend fun updateReadingProgress(sourceId: String, itemId: String, progress: Float) {
                    progressWritesInSurvivable += inSurvivable
                }
                override suspend fun deleteItem(sourceId: String, itemId: String) {}
            }) {},
            wakeLockPreferencesStore = FakeWakeLockStore(),
            volumeNavigationController = VolumeNavigationController(),
            volumeKeyDispatcher = VolumeKeyDispatcher(FakeVolumeKeyPreferencesStore(), VolumeNavigationController()),
            readerStateHolder = ReaderStateHolder(),
            panelEngine = FakePanelEngine(),
            panelMaskService = FakePanelMaskService(),
            panelViewPreferencesStore = FakePanelViewPreferencesStore(),
            comicFormattingPreferencesStore = FakeComicFormattingStore(),
            bookComicFormattingPreferencesStore = FakeBookComicFormattingStore(),
            developerOptionsRepository = FakeDeveloperOptionsRepository(),
            appearanceCoordinator = FakeAppearanceCoordinator(),
            colorPageDecoder = FakeColorPageDecoder(),
            dispatchers = FakeDispatcherProvider(testDispatcher),
            panelReportRepository = FakePanelReportRepository(),
            applicationScope = fakeAppScope,
        )

        // Pump init coroutines: viewModelScope.launch { openBook() } sets state to Ready
        runCurrent()

        vm.onReaderClosed()
        // Pump the applicationScope coroutine launched by onReaderClosed
        runCurrent()

        assertEquals(
            1, appScopeLaunches,
            "onReaderClosed must use applicationScope to survive viewModelScope cancellation"
        )
        assertEquals(1, savedPositions.size, "saveReadingPosition must be called once")
        assertEquals("src1", savedPositions.first().first)
        assertEquals("item1", savedPositions.first().second)
        assertTrue(
            progressWritesInSurvivable.any { it },
            "onReaderClosed must write readingProgress on the survivable applicationScope so it is " +
                "not dropped when back navigation cancels viewModelScope",
        )
    }

    @Test
    fun `onReaderClosed on the cover pushes a zero fraction so a finished comic is not un-finished`() = runTest(testDispatcher) {
        val fakeAppScope = object : ApplicationScope {
            private val inner = CoroutineScope(testDispatcher + SupervisorJob())
            override val coroutineScope: CoroutineScope = inner
            override fun launchSurvivable(block: suspend CoroutineScope.() -> Unit): Job = inner.launch { block() }
            override suspend fun <T> withSurvivable(block: suspend CoroutineScope.() -> T): T = block(inner)
        }
        val fakeRepo = FakeReadingSessionRepository()
        val fakeCbzRepo = object : FakeNullCbzRepository() {
            override suspend fun openCbz(item: LibraryItem): CbzOpenResult = CbzOpenResult.Success(
                imageSource = object : ComicPageSource {
                    override val pageCount = 50
                    override fun imageBytes(pageIndex: Int) = ByteArray(0)
                    override fun mediaType(pageIndex: Int) = "image/jpeg"
                },
                pageCount = 50,
                lastPosition = null,
            )
        }
        val fakeItem = LibraryItem(
            id = "item1", libraryId = "lib1", title = "Comic", author = "Author",
            coverUrl = null, readingProgress = 1f, isCached = true, isDownloaded = true,
            ebookFormat = EbookFormat.Cbz, sourceId = "src1", pageCount = 50,
        )
        val vm = CbzReaderViewModel(
            itemId = "item1",
            sourceId = "src1",
            libraryObserver = FakeLibraryObserver(fakeItem),
            sourceRepository = FakeSourceRepository(),
            cbzRepository = fakeCbzRepo,
            readingSessionRepository = fakeRepo,
            updateReadingProgressUseCase = object : UpdateReadingProgress(object : LibraryMutator {
                override suspend fun markItemOpened(itemId: String) {}
                override suspend fun currentReadingProgress(itemId: String): Float? = null
                override suspend fun currentReadingProgress(sourceId: String, itemId: String): Float? = null
                override suspend fun updateReadingProgress(itemId: String, progress: Float) {}
                override suspend fun updateReadingProgress(sourceId: String, itemId: String, progress: Float) {}
                override suspend fun deleteItem(sourceId: String, itemId: String) {}
            }) {},
            wakeLockPreferencesStore = FakeWakeLockStore(),
            volumeNavigationController = VolumeNavigationController(),
            volumeKeyDispatcher = VolumeKeyDispatcher(FakeVolumeKeyPreferencesStore(), VolumeNavigationController()),
            readerStateHolder = ReaderStateHolder(),
            panelEngine = FakePanelEngine(),
            panelMaskService = FakePanelMaskService(),
            panelViewPreferencesStore = FakePanelViewPreferencesStore(),
            comicFormattingPreferencesStore = FakeComicFormattingStore(),
            bookComicFormattingPreferencesStore = FakeBookComicFormattingStore(),
            developerOptionsRepository = FakeDeveloperOptionsRepository(),
            appearanceCoordinator = FakeAppearanceCoordinator(),
            colorPageDecoder = FakeColorPageDecoder(),
            dispatchers = FakeDispatcherProvider(testDispatcher),
            panelReportRepository = FakePanelReportRepository(),
            applicationScope = fakeAppScope,
        )
        runCurrent()

        // The reader is on the cover (page 0) of a 50-page comic and the user backs out.
        vm.onReaderClosed()
        runCurrent()

        // The pushed ebookProgress must be the 0-indexed position fraction (0/49 = 0), NOT the
        // 1-indexed page/pageCount value (1/50 = 0.02) which would exceed COVER_PROGRESS_EPSILON and
        // slip past keepsFinishedState, un-finishing the comic on the source while the library stays 100%.
        assertTrue(fakeRepo.syncedPayloads.isNotEmpty(), "onReaderClosed must sync")
        val pushed = fakeRepo.syncedPayloads.last().ebookProgress
        assertTrue(
            pushed <= COVER_PROGRESS_EPSILON,
            "cover close must push a fraction within the cover epsilon so keepsFinishedState holds, was $pushed",
        )
        assertEquals(0f, pushed, 0.0001f)
    }

    @Test
    fun `periodic heartbeat syncs position every 30 seconds`() = runTest(testDispatcher) {
        val fakeAppScope = object : ApplicationScope {
            private val inner = CoroutineScope(testDispatcher + SupervisorJob())
            override val coroutineScope: CoroutineScope = inner
            override fun launchSurvivable(block: suspend CoroutineScope.() -> Unit): Job = inner.launch { block() }
            override suspend fun <T> withSurvivable(block: suspend CoroutineScope.() -> T): T = block(inner)
        }
        val fakeRepo = FakeReadingSessionRepository()
        val fakeCbzRepo = object : FakeNullCbzRepository() {
            override suspend fun openCbz(item: LibraryItem): CbzOpenResult = CbzOpenResult.Success(
                imageSource = object : ComicPageSource {
                    override val pageCount = 10
                    override fun imageBytes(pageIndex: Int) = ByteArray(0)
                    override fun mediaType(pageIndex: Int) = "image/jpeg"
                },
                pageCount = 10,
                lastPosition = null,
            )
        }
        val fakeItem = LibraryItem(
            id = "item1", libraryId = "lib1", title = "Comic", author = "Author",
            coverUrl = null, readingProgress = 0f, isCached = true, isDownloaded = true,
            ebookFormat = EbookFormat.Cbz, sourceId = "src1", pageCount = 10,
        )
        val vm = CbzReaderViewModel(
            itemId = "item1",
            sourceId = "src1",
            libraryObserver = FakeLibraryObserver(fakeItem),
            sourceRepository = FakeSourceRepository(),
            cbzRepository = fakeCbzRepo,
            readingSessionRepository = fakeRepo,
            updateReadingProgressUseCase = object : UpdateReadingProgress(object : LibraryMutator {
                override suspend fun markItemOpened(itemId: String) {}
                override suspend fun currentReadingProgress(itemId: String): Float? = null
                override suspend fun currentReadingProgress(sourceId: String, itemId: String): Float? = null
                override suspend fun updateReadingProgress(itemId: String, progress: Float) {}
                override suspend fun updateReadingProgress(sourceId: String, itemId: String, progress: Float) {}
                override suspend fun deleteItem(sourceId: String, itemId: String) {}
            }) {},
            wakeLockPreferencesStore = FakeWakeLockStore(),
            volumeNavigationController = VolumeNavigationController(),
            volumeKeyDispatcher = VolumeKeyDispatcher(FakeVolumeKeyPreferencesStore(), VolumeNavigationController()),
            readerStateHolder = ReaderStateHolder(),
            panelEngine = FakePanelEngine(),
            panelMaskService = FakePanelMaskService(),
            panelViewPreferencesStore = FakePanelViewPreferencesStore(),
            comicFormattingPreferencesStore = FakeComicFormattingStore(),
            bookComicFormattingPreferencesStore = FakeBookComicFormattingStore(),
            developerOptionsRepository = FakeDeveloperOptionsRepository(),
            appearanceCoordinator = FakeAppearanceCoordinator(),
            colorPageDecoder = FakeColorPageDecoder(),
            dispatchers = FakeDispatcherProvider(testDispatcher),
            panelReportRepository = FakePanelReportRepository(),
            applicationScope = fakeAppScope,
        )
        // Pump init: openBook() puts state into Ready and starts the heartbeat
        runCurrent()
        val syncsAfterOpen = fakeRepo.syncedPayloads.size

        // Advance past one heartbeat interval
        advanceTimeBy(ReadingSessionCoordinator.SYNC_INTERVAL_MS + 1)
        runCurrent()

        val syncsAfterHeartbeat = fakeRepo.syncedPayloads.size
        assertTrue(
            syncsAfterHeartbeat > syncsAfterOpen,
            "heartbeat must fire a sync after ${ReadingSessionCoordinator.SYNC_INTERVAL_MS}ms"
        )

        // Cancel the heartbeat so the while(true) loop doesn't keep the test scope alive
        vm.onReaderClosed()
    }

    @Test
    fun `openBook resolves catalogItemId and library type for panel reports`() = runTest(testDispatcher) {
        val fakeAppScope = object : ApplicationScope {
            private val inner = CoroutineScope(testDispatcher + SupervisorJob())
            override val coroutineScope: CoroutineScope = inner
            override fun launchSurvivable(block: suspend CoroutineScope.() -> Unit): Job = inner.launch { block() }
            override suspend fun <T> withSurvivable(block: suspend CoroutineScope.() -> T): T = block(inner)
        }
        val fakeCbzRepo = object : FakeNullCbzRepository() {
            override suspend fun openCbz(item: LibraryItem): CbzOpenResult = CbzOpenResult.Success(
                imageSource = object : ComicPageSource {
                    override val pageCount = 3
                    override fun imageBytes(pageIndex: Int) = ByteArray(0)
                    override fun mediaType(pageIndex: Int) = "image/jpeg"
                },
                pageCount = 3,
                lastPosition = null,
            )
        }
        val fakeItem = LibraryItem(
            id = "komga-book-42", libraryId = "lib1", title = "Comic", author = "Author",
            coverUrl = null, readingProgress = 0f, isCached = true, isDownloaded = true,
            ebookFormat = EbookFormat.Cbz, sourceId = "src1", pageCount = 3,
        )
        val komgaSource = Source(
            id = "src1",
            url = SourceUrl.parse("http://example")!!,
            isActive = true,
            insecureConnectionAllowed = false,
            username = "user",
            type = SourceType.KOMGA,
        )
        val vm = CbzReaderViewModel(
            itemId = "komga-book-42",
            sourceId = "src1",
            libraryObserver = FakeLibraryObserver(fakeItem),
            sourceRepository = FakeSourceRepository(komgaSource),
            cbzRepository = fakeCbzRepo,
            readingSessionRepository = FakeReadingSessionRepository(),
            updateReadingProgressUseCase = object : UpdateReadingProgress(object : LibraryMutator {
                override suspend fun markItemOpened(itemId: String) {}
                override suspend fun currentReadingProgress(itemId: String): Float? = null
                override suspend fun currentReadingProgress(sourceId: String, itemId: String): Float? = null
                override suspend fun updateReadingProgress(itemId: String, progress: Float) {}
                override suspend fun updateReadingProgress(sourceId: String, itemId: String, progress: Float) {}
                override suspend fun deleteItem(sourceId: String, itemId: String) {}
            }) {},
            wakeLockPreferencesStore = FakeWakeLockStore(),
            volumeNavigationController = VolumeNavigationController(),
            volumeKeyDispatcher = VolumeKeyDispatcher(FakeVolumeKeyPreferencesStore(), VolumeNavigationController()),
            readerStateHolder = ReaderStateHolder(),
            panelEngine = FakePanelEngine(),
            panelMaskService = FakePanelMaskService(),
            panelViewPreferencesStore = FakePanelViewPreferencesStore(),
            comicFormattingPreferencesStore = FakeComicFormattingStore(),
            bookComicFormattingPreferencesStore = FakeBookComicFormattingStore(),
            developerOptionsRepository = FakeDeveloperOptionsRepository(),
            appearanceCoordinator = FakeAppearanceCoordinator(),
            colorPageDecoder = FakeColorPageDecoder(),
            dispatchers = FakeDispatcherProvider(testDispatcher),
            panelReportRepository = FakePanelReportRepository(),
            applicationScope = fakeAppScope,
        )
        runCurrent()

        assertEquals("komga-book-42", vm.catalogItemId)
        assertEquals("komga", vm.libraryType)

        vm.onReaderClosed()
    }

    @Test
    fun `generatePageReportData returns the raw page bytes so the report sheet shows the actual page not the mask`() = runTest(testDispatcher) {
        val fakeAppScope = object : ApplicationScope {
            private val inner = CoroutineScope(testDispatcher + SupervisorJob())
            override val coroutineScope: CoroutineScope = inner
            override fun launchSurvivable(block: suspend CoroutineScope.() -> Unit): Job = inner.launch { block() }
            override suspend fun <T> withSurvivable(block: suspend CoroutineScope.() -> T): T = block(inner)
        }
        val pageBytes = byteArrayOf(10, 20, 30, 40, 50)
        val fakeCbzRepo = object : FakeNullCbzRepository() {
            override suspend fun openCbz(item: LibraryItem): CbzOpenResult = CbzOpenResult.Success(
                imageSource = object : ComicPageSource {
                    override val pageCount = 3
                    override fun imageBytes(pageIndex: Int) = pageBytes
                    override fun mediaType(pageIndex: Int) = "image/jpeg"
                },
                pageCount = 3,
                lastPosition = null,
            )
        }
        val fakeItem = LibraryItem(
            id = "item1", libraryId = "lib1", title = "Comic", author = "Author",
            coverUrl = null, readingProgress = 0f, isCached = true, isDownloaded = true,
            ebookFormat = EbookFormat.Cbz, sourceId = "src1", pageCount = 3,
        )
        val vm = reportDataVm(
            fakeCbzRepo = fakeCbzRepo,
            fakeItem = fakeItem,
            fakeAppScope = fakeAppScope,
            panelMaskService = FakePanelMaskService(PanelBinaryMask(2, 2, ByteArray(4))),
        )
        runCurrent()

        var data: Pair<PanelBinaryMask, ByteArray>? = null
        launch { data = vm.generatePageReportData(0) }
        runCurrent()

        val reportData = data
        assertTrue(reportData != null, "report data must be produced when a mask exists")
        assertTrue(
            reportData.second.contentEquals(pageBytes),
            "second element must be the raw page bytes so the report sheet renders the actual page",
        )

        vm.onReaderClosed()
    }

    @Test
    fun `generatePageReportData returns null when the page has no mask`() = runTest(testDispatcher) {
        val fakeAppScope = object : ApplicationScope {
            private val inner = CoroutineScope(testDispatcher + SupervisorJob())
            override val coroutineScope: CoroutineScope = inner
            override fun launchSurvivable(block: suspend CoroutineScope.() -> Unit): Job = inner.launch { block() }
            override suspend fun <T> withSurvivable(block: suspend CoroutineScope.() -> T): T = block(inner)
        }
        val fakeCbzRepo = object : FakeNullCbzRepository() {
            override suspend fun openCbz(item: LibraryItem): CbzOpenResult = CbzOpenResult.Success(
                imageSource = object : ComicPageSource {
                    override val pageCount = 3
                    override fun imageBytes(pageIndex: Int) = byteArrayOf(10, 20, 30)
                    override fun mediaType(pageIndex: Int) = "image/jpeg"
                },
                pageCount = 3,
                lastPosition = null,
            )
        }
        val fakeItem = LibraryItem(
            id = "item1", libraryId = "lib1", title = "Comic", author = "Author",
            coverUrl = null, readingProgress = 0f, isCached = true, isDownloaded = true,
            ebookFormat = EbookFormat.Cbz, sourceId = "src1", pageCount = 3,
        )
        val vm = reportDataVm(
            fakeCbzRepo = fakeCbzRepo,
            fakeItem = fakeItem,
            fakeAppScope = fakeAppScope,
            panelMaskService = FakePanelMaskService(mask = null),
        )
        runCurrent()

        var data: Pair<PanelBinaryMask, ByteArray>? = null
        var completed = false
        launch { data = vm.generatePageReportData(0); completed = true }
        runCurrent()

        assertTrue(completed, "generatePageReportData must complete")
        assertNull(data, "a uniform-solid page with no mask must not open the report sheet")

        vm.onReaderClosed()
    }

    @Test
    fun `navigationEvents emits once per user page navigation but not on open`() = runTest(testDispatcher) {
        val fakeAppScope = object : ApplicationScope {
            private val inner = CoroutineScope(testDispatcher + SupervisorJob())
            override val coroutineScope: CoroutineScope = inner
            override fun launchSurvivable(block: suspend CoroutineScope.() -> Unit): Job = inner.launch { block() }
            override suspend fun <T> withSurvivable(block: suspend CoroutineScope.() -> T): T = block(inner)
        }
        val fakeCbzRepo = object : FakeNullCbzRepository() {
            override suspend fun openCbz(item: LibraryItem): CbzOpenResult = CbzOpenResult.Success(
                imageSource = object : ComicPageSource {
                    override val pageCount = 5
                    override fun imageBytes(pageIndex: Int) = ByteArray(0)
                    override fun mediaType(pageIndex: Int) = "image/jpeg"
                },
                pageCount = 5,
                lastPosition = null,
            )
        }
        val fakeItem = LibraryItem(
            id = "item1", libraryId = "lib1", title = "Comic", author = "Author",
            coverUrl = null, readingProgress = 0f, isCached = true, isDownloaded = true,
            ebookFormat = EbookFormat.Cbz, sourceId = "src1", pageCount = 5,
        )
        val vm = reportDataVm(fakeCbzRepo, fakeItem, fakeAppScope, FakePanelMaskService())

        val events = mutableListOf<Unit>()
        val job = launch { vm.navigationEvents.collect { events += it } }
        runCurrent()
        // Opening/resuming the comic sets the page directly (not through gotoPage), so it must not
        // be mistaken for navigation and hide the chrome on open.
        assertEquals(0, events.size)

        vm.jumpToPage(2)
        runCurrent()
        assertEquals(1, events.size)

        vm.nextPage()
        runCurrent()
        assertEquals(2, events.size)

        job.cancel()
        vm.onReaderClosed()
    }

    private fun reportDataVm(
        fakeCbzRepo: CbzRepository,
        fakeItem: LibraryItem,
        fakeAppScope: ApplicationScope,
        panelMaskService: PanelMaskService,
    ): CbzReaderViewModel = CbzReaderViewModel(
        itemId = "item1",
        sourceId = "src1",
        libraryObserver = FakeLibraryObserver(fakeItem),
        sourceRepository = FakeSourceRepository(),
        cbzRepository = fakeCbzRepo,
        readingSessionRepository = FakeReadingSessionRepository(),
        updateReadingProgressUseCase = object : UpdateReadingProgress(object : LibraryMutator {
            override suspend fun markItemOpened(itemId: String) {}
            override suspend fun currentReadingProgress(itemId: String): Float? = null
            override suspend fun currentReadingProgress(sourceId: String, itemId: String): Float? = null
            override suspend fun updateReadingProgress(itemId: String, progress: Float) {}
            override suspend fun updateReadingProgress(sourceId: String, itemId: String, progress: Float) {}
            override suspend fun deleteItem(sourceId: String, itemId: String) {}
        }) {},
        wakeLockPreferencesStore = FakeWakeLockStore(),
        volumeNavigationController = VolumeNavigationController(),
        volumeKeyDispatcher = VolumeKeyDispatcher(FakeVolumeKeyPreferencesStore(), VolumeNavigationController()),
        readerStateHolder = ReaderStateHolder(),
        panelEngine = FakePanelEngine(),
        panelMaskService = panelMaskService,
        panelViewPreferencesStore = FakePanelViewPreferencesStore(),
        comicFormattingPreferencesStore = FakeComicFormattingStore(),
        bookComicFormattingPreferencesStore = FakeBookComicFormattingStore(),
        developerOptionsRepository = FakeDeveloperOptionsRepository(),
        appearanceCoordinator = FakeAppearanceCoordinator(),
        colorPageDecoder = FakeColorPageDecoder(),
        dispatchers = FakeDispatcherProvider(testDispatcher),
        panelReportRepository = FakePanelReportRepository(),
        applicationScope = fakeAppScope,
    )
}

// ---- Minimal fakes ----

private abstract class FakeNullCbzRepository : CbzRepository {
    override suspend fun openCbz(item: LibraryItem): CbzOpenResult = CbzOpenResult.Offline
    override suspend fun downloadCbz(item: LibraryItem, onProgress: (Long, Long) -> Unit): CbzDownloadResult = CbzDownloadResult.AlreadyDownloaded
    override suspend fun removeDownload(sourceId: String, itemId: String) {}
    override fun isDownloaded(sourceId: String, itemId: String) = false
    override fun isCached(sourceId: String, itemId: String) = false
    override suspend fun saveReadingPosition(sourceId: String, itemId: String, locatorJson: String) {}
    override suspend fun supportsStreaming(sourceId: String) = false
    override suspend fun fetchStreamingPageImage(sourceId: String, itemId: String, pageIndex: Int, maxWidth: Int?) = ByteArray(0)
    override suspend fun awaitCachedSource(item: LibraryItem): CbzLocalSource? = null
}

private class FakeSourceRepository(private val source: Source? = null) : SourceRepository {
    override fun observeAll(): Flow<List<Source>> = flowOf(emptyList())
    override suspend fun getActive(): Source? = source
    override suspend fun getById(sourceId: String): Source? = source
    override suspend fun commit(pending: PendingSource, hiddenLibraryIds: Set<String>): CommitSourceResult =
        CommitSourceResult.Failure(RuntimeException("not supported in test"))
    override suspend fun setActive(sourceId: String) {}
    override suspend fun remove(sourceId: String) {}
    override suspend fun getSourceVersion(sourceId: String): String? = null
}

private class FakeLibraryObserver(private val item: LibraryItem) : LibraryObserver {
    override fun observeLibraries() = flowOf(emptyList<Library>())
    override fun observeLibraries(sourceId: String) = flowOf(emptyList<Library>())
    override fun observeLibraryItems(libraryId: String) = flowOf(emptyList<LibraryItem>())
    override fun observeUngroupedLibraryItems(libraryId: String) = flowOf(emptyList<LibraryItem>())
    override fun observeInProgressItems(libraryId: String) = flowOf(emptyList<LibraryItem>())
    override fun observeFinishedItems(libraryId: String) = flowOf(emptyList<LibraryItem>())
    override fun observeRecentlyAddedItems(libraryId: String) = flowOf(emptyList<LibraryItem>())
    override fun observeAllBooks(libraryId: String) = flowOf(emptyList<LibraryItem>())
    override fun observeSeries(libraryId: String) = flowOf(emptyList<Series>())
    override fun observeCollections(libraryId: String) = flowOf(emptyList<Collection>())
    override fun observeSeriesItems(seriesId: String) = flowOf(emptyList<LibraryItem>())
    override fun observeContinueSeriesItems(libraryId: String) = flowOf(emptyList<LibraryItem>())
    override fun observeCollectionItems(collectionId: String) = flowOf(emptyList<LibraryItem>())
    override suspend fun getItem(itemId: String): LibraryItem = item
    override fun observeItem(itemId: String) = flowOf(item)
    override suspend fun getItem(sourceId: String, itemId: String): LibraryItem = item
    override suspend fun getLibrary(libraryId: String) = null
    override suspend fun getSeriesIdForItem(sourceId: String, itemId: String) = null
}

private class FakeReadingSessionRepository : ReadingSessionRepository {
    val syncedPayloads = mutableListOf<SessionPayload>()
    override suspend fun syncProgress(itemId: String, payload: SessionPayload) = SyncSessionResult.Success
    override suspend fun runSyncCycle(itemId: String, payload: SessionPayload, sourceId: String?): ProgressSyncCycleResult {
        syncedPayloads += payload
        return ProgressSyncCycleResult.InSync
    }
    override suspend fun markFinished(sourceId: String, itemId: String, finished: Boolean) {}
    override suspend fun touchOpenTimestamp(itemId: String) {}
}

private class FakeWakeLockStore : WakeLockPreferencesStore {
    override val keepScreenOn: Flow<Boolean> = flowOf(true)
    override suspend fun setKeepScreenOn(enabled: Boolean) {}
}

private class FakeVolumeKeyPreferencesStore : VolumeKeyPreferencesStore {
    override val volumeKeyNavigationEnabled: Flow<Boolean> = flowOf(true)
    override val invertVolumeKeys: Flow<Boolean> = flowOf(false)
    override suspend fun setVolumeKeyNavigationEnabled(value: Boolean) {}
    override suspend fun setInvertVolumeKeys(value: Boolean) {}
}

private class FakePanelEngine : PanelEngine {
    override fun forBook(bookId: String, imageBytes: (Int) -> ByteArray): PanelEngine.Book =
        object : PanelEngine.Book {
            override fun resolvePage(pageIndex: Int) = PagePanels(
                pageIndex = pageIndex, imageWidth = 100, imageHeight = 200,
                panels = emptyList(), source = PanelSource.Fallback,
            )
        }
}

private class FakePanelMaskService(
    private val mask: PanelBinaryMask? = null,
) : PanelMaskService {
    override suspend fun generateMask(pageIndex: Int, rawImageBytes: ByteArray) = mask
}

private class FakePanelViewPreferencesStore : PanelViewPreferencesStore {
    override fun state(bookId: String) = flowOf(PanelViewPreferencesStore.State(false))
    override suspend fun setPanelViewOn(bookId: String, on: Boolean) {}
}

private class FakeComicFormattingStore : ComicFormattingPreferencesStore {
    override val preferences = flowOf(ComicFormattingPreferences())
    override suspend fun update(prefs: ComicFormattingPreferences) {}
}

private class FakeBookComicFormattingStore : BookComicFormattingPreferencesStore {
    override fun overrides(bookId: String) = flowOf(BookComicFormattingOverrides())
    override suspend fun save(bookId: String, overrides: BookComicFormattingOverrides) {}
    override suspend fun reset(bookId: String) {}
}

private class FakeDeveloperOptionsRepository : DeveloperOptionsRepository {
    override val developerModeEnabled: Flow<Boolean> = flowOf(false)
    override suspend fun setDeveloperModeEnabled(enabled: Boolean) {}
    override suspend fun getGithubPat() = null
    override suspend fun setGithubPat(pat: String?) {}
}

private class FakeAppearanceCoordinator : AppearanceCoordinator {
    override val resolved: StateFlow<ResolvedAppearance> = MutableStateFlow(
        ResolvedAppearance(ChromeTheme.Light, ConcreteReaderTheme.Light, false)
    )
    override fun setSystemDark(isDark: Boolean) {}
}

private class FakeColorPageDecoder : ColorPageDecoder {
    override fun decode(bytes: ByteArray, targetLongEdge: Int) = null
}

private class FakeDispatcherProvider(private val dispatcher: CoroutineDispatcher) : DispatcherProvider {
    override val main = dispatcher
    override val mainImmediate = dispatcher
    override val io = dispatcher
    override val default = dispatcher
}

private class FakePanelReportRepository : PanelReportRepository {
    override suspend fun submit(
        report: com.riffle.core.domain.comic.panel.PanelDetectionReport,
    ) = Result.failure<String>(UnsupportedOperationException("fake"))
}
