package com.riffle.app.di

import androidx.lifecycle.SavedStateHandle
import com.riffle.feature.navigation.NavigationDrawerViewModel
import com.riffle.feature.library.AnnotationsListViewModel
import com.riffle.app.BuildConfig
import com.riffle.feature.player.AudiobookPlayerViewModel
import com.riffle.feature.player.ProgressSweepRunner
import com.riffle.feature.downloads.DownloadsViewModel
import com.riffle.feature.library.BookImportManager
import com.riffle.feature.library.CollectionDetailViewModel
import com.riffle.app.feature.library.DownloadManager
import com.riffle.app.feature.library.ExtractPdfPageCountUseCase
import com.riffle.feature.library.FetchAudiobookChaptersUseCase
import com.riffle.feature.library.AnnotationSearchViewModel
import com.riffle.feature.library.FilteredBooksViewModel
import com.riffle.feature.library.urlFormEncode
import com.riffle.feature.library.LibraryItemsViewModel
import com.riffle.feature.library.LibrarySectionType
import com.riffle.feature.library.LibrarySectionViewModel
import com.riffle.feature.library.LibraryTabVisibilityCache
import com.riffle.feature.library.LibraryTabVisibilityObserver
import com.riffle.feature.library.PlaylistDetailViewModel
import com.riffle.feature.library.RiffleViewModel
import com.riffle.feature.library.HomeViewModel
import com.riffle.feature.library.SeriesDetailViewModel
import com.riffle.app.feature.reader.EpubReaderViewModel
import com.riffle.app.feature.reader.PublicationWarmCache
import com.riffle.app.feature.reader.ReaderChapterCache
import com.riffle.app.feature.reader.ExtractEpubTocUseCase
import com.riffle.app.feature.reader.AndroidPdfRepository
import com.riffle.feature.reader.PdfReaderViewModel
import com.riffle.feature.reader.SharedPdfRepository
import com.riffle.feature.reader.CbzReaderViewModel
import com.riffle.app.feature.reader.readaloud.ReadaloudOfflineDownloader
import com.riffle.feature.library.LibraryItemDetailViewModel
import com.riffle.feature.library.EpubTocExtractor
import com.riffle.feature.library.PdfPageCountExtractor
import com.riffle.feature.library.CoverImageCopier
import com.riffle.feature.library.LocalFileMetadataOverrideSaver
import com.riffle.feature.library.FetchAudiobookChaptersUseCase as SharedFetchAudiobookChaptersUseCase
import com.riffle.feature.source.ui.AddSourceViewModel
import com.riffle.feature.source.ui.SelectLibrariesViewModel
import com.riffle.feature.source.SourceSetupViewModel
import com.riffle.feature.source.SourceTypePickerViewModel
import com.riffle.feature.settings.AppVersion
import com.riffle.feature.settings.SettingsViewModel
import com.riffle.feature.settings.ui.annotationsync.AnnotationSyncMaintenanceViewModel
import com.riffle.feature.settings.ui.debug.DebugLogViewModel
import com.riffle.feature.settings.ui.dictionary.DictionaryPacksViewModel
import com.riffle.feature.settings.ui.readaloud.ReadaloudMatchesViewModel
import com.riffle.feature.source.ui.websource.ChitankaBrowseViewModel
import com.riffle.feature.source.ui.websource.GutenbergBrowseViewModel
import com.riffle.feature.source.ui.websource.UnboundedBrowseViewModel
import com.riffle.feature.source.ui.websource.RadioEsBrowseViewModel
import com.riffle.feature.source.ui.websource.OReillyBrowseViewModel
import com.riffle.feature.source.ui.websource.OReillyHomeViewModel
import com.riffle.app.feature.source.oreilly.OReillyLoginViewModel
import com.riffle.feature.settings.ui.changelog.ChangelogViewModel
import com.riffle.feature.shellui.StartupUpdateViewModel
import com.riffle.core.catalog.CatalogRegistry
import com.riffle.core.catalog.chitanka.ChitankaCatalog
import com.riffle.core.catalog.gutenberg.GutenbergCatalog
import com.riffle.core.common.Clock
import com.riffle.core.data.AnnotationSyncMaintenance
import com.riffle.core.domain.AnnotationsLibraryRepository
import com.riffle.core.data.CrossEpubIndexBuildTrigger
import com.riffle.core.data.PlaylistsRepository
import com.riffle.core.data.ReadaloudSidecarPrefetcher
import com.riffle.core.data.ReadaloudSidecarStore
import com.riffle.core.data.ToReadRepository
import com.riffle.core.data.credentialed.CredentialedAuthenticator
import com.riffle.core.data.localfiles.LocalFilesFolderHealthChecker
import com.riffle.core.domain.localfiles.LocalFilesFolderHealthCheckerInterface
import com.riffle.core.data.localfiles.LocalFilesFolderRepository
import com.riffle.core.domain.localfiles.LocalFilesFolderRepositoryInterface
import com.riffle.core.data.localfiles.LocalFilesScanner
import com.riffle.core.domain.localfiles.LocalFilesScannerInterface
import com.riffle.core.data.localfiles.LocalFilesSourceInstaller
import com.riffle.core.data.websource.SingletonWebSourceInstaller
import com.riffle.core.data.websource.WebSourceItemGate
import com.riffle.core.data.websource.WebSourceLibraryItemUpserter
import com.riffle.core.database.AnnotationDao
import com.riffle.core.database.LocalFilesFolderDao
import com.riffle.core.domain.AnnotationStore
import com.riffle.core.domain.AnnotationSweepEnqueuer
import com.riffle.core.domain.AnnotationSyncConfigStore
import com.riffle.core.domain.AppThemeStore
import com.riffle.core.domain.AppUpdatePreferencesStore
import com.riffle.core.domain.AppUpdateRepository
import com.riffle.core.domain.AudiobookBookmarkStore
import com.riffle.core.domain.AudiobookCacheRepository
import com.riffle.core.domain.AudiobookDownloadRepository
import com.riffle.core.domain.AudiobookPositionStore
import com.riffle.core.domain.CbzRepository
import com.riffle.core.domain.ConnectivityObserver
import com.riffle.core.domain.ContentCacheSettingsStore
import com.riffle.core.domain.CoverGridDensityStore
import com.riffle.core.domain.CrashReportRepository
import com.riffle.core.domain.DeviceIdStore
import com.riffle.core.domain.DeviceLabelResolver
import com.riffle.core.domain.DeviceLabelStore
import com.riffle.core.domain.DispatcherProvider
import com.riffle.core.domain.DownloadsRepository
import com.riffle.core.domain.EbookCfiTranslatorFactory
import com.riffle.core.domain.EpubRepository
import com.riffle.core.domain.FormattingPreferencesStore
import com.riffle.core.domain.LastOpenedLibraryStore
import com.riffle.core.domain.LibraryFilterPreferencesStore
import com.riffle.core.domain.LibraryItemOfflineAvailability
import com.riffle.core.domain.LibraryObserver
import com.riffle.core.domain.LibraryOrderPreferencesStore
import com.riffle.core.domain.LibraryRefresher
import com.riffle.core.domain.LibraryVisibilityPreferencesStore
import com.riffle.core.domain.ListeningPreferencesStore
import com.riffle.core.domain.LocalAvailabilityEvents
import com.riffle.core.domain.PdfRepository
import com.riffle.core.domain.ReadaloudAudioRepository
import com.riffle.core.domain.ReadaloudLinkRepository
import com.riffle.core.domain.ReadaloudPreferencesStore
import com.riffle.core.domain.ReadaloudReviewRepository
import com.riffle.core.domain.ReadingSpeedStore
import com.riffle.core.domain.SourceRepository
import com.riffle.core.domain.TokenStorage
import com.riffle.core.domain.VolumeKeyPreferencesStore
import com.riffle.core.domain.WakeLockPreferencesStore
import com.riffle.core.domain.comic.ComicFormattingPreferencesStore
import com.riffle.core.domain.developer.DeveloperOptionsRepository
import com.riffle.core.domain.usecase.MarkReadAcrossDimensions
import com.riffle.core.domain.usecase.ReadaloudReviewActions
import com.riffle.core.domain.usecase.RecordItemOpened
import com.riffle.core.domain.usecase.RefreshCollections
import com.riffle.core.domain.usecase.RefreshLibraries
import com.riffle.core.domain.usecase.RefreshLibraryItems
import com.riffle.core.domain.usecase.RefreshSeries
import com.riffle.core.domain.usecase.UpdateReadingProgress
import com.riffle.core.logging.InMemoryLogBuffer
import com.riffle.core.models.SourceType
import com.riffle.core.sources.webdav.WebDavAnnotationSyncTargetFactory
import com.riffle.core.sync.AnnotationSyncStatusStore
import kotlinx.coroutines.flow.Flow
import org.koin.android.ext.koin.androidApplication
import org.koin.android.ext.koin.androidContext
import org.koin.androidx.viewmodel.dsl.viewModel
import org.koin.core.module.Module
import com.riffle.core.data.di.SOURCE_ADAPTERS_BY_SOURCE_TYPE
import org.koin.core.qualifier.named
import org.koin.dsl.bind
import org.koin.dsl.module

