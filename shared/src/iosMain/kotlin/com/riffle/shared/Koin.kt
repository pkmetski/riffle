package com.riffle.shared

import androidx.lifecycle.SavedStateHandle
import com.riffle.core.catalog.CatalogFactory
import com.riffle.core.catalog.CatalogRegistry
import com.riffle.core.catalog.DefaultCatalogRegistry
import com.riffle.core.catalog.abs.AbsCommonCatalogFactory
import com.riffle.core.catalog.chitanka.ChitankaCatalogFactory
import com.riffle.core.catalog.gutenberg.GutenbergCatalogFactory
import com.riffle.core.catalog.kavita.KavitaCatalogFactory
import com.riffle.core.catalog.komga.KomgaCatalogFactory
import com.riffle.core.catalog.oreilly.OReillyCatalogFactory
import com.riffle.core.catalog.radioes.RadioEsCatalogFactory
import com.riffle.core.common.Clock
import com.riffle.core.common.EncryptedKeyValueStore
import com.riffle.core.common.IosSystemClock
import com.riffle.core.data.AnnotationPullSweep
import com.riffle.core.data.AnnotationStoreImpl
import com.riffle.core.data.AnnotationSweep
import com.riffle.core.data.AnnotationSyncController
import com.riffle.core.data.AnnotationSyncMaintenance
import com.riffle.core.data.AnnotationSyncTargetHolder
import com.riffle.core.data.AnnotationsLibraryRepositoryImpl
import com.riffle.core.data.AppUpdatePreferencesStoreImpl
import com.riffle.core.data.AppearanceCoordinatorImpl
import com.riffle.core.data.AudioIdentityResolverImpl
import com.riffle.core.data.AudioPlaybackPreferencesStoreImpl
import com.riffle.core.data.AudiobookBookmarkStoreImpl
import com.riffle.core.data.AudiobookChapterCacheRepositoryImpl
import com.riffle.core.data.AudiobookDownloadRepositoryImpl
import com.riffle.core.data.AudiobookRepositoryImpl
import com.riffle.core.data.CatalogRemoteProgressIndex
import com.riffle.core.data.ContentCacheAccessStoreImpl
import com.riffle.core.data.ContentCacheSettingsStoreImpl
import com.riffle.core.data.CrashReportRepositoryImpl
import com.riffle.core.data.CrossEpubIndexStoreImpl
import com.riffle.core.data.DaoDirtyAnnotationLedger
import com.riffle.core.data.DeviceMetaSentinelWriter
import com.riffle.core.data.DownloadsRepositoryImpl
import com.riffle.core.data.EpubRepositoryImpl
import com.riffle.core.data.IosAnnotationSyncConfigStore
import com.riffle.core.data.IosAppUpdateRepositoryImpl
import com.riffle.core.data.IosAudiobookCacheRepositoryImpl
import com.riffle.core.data.IosAudiobookTrackDownloader
import com.riffle.core.data.IosContentCacheArtifactScannerImpl
import com.riffle.core.data.IosCrashReportRecorder
import com.riffle.core.data.IosCrossEpubIndexBuilderService
import com.riffle.core.data.IosEncryptedKeyValueStore
import com.riffle.core.data.IosEpubAnalyzer
import com.riffle.core.data.IosKeyValueStore
import com.riffle.core.data.IosLocalEpubLocator
import com.riffle.core.data.IosLocalToReadStore
import com.riffle.core.data.IosReadaloudAudioRepositoryImpl
import com.riffle.core.data.IosSidecarClipInspector
import com.riffle.core.data.IosSourceRepositoryImpl
import com.riffle.core.data.IosStorytellerSidecarFetcher
import com.riffle.core.data.LastOpenedLibraryStoreImpl
import com.riffle.core.data.LibraryVisibilityPreferencesStoreImpl
import com.riffle.core.data.LocalAvailabilityEventsImpl
import com.riffle.core.data.LocalToReadStore
import com.riffle.core.data.OfflineAvailabilitySnapshot
import com.riffle.core.data.PdfRepositoryImpl
import com.riffle.core.data.PlaylistSweep
import com.riffle.core.data.PlaylistsRepository
import com.riffle.core.data.PlaylistsRepositoryImpl
import com.riffle.core.data.PublicationMetricsRepositoryImpl
import com.riffle.core.data.ReadaloudLinkRepositoryImpl
import com.riffle.core.data.ReadaloudMatchingService
import com.riffle.core.data.ReadaloudReviewRepositoryImpl
import com.riffle.core.data.ReadaloudSidecarStore
import com.riffle.core.data.ReadingSessionRepositoryImpl
import com.riffle.core.data.SidecarClipInspector
import com.riffle.core.data.StorytellerBundleAudiobookSource
import com.riffle.core.data.StorytellerReadaloudSyncer
import com.riffle.core.data.StorytellerSidecarFetcher
import com.riffle.core.data.ToReadRepository
import com.riffle.core.data.ToReadRepositoryImpl
import com.riffle.core.data.TocRepositoryImpl
import com.riffle.core.data.absbookmark.AbsBookmarkAnnotationSyncTargetFactory
import com.riffle.core.data.comic.panel.GitHubPanelReportRepository
import com.riffle.core.data.di.REMOTE_USER_ID_RESOLVERS_BY_SOURCE_TYPE
import com.riffle.core.data.di.RIFFLE_DATABASE_FILE
import com.riffle.core.data.di.iosDataModule
import com.riffle.core.data.di.iosDatabaseModule
import com.riffle.core.data.kavita.KavitaAnnotationSyncTargetFactory
import com.riffle.core.data.localfiles.IosLocalFilesFileReader
import com.riffle.core.data.localfiles.IosLocalFilesFolderHealthChecker
import com.riffle.core.data.localfiles.IosLocalFilesFolderRepository
import com.riffle.core.data.localfiles.LocalFilesCatalogFactory
import com.riffle.core.data.localfiles.LocalFilesScanner
import com.riffle.core.data.localfiles.SaveLocalFileMetadataOverrideUseCase
import com.riffle.core.data.readaloudLinksByAbsItemKey
import com.riffle.core.data.sync.AbsRemoteUserIdResolver
import com.riffle.core.data.sync.KavitaRemoteUserIdResolver
import com.riffle.core.data.sync.KomgaRemoteUserIdResolver
import com.riffle.core.data.websource.RemoteItemFreshness
import com.riffle.core.data.websource.SingletonWebSourceInstaller
import com.riffle.core.data.websource.WebSourceItemGate
import com.riffle.core.database.AudioPlaybackPreferencesDao
import com.riffle.core.database.AudiobookBookmarkDao
import com.riffle.core.database.LibraryItemDao
import com.riffle.core.database.ReadaloudLinkDao
import com.riffle.core.domain.AnnotationMergeService
import com.riffle.core.domain.AnnotationStore
import com.riffle.core.domain.AnnotationSweepEnqueuer
import com.riffle.core.domain.AnnotationSyncConfigStore
import com.riffle.core.domain.AnnotationsLibraryRepository
import com.riffle.core.domain.AppUpdatePreferencesStore
import com.riffle.core.domain.AppUpdateRepository
import com.riffle.core.domain.ApplicationScope
import com.riffle.core.domain.AudiobookBookmarkStore
import com.riffle.core.domain.AudiobookCacheRepository
import com.riffle.core.domain.AudiobookChapterCacheRepository
import com.riffle.core.domain.AudiobookDownloadRepository
import com.riffle.core.domain.AudiobookRepository
import com.riffle.core.domain.BundleAudiobookSource
import com.riffle.core.domain.CbzRepository
import com.riffle.core.domain.ContentCacheAccessStore
import com.riffle.core.domain.ContentCacheArtifactScanner
import com.riffle.core.domain.ContentCacheCleaner
import com.riffle.core.domain.ContentCacheSettingsStore
import com.riffle.core.domain.CrashReportRepository
import com.riffle.core.domain.CrossEpubIndexBuildTrigger
import com.riffle.core.domain.CrossEpubIndexStore
import com.riffle.core.domain.DefaultApplicationScope
import com.riffle.core.domain.DispatcherProvider
import com.riffle.core.domain.DownloadsRepository
import com.riffle.core.domain.EbookCfiTranslatorFactory
import com.riffle.core.domain.EpubRepository
import com.riffle.core.domain.IosDispatcherProvider
import com.riffle.core.domain.IosReadaloudEpubTextOps
import com.riffle.core.domain.LastOpenedLibraryStore
import com.riffle.core.domain.LibraryItemOfflineAvailability
import com.riffle.core.domain.LibraryItemOfflineAvailabilityImpl
import com.riffle.core.domain.LibraryVisibilityPreferencesStore
import com.riffle.core.domain.LocalAvailabilityEvents
import com.riffle.core.domain.OpenableEpubRepository
import com.riffle.core.domain.PdfRepository
import com.riffle.core.domain.PublicationMetricsRepository
import com.riffle.core.domain.ReadaloudAudioRepository
import com.riffle.core.domain.ReadaloudBundleReader
import com.riffle.core.domain.ReadaloudLinkReconciler
import com.riffle.core.domain.ReadaloudLinkRepository
import com.riffle.core.domain.ReadaloudReviewMutator
import com.riffle.core.domain.ReadaloudReviewRepository
import com.riffle.core.domain.ReadaloudSidecarDownloads
import com.riffle.core.domain.ReadaloudSidecarPrefetcher
import com.riffle.core.domain.ReadaloudSidecarPurger
import com.riffle.core.domain.ReadingSessionRepository
import com.riffle.core.domain.RemoteUserIdResolver
import com.riffle.core.domain.SourceRepository
import com.riffle.core.domain.StorytellerReadaloudCacheSyncer
import com.riffle.core.domain.TocRepository
import com.riffle.core.domain.WebSourceDescriptors
import com.riffle.core.domain.WebSourceRegistry
import com.riffle.core.domain.appearance.AppearanceCoordinator
import com.riffle.core.domain.comic.panel.PanelDetectionReport
import com.riffle.core.domain.comic.panel.PanelReportRepository
import com.riffle.core.domain.developer.DeveloperOptionsRepository
import com.riffle.core.domain.localfiles.LocalFilesFolderHealthCheckerInterface
import com.riffle.core.domain.localfiles.LocalFilesFolderRepositoryInterface
import com.riffle.core.domain.localfiles.LocalFilesScannerInterface
import com.riffle.core.domain.usecase.MarkReadAcrossDimensions
import com.riffle.core.domain.usecase.RecordItemOpened
import com.riffle.core.domain.usecase.RefreshCollections
import com.riffle.core.domain.usecase.RefreshLibraries
import com.riffle.core.domain.usecase.RefreshLibraryItems
import com.riffle.core.domain.usecase.RefreshSeries
import com.riffle.core.domain.usecase.UpdateReadingProgress
import com.riffle.core.logging.iosLoggingModule
import com.riffle.core.models.SourceType
import com.riffle.core.network.AbsApi
import com.riffle.core.network.AbsApiClient
import com.riffle.core.network.AbsBookmarkApi
import com.riffle.core.network.AbsLibraryApi
import com.riffle.core.network.AbsPlaybackApi
import com.riffle.core.network.AbsServerInfoApi
import com.riffle.core.network.AbsSessionApi
import com.riffle.core.network.KomgaLibraryApi
import com.riffle.core.network.KomgaLibraryApiClient
import com.riffle.core.network.KomgaServerInfoApi
import com.riffle.core.network.KomgaServerInfoApiClient
import com.riffle.core.network.StorytellerApi
import com.riffle.core.network.StorytellerApiClient
import com.riffle.core.network.createDefaultHttpClient
import com.riffle.core.network.createStreamingHttpClient
import com.riffle.core.sources.SourceAdapter
import com.riffle.core.sources.abs.AbsSourceAdapter
import com.riffle.core.sources.kavita.KavitaSourceAdapter
import com.riffle.core.sources.komga.KomgaSourceAdapter
import com.riffle.core.sources.webdav.WebDavAnnotationSyncTargetFactory
import com.riffle.core.sources.webdav.WebDavProgressEnumerator
import com.riffle.core.sources.webdav.WebDavProgressRemoteFactory
import com.riffle.core.sync.AnnotationLockPort
import com.riffle.core.sync.DirtyAnnotationLedger
import com.riffle.core.sync.ForegroundSyncDriver
import com.riffle.core.sync.OpenReconcileTargets
import com.riffle.core.sync.ProgressSweep
import com.riffle.core.sync.ReconcileLocks
import com.riffle.core.sync.RemoteProgressIndex
import com.riffle.feature.downloads.DownloadsViewModel
import com.riffle.feature.library.AnnotationSearchViewModel
import com.riffle.feature.library.AnnotationsListViewModel
import com.riffle.feature.library.BookImportManager
import com.riffle.feature.library.BookImportManagerImpl
import com.riffle.feature.library.CollectionDetailViewModel
import com.riffle.feature.library.CoverImageCopier
import com.riffle.feature.library.DownloadManager
import com.riffle.feature.library.EpubLengthPrefetcher
import com.riffle.feature.library.EpubTocExtractor
import com.riffle.feature.library.FetchAudiobookChaptersUseCase
import com.riffle.feature.library.FilteredBooksViewModel
import com.riffle.feature.library.HomeViewModel
import com.riffle.feature.library.LibraryItemDetailViewModel
import com.riffle.feature.library.LibraryItemsViewModel
import com.riffle.feature.library.LibrarySectionViewModel
import com.riffle.feature.library.LibraryTabVisibilityCache
import com.riffle.feature.library.LocalFileMetadataOverrideSaver
import com.riffle.feature.library.PdfPageCountExtractor
import com.riffle.feature.library.PlaylistDetailViewModel
import com.riffle.feature.library.ReadaloudOfflineDownloader
import com.riffle.feature.library.RiffleViewModel
import com.riffle.feature.library.SeriesDetailViewModel
import com.riffle.feature.library.urlFormEncode
import com.riffle.feature.player.AudiobookHandoffState
import com.riffle.feature.player.AudiobookPlayerViewModel
import com.riffle.feature.player.NowPlayingStore
import com.riffle.feature.player.ProgressSweepRunner
import com.riffle.feature.player.ReadaloudHandoff
import com.riffle.feature.reader.CbzReaderViewModel
import com.riffle.feature.reader.PdfReaderViewModel
import com.riffle.feature.reader.ReadaloudSession
import com.riffle.feature.reader.ReaderSyncFactory
import com.riffle.feature.reader.ReaderSyncFactoryInterface
import com.riffle.feature.reader.SharedPdfRepository
import com.riffle.feature.reader.VolumeKeyDispatcher
import com.riffle.feature.settings.AppVersion
import com.riffle.feature.settings.SettingsViewModel
import com.riffle.feature.settings.ui.annotationsync.AnnotationSyncMaintenanceViewModel
import com.riffle.feature.settings.ui.changelog.ChangelogViewModel
import com.riffle.feature.settings.ui.readaloud.ReadaloudMatchesViewModel
import com.riffle.feature.shellui.StartupUpdateViewModel
import com.riffle.feature.source.SourceSetupViewModel
import com.riffle.feature.source.SourceTypePickerViewModel
import com.riffle.feature.source.ui.AddSourceViewModel
import com.riffle.feature.source.ui.DevSourceDefaults
import com.riffle.feature.source.ui.ProgressSyncTrigger
import com.riffle.feature.source.ui.SelectLibrariesViewModel
import com.riffle.feature.source.ui.websource.ChitankaBrowseViewModel
import com.riffle.feature.source.ui.websource.GutenbergBrowseViewModel
import com.riffle.feature.source.ui.websource.OReillyBrowseViewModel
import com.riffle.feature.source.ui.websource.OReillyHomeViewModel
import com.riffle.feature.source.ui.websource.RadioEsBrowseViewModel
import com.riffle.feature.source.ui.websource.UnboundedBrowseViewModel
import com.riffle.shared.audiobook.IosAbsAudiobookRepository
import com.riffle.shared.audiobook.IosAudioPlayerBridgeFactory
import com.riffle.shared.audiobook.IosAudioPlayerController
import com.riffle.shared.audiobook.IosBundleAudioExtractor
import com.riffle.shared.library.IosCoverImageCopier
import com.riffle.shared.library.IosDownloadManagerImpl
import com.riffle.shared.library.IosPdfPageCountExtractor
import com.riffle.shared.library.IosReadaloudHandoff
import com.riffle.shared.library.IosReadaloudOfflineDownloader
import com.riffle.shared.readaloud.IosReadaloudBridge
import com.riffle.shared.readaloud.IosReadaloudBridgeFactory
import com.riffle.shared.readaloud.IosReadaloudController
import com.riffle.shared.readaloud.IosReadaloudPlayerController
import com.riffle.shared.readaloud.IosReadaloudSidecarDelegate
import com.riffle.shared.readaloud.IosReadaloudStreamingSessionFactory
import com.riffle.shared.readaloud.IosStorytellerSyncDelegate
import com.riffle.shared.reader.IosCbzRepositoryImpl
import com.riffle.shared.reader.IosEbookCfiTranslatorFactory
import com.riffle.shared.reader.IosElidedPdfBridge
import com.riffle.shared.reader.IosEpubDownloader
import com.riffle.shared.reader.IosEpubNavigatorBridgeFactory
import com.riffle.shared.reader.IosEpubTocExtractor
import com.riffle.shared.reader.IosPdfDownloader
import com.riffle.shared.reader.IosPdfNavigatorBridgeFactory
import com.riffle.shared.reader.IosPdfSharedRepository
import com.riffle.shared.reader.IosPublicationInspector
import com.riffle.shared.source.iosOReillySessionStore
import com.riffle.shared.sync.IosAnnotationSweepEnqueuer
import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import org.koin.compose.viewmodel.dsl.viewModel
import org.koin.core.qualifier.named
import org.koin.dsl.module
import org.koin.mp.KoinPlatform
import platform.Foundation.NSBundle
import org.koin.core.context.startKoin as koinStartKoin

