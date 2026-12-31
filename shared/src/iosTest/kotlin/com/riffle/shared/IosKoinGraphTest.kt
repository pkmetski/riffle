package com.riffle.shared

import com.riffle.core.catalog.CatalogFactory
import com.riffle.core.catalog.CatalogRegistry
import com.riffle.core.catalog.abs.AbsCommonCatalogFactory
import com.riffle.core.catalog.chitanka.ChitankaCatalog
import com.riffle.core.common.RandomProvider
import com.riffle.core.data.AnnotationSweep
import com.riffle.core.data.AnnotationSyncTargetHolder
import com.riffle.core.data.DeviceMetaSentinelWriter
import com.riffle.core.data.absbookmark.AbsBookmarkAnnotationSyncTargetFactory
import com.riffle.core.data.di.REMOTE_USER_ID_RESOLVERS_BY_SOURCE_TYPE
import com.riffle.core.data.websource.WebSourceItemGate
import com.riffle.core.domain.AnnotationSweepEnqueuer
import com.riffle.core.domain.AppUpdatePreferencesStore
import com.riffle.core.domain.AppUpdateRepository
import com.riffle.core.domain.ApplicationScope
import com.riffle.core.domain.SourceReachabilityObserver
import com.riffle.core.domain.AudiobookCacheRepository
import com.riffle.core.domain.AudiobookChapterCacheRepository
import com.riffle.core.domain.AudiobookDownloadRepository
import com.riffle.core.domain.BundleAudiobookSource
import com.riffle.core.domain.CrashReportRepository
import com.riffle.core.domain.CrossEpubIndexBuildTrigger
import com.riffle.core.domain.CrossEpubIndexStore
import com.riffle.core.domain.EbookCfiTranslatorFactory
import com.riffle.core.domain.LocalAvailabilityEvents
import com.riffle.core.domain.PdfRepository
import com.riffle.core.domain.ReadaloudAudioRepository
import com.riffle.core.domain.ReadaloudBundleReader
import com.riffle.core.domain.ReadaloudLinkReconciler
import com.riffle.core.domain.ReadaloudReviewMutator
import com.riffle.core.domain.ReadaloudReviewRepository
import com.riffle.core.domain.ReadaloudSidecarDownloads
import com.riffle.core.domain.ReadaloudSidecarPrefetcher
import com.riffle.core.domain.RemoteUserIdResolver
import com.riffle.core.domain.StorytellerReadaloudCacheSyncer
import com.riffle.core.domain.comic.panel.PanelMaskService
import com.riffle.core.domain.localfiles.LocalFilesFolderHealthCheckerInterface
import com.riffle.core.models.SourceType
import com.riffle.core.network.KomgaServerInfoApi
import com.riffle.core.sync.AnnotationLockPort
import com.riffle.core.sync.DirtyAnnotationLedger
import com.riffle.core.sync.DirtyProgressLedger
import com.riffle.core.sync.ForegroundSyncDriver
import com.riffle.core.sync.ProgressSweep
import com.riffle.core.sync.SyncSourceResolver
import com.riffle.feature.library.AnnotationSearchViewModel
import com.riffle.feature.library.BookImportManager
import com.riffle.feature.library.CoverImageCopier
import com.riffle.feature.library.EpubLengthPrefetcher
import com.riffle.feature.library.EpubTocExtractor
import com.riffle.feature.library.FacetType
import com.riffle.feature.library.FilteredBooksViewModel
import com.riffle.feature.library.PdfPageCountExtractor
import com.riffle.feature.library.PlaylistDetailViewModel
import com.riffle.feature.library.ReadaloudOfflineDownloader
import com.riffle.feature.player.ReadaloudHandoff
import com.riffle.feature.reader.PdfReaderViewModel
import com.riffle.feature.reader.ReaderSyncFactoryInterface
import com.riffle.feature.reader.SharedPdfRepository
import com.riffle.feature.settings.ui.readaloud.ReadaloudMatchesViewModel
import com.riffle.feature.source.ui.ProgressSyncTrigger
import com.riffle.feature.source.ui.websource.ChitankaBrowseViewModel
import com.riffle.feature.source.ui.websource.GutenbergBrowseViewModel
import com.riffle.feature.source.ui.websource.RadioEsBrowseViewModel
import com.riffle.feature.source.ui.websource.unboundedBrowseSourceTypes
import com.riffle.shared.audiobook.IosAudioPlayerBridge
import com.riffle.shared.audiobook.IosAudioPlayerBridgeFactory
import com.riffle.shared.readaloud.IosReadaloudBridge
import com.riffle.shared.readaloud.IosReadaloudBridgeFactory
import com.riffle.shared.readaloud.IosReadaloudPlayingCallback
import com.riffle.shared.readaloud.IosReadaloudPositionCallback
import com.riffle.shared.reader.IosEpubNavigatorBridge
import com.riffle.shared.reader.IosEpubNavigatorBridgeFactory
import com.riffle.shared.reader.IosPdfNavigatorBridge
import com.riffle.shared.reader.IosPdfNavigatorBridgeFactory
import com.riffle.shared.reader.IosPublicationInspector
import com.riffle.shared.sync.IosAnnotationSweepEnqueuer
import io.ktor.client.HttpClient
import kotlinx.coroutines.flow.Flow
import org.koin.core.context.stopKoin
import org.koin.core.parameter.parametersOf
import org.koin.core.qualifier.named
import org.koin.mp.KoinPlatform
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * iOS counterpart to app's `KoinModuleVerificationTest` (issue #1065).
 *
 * Issue #1065 replaced 36 no-op bindings with real implementations that pull in real dependencies,
 * and a missing one does not fail the build — it throws `InstanceCreationException` the first time
 * the app resolves it, which on iOS means a crash after launch. #840 shipped exactly that class of
 * bug. This resolves every binding the issue touched, so a broken graph fails here instead.
 */