private val libraryViewModelModule = module {
    single { LibraryTabVisibilityCache() }
    viewModel { params ->
        LibraryItemsViewModel(
            libraryId = params.get(),
            libraryObserver = get(),
            refreshLibraryItemsUseCase = get(),
            refreshSeriesUseCase = get(),
            refreshCollectionsUseCase = get(),
            sourceRepository = get(),
            tokenStorage = get(),
            offlineAvailability = get(),
            connectivityObserver = get(),
            toReadRepository = get(),
            playlistsRepository = get(),
            readaloudLinkRepository = get(),
            coverGridDensityStore = get(),
            libraryFilterPreferencesStore = get(),
            annotationStore = get(),
            audiobookBookmarkStore = get(),
            annotationsLibraryRepository = get(),
            dispatchers = get(),
            tabVisibilityCache = get(),
            sourceAuthState = get(),
        )
    }
    viewModel { params ->
        LibraryItemDetailViewModel(
            itemId = params[0],
            sourceId = params[1],
            libraryObserver = get(),
            recordItemOpened = get(),
            updateReadingProgressUseCase = get(),
            markReadAcrossDimensions = get(),
            sourceRepository = get(),
            tokenStorage = get(),
            epubRepository = get(),
            ebookCfiTranslatorFactory = get(),
            audiobookPositionStore = get(),
            pdfRepository = get(),
            cbzRepository = get(),
            toReadRepository = get(),
            playlistsRepository = get(),
            readaloudLinkRepository = get(),
            readaloudAudioRepository = get(),
            audiobookDownloadRepository = get(),
            audiobookCacheRepository = get(),
            localAvailabilityEvents = get(),
            readaloudOfflineDownloader = get(),
            reachabilityObserver = get(),
            downloadManager = get(),
            bookImportManager = get(),
            crossEpubIndexBuildTrigger = get(),
            sidecarPrefetcher = get(),
            epubTocExtractor = get(),
            pdfPageCountExtractor = get(),
            fetchAudiobookChaptersUseCase = get<SharedFetchAudiobookChaptersUseCase>(),
            catalogRegistry = get(),
            libraryRefresher = get(),
            saveLocalFileMetadataOverride = get(),
            copyCoverImage = get(),
            readingSpeedStore = get(),
            webSourceLibraryItemUpserter = get(),
            dispatchers = get(),
        )
    }
    viewModel { params ->
        LibrarySectionViewModel(
            libraryId = params.get(),
            sectionType = params.get(),
            libraryObserver = get(),
            sourceRepository = get(),
            tokenStorage = get(),
            offlineAvailability = get(),
            reachabilityObserver = get(),
            dispatchers = get(),
        )
    }
    viewModel { params ->
        FilteredBooksViewModel(
            savedStateHandle = filteredBooksSavedStateHandle(params.get(0), params.get(1), params.get(2), params.get(3)),
            libraryObserver = get(),
            sourceRepository = get(),
            tokenStorage = get(),
            offlineAvailability = get(),
            reachabilityObserver = get(),
            readaloudLinkRepository = get(),
        )
    }
    viewModel { params ->
        SeriesDetailViewModel(
            seriesId = params.get(),
            libraryId = params.get(),
            sourceId = params.get(),
            libraryObserver = get(),
            refreshSeriesUseCase = get(),
            sourceRepository = get(),
            tokenStorage = get(),
            offlineAvailability = get(),
            connectivityObserver = get(),
        )
    }
    viewModel { params ->
        CollectionDetailViewModel(
            collectionId = params.get(),
            libraryId = params.get(),
            libraryObserver = get(),
            refreshCollectionsUseCase = get(),
            sourceRepository = get(),
            tokenStorage = get(),
            offlineAvailability = get(),
            connectivityObserver = get(),
            dispatchers = get(),
        )
    }
    viewModel { params ->
        AnnotationSearchViewModel(
            savedStateHandle = annotationSearchSavedStateHandle(params.get(0), params.get(1)),
            libraryObserver = get(),
            annotationStore = get(),
            audiobookBookmarkStore = get(),
            sourceRepository = get(),
            tokenStorage = get(),
        )
    }
    viewModel { params ->
        PlaylistDetailViewModel(
            libraryId = params.get(),
            playlistId = params.get(),
            playlistName = params.get(),
            playlistsRepository = get(),
            libraryObserver = get(),
            sourceRepository = get(),
            tokenStorage = get(),
        )
    }
}

