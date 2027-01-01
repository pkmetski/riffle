package com.riffle.core.data.di

import com.riffle.core.catalog.CatalogRegistry
import com.riffle.core.common.Clock
import com.riffle.core.common.FileStore
import com.riffle.core.common.IosRandomProvider
import com.riffle.core.common.RandomProvider
import com.riffle.core.data.AppUpdatePreferencesStoreImpl
import com.riffle.core.data.AudiobookBookmarkSyncStoreImpl
import com.riffle.core.data.AudiobookPositionStoreImpl
import com.riffle.core.data.AudiobookSleepStopStoreImpl
import com.riffle.core.data.BookComicFormattingPreferencesStoreImpl
import com.riffle.core.data.BookFormattingPreferencesStoreImpl
import com.riffle.core.data.CatalogProgressRemoteFactory
import com.riffle.core.data.CatalogSyncSourceResolver
import com.riffle.core.data.ComicFormattingPreferencesStoreImpl
import com.riffle.core.data.DaoDirtyBookmarkLedger
import com.riffle.core.data.DaoDirtyProgressLedger
import com.riffle.core.data.DeviceIdStoreImpl
import com.riffle.core.data.DeviceLabelStoreImpl
import com.riffle.core.data.EmphasisPreferencesStoreImpl
import com.riffle.core.data.FormattingPreferencesStoreImpl
import com.riffle.core.data.HighlightColorPreferencesStoreImpl
import com.riffle.core.data.HighlightsResumeStoreImpl
import com.riffle.core.data.IosConnectivityObserver
import com.riffle.core.data.IosCoverGridDensityStoreImpl
import com.riffle.core.data.IosDeviceLabelResolver
import com.riffle.core.data.IosFileStore
import com.riffle.core.data.IosKeyValueStore
import com.riffle.core.data.IosLibraryRefresherImpl
import com.riffle.core.data.IosSourceFilesCleaner
import com.riffle.core.data.IosTokenStorage
import com.riffle.core.data.ItemProgressPuller
import com.riffle.core.data.LibraryFilterPreferencesStoreImpl
import com.riffle.core.data.LibraryItemUiProgressSink
import com.riffle.core.data.LibraryOrderPreferencesStoreImpl
import com.riffle.core.data.LibraryRepositoryImpl
import com.riffle.core.data.ListeningPreferencesStoreImpl
import com.riffle.core.data.PanelViewPreferencesStoreImpl
import com.riffle.core.data.ReadaloudPreferencesStoreImpl
import com.riffle.core.data.ReadaloudResumeStoreImpl
import com.riffle.core.data.ReadingPositionStoreImpl
import com.riffle.core.data.ReconcilingItemProgressPuller
import com.riffle.core.data.SourceReachabilityObserverImpl
import com.riffle.core.data.VolumeKeyPreferencesStoreImpl
import com.riffle.core.data.WebSourceLibraryItemMaterializer
import com.riffle.core.data.comic.panel.IosColorPageDecoder
import com.riffle.core.data.comic.panel.IosJsonPanelStore
import com.riffle.core.data.comic.panel.IosPageImageDecoder
import com.riffle.core.data.comic.panel.IosPanelMaskServiceImpl
import com.riffle.core.data.developer.IosDeveloperOptionsRepositoryImpl
import com.riffle.core.data.dictionary.IosJsonlToSqliteConverter
import com.riffle.core.data.dictionary.PackDownloaderImpl
import com.riffle.core.data.dictionary.PackStoreImpl
import com.riffle.core.data.localfiles.CopyInService
import com.riffle.core.data.localfiles.FolderPickerInterface
import com.riffle.core.data.localfiles.FolderWalker
import com.riffle.core.data.localfiles.IosCopyInService
import com.riffle.core.data.localfiles.IosFolderPicker
import com.riffle.core.data.localfiles.IosFolderWalker
import com.riffle.core.data.localfiles.IosLocalBookMetadataReader
import com.riffle.core.data.localfiles.IosLocalFilesFolderRepository
import com.riffle.core.data.localfiles.IosLocalFilesSourceInstaller
import com.riffle.core.data.localfiles.IosManagedImportsFolder
import com.riffle.core.data.localfiles.LocalBookMetadataReader
import com.riffle.core.data.localfiles.LocalFilesInstallerInterface
import com.riffle.core.data.localfiles.LocalFilesScanner
import com.riffle.core.data.localfiles.ManagedImportsFolder
import com.riffle.core.data.localfiles.OpenInImportFeed
import com.riffle.core.data.localfiles.OpenInImporter
import com.riffle.core.data.localfiles.SharedOpenInImporter
import com.riffle.core.data.websource.PositionTombstoneWriter
import com.riffle.core.data.websource.PositionTombstoneWriterImpl
import com.riffle.core.data.websource.WebSourceLibraryItemUpserter
import com.riffle.core.database.AudiobookBookmarkDao
import com.riffle.core.database.AudiobookPositionDao
import com.riffle.core.database.BookComicFormattingPreferencesDao
import com.riffle.core.database.BookFormattingPreferencesDao
import com.riffle.core.database.CollectionDao
import com.riffle.core.database.CoverGridScaleDao
import com.riffle.core.database.LibraryDao
import com.riffle.core.database.LibraryItemDao
import com.riffle.core.database.ReadaloudResumePositionDao
import com.riffle.core.database.ReadingPositionDao
import com.riffle.core.database.SeriesDao
import com.riffle.core.dictionary.PackDownloaderInterface
import com.riffle.core.dictionary.PackStore
import com.riffle.core.domain.AppThemeStore
import com.riffle.core.domain.AppUpdatePreferencesStore
import com.riffle.core.domain.AudiobookBookmarkSyncStore
import com.riffle.core.domain.AudiobookPositionStore
import com.riffle.core.domain.AutoDownloadNextInSeriesPreferencesStore
import com.riffle.core.domain.BookFormattingPreferencesStore
import com.riffle.core.domain.ConnectivityObserver
import com.riffle.core.domain.CoverGridDensityStore
import com.riffle.core.domain.DeviceIdStore
import com.riffle.core.domain.DeviceLabelResolver
import com.riffle.core.domain.DeviceLabelStore
import com.riffle.core.domain.EbookCfiTranslatorFactory
import com.riffle.core.domain.EmphasisPreferencesStore
import com.riffle.core.domain.EpubLengthPrefetchPreferencesStore
import com.riffle.core.domain.FormattingPreferencesStore
import com.riffle.core.domain.HighlightColorPreferencesStore
import com.riffle.core.domain.HighlightsResumeStore
import com.riffle.core.domain.LibraryFilterPreferencesStore
import com.riffle.core.domain.LibraryMutator
import com.riffle.core.domain.LibraryObserver
import com.riffle.core.domain.LibraryOrderPreferencesStore
import com.riffle.core.domain.LibraryRefresher
import com.riffle.core.domain.ListeningPreferencesStore
import com.riffle.core.domain.ProgressReconciler
import com.riffle.core.domain.ReadaloudPreferencesStore
import com.riffle.core.domain.ReadaloudResumeStore
import com.riffle.core.domain.ReadingPositionStore
import com.riffle.core.domain.ReadingSpeedStore
import com.riffle.core.domain.SourceFilesCleaner
import com.riffle.core.domain.SourceReachabilityObserver
import com.riffle.core.domain.SourceRepository
import com.riffle.core.domain.SyncPositionStore
import com.riffle.core.domain.TokenStorage
import com.riffle.core.domain.VolumeKeyPreferencesStore
import com.riffle.core.domain.WakeLockPreferencesStore
import com.riffle.core.domain.comic.BookComicFormattingPreferencesStore
import com.riffle.core.domain.comic.ComicFormattingPreferencesStore
import com.riffle.core.domain.comic.panel.ColorPageDecoder
import com.riffle.core.domain.comic.panel.PageImageDecoder
import com.riffle.core.domain.comic.panel.PanelDetectionConfig
import com.riffle.core.domain.comic.panel.PanelEngine
import com.riffle.core.domain.comic.panel.PanelMaskService
import com.riffle.core.domain.comic.panel.PanelOrchestrator
import com.riffle.core.domain.comic.panel.PanelStore
import com.riffle.core.domain.comic.panel.PanelViewPreferencesStore
import com.riffle.core.domain.developer.DeveloperOptionsRepository
import com.riffle.core.logging.Logger
import com.riffle.core.network.AbsLibraryApi
import com.riffle.core.network.KomgaLibraryApi
import com.riffle.core.sync.AudiobookBookmarkReconciler
import com.riffle.core.sync.BookmarkReconcile
import com.riffle.core.sync.DirtyProgressLedger
import com.riffle.core.sync.OpenReconcileTargets
import com.riffle.core.sync.PostSweepMaterializer
import com.riffle.core.sync.ProgressRemoteFactory
import com.riffle.core.sync.ProgressSweep
import com.riffle.core.sync.ReconcileLocks
import com.riffle.core.sync.RemoteProgressIndex
import com.riffle.core.sync.SyncSourceResolver
import org.koin.dsl.module