class IosKoinGraphTest {

    private companion object {
        private var nextDatabaseId = 0
    }

    @AfterTest
    fun tearDown() {
        stopKoin()
    }

    /**
     * A fresh database file per test case.
     *
     * Every case here starts the REAL production graph, which opens a real SQLite database.
     * Against one shared file those connections accumulate — `stopKoin()` drops the graph's
     * references but never closes the driver — and a later case loses the race with
     * `SQLITE_BUSY`. It only bites when the runner is slow enough for them to overlap, which is
     * why this passed locally and failed on CI. Closing the driver in teardown is the wrong
     * lever: other suites in the same test binary open the production file too.
     */
    // `internal`, not private, so the isolation test below can call it on a SECOND instance —
    // which is the whole property at stake.
    internal fun uniqueDatabaseFile(): String = "riffle-graph-test-${nextDatabaseId++}.db"

    /**
     * Two cases must never be handed the same database file.
     *
     * Every case here starts the REAL production graph, which opens a real SQLite database, and
     * `stopKoin()` drops the graph's references without closing the driver. Two cases sharing a
     * file therefore race, and the loser fails with `SQLITE_BUSY` — only on a machine slow enough
     * for the connections to overlap, which is why the first attempt at this passed locally and
     * failed on CI twice.
     *
     * The counter has to be CLASS-level: kotlin.test constructs a fresh instance per test method,
     * so an instance-level counter hands every case id 0 and isolates nothing. This asserts across
     * two instances precisely because a single-instance assertion passes either way.
     */
    @Test
    fun twoInstancesNeverShareADatabaseFile() {
        assertNotEquals(
            IosKoinGraphTest().uniqueDatabaseFile(),
            IosKoinGraphTest().uniqueDatabaseFile(),
            "kotlin.test builds a fresh instance per test, so the counter must be class-level",
        )
    }

    // The bridges are created only when a reader/player actually opens; the graph never calls
    // create(), so these stand-ins are enough to start Koin.
    private object StubEpubBridgeFactory : IosEpubNavigatorBridgeFactory {
        override fun create(): IosEpubNavigatorBridge = error("not needed for graph resolution")
    }