private val navigationViewModelModule = module {
    viewModel {
        RiffleViewModel(
            libraryObserver = get(),
            sourceRepository = get(),
            tokenStorage = get(),
            toReadRepository = get(),
            annotationsLibraryRepository = get(),
            reachabilityObserver = get(),
            offlineAvailability = get(),
            coverGridDensityStore = get(),
            sourceAuthState = get(),
        )
    }
    viewModel {
        HomeViewModel(
            sourceRepository = get(),
            libraryObserver = get(),
            refreshLibraries = get(),
            visibilityStore = get(),
            lastOpenedLibraryStore = get(),
            dispatchers = get(),
        )
    }
    viewModel {
        NavigationDrawerViewModel(
            sourceRepository = get(),
            libraryObserver = get(),
            visibilityStore = get(),
            orderStore = get(),
            lastOpenedLibraryStore = get(),
            connectivityObserver = get(),
            catalogRegistry = get(),
            nowPlayingNavigator = get(),
            nowPlayingStore = get(),
        )
    }
}

private val settingsViewModelModule = module {
    single<AppVersion> { AppVersion(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE) }
    single<LocalFilesScannerInterface> {
        val scanner = get<LocalFilesScanner>()
        object : LocalFilesScannerInterface {
            override suspend fun scan(sourceId: String) { scanner.scan(sourceId) }
        }
    }
    single<LocalFilesFolderRepositoryInterface> {
        val folderRepo = get<LocalFilesFolderRepository>()
        object : LocalFilesFolderRepositoryInterface {
            override suspend fun removeFolder(sourceId: String, treeUri: String) =
                folderRepo.removeFolder(sourceId, treeUri)
        }
    }
    single<LocalFilesFolderHealthCheckerInterface> {
        val healthChecker = get<LocalFilesFolderHealthChecker>()
        object : LocalFilesFolderHealthCheckerInterface {
            override fun healthFor(treeUris: Collection<String>) = healthChecker.healthFor(treeUris)
        }
    }
    viewModel {
        SettingsViewModel(
            appVersion = get(),
            crashReportRepository = get(),
            formattingPreferencesStore = get(),
            sourceRepository = get(),
            libraryObserver = get(),
            visibilityStore = get(),
            orderStore = get(),
            wakeLockPreferencesStore = get(),
            autoDownloadNextInSeriesPreferencesStore = get(),
            epubLengthPrefetchPreferencesStore = get(),
            volumeKeyPreferencesStore = get(),
            listeningPreferencesStore = get(),
            appThemeStore = get(),
            readaloudReviewRepository = get(),
            connectivityObserver = get(),
            appUpdateRepository = get(),
            appUpdatePreferencesStore = get(),
            readaloudPreferencesStore = get(),
            localFilesFolderDao = get(),
            localFilesFolderRepository = get(),
            localFilesScanner = get(),
            localFilesFolderHealthChecker = get(),
            comicFormattingPreferencesStore = get(),
            developerOptionsRepository = get(),
            annotationSyncConfigStore = get(),
            annotationSyncStatusStore = get(),
            annotationDao = get(),
        )
    }
    viewModel {
        DebugLogViewModel(
            application = androidApplication(),
            buffer = get(),
        )
    }
    viewModel {
        AnnotationSyncMaintenanceViewModel(
            configStore = get(),
            maintenance = get(),
            deviceIdStore = get(),
            deviceLabelStore = get(),
            deviceLabelResolver = get(),
            sourceRepository = get(),
            statusStore = get(),
        )
    }
    viewModel { params ->
        ReadaloudMatchesViewModel(
            savedStateHandle = SavedStateHandle(mapOf("sourceId" to params.get<String>())),
            reviewRepository = get(),
            reviewActions = get(),
            sourceRepository = get(),
            tokenStorage = get(),
        )
    }
    viewModel {
        DictionaryPacksViewModel(
            packStore = get(),
            downloader = get(),
            downloadManager = get(),
        )
    }
}