private const val IOS_DEFAULT_USER_AGENT =
    "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko)"

private fun iosLibraryModule(
    navigatorBridgeFactory: IosEpubNavigatorBridgeFactory,
    audioPlayerBridgeFactory: IosAudioPlayerBridgeFactory,
    pdfNavigatorBridgeFactory: IosPdfNavigatorBridgeFactory,
    publicationInspector: IosPublicationInspector,
    readaloudBridgeFactory: IosReadaloudBridgeFactory,
    elidedPdfBridge: IosElidedPdfBridge,
    shareSheetPresenter: IosShareSheetPresenter,
) = module {
    includes(
        com.riffle.core.domain.coreDomainKoinModule,
        com.riffle.feature.source.ui.sourceUiKoinModule,
        com.riffle.feature.player.playerKoinModule,
        com.riffle.feature.reader.readerKoinModule,
    )
    single<IosShareSheetPresenter> { shareSheetPresenter }
    single { createDefaultHttpClient() }
    single<HttpClient>(named("streamingHttpClient")) { createStreamingHttpClient() }
    single { AbsApiClient(get()) { get<com.riffle.core.network.AbsTokenRefresher>() } }
    single<com.riffle.core.network.AbsTokenRefresher> {
        com.riffle.core.data.AbsTokenRefresherImpl(get(), get(), get<AbsApiClient>())
    }
    single<AbsApi> { get<AbsApiClient>() }
    single<AbsLibraryApi> { get<AbsApiClient>() }
    // Needed by AbsCommonCatalogFactory for Catalog.connectivityCheck.
    single<AbsServerInfoApi> { get<AbsApiClient>() }
    single { KomgaLibraryApiClient(get()) }
    single<KomgaLibraryApi> { get<KomgaLibraryApiClient>() }
    single<DispatcherProvider> { IosDispatcherProvider }
    // The Komga version probe and the per-source-type remote-id resolvers are the same
    // commonMain classes Android binds (#1101): iOS used to answer `null` for every version and
    // `LocalOnly` for every sync namespace.
    single<KomgaServerInfoApi> { KomgaServerInfoApiClient(get()) }
    single<com.riffle.core.network.KavitaServerInfoApi> { com.riffle.core.network.KavitaServerInfoApiClient(get()) }
    single<Map<SourceType, RemoteUserIdResolver>>(named(REMOTE_USER_ID_RESOLVERS_BY_SOURCE_TYPE)) {
        mapOf(
            SourceType.ABS to AbsRemoteUserIdResolver(get()),
            SourceType.KOMGA to KomgaRemoteUserIdResolver(get()),
            SourceType.KAVITA to KavitaRemoteUserIdResolver(),
        )
    }
    single<SourceRepository> {
        IosSourceRepositoryImpl(
            dao = get(),
            libraryDao = get(),
            tokenStorage = get(),
            absServerInfoApi = get(),
            komgaServerInfoApi = get(),
            kavitaServerInfoApi = get(),
            remoteUserIdResolvers = get(named(REMOTE_USER_ID_RESOLVERS_BY_SOURCE_TYPE)),
            dispatchers = get(),
            filesCleaner = get(),
            sidecarPurger = { get<ReadaloudSidecarPurger>() },
        )
    }
    single<LastOpenedLibraryStore> { LastOpenedLibraryStoreImpl(IosKeyValueStore()) }
    single<LibraryVisibilityPreferencesStore> { LibraryVisibilityPreferencesStoreImpl(IosKeyValueStore()) }
    single { RefreshLibraries(get()) }
    single { HomeViewModel(get(), get(), get(), get(), get(), get()) }
    single { com.riffle.feature.navigation.NowPlayingNavigator() }
    single { com.riffle.feature.navigation.LibraryNavStateHolder() }
    single {
        com.riffle.feature.navigation.NavigationDrawerViewModel(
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
    single {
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

    // ---- Source onboarding (shared Compose screens from :feature:source-ui) -------------------
    // iOS renders the same SourceTypePicker / AddSource / SelectLibraries screens as Android.
    single<WebSourceRegistry> { WebSourceRegistry(WebSourceDescriptors.all) }
    single { SingletonWebSourceInstaller(get(), get(), get(), get()) }
    single { SourceTypePickerViewModel(sourceRepository = get(), developerOptions = get()) }
    single { SourceSetupViewModel() }
    // SourceUiStrings: in sourceUiKoinModule (commonMain)
    // core:sources' AbsSourceAdapter and KomgaSourceAdapter are both commonMain.
    single { StorytellerApiClient(get()) }
    single<StorytellerApi> { get<StorytellerApiClient>() }
    single<com.riffle.core.network.StorytellerLibraryApi> { get<StorytellerApiClient>() }
    single<com.riffle.core.network.StorytellerPositionApi> { get<StorytellerApiClient>() }
    single { com.riffle.core.data.StorytellerPositionSyncController(get(), get(), get(), get()) }
    single { AbsSourceAdapter(get(), get(), get()) }
    single<com.riffle.core.network.AbsOpenIdApi> { com.riffle.core.network.AbsOpenIdClient(get()) }
    single<com.riffle.core.sources.auth.BrowserAuthLauncher> { com.riffle.shared.source.IosWebAuthBrowserLauncher() }
    single<com.riffle.core.sources.auth.OpenIdSignIn> {
        com.riffle.core.sources.abs.AbsOpenIdSignIn(get(), get(), get())
    }
    single { KomgaSourceAdapter(get()) }
    single { KavitaSourceAdapter(get()) }
    single<Map<SourceType, SourceAdapter>> {
        mapOf(
            SourceType.ABS to get<AbsSourceAdapter>(),
            SourceType.KOMGA to get<KomgaSourceAdapter>(),
            SourceType.KAVITA to get<KavitaSourceAdapter>(),
        )
    }
    // The real WebDAV connection tester, not a stub.
    //
    // `core:sources`' webdav package moved from jvmMain to commonMain (#1072): the PROPFIND
    // response parser is ksoup instead of javax.xml SAX, the Basic-auth header is
    // kotlin.io.encoding.Base64 instead of java.util.Base64, `Last-Modified` is parsed by a
    // hand-rolled RFC-1123 parser instead of SimpleDateFormat, and the TLS-vs-network
    // discrimination that needed javax.net.ssl is the one expect/actual left
    // (`isWebDavTlsFailure`). The form this tester serves is reachable from Settings →
    // Annotations Sync → Configure, via `WebdavOnboardingHost`.
    single { WebDavAnnotationSyncTargetFactory(get<HttpClient>(), get()) }
    // WebdavConnectionTester: in sourceUiKoinModule (commonMain)
    single { WebDavProgressRemoteFactory(get<HttpClient>(), get()) }
    single { WebDavProgressEnumerator(get<HttpClient>(), get()) }
    // Cross-device progress for web sources: the reconciler's "local row is clean but the server
    // advanced" branch only fires for items the index reports, and iOS had no index at all
    // (RemoteProgressIndex.EMPTY), so a position advanced on Android was never pulled back here
    // unless the same book happened to be dirty locally.
    single<RemoteProgressIndex> {
        CatalogRemoteProgressIndex(
            sourceRepository = get(),
            annotationSyncConfigStore = get(),
            enumerator = get(),
            readingPositionDao = get(),
            audiobookPositionDao = get(),
            libraryItemDao = get(),
            clock = get(),
        )
    }
    // The durable push-only annotation sweep of ADR 0043 — the same commonMain `AnnotationSweep`
    // Android runs from its WorkManager worker (#1101; it was androidMain until then, and the
    // enqueuer here was `AnnotationSweepEnqueuer { }`). Its target comes from the same
    // AnnotationSyncTargetHolder Android composes (ADR 0057): ABS accounts sync through ABS
    // bookmarks, everything else through WebDAV — so an iPad and an Android phone on one account
    // read each other's files. It runs at app start / foreground / reconnect through
    // ForegroundSyncDriver below, and on demand through the enqueuer, which AddSourceViewModel
    // fires the moment a sync config is saved.
    single<AbsBookmarkApi> { get<AbsApiClient>() }
    single { AbsBookmarkAnnotationSyncTargetFactory(get(), get()) }
    single { KavitaAnnotationSyncTargetFactory(get(named("streamingHttpClient")), get()) }
    single {
        val dispatchers = get<DispatcherProvider>()
        AnnotationSyncTargetHolder(
            configStore = get(),
            webDavFactory = get(),
            absBookmarkFactory = get(),
            kavitaFactory = get(),
            sourceRepository = get(),
            scope = CoroutineScope(SupervisorJob() + dispatchers.io),
        )
    }
    single<AnnotationLockPort> { get<ReconcileLocks>() }
    single<DirtyAnnotationLedger> { DaoDirtyAnnotationLedger(get()) }
    single {
        DeviceMetaSentinelWriter(
            deviceIdStore = get(),
            deviceLabelResolver = get(),
            usernameProvider = { sid -> get<SourceRepository>().getById(sid)?.username },
        )
    }
    single {
        val holder = get<AnnotationSyncTargetHolder>()
        AnnotationSweep(
            targetProvider = { holder.current() },
            annotationDao = get(),
            deviceIdStore = get(),
            deviceLabelResolver = get(),
            sourceRepository = get(),
            statusStore = get(),
            bookTitleProvider = { sid, itemId ->
                get<LibraryItemDao>().getById(sid, itemId)?.title?.takeIf { it.isNotBlank() }
            },
            dirtyLedger = get(),
            locks = get(),
            sentinelWriter = get(),
        )
    }
    single {
        val sweep = get<AnnotationSweep>()
        IosAnnotationSweepEnqueuer(scope = get<ApplicationScope>(), runSweep = { sweep.run() })
    }
    single<AnnotationSweepEnqueuer> { get<IosAnnotationSweepEnqueuer>() }
    single {
        val holder = get<AnnotationSyncTargetHolder>()
        AnnotationPullSweep(
            targetProvider = { holder.awaitFirstLoad(); holder.current() },
            syncController = get(),
            sourceRepository = get(),
            statusStore = get(),
        )
    }
    // Runs the real ProgressSweep the moment a source's sync config is saved, so anything that
    // went dirty while the source was misconfigured is pushed without waiting for the next
    // launch. Android's equivalent enqueues ProgressSyncScheduler.sweepNow (#1071 §14).
    single<ProgressSyncTrigger> {
        val scope = get<ApplicationScope>()
        val sweep = get<ProgressSweep>()
        ProgressSyncTrigger {
            scope.launchSurvivable { runCatching { sweep.run() } }
        }
    }
    single { DevSourceDefaults.Empty }
    single<Flow<Unit>>(named(AddSourceViewModel.WEBDAV_BANNER_TICKER)) {
        flow {
            while (true) {
                emit(Unit)
                delay(60_000L)
            }
        }
    }
    factory { params ->
        AddSourceViewModel(
            repository = get(),
            authenticators = get(),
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
                if (params.size() > 1) {
                    val editId = params.get<String>(1).takeIf { it.isNotEmpty() }
                    if (editId != null) put("editId", editId)
                }
            }),
        )
    }
    factory { SelectLibrariesViewModel(repository = get(), strings = get()) }

    // EPUB reader
    single<IosEpubNavigatorBridgeFactory> { navigatorBridgeFactory }
    single { IosEpubDownloader(get(), get(), get(), get()) }
    single<IosPublicationInspector> { publicationInspector }
    single<IosElidedPdfBridge> { elidedPdfBridge }
    single { TocRepositoryImpl(get(), get()) }
    single<TocRepository> { get<TocRepositoryImpl>() }
    single { PublicationMetricsRepositoryImpl(get(), get(), get(), get()) }
    single<PublicationMetricsRepository> { get<PublicationMetricsRepositoryImpl>() }
    single<EpubTocExtractor> { IosEpubTocExtractor(get(), get(), get(), get()) }
    single {
        EpubLengthPrefetcher(
            libraryObserver = get(),
            extractor = get(),
            connectivity = get(),
            preferences = get(),
            applicationScope = get(),
            logger = get(),
        )
    }

    // PDF reader
    single<IosPdfNavigatorBridgeFactory> { pdfNavigatorBridgeFactory }
    single<com.riffle.core.data.pdfcover.PdfFirstPageCoverRenderer> {
        com.riffle.shared.library.IosPdfFirstPageCoverRenderer()
    }
    single {
        IosPdfDownloader(
            catalogRegistry = get(),
            fileStore = get(),
            contentCacheAccessStore = get(),
            localAvailabilityEvents = get(),
            generatedPdfCoverStore = get(),
        )
    }

    // CBZ reader
    single<CbzRepository> {
        IosCbzRepositoryImpl(
            fileStore = get(),
            catalogRegistry = get(),
            positionStore = get(),
            localAvailabilityEvents = get(),
            contentCacheAccessStore = get(),
            dispatchers = get(),
        )
    }
    single<ReadingSessionRepository> {
        ReadingSessionRepositoryImpl(
            catalogRegistry = get(),
            sourceRepository = get(),
            positionStore = get(),
            audiobookPositionStore = get(),
            readaloudResumeStore = get(),
            libraryItemDao = get(),
            clock = get(),
            connectivityObserver = get(),
        )
    }
    single { UpdateReadingProgress(get()) }
    // PanelViewPreferencesStore is bound in iosDataModule via PanelViewPreferencesStoreImpl(IosKeyValueStore())
    single<AppearanceCoordinator> {
        AppearanceCoordinatorImpl(
            appThemeStore = get(),
            formattingPreferencesStore = get(),
            timeProvider = get(),
            scope = get<ApplicationScope>().coroutineScope,
        )
    }
    single<PanelReportRepository> {
        val developerOptionsRepository = get<DeveloperOptionsRepository>()
        val httpClient = get<HttpClient>()
        object : PanelReportRepository {
            override suspend fun submit(report: PanelDetectionReport): Result<String> {
                val pat = developerOptionsRepository.getGithubPat()
                    ?: return Result.failure(IllegalStateException("No GitHub PAT configured"))
                return GitHubPanelReportRepository(pat = pat, client = httpClient).submit(report)
            }
        }
    }
    // VolumeNavigationController: in readerKoinModule (commonMain)
    single { VolumeKeyDispatcher(get(), get()) }
    // ReaderStateHolder: in readerKoinModule (commonMain)
    factory { params ->
        CbzReaderViewModel(
            itemId = params.get(0),
            sourceId = params.values.getOrNull(1) as? String,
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

    // Audiobook player
    single<AbsPlaybackApi> { get<AbsApiClient>() }
    single<AbsSessionApi> { get<AbsApiClient>() }
    single<IosAudioPlayerBridgeFactory> { audioPlayerBridgeFactory }
    // iOS registers no ABS Catalog (AbsCatalog is JVM-only), so the catalog-backed
    // AudiobookRepositoryImpl cannot open ABS sessions; IosAbsAudiobookRepository opens them
    // through AbsPlaybackApi directly and delegates every other source (regression fix for #1054).
    single<AudiobookRepository> {
        IosAbsAudiobookRepository(
            sourceRepository = get(),
            tokenStorage = get(),
            playbackApi = get(),
            sessionApi = get(),
            deviceIdStore = get(),
            delegate = AudiobookRepositoryImpl(get(), get()),
        )
    }
    // Same StorytellerBundleAudiobookSource Android binds (ADR 0027): a downloaded readaloud
    // bundle doubles as the offline audiobook, resolved ABS item -> Storyteller book via the link.
    single<BundleAudiobookSource> {
        val readaloudLinkRepository = get<ReadaloudLinkRepository>()
        StorytellerBundleAudiobookSource(
            readaloudLinkRepository = readaloudLinkRepository,
            readaloudAudioRepository = get<ReadaloudBundleReader>(),
            audioAvailability = get<ReadaloudAudioRepository>(),
            linksByAbsItem = OfflineAvailabilitySnapshot(
                applicationScope = get(),
                source = readaloudLinkRepository.observeAll().map(::readaloudLinksByAbsItemKey),
            ),
        )
    }
    single<ContentCacheAccessStore> { ContentCacheAccessStoreImpl(IosKeyValueStore(), get()) }
    single<com.riffle.core.domain.AudioIdentityResolver> {
        AudioIdentityResolverImpl(get<ReadaloudLinkDao>(), get<LibraryItemDao>())
    }
    single<com.riffle.core.domain.AudioPlaybackPreferencesStore> { AudioPlaybackPreferencesStoreImpl(get<AudioPlaybackPreferencesDao>()) }
    // NowPlayingStore: in playerKoinModule (commonMain)
    // AudiobookHandoffState: in playerKoinModule (commonMain)
    single { OpenReconcileTargets() }
    // AudiobookPlayIntentRegistry: in playerKoinModule (commonMain)
    // ProgressFlushScope: in readerKoinModule (commonMain)
    // AnnotationSession.Factory: in readerKoinModule (commonMain)
    // SyncPositionStore<Double>/<String> are bound in iosDataModule (core:data), backed by the
    // real ReadingPositionStoreImpl/AudiobookPositionStoreImpl (issue #1065 server-sync wiring).
    single { IosReadaloudHandoff() }
    single<ReadaloudHandoff> { get<IosReadaloudHandoff>() }
    single<IosReadaloudBridgeFactory> { readaloudBridgeFactory }
    single {
        IosReadaloudStreamingSessionFactory(
            audioIdentityResolver = get(),
            catalogRegistry = get(),
            storytellerApi = get(),
            sidecarStore = get(),
            sourceRepository = get(),
            tokenStorage = get(),
            linkRepository = get(),
        )
    }
    single<com.riffle.feature.reader.ReadaloudSidecarDelegate> {
        IosReadaloudSidecarDelegate(get(), get())
    }
    single<com.riffle.feature.reader.StorytellerSyncDelegate> {
        IosStorytellerSyncDelegate(get())
    }
    single<ReadaloudSession.Factory> {
        val handoffState: com.riffle.feature.player.AudiobookHandoffState = get()
        val nowPlayingStore: com.riffle.feature.player.NowPlayingStore = get()
        ReadaloudSession.Factory { scope, snapshotPosition ->
            val bridge: IosReadaloudBridge = get<IosReadaloudBridgeFactory>().create()
            val iosController = IosReadaloudController(
                bridge = bridge,
                bundleAudioExtractor = IosBundleAudioExtractor(),
                readaloudHandoff = get(),
            )
            ReadaloudSession(
                scope = scope,
                snapshotPosition = snapshotPosition,
                playerController = IosReadaloudPlayerController(iosController, scope),
                audioRepository = get(),
                bundleReader = get(),
                sidecarDelegate = get(),
                storytellerSyncDelegate = get(),
                audioPlaybackPreferencesStore = get(),
                listeningPreferencesStore = get(),
                audioIdentityResolver = get(),
                readaloudPreferencesStore = get(),
                readaloudResumeStore = get(),
                readingPositionStore = get(),
                readingSyncStore = get(),
                audioSyncStore = get(),
                epubRepository = get(),
                progressFlushScope = get(),
                connectivityObserver = get(),
                reachabilityObserver = get(),
                dispatchers = get(),
                logger = get(),
                extractEpub = { path -> com.riffle.core.domain.IosEpubContentExtractor.extract(path) },
                spanReader = com.riffle.core.domain.KsoupSentenceSpanReader,
                onHandoffSignal = { itemId, atSec -> handoffState.signal(itemId, atSec) },
                onHandoffDismiss = { itemId -> handoffState.dismiss(itemId) },
                onReadaloudStarted = { itemId -> nowPlayingStore.set(com.riffle.feature.player.NowPlaying.Readaloud(itemId)) },
            )
        }
    }
    // Same ReaderSyncFactory Android binds (ADR 0023), now that it is commonMain: reader <->
    // audiobook position sync for a matched book, over iOS's EPUB locator/analyzer.
    // Live on iOS: AudiobookReconciliationCoordinator.attach calls createIfApplicable /
    // createAudiobookFollowIfApplicable, and AudiobookPlayerViewModel drives the coordinator on
    // prepare, handoff activation and onCleared — reached from IosAudiobookPlayerScreen.
    single<ReaderSyncFactoryInterface> {
        ReaderSyncFactory(
            linkRepository = get(),
            sourceRepository = get(),
            catalogRegistry = get(),
            indexStore = get(),
            libraryObserver = get(),
            epubLocator = IosLocalEpubLocator(get(), get()),
            epubAnalyzer = IosEpubAnalyzer,
            textOps = IosReadaloudEpubTextOps,
            crossEpubIndexBuildTrigger = get(),
            clock = get(),
            logger = get(),
        )
    }
    // FollowLoopOrchestrator, AudiobookResumeResolver, AudiobookReconciliationCoordinator: in playerKoinModule (commonMain)
    factory { params ->
        val bridge = get<IosAudioPlayerBridgeFactory>().create()
        AudiobookPlayerViewModel(
            navItemId = params.get(0),
            navSourceId = params.get(1),
            // The playlist the player was opened *from*, which is what the ViewModel uses to
            // look up the next item at end-of-book and auto-advance into it. Android fills these
            // from nav-route query args (audiobook_player/{sourceId}/{itemId}?playlistId=...&
            // libraryId=...); iOS has no route layer, so they ride on
            // LibraryNav.AudiobookPlayer, which PlaylistDetailScreen's "Play" fills in. Empty
            // for every other entry point — a library row, the Riffle hub, a series — and the
            // ViewModel already treats "" as absent.
            navPlaylistId = params.get<String>(2),
            navPlaylistLibraryId = params.get<String>(3),
            // Start position from navigation (e.g. chapter tap in detail screen). Defaults to
            // -1f (absent) so existing callers without a fifth param are unaffected.
            navStartAtSec = if (params.size() > 4) params.get<Float>(4) else -1f,
            playIntentRegistry = get(),
            audiobookRepository = get(),
            audiobookDownloadRepository = get(),
            audiobookCacheRepository = get(),
            bundleAudiobookSource = get(),
            libraryObserver = get(),
            updateReadingProgressUseCase = get(),
            sourceRepository = get(),
            tokenStorage = get(),
            controller = IosAudioPlayerController(bridge, logger = get()),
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
            progressSweep = ProgressSweepRunner { get<ProgressSweep>().run() },
            sleepStopStore = get(),
        )
    }

    // Read on iOS by LibraryItemsViewModel.playlists, which LibraryItemsScreen renders as the
    // Playlists tab. The AudiobookPlayerViewModel injection stays dead until navPlaylistId can be
    // supplied (see the factory above and #1072).
    single<PlaylistsRepository> { PlaylistsRepositoryImpl(get(), get(), get(), get()) }
    single<LocalToReadStore> { IosLocalToReadStore() }
    single<ToReadRepository> {
        ToReadRepositoryImpl(get(), get(), get<com.riffle.core.data.websource.WebSourceLibraryItemUpserter>(), get())
    }
    single<LibraryItemOfflineAvailability> {
        LibraryItemOfflineAvailabilityImpl(
            epubRepository = get(),
            pdfRepository = get(),
            cbzRepository = get(),
            audiobookDownloadRepository = get(),
            bundleAudiobookSource = get(),
            availabilityChanges = get<LocalAvailabilityEvents>().changes,
            invalidationScope = get<ApplicationScope>().coroutineScope,
            clock = get(),
        )
    }
    // Readaloud matching pipeline, same implementations Android binds in CoreDataKoinModules:
    // the syncer pulls Storyteller catalogues into library_items, the matching service reconciles
    // them against ABS books into confirmed links / pending candidates.
    single<StorytellerReadaloudCacheSyncer> {
        StorytellerReadaloudSyncer(
            sourceRepository = get(),
            tokenStorage = get(),
            storytellerApi = get<StorytellerApiClient>(),
            libraryItemDao = get(),
            clock = get<Clock>()::nowMs,
        )
    }
    single<ReadaloudLinkReconciler> {
        ReadaloudMatchingService(
            libraryItemDao = get(),
            readaloudLinkDao = get(),
            readaloudCandidateDao = get(),
            readaloudDismissalDao = get(),
            clock = get<Clock>(),
            logger = get(),
        )
    }
    // Same DefaultApplicationScope Android binds: withSurvivable must run the block ON this
    // scope (async/await), not inline in the caller, or terminal writes die with the ViewModel.
    single<ApplicationScope> { DefaultApplicationScope(CoroutineScope(SupervisorJob() + Dispatchers.Default)) }
    single { RefreshLibraryItems(get(), get(), get(), get()) }
    single { RefreshCollections(get()) }
    single { RefreshSeries(get()) }
    single<DownloadsRepository> { DownloadsRepositoryImpl(fileStore = get(), localAvailabilityEvents = get()) }
    single<ContentCacheSettingsStore> { ContentCacheSettingsStoreImpl(IosKeyValueStore()) }
    single<ContentCacheArtifactScanner> { IosContentCacheArtifactScannerImpl(get()) }
    // The cleaner is shared (core:domain commonMain) — iOS has no BGTaskScheduler, so it runs
    // once per foreground pass from RiffleAppRoot instead of on a periodic WorkManager job.
    single {
        ContentCacheCleaner(
            settingsStore = get(),
            accessStore = get(),
            artifactScanner = get(),
            clock = get(),
            dispatchers = get(),
            onRemoved = { key -> get<LocalAvailabilityEvents>().notifyChanged(key.sourceId, key.itemId) },
        )
    }

    // #1071 §14 — iOS's replacement for Android's WorkManager sync jobs. Android schedules
    // ProgressSyncScheduler/AnnotationSyncScheduler sweepNow + ensurePeriodic in
    // RiffleApplication.onCreate; iOS has no background execution (Info.plist declares only
    // `UIBackgroundModes: audio`, and there is no BGTaskScheduler registration anywhere), so the
    // driver sweeps at app start, on every UIApplicationDidBecomeActive, and on the validated
    // offline→online edge. RiffleAppRoot calls `drive(...)`.
    //
    // Both sweeps are real: ProgressSweep (ADR 0036) and, since #1101, the commonMain
    // AnnotationSweep (ADR 0043) against the WebDAV target.
    single { IosAppActiveEvents() }
    single<Flow<Unit>>(named(ForegroundSyncDriver.APP_BECAME_ACTIVE)) { get<IosAppActiveEvents>().becameActive }
    single {
        PlaylistSweep(
            sourceRepository = get(),
            libraryDao = get(),
            localToReadStore = get(),
            httpClient = get<HttpClient>(),
            configStore = get(),
            logger = get(),
        )
    }
    single {
        val sweep = get<ProgressSweep>()
        // Through the enqueuer so the driver's pass and an on-demand enqueue never run the
        // annotation sweep concurrently.
        val annotationSweeps = get<IosAnnotationSweepEnqueuer>()
        val annotationPullSweep = get<AnnotationPullSweep>()
        val playlistSweep = get<PlaylistSweep>()
        val driver = ForegroundSyncDriver(
            runProgressSweep = { sweep.run() },
            runAnnotationSweep = {
                annotationSweeps.runNow()
                runCatching { annotationPullSweep.run() }
            },
            runPlaylistSweep = { playlistSweep.run() },
            nowMs = get<Clock>()::nowMs,
        )
        // Re-run the pull sweep whenever a source is added or re-authed mid-session
        // (null → non-null transition on the holder), so the elided view populates
        // immediately without waiting for the next app-active event.
        val holder = get<AnnotationSyncTargetHolder>()
        get<ApplicationScope>().launchSurvivable {
            // Start with prevNull=false so the initial startup null→non-null (already handled
            // by ForegroundSyncDriver's first-active sweep) does not fire a duplicate run.
            var prevNull = false
            holder.observe().collect { target ->
                val nowNull = target == null
                if (prevNull && !nowNull) runCatching { annotationPullSweep.run() }
                prevNull = nowNull
            }
        }
        driver
    }

    // The single shared ReadaloudSidecarStore (commonMain), with the iOS fetcher + clip inspector.
    single<StorytellerSidecarFetcher> { IosStorytellerSidecarFetcher(get<HttpClient>(), get()) }
    single<SidecarClipInspector> { IosSidecarClipInspector }
    single {
        ReadaloudSidecarStore(
            fetcher = get(),
            clipInspector = get(),
            sourceRepository = get(),
            tokenStorage = get(),
            fileStore = get(),
            applicationScope = get(),
            dispatchers = get(),
        )
    }
    single<ReadaloudSidecarDownloads> { get<ReadaloudSidecarStore>() }
    single<ReadaloudSidecarPurger> { get<ReadaloudSidecarStore>() }
    single {
        DownloadsViewModel(
            downloadsRepository = get(),
            libraryObserver = get(),
            sourceRepository = get(),
            readaloudLinkRepository = get(),
            sidecarStore = get(),
            contentCacheSettingsStore = get(),
        )
    }
    single { CrashReportRepositoryImpl(get()) }
    single<CrashReportRepository> { get<CrashReportRepositoryImpl>() }
    single<AppUpdateRepository> { IosAppUpdateRepositoryImpl(get(), get()) }
    single<AppUpdatePreferencesStore> { AppUpdatePreferencesStoreImpl(IosKeyValueStore()) }
    single { ReadaloudReviewRepositoryImpl(get(), get(), get(), get(), get(), get<Clock>()) }
    single<ReadaloudReviewRepository> { get<ReadaloudReviewRepositoryImpl>() }
    single<ReadaloudReviewMutator> { get<ReadaloudReviewRepositoryImpl>() }
    // ReadaloudReviewActions: in coreDomainKoinModule (commonMain)
    single<EncryptedKeyValueStore> { IosEncryptedKeyValueStore() }
    single<AnnotationSyncConfigStore> {
        IosAnnotationSyncConfigStore(store = get(), scope = get<ApplicationScope>().coroutineScope)
    }
    single<LocalFilesFolderHealthCheckerInterface> { IosLocalFilesFolderHealthChecker() }
    single<LocalFilesScannerInterface> {
        val scanner = get<LocalFilesScanner>()
        object : LocalFilesScannerInterface {
            override suspend fun scan(sourceId: String) { scanner.scan(sourceId) }
        }
    }
    single<LocalFilesFolderRepositoryInterface> {
        val folderRepo = get<IosLocalFilesFolderRepository>()
        object : LocalFilesFolderRepositoryInterface {
            override suspend fun removeFolder(sourceId: String, treeUri: String) =
                folderRepo.removeFolder(sourceId, treeUri)
        }
    }
    single { com.riffle.core.sync.AnnotationSyncStatusStore() }
    single { AnnotationMergeService() }
    single {
        val dispatchers = get<DispatcherProvider>()
        val holder = get<AnnotationSyncTargetHolder>()
        AnnotationSyncController(
            targetProvider = { holder.current() },
            mergeService = get(),
            annotationDao = get(),
            deviceIdStore = get(),
            deviceLabelResolver = get(),
            scope = CoroutineScope(SupervisorJob() + dispatchers.io),
            statusStore = get(),
            sweepEnqueuer = get(),
            usernameProvider = { sid -> get<SourceRepository>().getById(sid)?.username },
            bookTitleProvider = { sid, itemId ->
                get<LibraryItemDao>().getById(sid, itemId)?.title?.takeIf { it.isNotBlank() }
            },
            locks = get(),
            sentinelWriter = get(),
        )
    }
    viewModel {
        val bundle = NSBundle.mainBundle
        val versionName = bundle.infoDictionary?.get("CFBundleShortVersionString") as? String ?: "0.0.0"
        val buildNumber = (bundle.infoDictionary?.get("CFBundleVersion") as? String)?.toIntOrNull() ?: 0
        SettingsViewModel(
            appVersion = AppVersion(name = versionName, code = buildNumber),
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
    viewModel { ChangelogViewModel(appUpdateRepository = get()) }
    viewModel {
        val bundle = NSBundle.mainBundle
        val versionName = bundle.infoDictionary?.get("CFBundleShortVersionString") as? String ?: "0.0.0"
        StartupUpdateViewModel(
            appUpdateRepository = get(),
            appUpdatePreferencesStore = get(),
            clock = get(),
            currentVersionName = versionName,
        )
    }
    viewModel {
        com.riffle.feature.settings.ui.dictionary.DictionaryPacksViewModel(
            packStore = get(),
            downloader = get(),
            downloadManager = get(),
        )
    }
    single {
        val holder = get<AnnotationSyncTargetHolder>()
        AnnotationSyncMaintenance(targetProvider = { holder.current() })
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
    factory { params ->
        ReadaloudMatchesViewModel(
            savedStateHandle = SavedStateHandle(mapOf("sourceId" to params.get<String>())),
            reviewRepository = get(),
            reviewActions = get(),
            sourceRepository = get(),
            tokenStorage = get(),
        )
    }
    single<Clock> { IosSystemClock }
    // TimeProvider: in coreDomainKoinModule (commonMain)
    single<AnnotationStore> { AnnotationStoreImpl(dao = get(), deviceIdStore = get(), clock = get()) }
    single<AudiobookBookmarkStore> { AudiobookBookmarkStoreImpl(get<AudiobookBookmarkDao>()) }
    single<ReadaloudLinkRepository> { ReadaloudLinkRepositoryImpl(get<ReadaloudLinkDao>()) }
    single<AnnotationsLibraryRepository> { AnnotationsLibraryRepositoryImpl(annotationDao = get(), libraryItemDao = get(), sourceRepository = get()) }

    // LibraryItemDetailViewModel dependencies — real implementations on iOS
    single<OpenableEpubRepository> {
        EpubRepositoryImpl(
            fileStore = get(),
            catalogRegistry = get(),
            positionStore = get(),
            localAvailabilityEvents = get(),
            contentCacheAccessStore = get(),
        )
    }
    single<EpubRepository> { get<OpenableEpubRepository>() }
    single<EbookCfiTranslatorFactory> { IosEbookCfiTranslatorFactory(get()) }
    single<PdfRepository> {
        PdfRepositoryImpl(
            fileStore = get(),
            catalogRegistry = get(),
            positionStore = get(),
            localAvailabilityEvents = get(),
            generatedPdfCoverStore = get(),
        )
    }
    single { IosPdfSharedRepository(libraryObserver = get(), downloader = get(), positionStore = get()) }
    single<SharedPdfRepository> { get<IosPdfSharedRepository>() }
    factory { params ->
        PdfReaderViewModel(
            itemId = params.get(0),
            navSourceId = params.values.getOrNull(1) as? String,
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
    single { IosReadaloudAudioRepositoryImpl(get(), get(), get(), get(), get()) }
    single<ReadaloudAudioRepository> { get<IosReadaloudAudioRepositoryImpl>() }
    single<ReadaloudBundleReader> { get<IosReadaloudAudioRepositoryImpl>() }
    // Offline audiobooks (ADR 0035), mirroring CoreDataKoinModules' coreDataStreamingAudioModule:
    // one shared track downloader feeds both the explicit user download and the background cache.
    single { IosAudiobookTrackDownloader(get(), get()) }
    single<AudiobookDownloadRepository> {
        AudiobookDownloadRepositoryImpl(
            audiobookRepository = get(),
            fileStore = get(),
            dispatchers = get(),
            localAvailabilityEvents = get(),
            httpClient = get(),
        )
    }
    single<AudiobookCacheRepository> {
        IosAudiobookCacheRepositoryImpl(
            trackDownloader = get(),
            fileStore = get(),
            dispatchers = get(),
            localAvailabilityEvents = get(),
        )
    }
    single<LocalAvailabilityEvents> { LocalAvailabilityEventsImpl() }
    single<CrossEpubIndexStore> { CrossEpubIndexStoreImpl(get()) }
    single<CrossEpubIndexBuildTrigger> {
        IosCrossEpubIndexBuilderService(get(), get(), get(), get<Clock>()::nowMs, get())
    }
    // Every progress push runs through CatalogRegistry: ReadingSessionRepositoryImpl.runSyncCycle
    // and AudiobookRepositoryImpl.saveProgress both bail out when `forSource`/`forSourceId` returns
    // null. With Komga as the only entry, reading or listening on iPhone never moved the book on
    // the user's Audiobookshelf server, in either medium, while resume *from* the server kept
    // working — so sync looked healthy while being one-directional (#1071 §P0.1).
    single<Map<SourceType, CatalogFactory>>(named("catalogFactoriesBySourceType")) {
        mapOf(
            SourceType.LOCAL_FILES to LocalFilesCatalogFactory(
                folderDao = get(),
                fileDao = get(),
                fileFolderDao = get(),
                itemDao = get(),
                overrideDao = get(),
                fileReader = IosLocalFilesFileReader(),
            ),
            // AbsCatalog itself is jvmMain-only (import/upload needs java.io.File, byte streaming
            // needs core:network's AbsFileDownloadApi). AbsCommonCatalogFactory builds the
            // commonMain half — browse + the full ebook/audiobook progress peer — which is the
            // same implementation AbsCatalog delegates those members to on Android.
            SourceType.ABS to AbsCommonCatalogFactory(
                libraryApi = get(),
                sessionApi = get(),
                serverInfoApi = get(),
                playbackApi = get(),
                bookmarkApi = get(),
                tokenStorage = get(),
                deviceIdStore = get(),
                clock = get(),
                httpClient = get(named("streamingHttpClient")),
            ),
            SourceType.KOMGA to KomgaCatalogFactory(
                httpClient = get(named("streamingHttpClient")),
                tokenStorage = get(),
                userAgent = "Riffle/dev (iOS) komga-source",
            ),
            SourceType.KAVITA to KavitaCatalogFactory(
                httpClient = get(named("streamingHttpClient")),
                tokenStorage = get(),
                userAgent = "Riffle/dev (iOS) kavita-source",
            ),
            // The three zero-config unbounded catalogues. Without a factory here
            // `CatalogRegistry.forSource` returns null for them and every browse call no-ops, so
            // installing one landed the user in a permanently empty library with no error
            // (#1071 §17). All three catalogues are `commonMain` — Chitanka's scraper moved off
            // jsoup onto ksoup for exactly this.
            SourceType.CHITANKA to ChitankaCatalogFactory(
                httpClient = get(named("streamingHttpClient")),
                userAgent = "Riffle/dev (iOS) chitanka-source",
            ),
            SourceType.GUTENBERG to GutenbergCatalogFactory(
                sharedHttpClient = get(named("streamingHttpClient")),
                userAgent = "Riffle/dev (iOS) gutenberg-source",
            ),
            SourceType.RADIO_ES to RadioEsCatalogFactory(
                httpClient = get(named("streamingHttpClient")),
                userAgent = "Riffle/dev (iOS) radio-es-source",
            ),
            // Developer-mode-only; requires a WebView login (IosOReillyLoginScreen) to
            // harvest the orm-jwt cookie. IosOReillySessionStore caches the cookie so
            // cookieProvider can be synchronous while the WKHTTPCookieStore is async.
            SourceType.OREILLY to OReillyCatalogFactory(
                httpClient = get(named("streamingHttpClient")),
                cookieProvider = { iosOReillySessionStore.cookieHeader },
                userAgentProvider = { IOS_DEFAULT_USER_AGENT },
                bookPreparationProgress = get(),
            ),
        )
    }
    single { com.riffle.core.domain.BookPreparationProgress() }
    single<CatalogRegistry> {
        DefaultCatalogRegistry(get(named("catalogFactoriesBySourceType")), get())
    }
    single<ReadaloudSidecarPrefetcher> { get<ReadaloudSidecarStore>() }
    single<com.riffle.feature.library.NextSeriesPrefetcher> {
        com.riffle.feature.library.PrefetchNextSeriesItem(get(), get(), get(), get(), get(), get(), get())
    }
    single<RecordItemOpened> {
        com.riffle.feature.library.PrefetchingRecordItemOpened(
            libraryMutator = get(),
            readingSessionRepository = get(),
            prefetch = get(),
            applicationScope = get(),
        )
    }
    single<MarkReadAcrossDimensions> { MarkReadAcrossDimensions(get(), get(), get(), get()) }
    single<AudiobookChapterCacheRepository> { AudiobookChapterCacheRepositoryImpl(get(), get(), get()) }
    single { FetchAudiobookChaptersUseCase(get<AudiobookChapterCacheRepository>()) }
    single<ReadaloudOfflineDownloader> { IosReadaloudOfflineDownloader(get(), get(), get()) }
    single<DownloadManager> { IosDownloadManagerImpl(get()) }
    single<BookImportManager> { BookImportManagerImpl(scope = get<ApplicationScope>().coroutineScope, logger = get()) }
    single<PdfPageCountExtractor> {
        IosPdfPageCountExtractor(downloader = get(), publicationMetricsRepository = get())
    }
    single<LocalFileMetadataOverrideSaver> {
        val uc = SaveLocalFileMetadataOverrideUseCase(get())
        object : LocalFileMetadataOverrideSaver {
            override suspend fun invoke(
                sourceId: String, sourceItemId: String, title: String?, author: String?,
                seriesName: String?, seriesIndex: Double?, coverUrl: String?,
            ) = uc(sourceId, sourceItemId, title, author, seriesName, seriesIndex, coverUrl)
        }
    }
    single<CoverImageCopier> { IosCoverImageCopier(get()) }
    // WebSourceLibraryItemUpserter: in libraryKoinModule (commonMain)

    // ADR-0052 web-source item cache. Android binds the same pair in CoreDataKoinModules; iOS had
    // neither, because nothing on iOS could browse an unbounded catalogue to reach them.
    factory { RemoteItemFreshness(dao = get(), clock = get()) }
    factory {
        WebSourceItemGate(
            libraryObserver = get(),
            freshness = get(),
            upserter = get<com.riffle.core.data.websource.WebSourceLibraryItemUpserter>(),
            logger = get(),
        )
    }

    // Browse ViewModels for the unbounded catalogues. They live in `feature:source-ui`'s
    // commonMain, so these are the same classes Android's KoinViewModelModules constructs — the
    // `libraryId` param is the Catalog rootId, handed over through SavedStateHandle exactly as
    // Android's nav route arg does.
    factory { params ->
        ChitankaBrowseViewModel(
            savedStateHandle = browseSavedStateHandle(params.get()),
            sourceRepository = get(),
            catalogRegistry = get(),
            libraryItemUpserter = get<com.riffle.core.data.websource.WebSourceLibraryItemUpserter>(),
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
            libraryItemUpserter = get<com.riffle.core.data.websource.WebSourceLibraryItemUpserter>(),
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
            libraryItemUpserter = get<com.riffle.core.data.websource.WebSourceLibraryItemUpserter>(),
            webSourceItemGate = get(),
            coverGridDensityStore = get(),
            libraryFilterPreferencesStore = get(),
            libraryObserver = get(),
            connectivityObserver = get(),
            dispatchers = get(),
        )
    }
    factory { params ->
        OReillyBrowseViewModel(
            savedStateHandle = browseSavedStateHandle(params.get()),
            sourceRepository = get(),
            catalogRegistry = get(),
            libraryItemUpserter = get<com.riffle.core.data.websource.WebSourceLibraryItemUpserter>(),
            webSourceItemGate = get(),
            coverGridDensityStore = get(),
            libraryFilterPreferencesStore = get(),
            libraryObserver = get(),
            connectivityObserver = get(),
            dispatchers = get(),
            toReadRepository = get(),
        )
    }
    factory { params ->
        OReillyHomeViewModel(
            libraryId = params.get(),
            libraryObserver = get(),
        )
    }

    single { LibraryTabVisibilityCache() }

    // ViewModel factories — keyed by libraryId (+ sectionType for section screen)
    factory { params ->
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
    factory { params ->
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
    factory { params ->
        AnnotationsListViewModel(
            libraryId = params.get(),
            sourceRepository = get(),
            repo = get(),
            tokenStorage = get(),
        )
    }
    factory { params ->
        LibraryItemDetailViewModel(
            itemId = params[0],
            sourceId = params.values.getOrNull(1) as? String,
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
            fetchAudiobookChaptersUseCase = get(),
            catalogRegistry = get(),
            libraryRefresher = get(),
            saveLocalFileMetadataOverride = get(),
            copyCoverImage = get(),
            readingSpeedStore = get(),
            webSourceLibraryItemUpserter = get(),
            dispatchers = get(),
        )
    }
    factory { params ->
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
    factory { params ->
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
    // (libraryId, query) — Android's `annotation_search/{libraryId}?query=…`.
    factory { params ->
        AnnotationSearchViewModel(
            savedStateHandle = annotationSearchSavedStateHandle(
                libraryId = params.get(0),
                query = params.get(1),
            ),
            libraryObserver = get(),
            annotationStore = get(),
            audiobookBookmarkStore = get(),
            sourceRepository = get(),
            tokenStorage = get(),
        )
    }
    // (libraryId, sourceId, facetType, facetValue) — the route args Android's
    // `filtered_books/{libraryId}/{sourceId}/{facetType}/{facetValue}` carries. The facet type
    // travels as its enum name because that is what the ViewModel parses on both hosts. sourceId
    // scopes the facet to the item's own Source so the aggregated Riffle view resolves matches.
    factory { params ->
        FilteredBooksViewModel(
            savedStateHandle = filteredBooksSavedStateHandle(
                libraryId = params.get(0),
                sourceId = params.get(1),
                facetType = params.get(2),
                facetValue = params.get(3),
            ),
            libraryObserver = get(),
            sourceRepository = get(),
            tokenStorage = get(),
            offlineAvailability = get(),
            reachabilityObserver = get(),
            readaloudLinkRepository = get(),
        )
    }
    factory { params ->
        PlaylistDetailViewModel(
            libraryId = params.get(0),
            playlistId = params.get(1),
            playlistName = params.get(2),
            playlistsRepository = get(),
            libraryObserver = get(),
            sourceRepository = get(),
            tokenStorage = get(),
        )
    }
}

/**
 * The [SavedStateHandle] an unbounded browse ViewModel reads its Catalog rootId from.
 *
 * `UnboundedBrowseViewModel` takes the rootId as the `libraryId` route arg because Android's nav
 * graph puts it there; iOS has no nav library, so the library the drawer selected is packed into
 * an equivalent handle here. Keyed on the same string on both platforms so a change to one host's
 * key cannot silently leave the other browsing the default root.
 */
private fun browseSavedStateHandle(libraryId: String): SavedStateHandle =
    SavedStateHandle(mapOf(UnboundedBrowseViewModel.ROUTE_ARG_LIBRARY_ID to libraryId))

/**
 * The [SavedStateHandle] [AnnotationSearchViewModel] reads its library and query from.
 *
 * The query is form-encoded on the way in because the ViewModel `urlDecode()`s it — Android's
 * route carries it percent-encoded. A search for "C++" or "50%" would otherwise be mangled into
 * a query that matches nothing.
 */
private fun annotationSearchSavedStateHandle(
    libraryId: String,
    query: String,
): SavedStateHandle = SavedStateHandle(
    mapOf(
        AnnotationSearchViewModel.ROUTE_ARG_LIBRARY_ID to libraryId,
        AnnotationSearchViewModel.ROUTE_ARG_QUERY to query.urlFormEncode(),
    ),
)

/**
 * The [SavedStateHandle] [FilteredBooksViewModel] reads its facet from.
 *
 * [facetValue] is form-encoded on the way in for the same reason as the playlist name: the
 * ViewModel `urlDecode()`s it because Android's route arrives percent-encoded, and a genre or
 * author containing `+` or `%` would otherwise be corrupted — and then match nothing, so the
 * screen would be empty with no error anywhere.
 */
private fun filteredBooksSavedStateHandle(
    libraryId: String,
    sourceId: String,
    facetType: String,
    facetValue: String,
): SavedStateHandle = SavedStateHandle(
    mapOf(
        FilteredBooksViewModel.ROUTE_ARG_LIBRARY_ID to libraryId,
        FilteredBooksViewModel.ROUTE_ARG_SOURCE_ID to sourceId,
        FilteredBooksViewModel.ROUTE_ARG_FACET_TYPE to facetType,
        FilteredBooksViewModel.ROUTE_ARG_FACET_VALUE to facetValue.urlFormEncode(),
    ),
)

/** Returns the singleton [NowPlayingNavigator] — callable from Swift to trigger the open-player flow. */
fun getNowPlayingNavigator(): com.riffle.feature.navigation.NowPlayingNavigator =
    KoinPlatform.getKoin().get()

/**
 * Opens the now-playing player if something is currently active. Guards on [NowPlayingStore.current]
 * so a background→active transition that arrives when nothing is playing (e.g. a silent push or
 * Control Centre pull-down) does not push a blank player screen.
 */
fun openNowPlayingIfActive() {
    val store = KoinPlatform.getKoin().get<com.riffle.feature.player.NowPlayingStore>()
    if (store.current != null) {
        KoinPlatform.getKoin().get<com.riffle.feature.navigation.NowPlayingNavigator>().requestOpen()
    }
}

/**
 * The Swift entry point. Its parameter list is the ObjC-exported surface, so it deliberately
 * carries **no defaulted parameters**: Kotlin default arguments do not cross the Objective-C
 * boundary and Swift sees every one of them as required, which breaks `RiffleApp.swift` at build
 * time and only `xcodebuild` catches it. Anything optional belongs on [startKoinWithDatabase].
 */
fun startKoin(
    navigatorBridgeFactory: IosEpubNavigatorBridgeFactory,
    audioPlayerBridgeFactory: IosAudioPlayerBridgeFactory,
    pdfNavigatorBridgeFactory: IosPdfNavigatorBridgeFactory,
    publicationInspector: IosPublicationInspector,
    readaloudBridgeFactory: IosReadaloudBridgeFactory,
    elidedPdfBridge: IosElidedPdfBridge,
    shareSheetPresenter: IosShareSheetPresenter,
) {
    startKoinWithDatabase(
        navigatorBridgeFactory = navigatorBridgeFactory,
        audioPlayerBridgeFactory = audioPlayerBridgeFactory,
        pdfNavigatorBridgeFactory = pdfNavigatorBridgeFactory,
        publicationInspector = publicationInspector,
        readaloudBridgeFactory = readaloudBridgeFactory,
        elidedPdfBridge = elidedPdfBridge,
        shareSheetPresenter = shareSheetPresenter,
        databaseFile = RIFFLE_DATABASE_FILE,
    )
}

/**
 * Same graph, with the database file named explicitly. `IosKoinGraphTest` starts the real graph
 * once per case and needs each to have its own file, or the connections pile up and a later case
 * loses the race with `SQLITE_BUSY`.
 */
internal fun startKoinWithDatabase(
    navigatorBridgeFactory: IosEpubNavigatorBridgeFactory,
    audioPlayerBridgeFactory: IosAudioPlayerBridgeFactory,
    pdfNavigatorBridgeFactory: IosPdfNavigatorBridgeFactory,
    publicationInspector: IosPublicationInspector,
    readaloudBridgeFactory: IosReadaloudBridgeFactory,
    elidedPdfBridge: IosElidedPdfBridge = NoOpElidedPdfBridge,
    shareSheetPresenter: IosShareSheetPresenter = NoOpShareSheetPresenter,
    databaseFile: String,
) {
    val app = koinStartKoin {
        modules(
            iosLoggingModule,
            iosDataModule,
            iosDatabaseModule(databaseFile),
            iosLibraryModule(
                navigatorBridgeFactory, audioPlayerBridgeFactory, pdfNavigatorBridgeFactory,
                publicationInspector, readaloudBridgeFactory, elidedPdfBridge, shareSheetPresenter,
            ),
        )
    }

    // Install the unhandled-exception hook. IosCrashReportRecorder was written with #1065 but
    // never invoked, so IosCrashReportRepositoryImpl listed a directory nothing ever wrote to and
    // Settings read "No crashes recorded" forever. Android installs its equivalent from
    // RiffleApplication; this is the iOS counterpart and belongs at the same point in startup.
    IosCrashReportRecorder.install(
        repository = app.koin.get<CrashReportRepositoryImpl>(),
        clock = app.koin.get<Clock>(),
    )
}

private object NoOpElidedPdfBridge : IosElidedPdfBridge {
    override fun exportAndShare(html: String, fileName: String, onComplete: (() -> Unit)?) = Unit
}

private object NoOpShareSheetPresenter : IosShareSheetPresenter {
    override fun shareFiles(filePaths: List<String>, subject: String?) = Unit
    override fun shareText(text: String, subject: String?) = Unit
}