    private object StubAudioBridgeFactory : IosAudioPlayerBridgeFactory {
        override fun create(): IosAudioPlayerBridge = error("not needed for graph resolution")
    }

    private object StubPdfBridgeFactory : IosPdfNavigatorBridgeFactory {
        override fun create(): IosPdfNavigatorBridge = error("not needed for graph resolution")
    }

    private object StubReadaloudBridge : IosReadaloudBridge {
        override fun prepareAudioSrcs(audioFileUrls: List<String>, startSrcIndex: Int, startOffsetSec: Double) = Unit
        override fun play() = Unit
        override fun pause() = Unit
        override fun seekToSrc(srcIndex: Int, offsetSec: Double) = Unit
        override fun setSpeed(speed: Float) = Unit
        override fun currentSrcIndex(): Int = 0
        override fun currentOffsetSec(): Double = 0.0
        override fun isPlaying(): Boolean = false
        override fun setPositionCallback(callback: IosReadaloudPositionCallback?) = Unit
        override fun setPlayingCallback(callback: IosReadaloudPlayingCallback?) = Unit
        override fun dispose() = Unit
    }

    private object StubReadaloudBridgeFactory : IosReadaloudBridgeFactory {
        override fun create(): IosReadaloudBridge = StubReadaloudBridge
    }

    private object StubPublicationInspector : IosPublicationInspector {
        override fun inspectEpub(filePath: String, onResult: (resultJson: String?) -> Unit) = onResult(null)

        override fun locateProgression(
            filePath: String,
            totalProgression: Double,
            onResult: (locatorJson: String?) -> Unit,
        ) = onResult(null)

        override fun readEpubResourceBase64(filePath: String, href: String, onResult: (String?) -> Unit) = onResult(null)

        override fun extractPublisherFontFaceCss(filePath: String, onResult: (css: String) -> Unit) = onResult("")
    }

    @Test
    fun `every binding issue 1065 implemented resolves from the production graph`() {
        startKoinWithDatabase(
            navigatorBridgeFactory = StubEpubBridgeFactory,
            audioPlayerBridgeFactory = StubAudioBridgeFactory,
            pdfNavigatorBridgeFactory = StubPdfBridgeFactory,
            publicationInspector = StubPublicationInspector,
            readaloudBridgeFactory = StubReadaloudBridgeFactory,
            databaseFile = uniqueDatabaseFile(),
        )
        val koin = KoinPlatform.getKoin()

        // Each get() throws if the type — or anything it transitively needs — is unbound.
        assertNotNull(koin.get<ApplicationScope>())
        assertNotNull(koin.get<SourceReachabilityObserver>())
        assertNotNull(koin.get<LocalAvailabilityEvents>())

        // EPUB reader infrastructure
        assertNotNull(koin.get<EbookCfiTranslatorFactory>())
        assertNotNull(koin.get<EpubTocExtractor>())

        // Offline audiobooks
        assertNotNull(koin.get<AudiobookDownloadRepository>())
        assertNotNull(koin.get<AudiobookCacheRepository>())
        assertNotNull(koin.get<AudiobookChapterCacheRepository>())

        // Readaloud
        assertNotNull(koin.get<StorytellerReadaloudCacheSyncer>())
        assertNotNull(koin.get<ReadaloudLinkReconciler>())
        assertNotNull(koin.get<ReadaloudReviewRepository>())
        assertNotNull(koin.get<ReadaloudReviewMutator>())
        assertNotNull(koin.get<ReadaloudAudioRepository>())
        assertNotNull(koin.get<ReadaloudBundleReader>())
        assertNotNull(koin.get<BundleAudiobookSource>())
        assertNotNull(koin.get<ReadaloudSidecarPrefetcher>())
        assertNotNull(koin.get<ReadaloudSidecarDownloads>())
        assertNotNull(koin.get<ReadaloudOfflineDownloader>())
        assertNotNull(koin.get<ReadaloudHandoff>())
        assertNotNull(koin.get<com.riffle.feature.reader.ReadaloudSidecarDelegate>())
        assertNotNull(koin.get<com.riffle.feature.reader.StorytellerSyncDelegate>())
        assertNotNull(koin.get<com.riffle.feature.reader.ReadaloudSession.Factory>())
        assertNotNull(koin.get<CrossEpubIndexStore>())
        assertNotNull(koin.get<CrossEpubIndexBuildTrigger>())
        assertNotNull(koin.get<ReaderSyncFactoryInterface>())

        // Comics, PDF, local files
        assertNotNull(koin.get<PanelMaskService>())
        assertNotNull(koin.get<PdfRepository>())
        assertNotNull(koin.get<SharedPdfRepository>())
        assertNotNull(koin.get<PdfReaderViewModel> { parametersOf("test-item-id", "test-source-id") })
        assertNotNull(koin.get<PdfPageCountExtractor>())
        assertNotNull(koin.get<CoverImageCopier>())
        assertNotNull(koin.get<LocalFilesFolderHealthCheckerInterface>())
        assertNotNull(koin.get<BookImportManager>())

        // Settings surfaces
        assertNotNull(koin.get<CrashReportRepository>())
        assertNotNull(koin.get<AppUpdateRepository>())
        assertNotNull(koin.get<AppUpdatePreferencesStore>())
    }