private val serverViewModelModule = module {
    viewModel {
        AddSourceViewModel(
            repository = get(),
            authenticators = get(named(SOURCE_ADAPTERS_BY_SOURCE_TYPE)),
            openIdSignIn = get(),
            webdavConfigStore = get(),
            webdavConnectionTester = get(),
            webdavStatusStore = get(),
            sweepEnqueuer = get(),
            progressSyncTrigger = get(),
            storytellerSyncer = get(),
            readaloudMatcher = get(),
            tokenStorage = get(),
            clock = get(),
            annotationDao = get(),
            bannerTicker = get(named(AddSourceViewModel.WEBDAV_BANNER_TICKER)),
            strings = get(),
            applicationScope = get(),
            dispatchers = get(),
            devDefaults = get(),
            savedStateHandle = get(),
        )
    }
    viewModel(named("paramsAddSource")) { params ->
        AddSourceViewModel(
            repository = get(),
            authenticators = get(named(SOURCE_ADAPTERS_BY_SOURCE_TYPE)),
            openIdSignIn = get(),
            webdavConfigStore = get(),
            webdavConnectionTester = get(),
            webdavStatusStore = get(),
            sweepEnqueuer = get(),
            progressSyncTrigger = get(),
            storytellerSyncer = get(),
            readaloudMatcher = get(),
            tokenStorage = get(),
            clock = get(),
            annotationDao = get(),
            bannerTicker = get(named(AddSourceViewModel.WEBDAV_BANNER_TICKER)),
            strings = get(),
            applicationScope = get(),
            dispatchers = get(),
            devDefaults = get(),
            savedStateHandle = SavedStateHandle(buildMap {
                put("type", params.get<String>(0))
                params.get<String?>(1)?.takeIf { it.isNotEmpty() }?.let { put("editId", it) }
            }),
        )
    }
    viewModel { SourceSetupViewModel() }
    viewModel {
        SelectLibrariesViewModel(
            repository = get(),
            strings = get(),
        )
    }
    viewModel { SourceTypePickerViewModel(sourceRepository = get(), developerOptions = get()) }
}