val iosDataModule = module {
    single<ConnectivityObserver> { IosConnectivityObserver() }
    single<SourceReachabilityObserver> {
        SourceReachabilityObserverImpl(get(), get(), get(), get(), get())
    }
    single<TokenStorage> { IosTokenStorage() }
    single<FileStore> { IosFileStore() }
    single<SourceFilesCleaner> { IosSourceFilesCleaner(get(), get()) }
    single<DeviceLabelResolver> { IosDeviceLabelResolver() }
    single<DeviceLabelStore> { DeviceLabelStoreImpl(IosKeyValueStore()) }

    single<FolderPickerInterface> { IosFolderPicker() }
    single<FolderWalker> { IosFolderWalker(get()) }
    single<CopyInService> { IosCopyInService(get()) }
    single<LocalBookMetadataReader> { IosLocalBookMetadataReader() }
    single {
        LocalFilesScanner(
            folderDao = get(),
            fileDao = get(),
            fileFolderDao = get(),
            libraryItemDao = get(),
            walker = get(),
            copyIn = get(),
            metadataReader = get(),
            dispatchers = get(),
            clock = get(),
            logger = get(),
        )
    }
    single { IosLocalFilesFolderRepository(get(), get(), get(), get()) }
    single<LocalFilesInstallerInterface> { IosLocalFilesSourceInstaller(get(), get(), get()) }
    // "Open in Riffle": the incoming file is copied into an app-owned folder that is then
    // installed as an ordinary Local Files folder, so the book is scanned, classified and
    // browsable through the machinery a picked folder already uses.
    single<ManagedImportsFolder> { IosManagedImportsFolder(get()) }
    single<OpenInImporter> { SharedOpenInImporter(importsFolder = get(), installer = get()) }
    single { OpenInImportFeed() }
    single<DeviceIdStore> { DeviceIdStoreImpl(IosKeyValueStore()) }
    single<HighlightsResumeStore> { HighlightsResumeStoreImpl(IosKeyValueStore()) }
    single<HighlightColorPreferencesStore> { HighlightColorPreferencesStoreImpl(IosKeyValueStore()) }
    single<EmphasisPreferencesStore> { EmphasisPreferencesStoreImpl(IosKeyValueStore()) }
    single<PackStore> { PackStoreImpl(dictionaryPackDao = get(), fileStore = get()) }
    single<PackDownloaderInterface> {
        PackDownloaderImpl(
            fileStore = get(),
            httpClient = get(),
            dictionaryPackDao = get(),
            clock = get(),
            converter = IosJsonlToSqliteConverter(),
        )
    }
    single<ColorPageDecoder> { IosColorPageDecoder() }
    single<PageImageDecoder> { IosPageImageDecoder() }
    single<PanelStore> { IosJsonPanelStore(get<FileStore>().resolve("comic-panels", "")) }
    single<PanelEngine> { PanelOrchestrator(PanelDetectionConfig(), get(), get<PageImageDecoder>()) }
    single<PanelMaskService> { IosPanelMaskServiceImpl(PanelDetectionConfig(), get<PageImageDecoder>(), get()) }

    // ReadingPositionStoreImpl/AudiobookPositionStoreImpl (core:data commonMain) implement both the
    // reader-facing store interface AND SyncPositionStore, exactly matching Android's wiring — see
    // CoreDataKoinModules.kt. One instance serves both roles (issue #1057/#1065 server-sync wiring).
    single { ReadingPositionStoreImpl(get<ReadingPositionDao>(), get<Clock>()) }
    single<ReadingPositionStore> { get<ReadingPositionStoreImpl>() }
    single<SyncPositionStore<String>> { get<ReadingPositionStoreImpl>() }
    single { AudiobookPositionStoreImpl(get<AudiobookPositionDao>(), get<Clock>()) }
    single<AudiobookPositionStore> { get<AudiobookPositionStoreImpl>() }
    single<SyncPositionStore<Double>> { get<AudiobookPositionStoreImpl>() }
    single<ReadaloudResumeStore> { ReadaloudResumeStoreImpl(get<ReadaloudResumePositionDao>(), get<Clock>()) }
    single<com.riffle.core.domain.AudiobookSleepStopStore> { AudiobookSleepStopStoreImpl(IosKeyValueStore()) }

    single { ReconcileLocks() }
    single<PositionTombstoneWriter> {
        PositionTombstoneWriterImpl(get<ReadingPositionDao>(), get<AudiobookPositionDao>(), get<Clock>())
    }
    single { WebSourceLibraryItemUpserter(get<LibraryItemDao>()) }
    single<PostSweepMaterializer> {
        WebSourceLibraryItemMaterializer(
            readingPositionDao = get<ReadingPositionDao>(),
            audiobookPositionDao = get<AudiobookPositionDao>(),
            libraryItemDao = get<LibraryItemDao>(),
            sourceRepository = get<SourceRepository>(),
            catalogRegistry = get<CatalogRegistry>(),
            remoteFactory = get<ProgressRemoteFactory>(),
            upserter = get<WebSourceLibraryItemUpserter>(),
        )
    }
    single {
        LibraryItemUiProgressSink(get<LibraryItemDao>(), get<SourceRepository>(), get<CatalogRegistry>(), get<WebSourceLibraryItemUpserter>())
    }
    single<ProgressRemoteFactory> {
        CatalogProgressRemoteFactory(
            catalogRegistry = get<CatalogRegistry>(),
            libraryItemDao = get<LibraryItemDao>(),
            translatorFactory = get<EbookCfiTranslatorFactory>(),
            clock = get<Clock>(),
            annotationSyncConfigStore = get(),
            webDavProgressRemoteFactory = get(),
            sourceRepository = get<SourceRepository>(),
            readingPositionDao = get<ReadingPositionDao>(),
            audiobookPositionDao = get<AudiobookPositionDao>(),
        )
    }
    // Reconciles one (sourceId, itemId) against the ABS server: called on reader/player open (pull)
    // and close (push).
    single<ItemProgressPuller> {
        ReconcilingItemProgressPuller(
            get<ReadingPositionStoreImpl>(),
            get<AudiobookPositionStoreImpl>(),
            get<CatalogRegistry>(),
            get<ProgressRemoteFactory>(),
            get<ReconcileLocks>(),
            get(),
            get<LibraryItemUiProgressSink>(),
        )
    }

    // The durable, book-independent dirty sweep of ADR 0036 — the same ProgressSweep Android
    // binds in CoreDataKoinModules, over the same commonMain ledger/resolver/reconcilers.
    single<DirtyProgressLedger> { DaoDirtyProgressLedger(get<ReadingPositionDao>(), get<AudiobookPositionDao>()) }
    single<SyncSourceResolver> { CatalogSyncSourceResolver(get<CatalogRegistry>(), get<SourceRepository>()) }
    single<RandomProvider> { IosRandomProvider }
    single<AudiobookBookmarkSyncStore> { AudiobookBookmarkSyncStoreImpl(get<AudiobookBookmarkDao>()) }
    single {
        AudiobookBookmarkReconciler(
            store = get<AudiobookBookmarkSyncStore>(),
            sourceResolver = get<SyncSourceResolver>(),
            clock = get<Clock>(),
            random = get<RandomProvider>(),
        )
    }
    single {
        ProgressSweep(
            ledger = get<DirtyProgressLedger>(),
            sourceResolver = get<SyncSourceResolver>(),
            ebookReconciler = ProgressReconciler(get<ReadingPositionStoreImpl>(), get<LibraryItemUiProgressSink>()),
            audioReconciler = ProgressReconciler(get<AudiobookPositionStoreImpl>(), get<LibraryItemUiProgressSink>()),
            remoteFactory = get<ProgressRemoteFactory>(),
            locks = get<ReconcileLocks>(),
            openTargets = get<OpenReconcileTargets>(),
            bookmarkLedger = DaoDirtyBookmarkLedger(get<AudiobookBookmarkDao>()),
            bookmarkReconcile = BookmarkReconcile { sourceId, itemId ->
                get<AudiobookBookmarkReconciler>().reconcile(sourceId, itemId)
            },
            remoteIndex = get<RemoteProgressIndex>(),
            postSweepMaterializer = get<PostSweepMaterializer>(),
        )
    }

    single { FormattingPreferencesStoreImpl(IosKeyValueStore()) }
    single<FormattingPreferencesStore> { get<FormattingPreferencesStoreImpl>() }
    single<BookFormattingPreferencesStore> { BookFormattingPreferencesStoreImpl(get<BookFormattingPreferencesDao>()) }
    single<BookComicFormattingPreferencesStore> { BookComicFormattingPreferencesStoreImpl(get<BookComicFormattingPreferencesDao>()) }
    single<ComicFormattingPreferencesStore> { ComicFormattingPreferencesStoreImpl(IosKeyValueStore()) }
    single { com.riffle.core.domain.SourceAuthState() }
    single {
        LibraryRepositoryImpl(
            catalogRegistry = get<CatalogRegistry>(),
            libraryDao = get<LibraryDao>(),
            libraryItemDao = get<LibraryItemDao>(),
            seriesDao = get<SeriesDao>(),
            collectionDao = get<CollectionDao>(),
            sourceRepository = get<SourceRepository>(),
            clock = get<Clock>(),
            logger = get<Logger>(),
            dirtyProgressLedger = get<DirtyProgressLedger>(),
            sourceAuthState = get<com.riffle.core.domain.SourceAuthState>(),
        )
    }
    single<com.riffle.core.data.pdfcover.LocalPdfBytesProvider> {
        com.riffle.core.data.pdfcover.DefaultLocalPdfBytesProvider(
            localFilesFileDao = get(),
            fileStore = get<FileStore>(),
        )
    }
    single<com.riffle.core.data.pdfcover.GeneratedPdfCoverStore> {
        com.riffle.core.data.pdfcover.DefaultGeneratedPdfCoverStore(
            fileStore = get<FileStore>(),
            renderer = get(),
            localPdfBytes = get(),
            dispatchers = get(),
            logger = get<Logger>(),
            scope = get<com.riffle.core.domain.ApplicationScope>().coroutineScope,
        )
    }
    single<LibraryObserver> {
        com.riffle.core.data.pdfcover.CoverAwareLibraryObserver(get<LibraryRepositoryImpl>(), get(), get())
    }
    single<LibraryMutator> { get<LibraryRepositoryImpl>() }
    single<LibraryRefresher> {
        IosLibraryRefresherImpl(
            sourceRepository = get<SourceRepository>(),
            tokenStorage = get<TokenStorage>(),
            absLibraryApi = get<AbsLibraryApi>(),
            libraryDao = get<LibraryDao>(),
            komgaLibraryApi = get<KomgaLibraryApi>(),
            seriesDao = get<SeriesDao>(),
            collectionDao = get<CollectionDao>(),
            libraryItemDao = get<LibraryItemDao>(),
            catalogRegistry = get<CatalogRegistry>(),
            dirtyProgressLedger = get<DirtyProgressLedger>(),
            sourceAuthState = get<com.riffle.core.domain.SourceAuthState>(),
        )
    }

    // These are unified with Android via the PreferenceStore seam in commonMain.
    // Fully-qualified to disambiguate from the domain interfaces of the same name.
    single<AppThemeStore> { com.riffle.core.data.AppThemeStore() }
    single<ReadingSpeedStore> { com.riffle.core.data.ReadingSpeedStore() }
    single<WakeLockPreferencesStore> { com.riffle.core.data.WakeLockPreferencesStore() }
    single<AutoDownloadNextInSeriesPreferencesStore> {
        com.riffle.core.data.AutoDownloadNextInSeriesPreferencesStore()
    }
    single<EpubLengthPrefetchPreferencesStore> {
        com.riffle.core.data.EpubLengthPrefetchPreferencesStore()
    }
    single<CoverGridDensityStore> { IosCoverGridDensityStoreImpl(get<CoverGridScaleDao>()) }
    single<LibraryFilterPreferencesStore> { LibraryFilterPreferencesStoreImpl(IosKeyValueStore()) }
    single<LibraryOrderPreferencesStore> { LibraryOrderPreferencesStoreImpl(IosKeyValueStore()) }
    single<ListeningPreferencesStore> { ListeningPreferencesStoreImpl(IosKeyValueStore()) }
    single<VolumeKeyPreferencesStore> { VolumeKeyPreferencesStoreImpl(IosKeyValueStore()) }
    single<ReadaloudPreferencesStore> { ReadaloudPreferencesStoreImpl(IosKeyValueStore()) }
    single<PanelViewPreferencesStore> { PanelViewPreferencesStoreImpl(IosKeyValueStore()) }
    single<AppUpdatePreferencesStore> { AppUpdatePreferencesStoreImpl(IosKeyValueStore()) }
    single<DeveloperOptionsRepository> { IosDeveloperOptionsRepositoryImpl() }
}