    /**
     * #1072 §1 — the playlist detail screen is the surface that makes `IosPlaylistsRepositoryImpl`
     * (143 real lines, bound, read by nothing) reachable, and it needs its ViewModel to resolve
     * from the *production* graph with the three route arguments the host supplies positionally.
     * A mis-ordered `params.get(n)` or a missing collaborator throws here; a wrong handle key
     * would not, so the keys themselves are pinned separately by `PlaylistDetailRouteArgsTest`.
     */
    @Test
    fun `the production graph resolves the background EPUB length prefetcher`() {
        startKoinWithDatabase(
            navigatorBridgeFactory = StubEpubBridgeFactory,
            audioPlayerBridgeFactory = StubAudioBridgeFactory,
            pdfNavigatorBridgeFactory = StubPdfBridgeFactory,
            publicationInspector = StubPublicationInspector,
            readaloudBridgeFactory = StubReadaloudBridgeFactory,
            databaseFile = uniqueDatabaseFile(),
        )
        assertNotNull(KoinPlatform.getKoin().get<EpubLengthPrefetcher>())
    }

    @Test
    fun `the production graph builds a playlist detail view model from its three route arguments`() {
        startKoinWithDatabase(
            navigatorBridgeFactory = StubEpubBridgeFactory,
            audioPlayerBridgeFactory = StubAudioBridgeFactory,
            pdfNavigatorBridgeFactory = StubPdfBridgeFactory,
            publicationInspector = StubPublicationInspector,
            readaloudBridgeFactory = StubReadaloudBridgeFactory,
            databaseFile = uniqueDatabaseFile(),
        )
        val koin = KoinPlatform.getKoin()

        val viewModel = koin.get<PlaylistDetailViewModel> {
            parametersOf("root-9", "pl-7", "Evening Queue")
        }

        assertEquals("root-9", viewModel.libraryId)
        assertEquals("pl-7", viewModel.playlistId)
    }