private val sourceViewModelModule = module {
    // UnboundedBrowseScreen calls koin.get<>() { parametersOf(libraryId) } directly (no nav
    // back-stack entry), so CreationExtras are not available and SavedStateHandle cannot be
    // injected via viewModel {}. Use factory { params -> } and build it from the libraryId
    // parameter instead — matching the iOS pattern in shared/src/iosMain/kotlin/Koin.kt.
    factory { params ->
        ChitankaBrowseViewModel(
            savedStateHandle = browseSavedStateHandle(params.get()),
            sourceRepository = get(),
            catalogRegistry = get(),
            libraryItemUpserter = get(),
            webSourceItemGate = get(),
            coverGridDensityStore = get(),
            libraryFilterPreferencesStore = get(),
            libraryObserver = get(),
            connectivityObserver = get(),
            dispatchers = get(),
        )
    }
    factory { params ->
        GutenbergBrowseViewModel(
            savedStateHandle = browseSavedStateHandle(params.get()),
            sourceRepository = get(),
            catalogRegistry = get(),
            libraryItemUpserter = get(),
            webSourceItemGate = get(),
            coverGridDensityStore = get(),
            libraryFilterPreferencesStore = get(),
            libraryObserver = get(),
            connectivityObserver = get(),
            dispatchers = get(),
        )
    }
    factory { params ->
        RadioEsBrowseViewModel(
            savedStateHandle = browseSavedStateHandle(params.get()),
            sourceRepository = get(),
            catalogRegistry = get(),
            libraryItemUpserter = get(),
            webSourceItemGate = get(),
            coverGridDensityStore = get(),
            libraryFilterPreferencesStore = get(),
            libraryObserver = get(),
            connectivityObserver = get(),
            dispatchers = get(),
        )
    }

    viewModel { OReillyLoginViewModel(repository = get()) }
    factory { params ->
        OReillyHomeViewModel(
            libraryId = params.get(),
            libraryObserver = get(),
        )
    }
    factory { params ->
        OReillyBrowseViewModel(
            savedStateHandle = browseSavedStateHandle(params.get()),
            sourceRepository = get(),
            catalogRegistry = get(),
            libraryItemUpserter = get(),
            webSourceItemGate = get(),
            coverGridDensityStore = get(),
            libraryFilterPreferencesStore = get(),
            libraryObserver = get(),
            connectivityObserver = get(),
            dispatchers = get(),
            toReadRepository = get(),
        )
    }
}