    /**
     * #1072 §1 — the facet drill-in and the annotation-search results screen had no iOS
     * ViewModel binding at all. Both take their arguments positionally from the host, and both
     * re-encode a user-supplied string on the way in so the ViewModel's `urlDecode()` round-trips
     * it; a search for `C++` reaching the store as `C  ` would match nothing and fail silently.
     */
    @Test
    fun `the production graph builds the facet and annotation-search view models from their route arguments`() {
        startKoinWithDatabase(
            navigatorBridgeFactory = StubEpubBridgeFactory,
            audioPlayerBridgeFactory = StubAudioBridgeFactory,
            pdfNavigatorBridgeFactory = StubPdfBridgeFactory,
            publicationInspector = StubPublicationInspector,
            readaloudBridgeFactory = StubReadaloudBridgeFactory,
            databaseFile = uniqueDatabaseFile(),
        )
        val koin = KoinPlatform.getKoin()

        val filtered = koin.get<FilteredBooksViewModel> {
            parametersOf("lib-7", "src-7", FacetType.GENRE.name, "Science Fiction")
        }
        assertEquals(FacetType.GENRE, filtered.facetType)
        assertEquals("Science Fiction", filtered.facetValue)

        val search = koin.get<AnnotationSearchViewModel> { parametersOf("lib-7", "C++ & 50%") }
        assertEquals("C++ & 50%", search.query)

        // Mirrors AppShell's manual-host resolution; the sourceId arrives as a Koin parameter, not a
        // graph-bound SavedStateHandle, so this crashes if the factory stops building the handle itself.
        assertNotNull(koin.get<ReadaloudMatchesViewModel> { parametersOf("source-7") })
    }

    /**
     * #1071 §P0.1 — the production graph must register an Audiobookshelf `CatalogFactory`.
     *
     * `ReadingSessionRepositoryImpl.runSyncCycle` and `AudiobookRepositoryImpl.saveProgress` both
     * resolve their peer through `CatalogRegistry` and return early when it yields null. With
     * Komga as the only entry in `catalogFactoriesBySourceType`, reading or listening on iPhone
     * never moved the book on the user's ABS server, in either medium — while resume *from* the
     * server kept working, so nothing looked broken. Resolving the registry is not enough to
     * catch that (it resolves fine while being empty for ABS), so this asserts the map entry.
     */
    @Test
    fun `the production graph registers an Audiobookshelf catalog factory so progress can be pushed`() {
        startKoinWithDatabase(
            navigatorBridgeFactory = StubEpubBridgeFactory,
            audioPlayerBridgeFactory = StubAudioBridgeFactory,
            pdfNavigatorBridgeFactory = StubPdfBridgeFactory,
            publicationInspector = StubPublicationInspector,
            readaloudBridgeFactory = StubReadaloudBridgeFactory,
            databaseFile = uniqueDatabaseFile(),
        )
        val koin = KoinPlatform.getKoin()

        assertNotNull(koin.get<CatalogRegistry>())
        val factories = koin.get<Map<SourceType, CatalogFactory>>(named("catalogFactoriesBySourceType"))
        val abs = factories[SourceType.ABS]
        assertNotNull(abs, "no ABS CatalogFactory registered — every ABS progress push silently no-ops")
        assertEquals(SourceType.ABS, abs.sourceType)
        assertTrue(abs is AbsCommonCatalogFactory)
        // Komga must keep working alongside it.
        assertNotNull(factories[SourceType.KOMGA])
    }

    /**
     * Catalog factories receive the streaming HttpClient (no request timeout) so large EPUB
     * downloads are not killed by the 30-second ceiling on the default client. The streaming
     * client is registered as a named binding separate from the default client used by API
     * singletons (AbsApiClient, KomgaLibraryApiClient, …). Removing the named binding or
     * accidentally injecting get() instead of get(named("streamingHttpClient")) in Koin.kt
     * would reintroduce "Could not download book" for books larger than a 30s download window.
     */
    @Test
    fun `the production graph registers a named streaming HttpClient for catalog file transfers`() {
        startKoinWithDatabase(
            navigatorBridgeFactory = StubEpubBridgeFactory,
            audioPlayerBridgeFactory = StubAudioBridgeFactory,
            pdfNavigatorBridgeFactory = StubPdfBridgeFactory,
            publicationInspector = StubPublicationInspector,
            readaloudBridgeFactory = StubReadaloudBridgeFactory,
            databaseFile = uniqueDatabaseFile(),
        )
        val koin = KoinPlatform.getKoin()
        val streaming = koin.get<HttpClient>(named("streamingHttpClient"))
        val default = koin.get<HttpClient>()
        assertNotNull(streaming, "no streamingHttpClient binding — catalog file downloads will be killed by the 30s default timeout")
        assertNotEquals(streaming, default, "streamingHttpClient and default HttpClient must be distinct instances")
    }