private val downloadsViewModelModule = module {
    viewModel {
        DownloadsViewModel(
            downloadsRepository = get(),
            libraryObserver = get(),
            sourceRepository = get(),
            readaloudLinkRepository = get(),
            sidecarStore = get(),
            contentCacheSettingsStore = get(),
        )
    }
}

private val readerViewModelModule = module {
    viewModel { params ->
        EpubReaderViewModel(
            application = androidApplication(),
            itemId = params[0],
            source = params[1],
            startReadaloudAtSecParam = params[2],
            openAtCfiParam = params[3],
            openAnnotationIdParam = params[4],
            startTocHrefParam = params[5],
            navServerIdParam = params[6],
            libraryObserver = get(),
            updateReadingProgressUseCase = get(),
            epubRepository = get(),
            assetRetriever = get(),
            publicationOpener = get(),
            readingSessionRepository = get(),
            timeProvider = get(),
            readerStateHolder = get(),
            readaloudAudioRepository = get(),
            streamingSessionFactory = get(),
            playerCoordinator = get(),
            storytellerSyncController = get(),
            sourceRepository = get(),
            readaloudLinkRepository = get(),
            audioIdentityResolver = get(),
            audioPlaybackPreferencesStore = get(),
            listeningPreferencesStore = get(),
            connectivityObserver = get(),
            readerSyncFactory = get(),
            readingPositionStore = get(),
            readingSyncStore = get(),
            audioSyncStore = get(),
            openReconcileTargets = get(),
            readaloudResumeStore = get(),
            annotationStore = get(),
            emphasisPreferencesStore = get(),
            annotationSyncController = get(),
            nowPlayingStore = get(),
            progressFlushScope = get(),
            readaloudPreferencesStore = get(),
            readingSpeedStore = get(),
            audiobookHandoffState = get(),
            sidecarStore = get(),
            formattingSessionFactory = get(),
            bookmarksControllerFactory = get(),
            searchControllerFactory = get(),
            wakeLockControllerFactory = get(),
            volumeKeyDispatcher = get(),
            cadenceController = get(),
            positionOrchestratorFactory = get(),
            annotationSessionFactory = get(),
            readaloudSessionFactory = get(),
            readerSessionLifecycleFactory = get(),
            logger = get(),
            clock = get(),
            dispatchers = get(),
            highlightsPublicationFactory = get(),
            annotationDao = get(),
            libraryItemDao = get(),
            highlightsResumeStore = get(),
            tocRepository = get(),
            figuresInRangeResolver = get(),
            catalogRegistry = get(),
            epubDownloadsStore = get(named("epubDownloadsStore")),
            epubCacheStore = get(named("epubCacheStore")),
            pdfExporter = get(),
            dictionaryRepository = get(),
            packStore = get(),
            packDownloader = get(),
            downloadManager = get(),
            progressSweep = get(),
            readerChapterCache = get(),
            publicationWarmCache = get(),
        )
    }
    single { ReaderChapterCache(androidApplication().cacheDir) }
    single { PublicationWarmCache() }
    single {
        AndroidPdfRepository(
            libraryObserver = get(),
            jvmPdfRepository = get(),
            assetRetriever = get(),
            publicationOpener = get(),
        )
    } bind SharedPdfRepository::class
    viewModel { params ->
        PdfReaderViewModel(
            itemId = params[0],
            navSourceId = params[1],
            sharedPdfRepository = get(),
            readingSessionRepository = get(),
            updateReadingProgressUseCase = get(),
            wakeLockPreferencesStore = get(),
            volumeNavigationController = get(),
            volumeKeyDispatcher = get(),
            readerStateHolder = get(),
            annotationStore = get(),
            formattingPreferencesStore = get(),
            bookFormattingPreferencesStore = get(),
            appearanceCoordinator = get(),
            progressFlushScope = get(),
            sourceRepository = get(),
            clock = get(),
            readingSpeedStore = get(),
            dispatchers = get(),
            catalogRegistry = get(),
        )
    }
    viewModel { params ->
        CbzReaderViewModel(
            itemId = params[0],
            sourceId = params[1],
            libraryObserver = get(),
            sourceRepository = get(),
            cbzRepository = get(),
            readingSessionRepository = get(),
            updateReadingProgressUseCase = get(),
            wakeLockPreferencesStore = get(),
            volumeNavigationController = get(),
            volumeKeyDispatcher = get(),
            readerStateHolder = get(),
            panelEngine = get(),
            panelMaskService = get(),
            panelViewPreferencesStore = get(),
            comicFormattingPreferencesStore = get(),
            bookComicFormattingPreferencesStore = get(),
            developerOptionsRepository = get(),
            appearanceCoordinator = get(),
            colorPageDecoder = get(),
            dispatchers = get(),
            panelReportRepository = get(),
            applicationScope = get(),
        )
    }
}