    /**
     * #1071 §17 — the unbounded catalogues had no `CatalogFactory`, so nothing could browse them.
     *
     * `UnboundedBrowseViewModel.refreshOnce` starts with `catalogRegistry.forSource(it) ?: return`,
     * so a missing factory makes every browse, search and facet call a silent no-op: the grid
     * renders its empty state forever and no error is ever surfaced. The browse screen and the
     * Koin factories were added together; a registry entry without a ViewModel (or the reverse)
     * puts the user right back in an empty library, which is why both halves are asserted.
     *
     * Deleting any of the three `SourceType.X to XCatalogFactory(...)` lines in `Koin.kt` turns
     * this red.
     */
    @Test
    fun `the production graph can browse every unbounded catalogue it offers to install`() {
        startKoinWithDatabase(
            navigatorBridgeFactory = StubEpubBridgeFactory,
            audioPlayerBridgeFactory = StubAudioBridgeFactory,
            pdfNavigatorBridgeFactory = StubPdfBridgeFactory,
            publicationInspector = StubPublicationInspector,
            readaloudBridgeFactory = StubReadaloudBridgeFactory,
            databaseFile = uniqueDatabaseFile(),
        )
        val koin = KoinPlatform.getKoin()
        val factories = koin.get<Map<SourceType, CatalogFactory>>(named("catalogFactoriesBySourceType"))

        unboundedBrowseSourceTypes().forEach { type ->
            val factory = factories[type]
            assertNotNull(factory, "no CatalogFactory for $type — its browse grid can only ever be empty")
            assertEquals(type, factory.sourceType)
        }

        // …and the ViewModel each browse screen resolves, plus the ADR-0052 gate it opens items
        // through. `WebSourceItemGate` moved out of `core:data`'s androidMain for this; without a
        // binding the browse screen would throw on first composition instead of rendering.
        assertNotNull(koin.get<WebSourceItemGate>())
        assertNotNull(koin.get<ChitankaBrowseViewModel> { parametersOf("books") })
        assertNotNull(koin.get<GutenbergBrowseViewModel> { parametersOf("books") })
        assertNotNull(koin.get<RadioEsBrowseViewModel> { parametersOf("podcasts") })
    }

    /**
     * The rootId the drawer selected has to survive the hop into the ViewModel.
     *
     * Android passes it as the `libraryId` nav-route arg; iOS packs it into a `SavedStateHandle`
     * in `browseSavedStateHandle`. If the two ever disagree about the key,
     * `UnboundedBrowseViewModel` silently falls back to its `defaultRootId` and Chitanka's
     * gramofonche library renders the ebook catalogue instead — no error, just the wrong books.
     */
    @Test
    fun `the browse view model browses the library the drawer selected`() {
        startKoinWithDatabase(
            navigatorBridgeFactory = StubEpubBridgeFactory,
            audioPlayerBridgeFactory = StubAudioBridgeFactory,
            pdfNavigatorBridgeFactory = StubPdfBridgeFactory,
            publicationInspector = StubPublicationInspector,
            readaloudBridgeFactory = StubReadaloudBridgeFactory,
            databaseFile = uniqueDatabaseFile(),
        )
        val koin = KoinPlatform.getKoin()

        val audiobooks = koin.get<ChitankaBrowseViewModel> { parametersOf(ChitankaCatalog.ROOT_AUDIOBOOKS) }
        assertEquals(ChitankaCatalog.ROOT_AUDIOBOOKS, audiobooks.rootId)
        val books = koin.get<ChitankaBrowseViewModel> { parametersOf(ChitankaCatalog.ROOT_BOOKS) }
        assertEquals(ChitankaCatalog.ROOT_BOOKS, books.rootId)
    }