private val audiobookViewModelModule = module {
    viewModel { params ->
        AudiobookPlayerViewModel(
            navItemId = params[0],
            navSourceId = params[1],
            navPlaylistId = params[2],
            navPlaylistLibraryId = params[3],
            navStartAtSec = params[4],
            playIntentRegistry = get(),
            audiobookRepository = get(),
            audiobookDownloadRepository = get(),
            audiobookCacheRepository = get(),
            bundleAudiobookSource = get(),
            libraryObserver = get(),
            updateReadingProgressUseCase = get(),
            sourceRepository = get(),
            tokenStorage = get(),
            controller = get(),
            readaloudHandoff = get(),
            audioPlaybackPreferencesStore = get(),
            listeningPreferencesStore = get(),
            audioIdentityResolver = get(),
            readaloudLinkRepository = get(),
            readaloudAudioRepository = get(),
            nowPlayingStore = get(),
            audiobookPositionStore = get(),
            openReconcileTargets = get(),
            progressFlushScope = get(),
            bookmarkStore = get(),
            connectivityObserver = get(),
            audiobookHandoffState = get(),
            followLoopOrchestrator = get(),
            resumeResolver = get(),
            reconciliationCoordinator = get(),
            clock = get(),
            logger = get(),
            playlistsRepository = get(),
            contentCacheAccessStore = get(),
            progressSweep = ProgressSweepRunner { get<com.riffle.core.sync.ProgressSweep>().run() },
            sleepStopStore = get(),
        )
    }
}

private val annotationsViewModelModule = module {
    viewModel { params ->
        AnnotationsListViewModel(
            libraryId = params.get(),
            sourceRepository = get(),
            repo = get(),
            tokenStorage = get(),
        )
    }
}

private val updateViewModelModule = module {
    viewModel {
        StartupUpdateViewModel(
            appUpdateRepository = get(),
            appUpdatePreferencesStore = get(),
            clock = get(),
            currentVersionName = com.riffle.app.BuildConfig.VERSION_NAME,
        )
    }
    viewModel {
        ChangelogViewModel(
            appUpdateRepository = get(),
        )
    }
}

private fun filteredBooksSavedStateHandle(libraryId: String, sourceId: String, facetType: String, facetValue: String): SavedStateHandle =
    SavedStateHandle(
        mapOf(
            FilteredBooksViewModel.ROUTE_ARG_LIBRARY_ID to libraryId,
            FilteredBooksViewModel.ROUTE_ARG_SOURCE_ID to sourceId,
            FilteredBooksViewModel.ROUTE_ARG_FACET_TYPE to facetType,
            FilteredBooksViewModel.ROUTE_ARG_FACET_VALUE to facetValue,
        ),
    )

private fun browseSavedStateHandle(libraryId: String): SavedStateHandle =
    SavedStateHandle(mapOf(UnboundedBrowseViewModel.ROUTE_ARG_LIBRARY_ID to libraryId))

private fun annotationSearchSavedStateHandle(
    libraryId: String,
    query: String,
): SavedStateHandle = SavedStateHandle(
    mapOf(
        AnnotationSearchViewModel.ROUTE_ARG_LIBRARY_ID to libraryId,
        AnnotationSearchViewModel.ROUTE_ARG_QUERY to query.urlFormEncode(),
    ),
)

internal fun riffleViewModelKoinModules(): List<Module> = listOf(
    com.riffle.core.domain.coreDomainKoinModule,
    com.riffle.feature.source.ui.sourceUiKoinModule,
    com.riffle.feature.player.playerKoinModule,
    com.riffle.feature.reader.readerKoinModule,
    appKoinModule,
    libraryViewModelModule,
    navigationViewModelModule,
    settingsViewModelModule,
    serverViewModelModule,
    sourceViewModelModule,
    downloadsViewModelModule,
    readerViewModelModule,
    audiobookViewModelModule,
    annotationsViewModelModule,
    updateViewModelModule,
)