    /**
     * #1071 §14 — nothing on iOS ever retried a failed sync.
     *
     * `AnnotationSweepEnqueuer { }`, `ProgressSyncTrigger { }` and `ProgressSweepRunner.NOOP` were
     * all bound to do nothing, and there is no `BGTaskScheduler` anywhere in the project, so a
     * progress push that failed while offline was simply lost: the row stayed dirty until the user
     * happened to reopen that exact book while online. ABS progress push started working earlier
     * in this branch, which made the gap load-bearing.
     *
     * [ProgressSweep] (the same ADR 0036 sweep Android binds) and [ForegroundSyncDriver] (the
     * app-start / foreground / reconnect triggers that stand in for Android's WorkManager jobs)
     * must therefore both resolve from the production graph, along with the host's
     * "app became active" flow the driver collects. Reverting any one of the three bindings makes
     * this test throw `NoDefinitionFoundException`.
     */
    @Test
    fun `the production graph can retry a failed sync`() {
        startKoinWithDatabase(
            navigatorBridgeFactory = StubEpubBridgeFactory,
            audioPlayerBridgeFactory = StubAudioBridgeFactory,
            pdfNavigatorBridgeFactory = StubPdfBridgeFactory,
            publicationInspector = StubPublicationInspector,
            readaloudBridgeFactory = StubReadaloudBridgeFactory,
            databaseFile = uniqueDatabaseFile(),
        )
        val koin = KoinPlatform.getKoin()

        assertNotNull(koin.get<ProgressSweep>())
        assertNotNull(koin.get<ForegroundSyncDriver>())
        assertNotNull(koin.get<Flow<Unit>>(named(ForegroundSyncDriver.APP_BECAME_ACTIVE)))
        // The sweep's own collaborators, each of which was Android-only before §14.
        assertNotNull(koin.get<DirtyProgressLedger>())
        assertNotNull(koin.get<SyncSourceResolver>())
        assertNotNull(koin.get<RandomProvider>())
        // Saving a source's sync config must kick a real sweep, not the old `ProgressSyncTrigger { }`.
        assertNotNull(koin.get<ProgressSyncTrigger>())
    }

    /**
     * #1101 — the annotation half of the same story. `AnnotationSweepEnqueuer { }` was a no-op
     * because `AnnotationSweep` was androidMain; it is commonMain now and iOS binds the real
     * sweep, the target holder it reads, and an enqueuer that actually runs it.
     * Reverting the enqueuer binding to the empty lambda fails the `assertIs`.
     */
    @Test
    fun `the production graph runs a real annotation sweep`() {
        startKoinWithDatabase(
            navigatorBridgeFactory = StubEpubBridgeFactory,
            audioPlayerBridgeFactory = StubAudioBridgeFactory,
            pdfNavigatorBridgeFactory = StubPdfBridgeFactory,
            publicationInspector = StubPublicationInspector,
            readaloudBridgeFactory = StubReadaloudBridgeFactory,
            databaseFile = uniqueDatabaseFile(),
        )
        val koin = KoinPlatform.getKoin()

        assertNotNull(koin.get<AnnotationSweep>())
        // The same ADR 0057 holder Android binds: WebDAV + ABS-bookmark children (#1101).
        assertNotNull(koin.get<AnnotationSyncTargetHolder>())
        assertNotNull(koin.get<AbsBookmarkAnnotationSyncTargetFactory>())
        assertNotNull(koin.get<DirtyAnnotationLedger>())
        assertNotNull(koin.get<AnnotationLockPort>())
        assertNotNull(koin.get<DeviceMetaSentinelWriter>())
        assertIs<IosAnnotationSweepEnqueuer>(koin.get<AnnotationSweepEnqueuer>())
        // The version probe and remote-id resolvers the shared SourceRepository lookups need.
        assertNotNull(koin.get<KomgaServerInfoApi>())
        val resolvers = koin.get<Map<SourceType, RemoteUserIdResolver>>(named(REMOTE_USER_ID_RESOLVERS_BY_SOURCE_TYPE))
        assertEquals(setOf(SourceType.ABS, SourceType.KOMGA, SourceType.KAVITA), resolvers.keys)
    }
}
