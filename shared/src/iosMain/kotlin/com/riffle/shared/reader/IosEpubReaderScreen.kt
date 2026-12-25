package com.riffle.shared.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.UIKitViewController
import com.riffle.core.catalog.CatalogRegistry
import com.riffle.core.catalog.LazyPublicationCapability
import com.riffle.core.catalog.LazyPublicationShape
import com.riffle.core.common.Clock
import com.riffle.core.data.AnnotationSyncController
import com.riffle.core.data.ItemProgressPuller
import com.riffle.core.data.annotationLocatorJson
import com.riffle.core.data.annotationLocatorJsonNoProg
import com.riffle.core.data.hrefLocatorJson
import com.riffle.core.database.AnnotationEntity
import com.riffle.core.domain.AnnotationStore
import com.riffle.core.domain.BookFormattingOverrides
import com.riffle.core.domain.BookFormattingPreferencesStore
import com.riffle.core.domain.DispatcherProvider
import com.riffle.core.domain.EmphasisPreferencesStore
import com.riffle.core.domain.FormattingPreferences
import com.riffle.core.domain.FormattingPreferencesStore
import com.riffle.core.domain.HighlightsResumeStore
import com.riffle.core.domain.ListeningPreferencesStore
import com.riffle.core.domain.ReadaloudLinkRepository
import com.riffle.core.domain.ReaderOrientation
import com.riffle.core.domain.ReadingPositionStore
import com.riffle.core.domain.ReadingSessionCoordinator
import com.riffle.core.domain.ReadingSessionRepository
import com.riffle.core.domain.ReadingSpeedSession
import com.riffle.core.domain.ReadingSpeedStore
import com.riffle.core.domain.TocRepository
import com.riffle.core.domain.appearance.AppearanceCoordinator
import com.riffle.core.domain.appearance.withResolvedTheme
import com.riffle.core.domain.autoscroll.AutoScrollEvent
import com.riffle.core.domain.autoscroll.AutoScrollSpeed
import com.riffle.core.domain.autoscroll.AutoScrollState
import com.riffle.core.domain.autoscroll.PauseCause
import com.riffle.core.domain.autoscroll.layoutContextFor
import com.riffle.core.domain.cadence.CadenceState
import com.riffle.core.domain.cadence.Feature
import com.riffle.core.domain.cadence.runArbiterOnStart
import com.riffle.core.domain.effectiveOrientation
import com.riffle.core.domain.normalizeEpubHref
import com.riffle.core.domain.usecase.UpdateReadingProgress
import com.riffle.core.logging.Logger
import com.riffle.core.models.Annotation
import com.riffle.core.models.EmphasisStyle
import com.riffle.core.models.HighlightColor
import com.riffle.core.models.LibraryItem
import com.riffle.core.models.ScreenDimensionBucket
import com.riffle.core.models.ScreenDimensionBucket.SizeClass
import com.riffle.core.models.SessionPayload
import com.riffle.core.models.TocEntry
import com.riffle.core.models.isStorytellerService
import com.riffle.feature.designsystem.RiffleIcons
import com.riffle.feature.designsystem.TestTags
import com.riffle.feature.designsystem.generated.resources.ui_could_not_sync_reading_progress
import com.riffle.feature.designsystem.generated.resources.ui_readaloud
import com.riffle.feature.downloads.formatBytesOrUnknown
import com.riffle.feature.player.ui.ReadaloudDownloadDialog
import com.riffle.feature.player.ui.ReadaloudMiniPlayer
import com.riffle.feature.player.ui.ReadaloudPeek
import com.riffle.feature.reader.AnchorRect
import com.riffle.feature.reader.AnnotationSession
import com.riffle.feature.reader.AutoScrollStall
import com.riffle.feature.reader.BookmarksController
import com.riffle.feature.reader.BoundaryAdvance
import com.riffle.feature.reader.ChapterMapUiState
import com.riffle.feature.reader.ContinuousBoundaryAdvancePolicy
import com.riffle.feature.reader.DECORATION_GROUP_CADENCE
import com.riffle.feature.reader.DECORATION_GROUP_READALOUD
import com.riffle.feature.reader.FigureLongPressMessageParser
import com.riffle.feature.reader.FigureTapMessageParser
import com.riffle.feature.reader.FigureZoomState
import com.riffle.feature.reader.FootnotePopupState
import com.riffle.feature.reader.ImmersiveModeState
import com.riffle.feature.reader.NOTE_GLYPH_DECORATION_GROUP
import com.riffle.feature.reader.NarratedColumnProgression
import com.riffle.feature.reader.NavigatorDecoration
import com.riffle.feature.reader.NavigatorEvent
import com.riffle.feature.reader.NavigatorFollowResult
import com.riffle.feature.reader.NavigatorNavigationTarget
import com.riffle.feature.reader.NavigatorPageDirection
import com.riffle.feature.reader.NavigatorPageLoad
import com.riffle.feature.reader.NavigatorPosition
import com.riffle.feature.reader.NavigatorRect
import com.riffle.feature.reader.PositionSaveCoordinator
import com.riffle.feature.reader.PullBoundaryGestureState
import com.riffle.feature.reader.ReadaloudSession
import com.riffle.feature.reader.ReaderDecorationGroups
import com.riffle.feature.reader.activeTocHref
import com.riffle.feature.reader.annotationDecorationLocator
import com.riffle.feature.reader.annotationToBookmarkDecoration
import com.riffle.feature.reader.annotationToEmphasisDecoration
import com.riffle.feature.reader.annotationToHighlightDecoration
import com.riffle.feature.reader.annotationToNoteGlyphDecoration
import com.riffle.feature.reader.autoScrollStallAction
import com.riffle.feature.reader.autoscroll.AutoScrollController
import com.riffle.feature.reader.autoscroll.nudgeAndPersistPace
import com.riffle.feature.reader.autoscroll.nudgeSpeedAndPersistableWpm
import com.riffle.feature.reader.autoscroll.pauseFor
import com.riffle.feature.reader.autoscroll.pauseIfRunning
import com.riffle.feature.reader.autoscroll.resumeIfPausedBy
import com.riffle.feature.reader.bookmarkRailPosition
import com.riffle.feature.reader.buildRailSegments
import com.riffle.feature.reader.cadence.CadenceController
import com.riffle.feature.reader.cadence.CadenceInjector
import com.riffle.feature.reader.cadence.CadenceSession
import com.riffle.feature.reader.cadenceDecoration
import com.riffle.feature.reader.chapterMapUiState
import com.riffle.feature.reader.chapterMapVisible
import com.riffle.feature.reader.controllers.SearchController
import com.riffle.feature.reader.highlights.ChapterElision
import com.riffle.feature.reader.highlights.ReaderSource
import com.riffle.feature.reader.highlights.buildChapterElisionsFromAnnotations
import com.riffle.feature.reader.highlights.buildCombinedHtml
import com.riffle.feature.reader.highlights.buildPdfFileName
import com.riffle.feature.reader.highlights.figureHrefsFromChapters
import com.riffle.feature.reader.highlights.highlightsResumeAnnotationIdForHref
import com.riffle.feature.reader.highlights.highlightsResumeChapterHref
import com.riffle.feature.reader.highlights.joinEmphasisStylesToAnnotations
import com.riffle.feature.reader.highlights.mimeForHref
import com.riffle.feature.reader.highlights.parseAnnotationTapUrl
import com.riffle.feature.reader.highlights.shouldShowOpenInBook
import com.riffle.feature.reader.highlights.shouldShowShareHighlights
import com.riffle.feature.reader.readaloudDecoration
import com.riffle.feature.reader.readiumFontFamilyName
import com.riffle.feature.reader.resolveAnnotationSheetColor
import com.riffle.feature.reader.session.PositionOrchestrator
import com.riffle.feature.reader.spineIndexOfHref
import com.riffle.feature.reader.toCssRgba
import com.riffle.feature.reader.toReadiumTextStyling
import com.riffle.feature.reader.ui.AnnotationActionsSheet
import com.riffle.feature.reader.ui.AutoScrollHudPill
import com.riffle.feature.reader.ui.AutoScrollToggleIcon
import com.riffle.feature.reader.ui.CadenceHudPill
import com.riffle.feature.reader.ui.CadenceToggleIcon
import com.riffle.feature.reader.ui.ChapterMapOverlay
import com.riffle.feature.reader.ui.FigureZoomOverlay
import com.riffle.feature.reader.ui.FootnotePopup
import com.riffle.feature.reader.ui.NoteEditorSheet
import com.riffle.feature.reader.ui.NoteOnlyPopup
import com.riffle.feature.reader.ui.PullChip
import com.riffle.feature.reader.ui.ReaderLoadingIndicator
import com.riffle.feature.reader.ui.ReaderTopBar
import com.riffle.feature.reader.ui.ReturnToPositionCard
import com.riffle.feature.reader.ui.ShareHighlightsAction
import com.riffle.feature.reader.ui.SharedAnnotationsPanel
import com.riffle.feature.reader.ui.SharedSearchTopBar
import com.riffle.feature.reader.ui.annotationSheetLabels
import com.riffle.feature.reader.ui.cadenceHudLabels
import com.riffle.feature.reader.ui.chapterMapProgressLabelTemplates
import com.riffle.feature.reader.ui.readerPalette
import com.riffle.feature.reader.ui.readerSwatchBackdropColor
import com.riffle.feature.reader.ui.shouldShowAutoScrollToggle
import com.riffle.feature.reader.ui.speedHudLabels
import com.riffle.feature.reader.weightedRailCursorPosition
import com.riffle.feature.settings.ui.readersettings.ReaderSettingsSheet
import com.riffle.feature.settings.ui.readersettings.TocPanel
import com.riffle.feature.settings.ui.readersettings.formatting.RenderCapabilities
import com.riffle.feature.source.ui.CornerBookmarkIndicator
import com.riffle.feature.source.ui.RiffleSnackbarHost
import com.riffle.feature.source.ui.rememberTransientMessages
import com.riffle.shared.generated.resources.Res
import com.riffle.shared.generated.resources.ui_could_not_download_book
import com.riffle.shared.generated.resources.ui_error
import com.riffle.shared.generated.resources.ui_no_highlights_to_show
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.UIKit.UIApplicationWillEnterForegroundNotification
import kotlin.time.TimeSource
import com.riffle.core.domain.cadence.PauseCause as CadencePauseCause
import com.riffle.feature.designsystem.generated.resources.Res as DsRes

/**
 * iOS EPUB reader composable. For O'Reilly lazy publications, opens directly via
 * [IosLazyChapterFetcherImpl] without downloading the full EPUB. For all other sources,
 * downloads the EPUB and uses the file-based open path. Persists the reading position via
 * [ReadingPositionStore] and syncs progress to the server via [ReadingSessionRepository].
 */
@Suppress("ktlint:standard:function-naming")
@Composable
fun EpubReaderScreen(
    item: LibraryItem,
    onBack: () -> Unit,
    source: ReaderSource = ReaderSource.FullBook,
    initialLocatorJson: String? = null,
    startHref: String? = null,
    startReadaloudAtSec: Double = -1.0,
    /** Called when the user taps "Switch to audiobook" in the readaloud mini-player. */
    onSwitchToAudiobook: (() -> Unit)? = null,
    onOpenInBook: ((locatorJson: String, rawCfi: String, annotationId: String) -> Unit)? = null,
    openAtRawCfi: String? = null,
    openAtAnnotationId: String? = null,
) {
    KeepReaderScreenOn()
    val bridgeFactory = koinInject<IosEpubNavigatorBridgeFactory>()
    val downloader = koinInject<IosEpubDownloader>()
    val annotationStore = koinInject<AnnotationStore>()
    val catalogRegistry = koinInject<CatalogRegistry>()
    val positionStore = koinInject<ReadingPositionStore>()
    val sessionRepository = koinInject<ReadingSessionRepository>()
    val bookPreparationProgress = koinInject<com.riffle.core.domain.BookPreparationProgress>()
    val updateReadingProgress = koinInject<UpdateReadingProgress>()
    val formattingPreferencesStore = koinInject<FormattingPreferencesStore>()
    val bookFormattingPreferencesStore = koinInject<BookFormattingPreferencesStore>()
    val appearanceCoordinator = koinInject<AppearanceCoordinator>()
    val publicationInspector = koinInject<IosPublicationInspector>()
    val readingSpeedStore = koinInject<ReadingSpeedStore>()
    val dispatchers = koinInject<DispatcherProvider>()
    val logger = koinInject<Logger>()
    val readaloudSessionFactory = koinInject<ReadaloudSession.Factory>()
    val readaloudLinkRepository = koinInject<ReadaloudLinkRepository>()
    val sourceRepository = koinInject<com.riffle.core.domain.SourceRepository>()
    val readerSyncFactory = koinInject<com.riffle.feature.reader.ReaderSyncFactoryInterface>()
    val listeningPreferencesStore = koinInject<ListeningPreferencesStore>()
    val annotationSessionFactory = koinInject<AnnotationSession.Factory>()
    val annotationSyncController = koinInject<AnnotationSyncController>()
    val emphasisPreferencesStore = koinInject<EmphasisPreferencesStore>()
    val progressPuller = koinInject<ItemProgressPuller>()
    val clock = koinInject<Clock>()
    val elidedPdfBridge = koinInject<IosElidedPdfBridge>()
    val highlightsResumeStore = koinInject<HighlightsResumeStore>()
    val tocRepository = koinInject<TocRepository>()
    // Determinate "Preparing book… N / M" progress for sources that build the book on open
    // (O'Reilly); null for instant opens → plain spinner. Same signal Android reads (U-14).
    val bookPreparation by bookPreparationProgress.state.collectAsState()
    // Transient "Could not sync reading progress" surface — same message Android shows when a
    // configured peer's sync fails (U-13).
    val messages = rememberTransientMessages()
    val syncErrorText = stringResource(DsRes.string.ui_could_not_sync_reading_progress)
    // The ~30s heartbeat keeps failing while a configured peer is unreachable; show the error only on
    // the transition into failure so an offline session shows one snackbar, not an endless run (U-13).
    val lastSyncFailed = remember { arrayOf(false) }
    // Ko-fi nudge: dismissal is sticky for the open book (survives recomposition and state
    // restoration), matching Android's VM-scoped guard rather than a transient local flag (U-21).
    var koFiShown by rememberSaveable(item.id) { mutableStateOf(false) }
    var koFiDismissed by rememberSaveable(item.id) { mutableStateOf(false) }
    // Masks the load/snap transition during a cross-resource jump so the user sees a brief page-colour
    // blank rather than a flash of the wrong chapter — the iOS twin of Android's READER_NAV_COVER (U-19).
    var navigating by remember { mutableStateOf(false) }
    // Landscape flag — derived from the Compose container so it updates on rotation.
    val containerSize = LocalWindowInfo.current.containerSize
    val isLandscape = containerSize.width > containerSize.height
    // Rotation-invariant screen-size key for per-book formatting overrides (ADR 0031).
    val screenDimensionBucket = remember(containerSize) {
        ScreenDimensionBucket.of(
            a = containerSize.width.dpToSizeClass(),
            b = containerSize.height.dpToSizeClass(),
        )
    }
    var bookOverrides by remember { mutableStateOf(BookFormattingOverrides()) }
    val noHighlightsText = stringResource(Res.string.ui_no_highlights_to_show)
    val couldNotDownloadBook = stringResource(Res.string.ui_could_not_download_book)
    val errorText = stringResource(Res.string.ui_error)
    var localPath by remember { mutableStateOf<String?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var isLazyPublication by remember { mutableStateOf(false) }
    var tocOpen by remember { mutableStateOf(false) }
    var tocEntries by remember { mutableStateOf<List<TocEntry>>(emptyList()) }
    // Current locator href (no fragment) — updated from the navigator position flow.
    var locatorHref by remember { mutableStateOf<String?>(null) }
    // Full href of the last TOC entry the user explicitly tapped (may include #fragment).
    var lastTocNavigatedHref by remember { mutableStateOf<String?>(null) }
    var chapterMap by remember { mutableStateOf(ChapterMapUiState.Empty) }
    // Continuous-mode override: the chapter-map cursor position derived from the real-time scroll
    // probe (120 ms cadence), which is more frequent than Readium's 300 ms post-scroll-end
    // locationDidChange. Null in non-Continuous modes so the rail falls back to chapterMap.cursorPosition.
    var continuousCursorOverride by remember { mutableStateOf<Float?>(null) }
    // The resolved (Auto already collapsed) preferences the chapter map paints itself with.
    var resolvedPrefs by remember { mutableStateOf<FormattingPreferences?>(null) }
    // Reader viewport width in device pixels — auto-scroll's pace depends on how many words fit
    // on a line, so it has to be measured, not assumed.
    var viewportWidthPx by remember { mutableStateOf(0) }
    // The *stored* preferences, before Auto is resolved. Anything written back must start from
    // these: persisting the resolved copy would silently collapse ReaderTheme.Auto into whatever
    // it happened to resolve to at that moment.
    var storedPrefs by remember { mutableStateOf<FormattingPreferences?>(null) }
    var spine by remember { mutableStateOf(SpinePositions.Empty) }
    var figureZoomState by remember { mutableStateOf<FigureZoomState?>(null) }
    val scope = rememberCoroutineScope()
    val bridge = remember { bridgeFactory.create().also { it.setItemId(item.id) } }
    val navigator = remember(bridge) { ReadiumSwiftNavigator(bridge) }

    // Shared full-text search (#1490): the same SearchController Android drives, bound to this
    // navigator so queries, debounce, result list and prev/next clamp are identical across platforms.
    val searchController = remember(navigator) { SearchController(scope) }
    LaunchedEffect(searchController) { searchController.bind(navigator) }
    val searchOpen by searchController.isSearchActive.collectAsState()
    val searchQuery by searchController.searchQuery.collectAsState()
    val searchResults by searchController.searchResults.collectAsState()
    val searchResultIndex by searchController.currentSearchIndex.collectAsState()

    val spineRef = remember { mutableStateOf(SpinePositions.Empty) }
    val annotationSession = remember(navigator) {
        annotationSessionFactory.create(
            scope = scope,
            startLiveSync = { sid, ns, iid -> annotationSyncController.startLiveSync(sid, ns, iid) },
            scheduleSync = { sid, ns, iid -> annotationSyncController.scheduleDebounce(sid, ns, iid) },
            syncOnOpen = { sid, ns, iid -> annotationSyncController.syncOnOpen(sid, ns, iid) },
            syncOnClose = { sid, ns, iid -> annotationSyncController.syncOnClose(sid, ns, iid) },
            mergeAfterEdit = mergeAfterEdit@{ id, color, _ ->
                val allAnnotations = annotationStore.observeAnnotations(item.sourceId, item.id).first()
                val annotation = allAnnotations.firstOrNull { it.id == id } ?: return@mergeAfterEdit
                val html = navigator.readChapterHtml(annotation.chapterHref) ?: return@mergeAfterEdit
                val spineHrefs = spineRef.value.hrefs
                val spineIndex = com.riffle.feature.reader.spineIndexOfHref(spineHrefs, annotation.chapterHref).takeIf { it >= 0 } ?: return@mergeAfterEdit
                val chapterNorm = com.riffle.core.domain.normalizeEpubHref(annotation.chapterHref)
                val chapterAnnotations = allAnnotations.filter { com.riffle.core.domain.normalizeEpubHref(it.chapterHref) == chapterNorm }
                val emphasisAnnotations = annotationStore.observeEmphasis(item.sourceId, item.id).first()
                    .filter { com.riffle.core.domain.normalizeEpubHref(it.chapterHref) == chapterNorm }
                val plan = com.riffle.feature.reader.planHighlightCommit(
                    html = html,
                    draftFields = com.riffle.feature.reader.draftFieldsOf(
                        cfiRange = annotation.cfi,
                        textSnippet = annotation.textSnippet,
                        textBefore = annotation.textBefore,
                        textAfter = annotation.textAfter,
                        progression = annotation.progression,
                        embeddedFigures = annotation.embeddedFigures,
                    ),
                    draftSpineIndex = spineIndex,
                    draftSpineStep = navigator.cfiSpineMap(spineHrefs).spineStep(spineIndex),
                    draftChapterHref = annotation.chapterHref,
                    draftColor = color,
                    draftEmphasisStyles = emptySet(),
                    candidates = chapterAnnotations.filter {
                        it.type == com.riffle.core.database.AnnotationEntity.TYPE_HIGHLIGHT && it.id != id
                    },
                    emphasisPool = emphasisAnnotations,
                    imageAnnotations = chapterAnnotations.filter {
                        it.type == com.riffle.core.database.AnnotationEntity.TYPE_IMAGE
                    },
                )
                plan.deleteEmphasisIds.forEach { annotationStore.delete(it) }
                plan.deleteHighlightIds.forEach { annotationStore.delete(it) }
            },
            commitDraftWithNote = { _ -> },
        )
    }
    val annotations by annotationSession.annotations.collectAsState()
    val lastUsedHighlightColor by annotationSession.lastUsedHighlightColor.collectAsState()
    val highlightToEdit by annotationSession.highlightToEdit.collectAsState()
    val orientationRef = remember { mutableStateOf(ReaderOrientation.Horizontal) }
    val viewportFractionRef = remember { mutableStateOf(emptyMap<String, Double>()) }
    val tocEntriesRef = remember { mutableStateOf<List<TocEntry>>(emptyList()) }

    // Bookmark detection goes through the same shared controller the Android host uses, so the
    // "already bookmarked?" eps and the corner ribbon match Android exactly. The flows are
    // hoisted into `remember` so a mid-session rebind reuses them instead of leaking a new
    // eager collector each time.
    val bookmarksController = remember {
        BookmarksController(scope = scope, annotationStore = annotationStore, onScheduleSync = {})
    }
    val bookmarkSpineCountsFlow = remember {
        snapshotFlow { spineRef.value.hrefs to spineRef.value.positionCounts }
            .stateIn(scope, SharingStarted.Eagerly, emptyList<String>() to emptyList())
    }
    val bookmarkViewportFractionFlow = remember {
        snapshotFlow { viewportFractionRef.value }.stateIn(scope, SharingStarted.Eagerly, emptyMap())
    }
    val bookmarkCurrentLocatorFlow = remember(navigator) {
        navigator.positionFlow.map { it.locatorJson }.stateIn(scope, SharingStarted.Eagerly, null)
    }
    LaunchedEffect(bookmarksController, navigator, item.sourceId, item.id) {
        bookmarksController.bind(
            sourceId = item.sourceId,
            itemId = item.id,
            currentLocator = bookmarkCurrentLocatorFlow,
            spinePositionCounts = bookmarkSpineCountsFlow,
            viewportFractionByHref = bookmarkViewportFractionFlow,
        )
        snapshotFlow { orientationRef.value }.collect { bookmarksController.onOrientationChanged(it) }
    }
    val isCurrentPageBookmarked by bookmarksController.isCurrentPageBookmarked.collectAsState()
    // selectionFlow is collected in the overlay Box below (not here) so that only the small
    // overlay subtree recomposes on every selection drag event, not the entire reader screen.
    val readerSyncRef = remember(item.sourceId, item.id) {
        androidx.compose.runtime.mutableStateOf<com.riffle.feature.reader.ReaderSyncCoordinatorInterface?>(null)
    }
    val audiobookFollowRef = remember(item.sourceId, item.id) {
        androidx.compose.runtime.mutableStateOf<com.riffle.feature.reader.AudiobookFollowInterface?>(null)
    }
    val effectivePrefsFlow = remember(item.sourceId, item.id) {
        kotlinx.coroutines.flow.MutableStateFlow(FormattingPreferences())
    }
    val readaloudSession = remember(item.sourceId, item.id) {
        readaloudSessionFactory.create(scope) { null }.also { session ->
            session.bind(
                sourceId = item.sourceId,
                itemId = item.id,
                isStorytellerService = false,
                audioBookId = item.id,
                audioServerId = item.sourceId,
                audioSettingsIdentity = com.riffle.core.models.AudioIdentity(item.sourceId, item.id),
                audiobookItemId = if (item.isListenable) item.id else null,
                effectiveFormattingPreferencesFlow = effectivePrefsFlow,
                readerSyncProvider = { readerSyncRef.value as? com.riffle.feature.reader.ReaderSyncCoordinator },
                audiobookFollowProvider = { audiobookFollowRef.value as? com.riffle.feature.reader.AudiobookFollow },
            )
        }
    }
    DisposableEffect(item.sourceId, item.id) {
        onDispose { readaloudSession.onBookClosed() }
    }
    LaunchedEffect(item.sourceId, item.id) {
        val source = sourceRepository.getById(item.sourceId)
        val isStoryteller = source?.isStorytellerService == true
        if (isStoryteller) {
            readerSyncRef.value = readerSyncFactory.createIfApplicable(item.id)
            audiobookFollowRef.value = readerSyncFactory.createAudiobookFollowIfApplicable(item.id)
            readaloudSession.bind(
                sourceId = item.sourceId,
                itemId = item.id,
                isStorytellerService = true,
                audioBookId = item.id,
                audioServerId = item.sourceId,
                audioSettingsIdentity = com.riffle.core.models.AudioIdentity(item.sourceId, item.id),
                audiobookItemId = if (item.isListenable) item.id else null,
                effectiveFormattingPreferencesFlow = effectivePrefsFlow,
                readerSyncProvider = { readerSyncRef.value as? com.riffle.feature.reader.ReaderSyncCoordinator },
                audiobookFollowProvider = { audiobookFollowRef.value as? com.riffle.feature.reader.AudiobookFollow },
            )
            readaloudSession.storytellerServerLocatorCallback = { locatorJson ->
                scope.launch {
                    navigator.navigateTo(NavigatorNavigationTarget.ToLocatorJson(locatorJson))
                }
            }
        }
        val link = readaloudLinkRepository.findByAbsItem(item.sourceId, item.id)
        if (link != null) {
            val audiobookItemId = if (item.isListenable) item.id else null
            readaloudSession.resolveMatchedAbs(
                audioBookId = link.storytellerBookId,
                audioServerId = link.storytellerSourceId,
                audiobookItemId = audiobookItemId,
            )
        }
    }
    val readaloudVisible by readaloudSession.readaloudVisible.collectAsState()
    val readaloudOpen by readaloudSession.readaloudOpen.collectAsState()
    val readaloudPlayback by readaloudSession.playbackState.collectAsState()
    val readaloudAvailable by readaloudSession.readaloudAvailable.collectAsState()
    val readaloudDownloadPromptBytes by readaloudSession.downloadPromptBytes.collectAsState()
    val readaloudDownloadProgress by readaloudSession.downloadProgress.collectAsState()
    val readaloudBarMessage by readaloudSession.readaloudBarMessage.collectAsState()
    val readaloudSkipIntervalSeconds by listeningPreferencesStore.skipIntervalSeconds
        .collectAsState(ListeningPreferencesStore.DEFAULT_SKIP_INTERVAL_SECONDS)
    val readaloudRewindIntervalSeconds by listeningPreferencesStore.rewindIntervalSeconds
        .collectAsState(ListeningPreferencesStore.DEFAULT_REWIND_INTERVAL_SECONDS)
    val readaloudAudiobookItemId by readaloudSession.audiobookItemId.collectAsState()
    val readaloudHighlightColor by readaloudSession.readaloudHighlightColor.collectAsState()
    var showAudiobookOverlay by remember { mutableStateOf(false) }
    // The annotation whose actions sheet is open, or null. Set by a decoration tap and by a
    // fresh create so the sheet switches from "annotate this selection" to "edit this
    // annotation" without the user having to tap the new highlight.
    // editTargetId and noteOnly are driven by annotationSession.highlightToEdit — mirrors Android.
    // Rect of the decoration that was tapped to open the annotation sheet. Preserved so the
    // sheet stays anchored near the annotation even when no live selection is active.
    var decorationTapRect by remember { mutableStateOf<NavigatorRect?>(null) }
    // Non-null while the note editor is up; the value is the annotation id, or "" for a note
    // being written on a selection that has not been persisted yet.
    var noteEditorFor by remember { mutableStateOf<String?>(null) }
    var lookupTarget by remember { mutableStateOf<com.riffle.feature.reader.LookupTarget?>(null) }
    // True after the user taps "Annotate" in the selection strip. Gates the AnnotationActionsSheet
    // so it only appears on an explicit user intent, matching Android's two-step ActionMode flow.
    var annotateSheetOpen by remember { mutableStateOf(false) }
    var annotationsPanelOpen by remember { mutableStateOf(false) }
    var settingsOpen by remember { mutableStateOf(false) }
    val immersiveClock = remember { kotlin.time.TimeSource.Monotonic.markNow() }
    val immersiveState = remember {
        ImmersiveModeState(
            controller = IosSystemBarsController,
            clock = { immersiveClock.elapsedNow().inWholeMilliseconds },
            initialIsImmersive = false,
        )
    }
    val isImmersive by immersiveState.isImmersive.collectAsState()
    var footnotePopupState by remember { mutableStateOf<com.riffle.feature.reader.FootnotePopupState?>(null) }
    var returnToPositionTarget by remember { mutableStateOf<String?>(null) }
    // Styles picked on a selection before it is persisted. Applied by `createHighlight`.
    var pendingStyles by remember { mutableStateOf(emptySet<EmphasisStyle>()) }
    // Retained so DisposableEffect can cancel in-flight fetches on close.
    var lazyFetcher by remember { mutableStateOf<IosLazyChapterFetcher?>(null) }
    // Cached publication shape for prefetch index lookups — avoids re-fetching on every position.
    var lazyShape by remember { mutableStateOf<LazyPublicationShape?>(null) }
    // ReadingSessionCoordinator drives the 30-s sync heartbeat; ReadingSpeedSession tracks speed.
    // Both use an independent scope (not rememberCoroutineScope) so their onClosed() launches
    // survive Composition teardown cancelling the composition scope.
    val sessionCoordinatorScope = remember(item.id) { CoroutineScope(SupervisorJob()) }
    val sessionCoordinator = remember(item.id) {
        ReadingSessionCoordinator(scope = sessionCoordinatorScope)
    }
    val speedSession = remember(item.id) {
        ReadingSpeedSession(clock = clock, readingSpeedStore = readingSpeedStore, scope = sessionCoordinatorScope)
    }
    // Populated in Highlights mode so "Open in Book" can resolve the tapped annotation's locator.
    var highlightsAnnotations by remember { mutableStateOf<List<Annotation>>(emptyList()) }
    // Kept as a ref so the resume-tracking LaunchedEffect can read the latest chapters without
    // being reconstructed on every rebuild (same pattern as spineRef / tocEntriesRef).
    val highlightsRenderedChaptersRef = remember { mutableStateOf<List<ChapterElision>>(emptyList()) }
    // Figure data-URIs computed at open time — reused by the PDF share button.
    var highlightsDataUriByHref by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    // Publisher font-face CSS extracted from the EPUB at open time — reused by the PDF share button.
    var highlightsPublisherFontFaceCss by remember { mutableStateOf("") }

    // Load per-book formatting overrides on open. When the dimension bucket changes (fold/rotate),
    // reload the row for the new bucket — each screen-size class has its own settings (ADR 0031).
    LaunchedEffect(item.id, screenDimensionBucket) {
        bookOverrides = bookFormattingPreferencesStore.load(item.sourceId, item.id, screenDimensionBucket)
            ?: BookFormattingOverrides()
    }

    // Theme-derived CSS for the ∅-colour bar — derived here (composable scope, where
    // MaterialTheme is available) so the LaunchedEffect below can capture it by closure.
    // Matches what Android's EpubReaderScreen pushes via SideEffect → setEmphasisBarCss().
    val emphasisBarCss = MaterialTheme.colorScheme.onSurfaceVariant.toArgb().toCssRgba()

    LaunchedEffect(item.id) {
        // Pull the latest server position before opening, matching Android's ReaderSessionLifecycle.
        progressPuller.pullItem(item.sourceId, item.id)
        if (source == ReaderSource.Highlights) {
            // Elided Annotations View: build a synthetic EPUB from the book's highlights and
            // open it from a temp directory. Observes live changes: deletes trigger a rebuild
            // (or close when the last highlight is gone); recolour/note edits also rebuild the
            // HTML so the baked snapshot stays in sync with the annotation store.
            var isFirstOpen = true
            var renderedFingerprints: Set<Pair<String, Long>> = emptySet()
            annotationStore.observeAnnotations(item.sourceId, item.id).collect { annotations ->
                highlightsAnnotations = annotations
                val annotationsWithEmphasis = joinEmphasisStylesToAnnotations(annotations)
                val bookToc = tocRepository.getCachedToc(item.sourceId, item.id)?.second.orEmpty()
                val chapters = buildChapterElisionsFromAnnotations(annotationsWithEmphasis, bookToc)

                if (chapters.isEmpty()) {
                    onBack()
                    return@collect
                }

                val incomingFingerprints = annotations
                    .filter { it.type == AnnotationEntity.TYPE_HIGHLIGHT || it.type == AnnotationEntity.TYPE_IMAGE }
                    .map { it.id to it.updatedAt }
                    .toSet()
                if (!isFirstOpen && incomingFingerprints == renderedFingerprints) return@collect

                // Embed figure bytes as data-URIs — mirrors Android's HighlightsPublicationFactory.
                // Skipped for lazy publications (no local EPUB file to read from).
                val cap = catalogRegistry.forSourceId(item.sourceId) as? LazyPublicationCapability
                val epubPath = if (cap?.lazyPublication(item.id) != null) null else downloader.localPath(item)
                val dataUriByHref: Map<String, String> = if (epubPath != null) {
                    val hrefs = figureHrefsFromChapters(chapters)
                    hrefs.mapNotNull { href ->
                        val base64 = readEpubResourceBase64(publicationInspector, epubPath, href)
                            ?: return@mapNotNull null
                        href to "data:${mimeForHref(href)};base64,$base64"
                    }.toMap()
                } else {
                    emptyMap()
                }
                highlightsDataUriByHref = dataUriByHref
                // Extract publisher font-face CSS once at first open — reused by assemble() and PDF share.
                if (isFirstOpen && epubPath != null) {
                    highlightsPublisherFontFaceCss = extractPublisherFontFaceCss(publicationInspector, epubPath)
                }

                // Resume: on first open navigate to the chapter the user last read.
                val resumeLocator: String? = if (isFirstOpen) {
                    val lastId = highlightsResumeStore.lastHighlightId(item.sourceId, item.id)
                    if (lastId != null) highlightsResumeChapterHref(chapters, lastId, chapters.size) else null
                } else {
                    null
                }

                val dirPath = IosElidedEpubAssembler.assemble(
                    item, chapters, emphasisBarCss = emphasisBarCss, dataUriByHref = dataUriByHref,
                    publisherFontFaceCss = highlightsPublisherFontFaceCss,
                )
                if (dirPath == null) {
                    loadError = noHighlightsText
                    return@collect
                }
                if (isFirstOpen) {
                    localPath = dirPath
                }
                navigator.openSyntheticEpub(dirPath, resumeLocator)
                highlightsRenderedChaptersRef.value = chapters

                if (isFirstOpen) {
                    annotationSession.bind(
                        sourceId = item.sourceId,
                        namespace = "",
                        itemId = item.id,
                        highlightRenderResolver = { emptyList() },
                        cfiLocatorResolver = { null },
                    )
                    isFirstOpen = false
                }
                renderedFingerprints = incomingFingerprints
            }
            return@LaunchedEffect
        }

        val savedLocator = positionStore.load(item.sourceId, item.id)

        val cap = catalogRegistry.forSourceId(item.sourceId) as? LazyPublicationCapability
        if (cap != null) {
            val shape = cap.lazyPublication(item.id)
            if (shape != null) {
                isLazyPublication = true
                lazyShape = shape
                val fetcher = IosLazyChapterFetcherImpl(cap, shape, item.id)
                lazyFetcher = fetcher
                val shapeJson = IosLazyChapterFetcherImpl.serializeShape(shape)
                navigator.openLazy(shapeJson, savedLocator, fetcher)
                annotationSession.bind(
                    sourceId = item.sourceId,
                    namespace = "",
                    itemId = item.id,
                    highlightRenderResolver = { emptyList() },
                    cfiLocatorResolver = { null },
                )
                localPath = "lazy" // sentinel: triggers the reader UI without a real file path
                return@LaunchedEffect
            }
        }

        // Normal file-based path.
        val path = downloader.localPath(item)
        if (path == null) {
            loadError = couldNotDownloadBook
            return@LaunchedEffect
        }
        localPath = path
        // Fallback inbound-sync path (ADR-0013): with no locally-saved locator, a server position
        // that arrived as a bare `readingProgress` float is all we have. Resolve it through
        // Readium's locate(progression:) so the book opens where the other device left off
        // instead of at page one. The primary CFI path, when present, still wins.
        // When openAtRawCfi is set, prefer a progression-free locator so Readium navigates by
        // CFI alone rather than snapping to the page-level progression stored at annotation time.
        val openAt = when {
            openAtRawCfi != null && initialLocatorJson != null -> {
                val hrefStart = initialLocatorJson.indexOf(""""href":"""") + 8
                val hrefEnd = if (hrefStart >= 8) initialLocatorJson.indexOf('"', hrefStart) else -1
                val href = if (hrefEnd > hrefStart) initialLocatorJson.substring(hrefStart, hrefEnd) else null
                if (href != null) {
                    annotationLocatorJsonNoProg(href, openAtRawCfi)
                } else {
                    initialLocatorJson
                }
            }
            else -> initialLocatorJson
        }
            ?: startHref?.let { href -> hrefLocatorJson(href) }
            ?: savedLocator
            ?: if (com.riffle.core.domain.isFinishedReadingProgress(item.readingProgress)) {
                null
            } else {
                locatorForProgression(publicationInspector, path, item.readingProgress.toDouble())
            }
        navigator.open(path, openAt)
        annotationSession.bind(
            sourceId = item.sourceId,
            namespace = "",
            itemId = item.id,
            highlightRenderResolver = { emptyList() },
            cfiLocatorResolver = { null },
        )
    }

    // Apply formatting preferences (font, theme, scroll mode) to the Readium navigator.
    // Called before open so the initial render respects user settings, and whenever prefs change.
    //
    // The theme and font mapping come from `feature:reader`'s ReadiumFormattingMapping, the same
    // derivation Android's FormattingPreferencesMapper uses. The private copy that used to live
    // here had drifted on every branch: DarkDim collapsed to plain dark and lost its muted body
    // colour, and Auto was hardcoded to light instead of being resolved.
    //
    // Auto resolution comes from AppearanceCoordinator — the one place that combines the reader
    // theme, the Auto schedule and the live system-dark flag, and re-emits at each day/night
    // crossing so a book left open across the threshold repaints. `readerTheme` is already
    // concrete, so `toReadiumThemeName` never sees Auto here.
    LaunchedEffect(item.id, isLandscape) {
        combine(
            formattingPreferencesStore.preferences,
            appearanceCoordinator.resolved,
            snapshotFlow { bookOverrides },
        ) { prefs, appearance, overrides ->
            Triple(prefs, prefs.withResolvedTheme(appearance), overrides)
        }
            .collect { (stored, prefs, overrides) ->
                val effective = overrides.applyTo(prefs)
                val effectiveOrient = effective.effectiveOrientation(isLandscape)
                storedPrefs = stored
                resolvedPrefs = effective
                orientationRef.value = effectiveOrient
                val isDoublePage = effective.doublePageSpread &&
                    effectiveOrient == ReaderOrientation.Horizontal &&
                    isLandscape
                val styling = effective.toReadiumTextStyling(isLandscape = isLandscape, isDoublePage = isDoublePage)
                navigator.applyReaderPreferences(
                    fontSizePercent = effective.fontSize,
                    scrollMode = elidedAwareScrollMode(source, effectiveOrient),
                    theme = styling.theme.value,
                    // The bridge takes "" for "leave the publisher's font alone"; the shared
                    // mapping expresses that as null.
                    fontFamilyCss = effective.fontFamily.readiumFontFamilyName() ?: "",
                    lineHeightMultiplier = effective.lineSpacing,
                    pageMargins = effective.margins.toDouble(),
                    justifyText = effective.justifyText,
                    // The shared mapping computes these; the bridge carries them so iOS renders
                    // what Android renders — DarkDim's muted body colour, Riffle's typography
                    // winning over the publisher stylesheet, and the single-column pin that
                    // Readium 3.3.0 needs or decorations land in the wrong place.
                    textColorArgb = styling.textColorArgb ?: 0L,
                    publisherStyles = styling.publisherStyles,
                    columnCount = styling.columnCount ?: 0,
                    // Signals the bridge to activate IosContinuousScrollView (native multi-WebView
                    // stacking) instead of EPUBNavigatorViewController for this mode.
                    isContinuousMode = elidedAwareIsContinuousMode(source, effectiveOrient),
                )
            }
    }

    // Load the TOC and the spine once the book is open (localPath becomes non-null). Readium
    // computes both asynchronously after the publication opens, so re-read on every page-load
    // event until each has arrived rather than sampling once and drawing a permanently empty
    // (or unweighted) rail.
    //
    // Spine readiness race: prefetchSpine calls positionsByReadingOrder() which is async. If the
    // user stays on the first chapter and never triggers a page-load event, getSpine() would
    // return an unusable spine (empty positionCounts) forever — the chapter map then shows only
    // the top-level TOC structure (e.g. 3 parts instead of 30 chapters). The poller below
    // retries every 200 ms until positionCounts arrives, complementing the page-load collector.
    LaunchedEffect(localPath) {
        if (localPath == null) return@LaunchedEffect
        navigator.getToc().takeIf { it.isNotEmpty() }?.let { toc -> tocEntries = toc; tocEntriesRef.value = toc }
        navigator.getSpine().takeIf { it.isUsable }?.let { spine = it; spineRef.value = it }
        if (tocEntries.isNotEmpty() && spine.isUsable) return@LaunchedEffect
        launch {
            while (!spine.isUsable) {
                delay(200L)
                navigator.getSpine().takeIf { it.isUsable }?.let { s -> spine = s; spineRef.value = s }
            }
        }
        navigator.pageLoadEvents.collect {
            if (tocEntries.isEmpty()) {
                navigator.getToc().takeIf { toc -> toc.isNotEmpty() }?.let { toc -> tocEntries = toc; tocEntriesRef.value = toc }
            }
            if (!spine.isUsable) {
                navigator.getSpine().takeIf { it.isUsable }?.let { spine = it; spineRef.value = it }
            }
        }
    }

    LaunchedEffect(navigator, spine.isUsable) {
        if (!spine.isUsable || source == ReaderSource.Highlights) return@LaunchedEffect
        runCatching {
            annotationSession.repairStoredCfis(
                item.sourceId,
                item.id,
                navigator.cfiSpineMap(spine.hrefs),
                chapterHtml = { annotation -> navigator.readChapterHtml(annotation.chapterHref) },
            )
        }
    }

    // ---- Scroll-state probes -------------------------------------------------------------------
    //
    // `viewportSize / chapterSize` for the resource on screen. Two consumers: the bookmark
    // epsilon (`bookmarkEpsFor`, which is what decides whether the corner ribbon is lit and
    // therefore whether tapping it deletes or creates) and, indirectly, the honesty of every
    // bookmark round trip. iOS published none of it, so the epsilon always fell through to the
    // position-count proxy.
    //
    // Measured on page load and after a typography change — the two moments Readium re-lays the
    // document out — and never on scroll, which is the rule Android's `publishViewportFraction`
    // follows for the same reason (the value does not change with scroll position, and
    // re-emitting per frame is what flaked issue #399).
    LaunchedEffect(navigator) {
        navigator.viewportFractionEvents.collect { (href, fraction) ->
            val current = viewportFractionRef.value
            if (current[href] == fraction) return@collect
            viewportFractionRef.value = current + (href to fraction)
        }
    }
    LaunchedEffect(navigator, localPath, resolvedPrefs?.fontSize, resolvedPrefs?.margins, resolvedPrefs?.lineSpacing, resolvedPrefs?.orientation) {
        if (localPath == null) return@LaunchedEffect
        navigator.pageLoadEvents.onStart { emit(NavigatorPageLoad(0)) }.collect {
            val href = navigator.snapshotPosition()?.href ?: return@collect
            navigator.publishViewportFraction(normalizeEpubHref(href))
        }
    }

    // ---- Continuous mode ------------------------------------------------------------------------
    //
    // What makes Continuous continuous on a renderer that paginates per resource.
    //
    // Readium-Swift's EPUBNavigatorViewController has one scrolling mode and it renders a single
    // resource, so `epubScrollMode` mapping both Vertical and Continuous to `scroll = true` gave
    // iOS two identical modes: in each of them the reader hit the end of a chapter and had to
    // page across. Android does not have this problem because its Continuous mode is a different
    // view entirely (`ContinuousReaderView` stacks several chapters' WebViews), so a chapter
    // boundary is not an event there at all.
    //
    // This closes the gap from the other side: probe the scroll boundary, and when the reader
    // crosses it, cross the resource for them. The decision is the shared, edge-triggered
    // [ContinuousBoundaryAdvancePolicy] — reading the last paragraph at rest must not advance,
    // a chapter shorter than the viewport must not cascade, and the landing must not re-trigger.
    //
    // Backward crossings land at the *bottom* of the previous resource, which is the half that
    // makes it read as one document — and Readium-Swift already does that for free:
    // `go(to: .left)` resolves to `PageLocation.end`, and `EPUBReflowableSpreadView.scroll(
    // toProgression: 1)` sets `contentOffset.y` to the bottom natively in scroll mode (it
    // deliberately does NOT go through JS, because the JS layer cannot see the scroll view's
    // content inset). So `pageBy(Backward)` is the whole backward crossing; adding a JS
    // scroll-to-bottom on top would fight that and land short by the inset.
    //
    // Vertical deliberately keeps the page-across; the policy answers `None` for it.
    val boundaryPolicy = remember(item.id) { ContinuousBoundaryAdvancePolicy() }
    // A monotonic origin, not a wall clock: the policy's cooldown is a duration, and a wall clock
    // can jump backwards (NTP, a timezone change) and disarm it for the rest of the session.
    val clockOrigin = remember(item.id) { TimeSource.Monotonic.markNow() }

    // Every navigation the reader did not make by scrolling goes through here. A TOC tap, a
    // bookmark jump, a chapter-map segment and a search hit all land at a position the reader did
    // not scroll to — usually the top of a resource, which is a backward boundary. Left
    // unsuppressed, Continuous would read that landing as a crossing and bounce them into the
    // chapter before the one they asked for.
    val goTo: suspend (NavigatorNavigationTarget) -> Unit = { target ->
        boundaryPolicy.suppressUntilTheReaderLeavesTheBoundary()
        // Cover only a cross-resource jump (where the load/snap flash happens); a same-chapter jump
        // is instant and needs no mask. Href-targeted jumps (TOC, chapter-map, search, back-links)
        // carry the destination href; locator-targeted jumps (background sync/resume) do not cover,
        // matching Android.
        val cover = shouldCoverNavJump(navigator.snapshotPosition()?.href, target)
        if (cover) navigating = true
        try {
            navigator.navigateTo(target)
            if (cover) delay(NAV_COVER_SETTLE_MS)
        } finally {
            if (cover) navigating = false
        }
    }
    LaunchedEffect(resolvedPrefs) {
        effectivePrefsFlow.value = resolvedPrefs ?: FormattingPreferences()
    }
    LaunchedEffect(navigator, localPath, resolvedPrefs?.effectiveOrientation(isLandscape)) {
        val orientation = resolvedPrefs?.effectiveOrientation(isLandscape) ?: return@LaunchedEffect
        if (localPath == null || !elidedAwareIsContinuousMode(source, orientation)) {
            continuousCursorOverride = null
            return@LaunchedEffect
        }
        boundaryPolicy.suppressUntilTheReaderLeavesTheBoundary()
        while (true) {
            val position = navigator.snapshotPosition()
            if (position != null && spine.hrefs.isNotEmpty()) {
                val index = spineIndexOfHref(spine.hrefs, position.href)
                val (boundary, scrollProgression) = navigator.scrollBoundaryAndProgression()
                val advance = boundaryPolicy.decide(
                    orientation = orientation,
                    boundary = boundary,
                    canGoForward = index in 0 until spine.hrefs.size - 1,
                    canGoBackward = index > 0,
                    nowMs = clockOrigin.elapsedNow().inWholeMilliseconds,
                )
                when (advance) {
                    BoundaryAdvance.Forward -> navigator.pageBy(NavigatorPageDirection.Forward)
                    BoundaryAdvance.Backward -> navigator.pageBy(NavigatorPageDirection.Backward)
                    BoundaryAdvance.None -> Unit
                }
                val segments = chapterMap.segments
                if (segments.isNotEmpty()) {
                    continuousCursorOverride = weightedRailCursorPosition(
                        chapterMap.activeIndex,
                        segments,
                        scrollProgression,
                    )
                }
            }
            delay(BOUNDARY_POLL_INTERVAL_MS)
        }
    }

    // ---- Vertical mode pull-to-navigate ------------------------------------------------------
    //
    // Mirrors Android's ScrollBoundaryNavigationContainer: polls the JS scroll boundary every
    // BOUNDARY_POLL_INTERVAL_MS in Vertical mode and delivers pan gesture deltas from the Swift
    // bridge to the shared PullBoundaryGestureState. When the accumulated pull crosses the
    // threshold the PullChip fills and navigator.pageBy fires.
    val density = LocalDensity.current.density
    var pullActive by remember { mutableStateOf(false) }
    var pullForward by remember { mutableStateOf(true) }
    var pullProgress by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(navigator, localPath, resolvedPrefs?.effectiveOrientation(isLandscape)) {
        val orientation = resolvedPrefs?.effectiveOrientation(isLandscape)
        if (localPath == null || orientation != ReaderOrientation.Vertical) {
            navigator.enablePullGesture(false)
            pullActive = false
            return@LaunchedEffect
        }
        navigator.enablePullGesture(true)
        val gestureState = PullBoundaryGestureState(density = density)
        gestureState.onPullStarted = { fwd -> pullForward = fwd; pullProgress = 0f; pullActive = true }
        gestureState.onPullEnded = { pullActive = false }
        gestureState.onPullProgress = { p -> pullProgress = p }
        gestureState.onNavigate = { fwd ->
            scope.launch {
                if (fwd) {
                    navigator.pageBy(NavigatorPageDirection.Forward)
                } else {
                    navigator.pageBy(NavigatorPageDirection.Backward)
                }
            }
        }
        var atFwd = false
        var atBwd = false
        var canFwd = false
        var canBwd = false
        coroutineScope {
            launch {
                while (true) {
                    val position = navigator.snapshotPosition()
                    if (position != null && spine.hrefs.isNotEmpty()) {
                        val index = spineIndexOfHref(spine.hrefs, position.href)
                        val boundary = navigator.scrollBoundary()
                        atFwd = boundary.atForwardBoundary
                        atBwd = boundary.atBackwardBoundary
                        canFwd = index in 0 until spine.hrefs.size - 1
                        canBwd = index > 0
                    }
                    delay(BOUNDARY_POLL_INTERVAL_MS)
                }
            }
            launch {
                navigator.pullResetEvents.collect { gestureState.reset() }
            }
            navigator.pullMoveEvents.collect { (dy, nowMs) ->
                gestureState.onMove(dy, atFwd, atBwd, canFwd, canBwd, nowMs)
            }
        }
    }

    // ---- Annotations -------------------------------------------------------------------------
    //
    // Works in all three reading modes. Paginated and the two scroll modes (Vertical and
    // Continuous both map to Readium's `scroll` via [epubScrollMode]) differ in exactly two
    // places, and both degrade the way Android's do:
    //  - the bookmark's `fragmentAnchor`: `CAPTURE_PAGE_FRAGMENT_ANCHOR_JS` deliberately
    //    answers null for a scrolling document, which is the legacy "no anchor" shape every
    //    consumer already handles, so a scroll-mode bookmark falls back to its progression;
    //  - the note glyph's column clamp, which is a no-op where there are no columns.
    // Everything else — the selection callback, the decoration groups, the text-quote anchor,
    // the merge policy — is mode-independent because Readium resolves a decoration the same way
    // in both layouts.
    //
    // Readium gates tap dispatch per group: without registering a group as activable, taps on
    // its decorations fall through to didTapAt as ordinary BodyTap events, toggling the chrome
    // instead of opening the actions sheet. Must be called before openEpub so the bridge stores
    // them and re-registers on every new navigator open.
    LaunchedEffect(navigator) {
        ReaderDecorationGroups.activable.forEach { group ->
            navigator.observeDecorationGroup(group)
        }
    }
    // A tap on a rendered decoration opens the actions sheet on that annotation. Readium reports
    // the decoration id, which is the annotation id — except for an emphasis layer, whose id
    // carries a `#<style>` suffix because one row can paint two decorations. Android strips a
    // `#segN` suffix at the same seam (`annotationIdOf`) for the same reason.
    LaunchedEffect(navigator) {
        navigator.decorationActivations.collect { activation ->
            annotationsPanelOpen = false
            decorationTapRect = activation.rect
            val id = activation.id.substringBefore('#')
            val anchorRect = activation.rect?.toAnchorRect() ?: AnchorRect.Zero
            if (activation.group == NOTE_GLYPH_DECORATION_GROUP) {
                annotationSession.openNoteReader(id, anchorRect)
            } else {
                annotationSession.openHighlightActions(id, anchorRect)
            }
        }
    }

    // A tap on the body dismisses the actions sheet and toggles chrome. Readium's decorator
    // consumes a tap that landed on a decoration before it ever becomes a body tap, so this
    // cannot race with the collector above and close the sheet it just opened.
    LaunchedEffect(navigator) {
        navigator.eventFlow.collect { event ->
            when (event) {
                is NavigatorEvent.BodyTap -> {
                    // Compose overlay taps (e.g. CornerBookmarkIndicator) leak through the
                    // UIKitViewController to Readium, which fires BodyTap. The overlay's onClick
                    // calls suppressNextBodyTap() synchronously; by the time this coroutine resumes,
                    // that call has already happened, so the counter is non-zero and we discard.
                    if (navigator.consumeSuppressedBodyTap()) return@collect
                    val annotationSheetWasOpen = annotationSession.highlightToEdit.value != null || navigator.selectionFlow.value != null
                    annotationSession.dismissHighlightActions()
                    pendingStyles = emptySet()
                    // Tapping away from an open annotation sheet only dismisses it; it must not
                    // also flip chrome visibility (mirrors Android's highlightPopupDismissedAtNs guard).
                    if (!annotationSheetWasOpen) immersiveState.toggle()
                }
                is NavigatorEvent.Footnote -> {
                    footnotePopupState = FootnotePopupState(event.content)
                }
                is NavigatorEvent.InternalLink -> {
                    returnToPositionTarget = event.originLocatorJson
                }
                else -> Unit
            }
        }
    }

    // Track the current spine-item href so the TOC can highlight the active entry.
    LaunchedEffect(navigator) {
        navigator.positionFlow.collect { position -> locatorHref = position.href }
    }

    // In Highlights mode: persist the current chapter as the resume position so reopening the
    // same book returns to the chapter the user last read (mirrors Android's ViewModel observer).
    if (source == ReaderSource.Highlights) {
        LaunchedEffect(navigator) {
            navigator.positionFlow.collect { position ->
                val chapters = highlightsRenderedChaptersRef.value
                if (chapters.isEmpty()) return@collect
                val annotationId = highlightsResumeAnnotationIdForHref(chapters, position.href)
                    ?: return@collect
                highlightsResumeStore.setLastHighlightId(item.sourceId, item.id, annotationId)
            }
        }
    }

    // Enter immersive mode when the user begins dragging — mirrors Android's onScrollStart →
    // ImmersiveModeState.dismissOverlay() which fires at gesture-start, not at scroll-end.
    // Wait for the first page-load so Readium's initial position-restore does not hide chrome
    // before the reader has even finished rendering.
    LaunchedEffect(navigator) {
        navigator.pageLoadEvents.first()
        navigator.scrollStartEvents.collect {
            if (orientationRef.value != ReaderOrientation.Horizontal) {
                immersiveState.dismissOverlay()
            }
        }
    }

    DisposableEffect(immersiveState) {
        onDispose { immersiveState.show() }
    }
    LaunchedEffect(readaloudPlayback.isPlaying) {
        if (readaloudPlayback.isPlaying) immersiveState.hide()
    }

    // Search results painted in the page, not just listed. `searchMark` had no producer on iOS
    // even though the Swift bridge already knew the type. `searchResultIndex` tracks which
    // result is current so the page highlights one match at a time (same as Android).
    LaunchedEffect(searchResults, searchOpen, searchResultIndex) {
        if (!searchOpen || searchResults.isEmpty()) {
            navigator.applyDecorations(ReaderDecorationGroups.search, emptyList())
            return@LaunchedEffect
        }
        navigator.applyDecorations(
            ReaderDecorationGroups.search,
            searchResults.mapIndexed { index, match ->
                NavigatorDecoration.SearchMark(
                    id = "search_$index",
                    locatorJson = match.locatorJson,
                    isCurrent = index == searchResultIndex,
                )
            },
        )
    }

    // Navigation to the current result is driven by the shared SearchController's navigation events
    // (on first hit and each prev/next), the same path Android's EpubReaderScreen collects.
    LaunchedEffect(searchController) {
        searchController.searchNavigationEvents.collect { locatorJson ->
            goTo(NavigatorNavigationTarget.ToLocatorJson(locatorJson))
        }
    }

    // The chapter map. Android derives these six values from six StateFlows on its reader
    // ViewModel; iOS has none, so it assembles them with the same shared arithmetic
    // (`chapterMapUiState`) off the navigator's position flow. Recomputed on every position
    // because that is the only thing that moves the cursor.
    LaunchedEffect(tocEntries, spine, item.id) {
        if (tocEntries.isEmpty()) return@LaunchedEffect
        combine(
            navigator.positionFlow,
            readingSpeedStore.speedSecPerPosition,
        ) { position, speed -> position to speed }.collect { (position, speed) ->
            chapterMap = chapterMapUiState(
                tocEntries = tocEntries,
                bookTitle = item.title,
                spineHrefs = spine.hrefs,
                positionCounts = spine.positionCounts,
                currentHref = position.href,
                chapterProgression = position.progression,
                totalProgression = position.totalProgression,
                speedSecPerPosition = speed,
            )
        }
    }

    // Local persistence policy is the shared PositionSaveCoordinator, the same one Android's
    // PositionOrchestrator drives: the locator on every change (hot path), the readingProgress
    // float once on close (cold path). iOS previously wrote both in onDispose only, so a
    // force-quit or a crash mid-book lost the whole session — and writing the locator on close
    // risks clobbering a freshly adopted server position (#528).
    val positionSaver = remember(item.id) {
        PositionSaveCoordinator<NavigatorPosition>(
            updateProgress = { progress -> updateReadingProgress(item.sourceId, item.id, progress) },
            savePosition = { position -> positionStore.save(item.sourceId, item.id, position.locatorJson) },
        )
    }

    // Both platforms route every navigator position through the shared PositionOrchestrator
    // (#1488): it owns the canonical position stream, gates the initial restore emission out of the
    // hot-path save, and serialises saves against sync-cycle reads. Android converts its Readium
    // Locator at the ViewModel boundary; iOS already speaks NavigatorPosition and feeds the flow in
    // directly. Built on the survivable [sessionCoordinatorScope] so in-flight saves outlive teardown.
    val positionOrchestrator = remember(item.id) { PositionOrchestrator(sessionCoordinatorScope) }

    LaunchedEffect(item.id) {
        if (source == ReaderSource.Highlights) return@LaunchedEffect
        positionOrchestrator.bindBook(
            itemId = item.id,
            sourceId = item.sourceId,
            positionSaveCoordinator = positionSaver,
            readingPositionStore = positionStore,
            spinePositionCounts = snapshotFlow { spineRef.value.hrefs to spineRef.value.positionCounts }
                .stateIn(this, SharingStarted.Eagerly, emptyList<String>() to emptyList()),
        )
        observeReaderPositions(
            positions = navigator.positionFlow,
            orchestrator = positionOrchestrator,
            spineCounts = { spineRef.value.hrefs to spineRef.value.positionCounts },
            lazyShape = { if (lazyFetcher != null) lazyShape else null },
            prefetchNext = { index -> lazyFetcher?.prefetchNext(index) },
        )
    }

    // 30s progress-sync heartbeat + reading-speed session — now driven by ReadingSessionCoordinator.
    // Restarts when localPath becomes non-null (i.e. when the book finishes opening).
    LaunchedEffect(localPath) {
        if (localPath == null || source == ReaderSource.Highlights) return@LaunchedEffect
        val initialPosition = navigator.snapshotPosition()
        speedSession.onResumed(initialTotalProgression = initialPosition?.totalProgression)
        sessionCoordinator.onResumed(onTick = {
            val pos = navigator.snapshotPosition() ?: return@onResumed
            val progress = com.riffle.core.domain.finishAwareEbookProgress(
                totalProgression = pos.totalProgression,
                progression = pos.progression,
                positionCounts = spineRef.value.positionCounts,
            )
            val result = sessionRepository.runSyncCycle(
                item.id,
                SessionPayload(ebookLocation = pos.locatorJson, ebookProgress = progress),
                item.sourceId,
            )
            if (result is com.riffle.core.models.ProgressSyncCycleResult.SyncFailed) {
                if (!lastSyncFailed[0]) messages.show(syncErrorText)
                lastSyncFailed[0] = true
            } else {
                lastSyncFailed[0] = false
            }
        })
    }

    // Annotation decorations: apply highlights, bookmarks, note glyphs, emphasis and figure borders
    // to the navigator whenever annotations change or a page loads. Replaces the defunct
    // AnnotationDecorationCoordinator — the shared AnnotationSession now drives observation and the
    // three preference stores, so decoration-application is the only iOS-specific concern left.
    val lastEmphasisById = remember(navigator) { mutableMapOf<String, Set<EmphasisStyle>>() }
    LaunchedEffect(navigator) {
        combine(
            annotationSession.annotations,
            annotationSession.emphasisPool,
            navigator.pageLoadEvents.onStart { emit(NavigatorPageLoad(0)) },
        ) { annotations, emphasis, _ -> annotations to emphasis }
            .collect { (annotations, emphasis) ->
                applyAnnotationDecorations(navigator, annotations, emphasis, lastEmphasisById)
            }
    }

    // ---- Auto-scroll -------------------------------------------------------------------------
    // One controller per open book (Android's is a process singleton bound in Koin, which is why
    // its FormattingSession has to defensively Stop on bind; scoping it to the composition makes
    // that unnecessary here). The ticker, the WPM→px/s conversion and the state machine are all
    // the shared ones — only the thing that consumes the pixel deltas is platform-specific.
    val autoScroll = remember(item.id) { AutoScrollController(dispatchers) }
    val autoScrollState by autoScroll.state.collectAsState()

    LaunchedEffect(autoScroll, resolvedPrefs?.autoScrollWpm) {
        resolvedPrefs?.let { autoScroll.setDefaultSpeed(AutoScrollSpeed.of(it.autoScrollWpm)) }
    }
    LaunchedEffect(autoScroll) {
        // A supplier rather than a value: the pace has to follow a font-size change or a rotation
        // without restarting the session, exactly as Android's FormattingSession wires it.
        autoScroll.setLayoutContext {
            val prefs = resolvedPrefs ?: FormattingPreferences()
            layoutContextFor(prefs, viewportWidthPx, density)
        }
    }
    LaunchedEffect(autoScroll, item.id) {
        autoScroll.scrollDeltas.collect { px ->
            // `false` means the document did not move — the bottom of the resource.
            //
            // What that means depends on the mode, which is the shared [autoScrollStallAction]
            // decision. Vertical stops, because the chapter end is a wall there — the same thing
            // Android's Vertical does. Continuous crosses into the next resource and keeps
            // scrolling, which Android gets for free because its Continuous view has no resource
            // boundary at all. Collapsing the two (which is what this did) stopped hands-free
            // reading dead at every chapter end.
            if (navigator.scrollByPx(px)) return@collect
            val position = navigator.snapshotPosition()
            val index = position?.let { spineIndexOfHref(spineRef.value.hrefs, it.href) } ?: -1
            val action = autoScrollStallAction(
                orientation = orientationRef.value,
                canGoForward = index in 0 until spineRef.value.hrefs.size - 1,
            )
            when (action) {
                AutoScrollStall.AdvanceResource -> navigator.pageBy(NavigatorPageDirection.Forward)
                AutoScrollStall.EndOfBook -> autoScroll.dispatch(AutoScrollEvent.ReachedEndOfBook)
            }
        }
    }
    DisposableEffect(autoScroll) {
        onDispose { autoScroll.release() }
    }
    // Device lock backgrounds the app, so this also covers screen-off. Mirrors Android's lifecycle.
    DisposableEffect(autoScroll) {
        val center = NSNotificationCenter.defaultCenter
        val background = center.addObserverForName(
            name = UIApplicationDidEnterBackgroundNotification,
            `object` = null,
            queue = NSOperationQueue.mainQueue,
        ) { _ -> autoScroll.pauseIfRunning(PauseCause.AppBackgrounded) }
        val foreground = center.addObserverForName(
            name = UIApplicationWillEnterForegroundNotification,
            `object` = null,
            queue = NSOperationQueue.mainQueue,
        ) { _ -> autoScroll.resumeIfPausedBy(PauseCause.AppBackgrounded) }
        onDispose {
            center.removeObserver(background)
            center.removeObserver(foreground)
        }
    }

    // ---- Cadence -----------------------------------------------------------------------------
    // Sentence-at-a-time hands-free reading (issue #403 / ADR 0047). Everything above the
    // JavaScript seam is shared: `CadenceSession` accumulates the tokenised sentences, rebinds
    // the `DomSentenceSource` and resolves the start position; `CadenceDomScript` tokenises the
    // DOM and probes the page top; `ColumnSnap` does the paginated column arithmetic;
    // `NarratedColumnProgression` decides when a sentence that wraps a column needs a page turn.
    // Only running the scripts and painting the decoration is iOS's.
    //
    // Works in all three reading modes. Paginated gets the full treatment — start-of-sentence
    // column snap plus the intra-sentence turn when a sentence wraps. Vertical and Continuous
    // both map to Readium's scroll mode (`epubScrollMode`), where `ColumnSnap`'s JS answers
    // "scroll" and the measure returns an empty list: there is no column grid, the decoration
    // scroll-into-view Readium performs is the whole follow, and that is exactly what Android's
    // Vertical/Continuous do too.
    val cadenceController = remember(item.id) { CadenceController(dispatchers) }
    // `persistWpm` is why a HUD nudge survives the reader, the same contract Android's
    // FormattingSession gives Auto-Scroll. The pace is a per-book override so it never leaks across
    // books, mirroring the per-book settings save in this same screen.
    val cadence = remember(cadenceController) {
        CadenceSession(
            controller = cadenceController,
            scope = scope,
            logger = logger,
            persistWpm = { wpm ->
                scope.launch {
                    nudgeAndPersistPace(
                        bookFormattingPreferencesStore,
                        item.sourceId,
                        item.id,
                        screenDimensionBucket,
                        bookOverrides,
                        wpm,
                    ) { o, w -> o.copy(cadenceWpm = w) }
                        ?.let { bookOverrides = it }
                }
            },
        )
    }
    val cadenceState by cadence.state.collectAsState()
    // The WebView `Intl.Segmenter` gate. Cadence has no fallback tokeniser, so a false answer
    // hides the toggle here AND is persisted so the Settings drill-in (reachable with no book
    // open) hides its row too.
    var cadenceSupported by remember(item.id) { mutableStateOf(true) }

    // Pause Auto-Scroll and Cadence while any reader panel is open (TOC / Formatting / Search /
    // Annotations); resume on close. Mirrors Android's setAutoScrollPaused(paused, cause) logic
    // (ADR 0053). Scoped resume: only dispatch Resume when the current pause cause is PanelOpen
    // so a user-initiated UserPausedPill stop is never un-parked by a panel close.
    LaunchedEffect(annotationsPanelOpen, settingsOpen, searchOpen, tocOpen) {
        val anyOpen = annotationsPanelOpen || settingsOpen || searchOpen || tocOpen
        if (anyOpen) {
            autoScroll.pauseFor(PauseCause.PanelOpen)
            cadence.pauseFor(CadencePauseCause.PanelOpen)
        } else {
            autoScroll.resumeIfPausedBy(PauseCause.PanelOpen)
            cadence.resumeIfPaused()
        }
    }

    LaunchedEffect(cadence) {
        // Defect fixed here and on Android in the same change: `cadenceWpm` never reached a
        // running session, so Cadence always ticked at AutoScrollSpeed.Default.
        cadence.bindDefaultSpeed(
            snapshotFlow { resolvedPrefs?.cadenceWpm ?: FormattingPreferences().cadenceWpm }.distinctUntilChanged(),
        )
    }

    // Per-chapter DOM tokenisation. Re-runs on every page-load event because Readium reports one
    // per resource and again after a reflow; the script is idempotent (it re-reads the spans it
    // already injected) so a repeat is cheap and keeps the merged map correct after a backward
    // turn. Seeded with onStart so the chapter the book opened on is tokenised without waiting
    // for the reader to turn a page.
    LaunchedEffect(cadence, localPath, resolvedPrefs?.showCadence) {
        if (localPath == null || resolvedPrefs?.showCadence != true) return@LaunchedEffect
        navigator.pageLoadEvents.onStart { emit(NavigatorPageLoad(0)) }.collect {
            navigator.cadenceFeatureDetect()?.let { supported ->
                cadenceSupported = supported
                formattingPreferencesStore.setCadencePlatformSupported(supported)
                if (!supported) return@collect
            }
            val href = navigator.snapshotPosition()?.href ?: return@collect
            // null locale: Readium-Swift's metadata language is not surfaced at the navigator
            // bridge, and the shared script falls back to the rendered document's own
            // xml:lang/lang, which is where an EPUB declares it anyway.
            when (val parsed = navigator.cadenceTokeniseChapter(href, localeTag = null)) {
                is CadenceInjector.Result.Ready ->
                    cadence.onChapterTokenised(parsed.quotes, parsed.chapterHrefs)
                CadenceInjector.Result.Unsupported -> Unit
            }
        }
    }

    // Figure-tap: inject the tap-interceptor script on every page load and collect the resulting
    // payloads to show the zoom overlay. The shim that wires `window.RiffleFigureBridge` to
    // `window.webkit.messageHandlers.*` is already injected by the Readium setupUserScripts
    // delegate; this installs the per-page click listener on top of it.
    LaunchedEffect(navigator, localPath) {
        if (localPath == null) return@LaunchedEffect
        navigator.pageLoadEvents.onStart { emit(NavigatorPageLoad(0)) }.collect {
            navigator.injectFigureTapScript()
            navigator.injectDiagramBackingScript()
        }
    }

    // Paginated layout lock: prevent hostile publisher CSS (e.g. O'Reilly EPUB3 `height: auto
    // !important`) from collapsing Readium's column grid and allowing vertical scrolling. The
    // injected CSS is gated on `:root:not([style*="readium-scroll-on"])` so it is a no-op in
    // scroll/continuous mode. Mirrors Android's PaginatedLayoutLock RendererCapability.
    LaunchedEffect(navigator, localPath) {
        if (localPath == null) return@LaunchedEffect
        navigator.pageLoadEvents.onStart { emit(NavigatorPageLoad(0)) }.collect {
            navigator.injectPaginatedLayoutLockScript()
        }
    }
    // Table fit: force publisher fixed-pixel-width tables to reflow within the page so they
    // don't overflow horizontally. Applies in all three reading modes (paginated, vertical,
    // continuous). Mirrors Android's TableFit RendererCapability.
    LaunchedEffect(navigator, localPath) {
        if (localPath == null) return@LaunchedEffect
        navigator.pageLoadEvents.onStart { emit(NavigatorPageLoad(0)) }.collect {
            navigator.injectTableFitScript()
        }
    }
    // Typography overrides: force user-controlled properties (justify, line-height, font-family)
    // to win against hostile publisher stylesheets. Readium's own after.css uses
    // `text-align: inherit !important` with high specificity (0,2,4), which means a publisher
    // rule setting text-align on a div ancestor of `p` beats Readium even when the user has
    // chosen justify. The injected CSS uses triple [style*="--USER__textAlign"] repetition to
    // reach (0,3,2) — same gate as Android's DefaultRendererBridge and ContinuousStyleInjector.
    LaunchedEffect(navigator, localPath) {
        if (localPath == null) return@LaunchedEffect
        navigator.pageLoadEvents.onStart { emit(NavigatorPageLoad(0)) }.collect {
            navigator.injectTypographyOverrideScript()
        }
    }
    LaunchedEffect(navigator) {
        navigator.figureTapPayloads.collect { payload ->
            figureZoomState = FigureTapMessageParser.parse(payload)
        }
    }
    LaunchedEffect(navigator, item.sourceId, item.id) {
        navigator.figureLongPressPayloads.collect { payload ->
            val p = runCatching { FigureLongPressMessageParser.parse(payload) }.getOrNull() ?: return@collect
            val existing = annotationStore.findImageAnnotationForFigure(
                sourceId = item.sourceId,
                itemId = item.id,
                chapterHref = navigator.snapshotPosition()?.href ?: return@collect,
                imageHref = p.href,
                imageSvg = p.svg,
            )
            if (existing != null) {
                annotationSession.openHighlightActions(existing.id)
            } else {
                val position = navigator.snapshotPosition() ?: return@collect
                val href = position.href
                val spineIndex = spineIndexOfHref(spineRef.value.hrefs, href).coerceAtLeast(0)
                val created = annotationStore.createImageAnnotation(
                    sourceId = item.sourceId,
                    itemId = item.id,
                    cfi = position.locatorJson,
                    textSnippet = p.caption,
                    chapterHref = href,
                    spineIndex = spineIndex,
                    progression = position.progression.toDouble(),
                    imageHref = p.href,
                    imageSvg = p.svg,
                    imageBytes = p.imageBytes,
                )
                annotationSession.openHighlightActions(created.id)
            }
        }
    }
    // Accent-bar tap in Highlights mode: open the actions sheet for the tapped annotation.
    // The synthetic EPUB's chapter HTML contains `<span class="riffle-hl-tap">` elements that
    // navigate to riffle://annotation-tap/<id>. Readium classifies these as external URLs and
    // the Swift bridge fires riffleUrls instead of opening Safari.
    LaunchedEffect(navigator, source) {
        if (source != ReaderSource.Highlights) return@LaunchedEffect
        navigator.riffleUrls.collect { url ->
            parseAnnotationTapUrl(url)?.let { id -> annotationSession.openHighlightActions(id) }
        }
    }
    LaunchedEffect(navigator) {
        navigator.publicationOpenErrors.collect { _ ->
            if (loadError == null) loadError = couldNotDownloadBook
        }
    }

    // Paint the current sentence and keep it on screen. One decoration group of its own so it
    // replaces atomically and never fights the annotation highlights.
    LaunchedEffect(cadence, navigator) {
        var followedRef: String? = null
        combine(cadence.currentFragment, cadence.quotes) { ref, quotes -> ref to quotes }
            .collect { (ref, quotes) ->
                if (ref == null) {
                    navigator.applyDecorations(DECORATION_GROUP_CADENCE, emptyList())
                    followedRef = null
                    return@collect
                }
                navigator.applyDecorations(
                    DECORATION_GROUP_CADENCE,
                    listOf(
                        cadenceDecoration(
                            fragmentRef = ref,
                            quote = quotes[ref],
                            color = (resolvedPrefs ?: FormattingPreferences()).cadenceHighlightColor,
                        ),
                    ),
                )
                // Follow only when the SENTENCE changes. This flow also re-emits when a new
                // chapter is tokenised (the quote map grows), and re-snapping then would yank a
                // reader who had just paged ahead back to the highlight.
                if (ref == followedRef) return@collect
                followedRef = ref
                // "absent" means the sentence is in another resource — the ticker crossed a
                // chapter boundary before the navigator did — so navigate to its chapter.
                val spanId = ref.substringAfter('#', "")
                if (spanId.isNotEmpty() &&
                    navigator.followCadenceSpan(spanId) == NavigatorFollowResult.OffPage
                ) {
                    goTo(NavigatorNavigationTarget.ToHref(ref.substringBefore('#')))
                }
            }
    }
    // Colour-change re-paint: when the user changes cadenceHighlightColor in Settings and
    // returns to the reader, re-apply the current sentence decoration with the new colour.
    // This is a separate effect (not keyed into the main follow LaunchedEffect above) so that
    // a colour change does NOT reset followedRef — resetting it would cause a spurious goTo
    // call for the already-visible sentence the next time combine emits.
    LaunchedEffect(cadence, navigator, resolvedPrefs?.cadenceHighlightColor) {
        val ref = cadence.currentFragment.value ?: return@LaunchedEffect
        val quotes = cadence.quotes.value
        navigator.applyDecorations(
            DECORATION_GROUP_CADENCE,
            listOf(
                cadenceDecoration(
                    fragmentRef = ref,
                    quote = quotes[ref],
                    color = (resolvedPrefs ?: FormattingPreferences()).cadenceHighlightColor,
                ),
            ),
        )
    }

    // Intra-sentence page follow (paginated only): a sentence that wraps a column boundary leaves
    // its tail on the next page while the highlight is still on it. The ticker's per-sentence
    // dwell fraction maps onto the sentence's measured column layout, and the page turns at the
    // estimated crossing — the same `NarratedColumnProgression` Android drives from audio timing.
    val cadenceColumns = remember(item.id) { NarratedColumnProgression() }
    LaunchedEffect(cadence, navigator) {
        var measuredRef: String? = null
        combine(cadence.currentFragment, cadence.currentProgress) { ref, p -> ref to p }
            .collect { (ref, progress) ->
                if (ref == null || progress == null) {
                    cadenceColumns.reset()
                    measuredRef = null
                    return@collect
                }
                val spanId = ref.substringAfter('#', "")
                if (spanId.isEmpty()) return@collect
                if (ref != measuredRef) {
                    // Empty in scroll mode (Vertical/Continuous) — the progression then never
                    // advances, which is the right answer for a document with no column grid.
                    cadenceColumns.onSentence(navigator.measureCadenceColumns(spanId))
                    measuredRef = ref
                }
                cadenceColumns.advance(progress)?.let { navigator.snapCadenceColumn(spanId, it) }
            }
    }

    // End-of-chapter auto-advance. The session's state stays Running across the turn, so the next
    // chapter's tokenisation rebinds the source and the ticker carries on with no user tap.
    LaunchedEffect(cadence, navigator) {
        cadence.endOfChapterEvents.collect { navigator.pageBy(NavigatorPageDirection.Forward) }
    }

    // Readaloud sentence highlight. Mirrors the cadence decoration effect above: the group replaces
    // atomically so it never fights annotation highlights, and we follow only when the SENTENCE
    // changes — quote-map growth (new chapter tokenised) re-emits without yanking the user.
    LaunchedEffect(readaloudSession, navigator) {
        var followedRef: String? = null
        combine(
            readaloudSession.activeFragmentRef,
            readaloudSession.sentenceQuotes,
            readaloudSession.readaloudHighlightColor,
        ) { ref, quotes, color -> Triple(ref, quotes, color) }
            .collect { (ref, quotes, color) ->
                if (ref == null) {
                    navigator.applyDecorations(DECORATION_GROUP_READALOUD, emptyList())
                    followedRef = null
                    return@collect
                }
                navigator.applyDecorations(
                    DECORATION_GROUP_READALOUD,
                    listOf(readaloudDecoration(fragmentRef = ref, quote = quotes[ref], color = color)),
                )
                if (ref == followedRef) return@collect
                followedRef = ref
                val quote = quotes[ref]
                if (quote != null &&
                    navigator.followReadaloudSentence(quote.highlight) == NavigatorFollowResult.OffPage
                ) {
                    goTo(NavigatorNavigationTarget.ToHref(ref.substringBefore('#')))
                }
            }
    }
    // Clear readaloud decoration when session closes so no stale highlight lingers.
    LaunchedEffect(readaloudSession, navigator) {
        readaloudSession.readaloudOpen.collect { open ->
            if (!open) navigator.applyDecorations(DECORATION_GROUP_READALOUD, emptyList())
        }
    }
    // Intra-sentence column follow for readaloud in paginated mode: when a narrated sentence spans
    // more than one column, turn the page as narration crosses the column boundary. Mirrors Android's
    // EpubReaderScreen.kt:2475–2503 using the same NarratedColumnProgression + measureReadaloudColumns.
    // Empty in scroll mode (Vertical/Continuous) — the progression never advances, which is correct.
    val readaloudColumns = remember(item.id) { NarratedColumnProgression() }
    LaunchedEffect(readaloudSession, navigator) {
        var measuredRef: String? = null
        readaloudSession.narrationProgress.collect { progress ->
            if (progress == null) {
                readaloudColumns.reset()
                measuredRef = null
                return@collect
            }
            val ref = progress.fragmentRef
            val sid = ref.substringAfter('#', "")
            val quotes = readaloudSession.sentenceQuotes.value
            val quote = quotes[ref] ?: quotes[sid] ?: return@collect
            if (ref != measuredRef) {
                readaloudColumns.onSentence(navigator.measureReadaloudColumns(quote.highlight))
                measuredRef = ref
            }
            readaloudColumns.advance(progress.fraction)?.let { column ->
                navigator.snapReadaloudColumn(quote.highlight, column)
            }
        }
    }
    // Handoff from audiobook player: open readaloud at the given global second once the reader
    // is ready (navigator non-null). Fires exactly once per screen open.
    if (startReadaloudAtSec >= 0.0) {
        LaunchedEffect(readaloudSession) {
            readaloudSession.startReadaloudAtSecond(startReadaloudAtSec)
        }
    }

    DisposableEffect(cadenceController) {
        onDispose {
            cadence.reset()
            cadenceController.release()
        }
    }

    DisposableEffect(item.id) {
        onDispose {
            annotationSession.onBookClosed()
            val position = navigator.snapshotPosition()
            if (position != null && source != ReaderSource.Highlights) {
                val totalPositions = spineRef.value.positionCounts.sum().toFloat()
                // Cancel the heartbeat and flush reading-speed data on the survivable scope.
                sessionCoordinator.onClosed()
                speedSession.onClosed(
                    currentTotalProgression = position.totalProgression,
                    totalPositions = totalPositions,
                )
                // rememberCoroutineScope is cancelled during composition teardown; use an
                // independent scope so the position write and sync survive past onDispose.
                CoroutineScope(SupervisorJob()).launch {
                    runCatching {
                        // Flush the final locator durably. The hot-path save runs through the
                        // PositionOrchestrator on [sessionCoordinatorScope], which is cancelled on
                        // teardown — a scroll landing just before close could otherwise lose its
                        // save. Re-persisting the snapshot here (mirrors Android's progressFlushScope)
                        // guarantees the on-disk position matches what the user last saw (#1488).
                        positionStore.save(item.sourceId, item.id, position.locatorJson)
                        // On close we also persist the progress float, per PositionSaveCoordinator's
                        // contract (the hot path never writes it).
                        // finishAwareEbookProgress clamps to 1.0 when on the last page: Readium
                        // never emits totalProgression=1 in paginated/vertical mode because
                        // positions mark page starts ((N-1)/N for the last of N pages), so without
                        // the clamp a completed book syncs as 99% rather than 100%.
                        val closeProgress = com.riffle.core.domain.finishAwareEbookProgress(
                            totalProgression = position.totalProgression,
                            progression = position.progression,
                            positionCounts = spineRef.value.positionCounts,
                        )
                        positionSaver.onClose(closeProgress)
                        val payload = SessionPayload(
                            ebookLocation = position.locatorJson,
                            ebookProgress = closeProgress,
                        )
                        val closeResult = sessionRepository.runSyncCycle(item.id, payload, item.sourceId)
                        if (closeResult is com.riffle.core.models.ProgressSyncCycleResult.SyncFailed) {
                            if (!lastSyncFailed[0]) messages.show(syncErrorText)
                            lastSyncFailed[0] = true
                        } else {
                            lastSyncFailed[0] = false
                        }
                    }
                }
            }
            sessionCoordinatorScope.cancel()
            navigator.close()
            lazyFetcher?.dispose()
            lazyFetcher = null
        }
    }

    Box(Modifier.fillMaxSize().onSizeChanged { viewportWidthPx = it.width }) {
        when {
            loadError != null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = loadError ?: errorText,
                    modifier = Modifier.testTag(TestTags.READER_ERROR_STATE),
                )
            }
            localPath == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                ReaderLoadingIndicator(preparation = bookPreparation?.let { it.done to it.total })
            }
            else -> UIKitViewController(
                factory = { bridge.viewController() },
                modifier = Modifier.fillMaxSize().testTag(TestTags.READER_READY),
                update = {},
            )
        }

        // Masks the load/snap transition during a cross-resource jump. Drawn above the reader; the
        // page colour makes it read as a brief blank rather than a flash of the wrong page (U-19).
        if (navigating) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background((resolvedPrefs ?: FormattingPreferences()).theme.readerPalette.background)
                    .testTag(TestTags.READER_NAV_COVER),
            )
        }

        // Figure zoom overlay — fullscreen, above all reader layers including chrome. Shared
        // gesture logic lives in FigureZoomOverlay (reader-ui); iOS-specific image/SVG rendering
        // is injected via the imageContent/svgContent lambdas.
        FigureZoomOverlay(
            state = figureZoomState,
            onDismiss = { figureZoomState = null },
            modifier = Modifier.fillMaxSize(),
            theme = (resolvedPrefs ?: FormattingPreferences()).theme,
            imageContent = { href, imgModifier -> IosEpubFigureImage(href, navigator, imgModifier) },
            svgContent = { svgMarkup, imgModifier -> IosEpubSvgView(svgMarkup, imgModifier) },
        )

        // Pull-to-navigate chip — Vertical mode only. Slides in from the boundary edge being pulled.
        if (localPath != null) {
            AnimatedVisibility(
                visible = pullActive,
                enter = slideInVertically(initialOffsetY = { if (pullForward) it else -it }) + fadeIn(),
                exit = slideOutVertically(targetOffsetY = { if (pullForward) it else -it }) + fadeOut(),
                modifier = Modifier
                    .align(if (pullForward) Alignment.BottomCenter else Alignment.TopCenter)
                    .padding(
                        bottom = if (pullForward) 56.dp else 0.dp,
                        top = if (pullForward) 0.dp else 56.dp,
                    ),
            ) {
                PullChip(forward = pullForward, progress = pullProgress)
            }
        }

        // The corner bookmark ribbon — placed before the top bar so it sits below the bar in
        // z-order and the top-bar buttons (formatting, TOC, etc.) receive taps first when chrome
        // is visible. Pinned flush to the top edge; no systemBarsPadding — matching Android, where
        // the ribbon starts at y=0 of the reader Box.
        if (localPath != null) {
            CornerBookmarkIndicator(
                isBookmarked = isCurrentPageBookmarked,
                isVisible = source != ReaderSource.Highlights,
                onToggle = {
                    if (source != ReaderSource.Highlights) {
                        // The Compose tap also leaks to the Readium UIKit view underneath;
                        // suppress the resulting BodyTap so it doesn't toggle chrome.
                        navigator.suppressNextBodyTap()
                        scope.launch {
                            toggleBookmark(
                                navigator = navigator,
                                annotationStore = annotationStore,
                                bookmarksController = bookmarksController,
                                sourceId = item.sourceId,
                                itemId = item.id,
                                spineRef = spineRef,
                                tocEntriesRef = tocEntriesRef,
                            )
                        }
                    }
                },
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(end = 12.dp)
                    .testTag(TestTags.READER_BOOKMARK),
            )
        }

        // Shared M3 top bar (slides in/out with chromeVisible).
        // Auto-scroll and cadence toggles are extra actions injected by the host.
        val prefsForChrome = resolvedPrefs
        ReaderTopBar(
            visible = !isImmersive && !searchOpen,
            title = item.title,
            isReady = localPath != null,
            onBack = onBack,
            // Mutual exclusion matches Android's VM exactly (U-35): opening the TOC closes the
            // annotations panel and vice-versa; search is independent and neither opens nor closes
            // the other two. iOS previously also coupled search into the exclusion.
            onSearch = { searchController.openSearch() },
            onToc = { tocOpen = !tocOpen; annotationsPanelOpen = false },
            onAnnotations = { annotationsPanelOpen = !annotationsPanelOpen; tocOpen = false },
            onFormat = { settingsOpen = true },
            extraActions = {
                if (prefsForChrome != null &&
                    shouldShowAutoScrollToggle(
                        prefsForChrome.showAutoScroll,
                        prefsForChrome.effectiveOrientation(isLandscape),
                    )
                ) {
                    AutoScrollToggleIcon(
                        isRunning = autoScrollState is AutoScrollState.Running,
                        modifier = Modifier.testTag(TestTags.READER_AUTOSCROLL),
                        onClick = {
                            if (autoScrollState is AutoScrollState.Running) {
                                autoScroll.dispatch(AutoScrollEvent.Stop)
                            } else {
                                runArbiterOnStart(
                                    starting = Feature.AutoScroll,
                                    cadence = cadenceState,
                                    autoScroll = autoScrollState,
                                    readaloudPlaying = readaloudPlayback.isPlaying,
                                    stopAutoScroll = { autoScroll.dispatch(AutoScrollEvent.Stop) },
                                    stopCadence = { cadence.stop() },
                                    pauseReadaloud = readaloudSession::pause,
                                )
                                autoScroll.dispatch(AutoScrollEvent.Start)
                            }
                        },
                    )
                }
                if (prefsForChrome != null && prefsForChrome.showCadence && cadenceSupported) {
                    val cadenceRunning = cadenceState is CadenceState.Running
                    CadenceToggleIcon(
                        isRunning = cadenceRunning,
                        modifier = Modifier.testTag(TestTags.READER_CADENCE),
                        onClick = {
                            if (cadenceRunning) {
                                cadence.stop()
                            } else {
                                runArbiterOnStart(
                                    starting = Feature.Cadence,
                                    cadence = cadenceState,
                                    autoScroll = autoScrollState,
                                    readaloudPlaying = readaloudPlayback.isPlaying,
                                    stopAutoScroll = { autoScroll.dispatch(AutoScrollEvent.Stop) },
                                    stopCadence = { cadence.stop() },
                                    pauseReadaloud = readaloudSession::pause,
                                )
                                scope.launch { startCadenceFromCurrentPage(navigator, cadence) }
                            }
                        },
                    )
                }
                if (readaloudVisible && source != ReaderSource.Highlights) {
                    IconButton(
                        onClick = {
                            if (!readaloudOpen) readaloudSession.openReadaloud()
                        },
                        enabled = readaloudAvailable,
                        modifier = Modifier.testTag(TestTags.READER_READALOUD),
                    ) {
                        Icon(
                            imageVector = RiffleIcons.Readaloud,
                            contentDescription = stringResource(DsRes.string.ui_readaloud),
                        )
                    }
                }
                // Share-as-PDF: matches Android order (AutoScroll → Cadence → Readaloud → Share).
                if (shouldShowShareHighlights(source)) {
                    var isPdfExporting by remember { mutableStateOf(false) }
                    ShareHighlightsAction(
                        isExporting = isPdfExporting,
                        contentDescription = null,
                        onShare = {
                            isPdfExporting = true
                            val chapters = buildChapterElisionsFromAnnotations(highlightsAnnotations)
                            // Use the data-URIs cached at open time so figures appear in the PDF.
                            val bookBodyFont = highlightsAnnotations
                                .mapNotNull { it.originFontFamily?.ifBlank { null } }
                                .groupingBy { it }
                                .eachCount()
                                .maxByOrNull { it.value }
                                ?.key
                            val html = buildCombinedHtml(
                                chapters = chapters,
                                bookTitle = item.title,
                                figureBytesByHref = highlightsDataUriByHref,
                                publisherFontFaceCss = highlightsPublisherFontFaceCss,
                                bookBodyFontFamily = bookBodyFont,
                            )
                            val fileName = buildPdfFileName(item.title, item.id)
                            elidedPdfBridge.exportAndShare(html, fileName) {
                                isPdfExporting = false
                            }
                        },
                    )
                }
            },
        )

        // Search bar (results nav via prev/next). Query debounce, execution, result list and
        // index clamp are all owned by the shared SearchController (#1490), same as Android.
        if (searchOpen) {
            SharedSearchTopBar(
                query = searchQuery,
                resultCount = searchResults.size,
                currentIndex = searchResultIndex,
                onQueryChange = { q -> searchController.onSearchQueryChanged(q) },
                onPrev = { searchController.prevSearchResult() },
                onNext = { searchController.nextSearchResult() },
                onClose = { searchController.closeSearch() },
                onNavigateBack = onBack,
                modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth(),
            )
        }

        // The annotate sheet. Shown for a live selection, or for the annotation the reader just
        // tapped. One sheet for both because the actions are the same — which is how Android's
        // `HighlightActionsPopup` works too. For live selections we anchor near the selection
        // rect (above when there's room, below otherwise), matching Android's
        // HighlightPopupPositionProvider. For existing annotation edits we dock at the bottom.
        val editTargetId = highlightToEdit?.id?.takeIf { it != AnnotationSession.DRAFT_ANNOTATION_ID }
        val editTarget = editTargetId?.let { id -> annotations.firstOrNull { it.id == id } }
        val liveSelection = navigator.selectionFlow.collectAsState().value
        // Preserve the selection rect after createIosHighlight clears the native selection so the
        // annotation sheet stays anchored near the text instead of jumping to the bottom.
        // Cleared when both the sheet and the selection are gone (user dismissed or no active edit).
        // Captured once when the user taps Annotate, so the annotation sheet stays anchored near
        // the original text after createIosHighlight clears the native selection. Cleared when
        // both the sheet and any active edit are gone.
        var lastSelectionRect by remember { mutableStateOf<NavigatorRect?>(null) }
        if (liveSelection == null && highlightToEdit == null) {
            lastSelectionRect = null
            decorationTapRect = null
            annotateSheetOpen = false
        }

        // Selection action strip: Copy / Search / Share / Annotate — mirrors Android's ActionMode.
        // Hidden once the user taps Annotate; the AnnotationActionsSheet takes over.
        if (liveSelection != null && editTarget == null && noteEditorFor == null && !annotateSheetOpen) {
            val selText = liveSelection.text
            val selRect = liveSelection.rect
            val statusBarTopDp = WindowInsets.systemBars.asPaddingValues().calculateTopPadding()
            val stripTargetY = if (selRect != null) {
                val screenHeightDp = LocalWindowInfo.current.containerSize.height.toFloat()
                annotationSheetTargetY(
                    selectionY = selRect.y,
                    selectionHeight = selRect.height,
                    minAboveY = statusBarTopDp.value + 8f,
                    maxBelowY = screenHeightDp,
                )
            } else {
                null
            }
            val stripModifier = if (stripTargetY != null) {
                Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = stripTargetY.dp)
            } else {
                Modifier.align(Alignment.TopCenter).padding(8.dp)
            }
            SelectionActionStrip(
                onCopy = {
                    com.riffle.shared.reader.IosClipboard.copyToClipboard(selText)
                    navigator.clearSelection()
                },
                onLookUp = {
                    lookupTarget = com.riffle.feature.reader.LookupTarget(selText, item.language ?: "")
                    navigator.clearSelection()
                },
                onSearchWeb = {
                    com.riffle.shared.reader.IosSystemActions.searchWeb(selText)
                    navigator.clearSelection()
                },
                onShare = {
                    com.riffle.shared.reader.IosSystemActions.share(selText)
                    navigator.clearSelection()
                },
                onAnnotate = {
                    val capturedSelection = liveSelection
                    val capturedPendingStyles = pendingStyles
                    // Always the real last-used colour — a plain ANNOTATE tap must create a visible
                    // highlight, never an invisible ∅ row inherited from a per-book sticky default.
                    val capturedColor: HighlightColor? = lastUsedHighlightColor
                    lastSelectionRect = capturedSelection.rect
                    annotateSheetOpen = true
                    scope.launch {
                        if (source == ReaderSource.Highlights) return@launch
                        val anchorRect = capturedSelection.rect?.toAnchorRect() ?: AnchorRect.Zero
                        createIosHighlight(
                            capturedSelection, capturedColor, capturedPendingStyles, null,
                            navigator, annotationStore, annotationSession,
                            item.sourceId, item.id, spineRef,
                        )?.let { created ->
                            annotationSession.persistLastUsedColorToken(capturedColor?.token ?: "")
                            annotationSession.openHighlightActions(
                                id = created.id,
                                anchorRect = anchorRect,
                                justCreatedFromDraft = true,
                            )
                        }
                        pendingStyles = emptySet()
                    }
                },
                onPlayFromHere = if (readaloudVisible) {
                    {
                        val href = liveSelection.href
                        navigator.clearSelection()
                        scope.launch {
                            readaloudSession.ensureSentenceQuotesReady()
                            readaloudSession.playFromHere(href)
                        }
                    }
                } else {
                    null
                },
                modifier = stripModifier,
            )
        }

        // NoteOnlyPopup: when the user taps a note glyph on an annotation that has a note, show
        // a compact read-only card matching Android's noteOnly=true popup path.
        if (noteEditorFor == null && highlightToEdit?.noteOnly == true && editTarget != null && liveSelection == null) {
            val readerBackground = (resolvedPrefs ?: FormattingPreferences()).readerSwatchBackdropColor
            NoteOnlyPopup(
                note = editTarget.note,
                labels = annotationSheetLabels(),
                readerBackground = readerBackground,
                onOpenNoteEditor = {
                    noteEditorFor = editTarget.id
                    annotationSession.openHighlightActions(editTarget.id)
                },
                onDismiss = {
                    annotationSession.forceCloseHighlightEditTarget()
                },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(12.dp)
                    .widthIn(max = 300.dp),
            )
        }

        if (noteEditorFor == null && (editTarget != null || (liveSelection != null && annotateSheetOpen)) && highlightToEdit?.noteOnly != true) {
            // The reader's own paper colour, not the app surface: an alpha-0x80 swatch composited
            // over the wrong backdrop previews a colour the book will never show. Same shared
            // derivation Android's popup reads.
            val readerBackground = (resolvedPrefs ?: FormattingPreferences()).readerSwatchBackdropColor
            // Position: near selection rect when a live selection is present; bottom otherwise.
            // Rect coordinates are in the navigator view's dp space (same origin as this Box, y=0
            // at the physical screen top). minAboveY accounts for the status-bar safe-area so
            // the sheet never slides behind the system chrome.
            val statusBarTopDp = WindowInsets.systemBars.asPaddingValues().calculateTopPadding()
            val annotationSheetModifier = run {
                val selRect = liveSelection?.rect ?: if (editTarget != null) lastSelectionRect ?: decorationTapRect else null
                val screenWidthDp = LocalWindowInfo.current.containerSize.width.toFloat()
                if (selRect != null) {
                    val screenHeightDp = LocalWindowInfo.current.containerSize.height.toFloat()
                    val targetY = annotationSheetTargetY(
                        selectionY = selRect.y,
                        selectionHeight = selRect.height,
                        minAboveY = statusBarTopDp.value + 8f,
                        maxBelowY = screenHeightDp,
                    )
                    val maxSheetWidthDp = 300f
                    val marginDp = 12f
                    val centerX = selRect.x + selRect.width / 2f
                    val startX = (centerX - maxSheetWidthDp / 2f).coerceIn(marginDp, screenWidthDp - maxSheetWidthDp - marginDp)
                    Modifier
                        .align(Alignment.TopStart)
                        .offset(x = startX.dp, y = targetY.dp)
                        .widthIn(min = 264.dp, max = 300.dp)
                } else {
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(12.dp)
                        .widthIn(min = 264.dp, max = 300.dp)
                }
            }
            AnnotationActionsSheet(
                selectedColor = resolveAnnotationSheetColor(
                    persistedColor = editTarget?.color,
                    lastUsedHighlightColor = lastUsedHighlightColor,
                    // iOS commits upfront, so the sheet always edits a real row (editTarget.color
                    // drives the swatch). ∅ is shown only when that row's stored colour is empty.
                    lastUsedColorIsNone = false,
                ),
                emphasisStyles = editTarget?.let { emphasisStylesForAnnotation(it, annotationSession.emphasisPool.value) } ?: pendingStyles,
                note = editTarget?.note,
                readerBackground = readerBackground,
                labels = annotationSheetLabels(),
                onPickColor = { color ->
                    scope.launch {
                        if (editTarget != null) {
                            annotationSession.recolorHighlight(editTarget.id, color)
                        } else if (liveSelection != null) {
                            if (source == ReaderSource.Highlights) return@launch
                            val capturedSel = liveSelection
                            val anchorRect = capturedSel.rect?.toAnchorRect() ?: AnchorRect.Zero
                            createIosHighlight(
                                capturedSel, color, pendingStyles, null,
                                navigator, annotationStore, annotationSession,
                                item.sourceId, item.id, spineRef,
                            )?.let { created ->
                                annotationSession.persistLastUsedColorToken(color.token)
                                annotationSession.openHighlightActions(created.id, anchorRect, justCreatedFromDraft = true)
                            }
                            pendingStyles = emptySet()
                        }
                    }
                },
                onRemoveColor = {
                    scope.launch {
                        if (editTarget != null) {
                            annotationSession.recolorHighlightRaw(editTarget.id, "")
                        } else if (liveSelection != null) {
                            if (source == ReaderSource.Highlights) return@launch
                            val capturedSel = liveSelection
                            val anchorRect = capturedSel.rect?.toAnchorRect() ?: AnchorRect.Zero
                            createIosHighlight(
                                capturedSel, null, pendingStyles, null,
                                navigator, annotationStore, annotationSession,
                                item.sourceId, item.id, spineRef,
                            )?.let { created ->
                                annotationSession.persistLastUsedColorToken("")
                                annotationSession.openHighlightActions(created.id, anchorRect, justCreatedFromDraft = true)
                            }
                            pendingStyles = emptySet()
                        }
                    }
                },
                onToggleEmphasis = { style ->
                    scope.launch {
                        if (editTarget != null) {
                            val currentStyles = emphasisStylesForAnnotation(editTarget, annotationSession.emphasisPool.value)
                            val resultingStyles = if (style in currentStyles) currentStyles - style else currentStyles + style
                            toggleIosEmphasis(editTarget, style, annotationStore, annotationSession, item.sourceId, item.id, navigator)
                            emphasisPreferencesStore.setLastUsedStyles(item.sourceId, item.id, resultingStyles)
                        } else {
                            // ADR 0056 §4: a chip tapped on a bare selection persists the
                            // highlight (with no colour) plus its emphasis sibling, so the
                            // formatting has something to anchor to.
                            val next = if (style in pendingStyles) {
                                pendingStyles - style
                            } else {
                                pendingStyles + style
                            }
                            pendingStyles = next
                            emphasisPreferencesStore.setLastUsedStyles(item.sourceId, item.id, next)
                            if (liveSelection != null && next.isNotEmpty()) {
                                if (source == ReaderSource.Highlights) return@launch
                                val capturedSel = liveSelection
                                val anchorRect = capturedSel.rect?.toAnchorRect() ?: AnchorRect.Zero
                                createIosHighlight(
                                    capturedSel, null, next, null,
                                    navigator, annotationStore, annotationSession,
                                    item.sourceId, item.id, spineRef,
                                )?.let { annotationSession.openHighlightActions(it.id, anchorRect, justCreatedFromDraft = true) }
                                pendingStyles = emptySet()
                            }
                        }
                    }
                },
                onOpenNoteEditor = { noteEditorFor = editTarget?.id ?: "" },
                onDelete = editTarget?.let { target ->
                    {
                        scope.launch { annotationSession.deleteAnnotation(target.id) }
                        annotationSession.forceCloseHighlightEditTarget()
                    }
                },
                showOpenInBook = shouldShowOpenInBook(source),
                onOpenInBook = {
                    val targetId = highlightToEdit?.id ?: return@AnnotationActionsSheet
                    val annotation = highlightsAnnotations.firstOrNull { it.id == targetId }
                        ?: return@AnnotationActionsSheet
                    val locatorJson = annotationLocatorJson(annotation.chapterHref, annotation.cfi, annotation.progression)
                    annotationSession.forceCloseHighlightEditTarget()
                    onOpenInBook?.invoke(locatorJson, annotation.cfi, annotation.id)
                },
                modifier = annotationSheetModifier,
            )
        }

        // The note editor. `""` means the note is being written on a selection that has not been
        // persisted yet — confirming it creates the highlight and the note in one go, which is
        // what Android's `commitDraftFromNoteEditor` does.
        noteEditorFor?.let { target ->
            val existing = annotations.firstOrNull { it.id == target }
            var currentNoteText by remember(target) { mutableStateOf(existing?.note.orEmpty()) }
            val commitCurrent: () -> Unit = {
                val text = currentNoteText
                scope.launch {
                    if (existing != null) {
                        annotationStore.updateNote(existing.id, text.takeIf { it.isNotBlank() })
                    } else {
                        if (source != ReaderSource.Highlights) {
                            navigator.selectionFlow.value?.let { sel ->
                                createIosHighlight(
                                    sel, null, pendingStyles, text,
                                    navigator, annotationStore, annotationSession,
                                    item.sourceId, item.id, spineRef,
                                )?.let { created ->
                                    val anchorRect = sel.rect?.toAnchorRect() ?: AnchorRect.Zero
                                    annotationSession.openHighlightActions(created.id, anchorRect, justCreatedFromDraft = true)
                                }
                            }
                        }
                        pendingStyles = emptySet()
                    }
                }
                noteEditorFor = null
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = commitCurrent,
                    ),
            )
            NoteEditorSheet(
                initialNote = existing?.note.orEmpty(),
                labels = annotationSheetLabels(),
                onConfirm = { text ->
                    currentNoteText = text
                    commitCurrent()
                },
                onDismiss = { noteEditorFor = null },
                onTextChange = { currentNoteText = it },
                modifier = Modifier
                    .align(Alignment.Center)
                    .fillMaxWidth()
                    .padding(16.dp),
            )
        }

        // Shared annotations panel — every highlight, note, and bookmark, tap to navigate.
        if (annotationsPanelOpen) {
            SharedAnnotationsPanel(
                annotations = annotations,
                onNavigate = { id ->
                    annotationsPanelOpen = false
                    if (source == ReaderSource.Highlights) {
                        // In Highlights mode the Readium navigator holds a synthetic EPUB whose
                        // hrefs are "highlights/chN.xhtml" — real-book locators cannot navigate it.
                        // Instead find the synthetic chapter that contains the tapped annotation.
                        val chapters = highlightsRenderedChaptersRef.value
                        val chapterIndex = chapters.indexOfFirst { ch -> ch.highlights.any { it.id == id } }
                        if (chapterIndex >= 0) {
                            scope.launch {
                                goTo(NavigatorNavigationTarget.ToHref("highlights/ch$chapterIndex.xhtml"))
                            }
                        }
                        annotationSession.openHighlightActions(id, AnchorRect.Zero)
                        return@SharedAnnotationsPanel
                    }
                    val target = annotations.firstOrNull { it.id == id }
                    if (target != null) {
                        scope.launch {
                            goTo(NavigatorNavigationTarget.ToLocatorJson(annotationDecorationLocator(target)))
                            annotationSession.openHighlightActions(id, AnchorRect.Zero)
                        }
                    }
                },
                onDelete = { id -> scope.launch { annotationSession.deleteAnnotation(id) } },
                onRename = { id, title -> scope.launch { annotationStore.renameBookmark(id, title) } },
                onDismiss = { annotationsPanelOpen = false },
                figureContent = { dataUri, _, imgModifier ->
                    IosAnnotationFigure(dataUri = dataUri, modifier = imgModifier)
                },
            )
        }

        // Shared TOC panel (same ModalBottomSheet Android's reader uses).
        // Open whenever requested, even with no entries — the shared TocPanel renders an empty state
        // rather than silently doing nothing, matching Android (U-18).
        if (tocOpen) {
            val tocActiveHref = activeTocHref(locatorHref, lastTocNavigatedHref)
            TocPanel(
                entries = tocEntries,
                activeHref = tocActiveHref,
                onEntryClick = { entry ->
                    lastTocNavigatedHref = entry.href
                    tocOpen = false
                    immersiveState.hide()
                    scope.launch {
                        goTo(
                            NavigatorNavigationTarget.ToHref(
                                href = entry.href.substringBefore("#"),
                                fragment = entry.href.substringAfter("#", "").ifEmpty { null },
                            ),
                        )
                    }
                },
                onDismiss = { tocOpen = false },
            )
        }

        // Auto-scroll HUD pill — pause/resume and live WPM nudges, over everything else.
        // A nudge is persisted so it survives the reader, matching Android's
        // FormattingSession.nudgeAutoScroll.
        AutoScrollHudPill(
            state = autoScrollState,
            labels = speedHudLabels(),
            onPause = { autoScroll.dispatch(AutoScrollEvent.Pause(PauseCause.UserPausedPill)) },
            onResume = { autoScroll.dispatch(AutoScrollEvent.Resume) },
            onSlower = {
                val effectiveWpm = (resolvedPrefs ?: FormattingPreferences()).autoScrollWpm
                val newWpm = autoScroll.nudgeSpeedAndPersistableWpm(-AutoScrollSpeed.STEP_WPM, effectiveWpm)
                scope.launch {
                    nudgeAndPersistPace(
                        bookFormattingPreferencesStore,
                        item.sourceId,
                        item.id,
                        screenDimensionBucket,
                        bookOverrides,
                        newWpm,
                    ) { o, w -> o.copy(autoScrollWpm = w) }
                        ?.let { bookOverrides = it }
                }
            },
            onFaster = {
                val effectiveWpm = (resolvedPrefs ?: FormattingPreferences()).autoScrollWpm
                val newWpm = autoScroll.nudgeSpeedAndPersistableWpm(AutoScrollSpeed.STEP_WPM, effectiveWpm)
                scope.launch {
                    nudgeAndPersistPace(
                        bookFormattingPreferencesStore,
                        item.sourceId,
                        item.id,
                        screenDimensionBucket,
                        bookOverrides,
                        newWpm,
                    ) { o, w -> o.copy(autoScrollWpm = w) }
                        ?.let { bookOverrides = it }
                }
            },
        )

        // Cadence HUD pill — same shape and baseline as the auto-scroll pill; mutual exclusion
        // guarantees only one is ever on screen. A nudge persists, matching Android's
        // `EpubReaderViewModel.nudgeCadence` (which did not, until this change).
        CadenceHudPill(
            state = cadenceState,
            labels = cadenceHudLabels(),
            onPause = { cadence.pauseFor(CadencePauseCause.PanelOpen) },
            onResume = { cadence.resumeIfPaused() },
            onSlower = { cadence.nudge(-AutoScrollSpeed.STEP_WPM, (resolvedPrefs ?: FormattingPreferences()).cadenceWpm) },
            onFaster = { cadence.nudge(AutoScrollSpeed.STEP_WPM, (resolvedPrefs ?: FormattingPreferences()).cadenceWpm) },
        )

        // Readaloud download confirmation dialog — shown as a dialog above everything.
        readaloudDownloadPromptBytes?.let { bytes ->
            ReadaloudDownloadDialog(
                sizeLabel = formatBytesOrUnknown(bytes),
                onConfirm = { wifiOnly -> readaloudSession.confirmDownloadAudio(wifiOnly) },
                onDismiss = readaloudSession::dismissDownloadPrompt,
            )
        }

        // Bottom stack: readaloud mini-player above the chapter rail, both anchored to the screen
        // bottom in one Column so the player never covers the rail. Mirrors Android's EpubReaderScreen
        // Column layout (EpubReaderScreen.kt:784–850).
        val prefs = resolvedPrefs
        val bookmarkPositions = remember(annotations, chapterMap.segments, spine.hrefs) {
            annotations
                .filter { it.type == AnnotationEntity.TYPE_BOOKMARK }
                .mapNotNull { bookmark ->
                    bookmarkRailPosition(
                        segments = chapterMap.segments,
                        chapterHref = bookmark.chapterHref,
                        progression = bookmark.progression,
                        spineHrefs = spine.hrefs,
                    )
                }
        }
        val showReadaloudUi = readaloudOpen && source != ReaderSource.Highlights
        // Gate matches Android (source of truth): visible whenever ready + chapterMapVisible, with
        // no extra "segments non-empty" condition (U-34).
        val showRailOverlay = prefs != null && chapterMapVisible(prefs)
        if (showReadaloudUi || showRailOverlay) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (showReadaloudUi) {
                    val readerPalette = (resolvedPrefs ?: FormattingPreferences()).theme.readerPalette
                    ReadaloudPeek(
                        handleColor = readerPalette.foreground,
                        enabled = readaloudAudiobookItemId != null,
                        onSwipeUp = {
                            if (readaloudAudiobookItemId != null) {
                                readaloudSession.prepareAudiobookHandoff()
                                showAudiobookOverlay = true
                            }
                        },
                        onDragHint = { readaloudSession.hintAudiobookHandoff() },
                        onDragAbandoned = { readaloudSession.cancelHandoffHint() },
                    ) {
                        ReadaloudMiniPlayer(
                            isPlaying = readaloudPlayback.isPlaying,
                            speed = readaloudPlayback.speed,
                            skipIntervalSeconds = readaloudSkipIntervalSeconds,
                            rewindIntervalSeconds = readaloudRewindIntervalSeconds,
                            canPreviousChapter = readaloudPlayback.currentChapterIndex > 0,
                            canNextChapter = readaloudPlayback.currentChapterIndex < readaloudPlayback.chapterCount - 1,
                            barMessage = readaloudBarMessage,
                            downloadProgress = readaloudDownloadProgress,
                            containerColor = readerPalette.background.copy(alpha = 0.65f),
                            contentColor = readerPalette.foreground,
                            onPlayPause = readaloudSession::togglePlayPause,
                            onRewind = readaloudSession::rewind,
                            onForward = readaloudSession::forward,
                            onPreviousChapter = readaloudSession::previousChapter,
                            onNextChapter = readaloudSession::nextChapter,
                            onSpeedChange = readaloudSession::setSpeed,
                            onClose = readaloudSession::closeReadaloud,
                            // No in-player "switch to audiobook" button — matches Android (U-15);
                            // the swipe-up ReadaloudPeek above is the handoff affordance on both.
                            onSwitchToAudiobook = null,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                if (showRailOverlay && prefs != null) {
                    ChapterMapOverlay(
                        segments = chapterMap.segments,
                        activeIndex = chapterMap.activeIndex,
                        cursorPosition = continuousCursorOverride ?: chapterMap.cursorPosition,
                        totalProgress = chapterMap.labelProgress,
                        readerTheme = prefs.theme,
                        showRail = prefs.showChapterMap,
                        coloredChapterMap = prefs.coloredChapterMap,
                        showCurrentChapterLabel = prefs.showCurrentChapterLabel,
                        showProgressLabels = prefs.showReadingProgressLabels,
                        showReadingTimeEstimate = prefs.showReadingTimeEstimate,
                        templates = chapterMapProgressLabelTemplates(),
                        bookmarkPositions = bookmarkPositions,
                        chapterTimeRemaining = chapterMap.chapterTimeRemaining,
                        bookTimeRemaining = chapterMap.bookTimeRemaining,
                        onSegmentClick = { segment ->
                            scope.launch {
                                goTo(
                                    NavigatorNavigationTarget.ToHref(
                                        href = segment.href.substringBefore("#"),
                                        fragment = segment.href.substringAfter("#", "").ifEmpty { null },
                                    ),
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        railHeight = 3.dp,
                    )
                }
            }
        }

        if (readaloudAudiobookItemId != null) {
            IosAudiobookPlayerOverlay(
                item = item,
                visible = showAudiobookOverlay,
                onDismiss = {
                    showAudiobookOverlay = false
                    readaloudSession.onAudiobookOverlayDismissed()
                },
                onSwitchToReadaloud = { _, atSec ->
                    showAudiobookOverlay = false
                    readaloudSession.startReadaloudAtSecond(atSec)
                },
            )
        }

        KoFiNudgeOverlay(
            positionFlow = navigator.positionFlow,
            shown = koFiShown && !koFiDismissed,
            onTrigger = { if (!koFiDismissed) koFiShown = true },
            onDismiss = {
                koFiShown = false
                koFiDismissed = true
            },
            modifier = Modifier.align(Alignment.BottomCenter),
        )

        // "Could not sync reading progress" transient surface (U-13).
        RiffleSnackbarHost(messages)

        // Word lookup sheet.
        lookupTarget?.let { target ->
            com.riffle.feature.reader.ui.WordLookupSheet(
                target = target,
                resultFlow = kotlinx.coroutines.flow.flowOf(com.riffle.feature.reader.LookupUiState.NoPackInstalled(target.languageTag)),
                onDismiss = { lookupTarget = null },
                onEnqueueDownload = {},
                onSystemDictionary = { IosSystemActions.lookUp(target.text) },
            )
        }

        // Reader settings sheet ("Aa" button).
        if (settingsOpen) {
            val storedForSettings = storedPrefs
            if (storedForSettings != null) {
                val effectiveForSettings = bookOverrides.applyTo(storedForSettings)
                ReaderSettingsSheet(
                    prefs = effectiveForSettings,
                    capabilities = RenderCapabilities.EPUB,
                    hasBookOverrides = !bookOverrides.isEmpty,
                    onPrefsChange = { updated ->
                        scope.launch {
                            // Save the delta as per-book overrides.
                            val updatedOverrides = bookOverrides.withChanges(effectiveForSettings, updated)
                            bookOverrides = updatedOverrides
                            bookFormattingPreferencesStore.save(
                                item.sourceId,
                                item.id,
                                screenDimensionBucket,
                                updatedOverrides,
                            )
                            // Global prefs are not touched — book overrides layer on top.
                        }
                    },
                    onReset = {
                        scope.launch {
                            bookFormattingPreferencesStore.clear(item.sourceId, item.id, screenDimensionBucket)
                            bookOverrides = BookFormattingOverrides()
                        }
                    },
                    onDismiss = { settingsOpen = false },
                )
            }
        }

        // Footnote popup.
        val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
        footnotePopupState?.let { state ->
            FootnotePopup(
                state = state,
                onDismiss = { footnotePopupState = null },
                onLinkTap = { url ->
                    footnotePopupState = null
                    uriHandler.openUri(url)
                },
            )
        }

        // Return-to-position card (shown after internal-link navigation).
        returnToPositionTarget?.let {
            ReturnToPositionCard(
                onReturn = {
                    scope.launch {
                        goTo(NavigatorNavigationTarget.ToLocatorJson(it))
                        returnToPositionTarget = null
                    }
                },
                onDismiss = { returnToPositionTarget = null },
            )
        }
    }
}

/**
 * Start Cadence at the sentence the reader is currently looking at.
 *
 * The probe is the shared, section-aware [com.riffle.feature.reader.cadence.CadenceDomScript]
 * rule: a heading at the top of the page wins, otherwise the section the reader is inside,
 * otherwise the first visible sentence. Starting without it would drop the ticker on
 * `orderedFragments[0]` — the first sentence of whichever chapter was tokenised first this
 * session — and Readium would then scroll the reader back to it.
 *
 * `internal` and top-level rather than a lambda inside the Composable so the start decision is
 * reachable from a test.
 */
/**
 * How often Continuous re-reads the scroll boundary.
 *
 * The same 120 ms Android's Vertical boundary poll uses (`EpubReaderScreen.BOUNDARY_POLL_INTERVAL_MS`),
 * and for the same reason: Readium's locator progression is not a usable boundary signal — it
 * keeps re-emitting while a touch moves nothing, and it stops emitting exactly when the reader is
 * wedged against the end, which is the moment that matters. A direct read of the scroll state is
 * the only honest answer, and 120 ms is fast enough that the crossing feels like part of the
 * gesture rather than a delayed jump.
 */
private const val BOUNDARY_POLL_INTERVAL_MS = 120L

// How long the nav-jump cover stays up after navigateTo, masking the cross-resource reflow.
private const val NAV_COVER_SETTLE_MS = 250L

// Maps a Compose logical-pixel dimension to a Material3-style window size class, using the same
// breakpoints Android's WindowSizeClass uses (600 dp = Compact/Medium, 840 dp = Medium/Expanded).
// LocalWindowInfo.containerSize is already in logical pixels on iOS (UIKit points ≈ dp).
private fun Int.dpToSizeClass(): SizeClass = when {
    this < 600 -> SizeClass.Compact
    this < 840 -> SizeClass.Medium
    else -> SizeClass.Expanded
}

@Composable
private fun KoFiNudgeOverlay(
    positionFlow: kotlinx.coroutines.flow.Flow<com.riffle.feature.reader.NavigatorPosition>,
    shown: Boolean,
    onTrigger: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(Unit) {
        com.riffle.feature.designsystem.collectKoFiProgressionNudge(
            positionFlow.map { it.totalProgression },
        ) { onTrigger() }
    }
    com.riffle.feature.designsystem.KoFiNudgeCard(
        visible = shown,
        onNotNow = onDismiss,
        onSupport = onDismiss,
        modifier = modifier,
    )
}

internal suspend fun startCadenceFromCurrentPage(
    navigator: ReadiumSwiftNavigator,
    cadence: CadenceSession,
) {
    val href = navigator.snapshotPosition()?.href
    if (href == null) {
        cadence.startWithoutProbe()
    } else {
        cadence.onPageTopResolved(href, navigator.cadenceStartSpanId())
    }
}

internal fun emphasisStylesForAnnotation(
    annotation: com.riffle.core.models.Annotation,
    emphasisPool: List<com.riffle.core.models.Annotation>,
): Set<EmphasisStyle> = emphasisPool
    .filter { it.type == com.riffle.core.database.AnnotationEntity.TYPE_EMPHASIS && it.cfi == annotation.cfi }
    .flatMap { it.emphasisStyles.orEmpty() }
    .toSet()

private fun NavigatorRect.toAnchorRect(): AnchorRect =
    AnchorRect(left = x.toInt(), top = y.toInt(), right = (x + width).toInt(), bottom = (y + height).toInt())

internal suspend fun createIosHighlight(
    selection: com.riffle.feature.reader.NavigatorSelection,
    color: HighlightColor?,
    styles: Set<EmphasisStyle>,
    note: String?,
    navigator: ReadiumSwiftNavigator,
    annotationStore: com.riffle.core.domain.AnnotationStore,
    annotationSession: com.riffle.feature.reader.AnnotationSession,
    sourceId: String,
    itemId: String,
    spineRef: androidx.compose.runtime.MutableState<SpinePositions>,
): com.riffle.core.models.Annotation? {
    val href = selection.href
    val spineHrefs = spineRef.value.hrefs
    val spineIndex = com.riffle.feature.reader.spineIndexOfHref(spineHrefs, href).takeIf { it >= 0 } ?: return null
    val html = navigator.readChapterHtml(href) ?: return null
    val spineStep = navigator.cfiSpineMap(spineHrefs).spineStep(spineIndex)
    val anchor = com.riffle.feature.reader.buildHighlightAnchor(
        html = html,
        spineStep = spineStep,
        snippet = selection.text,
        textBefore = selection.before,
        pageProgression = selection.progression,
    ) ?: return null

    val figures = com.riffle.feature.reader.findEnclosedFiguresInHtml(
        html,
        anchor.figureRangeStartChar,
        anchor.figureRangeEndChar,
    )
    val colorToken = color?.token ?: ""
    val chapterAnnotations = annotationSession.annotations.value.filter {
        com.riffle.core.domain.normalizeEpubHref(it.chapterHref) == com.riffle.core.domain.normalizeEpubHref(href)
    }
    val plan = com.riffle.feature.reader.planHighlightCommit(
        html = html,
        draftFields = com.riffle.feature.reader.draftFieldsOf(
            cfiRange = anchor.cfiRange,
            textSnippet = selection.text,
            textBefore = selection.before,
            textAfter = selection.after,
            progression = anchor.progression,
            embeddedFigures = figures.ifEmpty { null },
        ),
        draftSpineIndex = spineIndex,
        draftSpineStep = spineStep,
        draftChapterHref = href,
        draftColor = colorToken,
        draftEmphasisStyles = styles,
        candidates = chapterAnnotations.filter { it.type == com.riffle.core.database.AnnotationEntity.TYPE_HIGHLIGHT },
        emphasisPool = annotationSession.emphasisPool.value.filter {
            com.riffle.core.domain.normalizeEpubHref(it.chapterHref) == com.riffle.core.domain.normalizeEpubHref(href)
        },
        imageAnnotations = chapterAnnotations.filter { it.type == com.riffle.core.database.AnnotationEntity.TYPE_IMAGE },
    )
    plan.deleteEmphasisIds.forEach { annotationStore.delete(it) }
    plan.deleteHighlightIds.forEach { annotationStore.delete(it) }
    plan.deleteImageIds.forEach { annotationStore.delete(it) }

    val fields = plan.fields
    val originFont = navigator.computedBodyFontFamily()?.takeIf { it.isNotBlank() }
        ?: com.riffle.feature.reader.FALLBACK_ORIGIN_FONT_FAMILY
    val created = annotationStore.createHighlight(
        sourceId = sourceId,
        itemId = itemId,
        cfi = fields.cfiRange,
        textSnippet = fields.textSnippet,
        chapterHref = href,
        textBefore = fields.textBefore,
        textAfter = fields.textAfter,
        color = colorToken,
        spineIndex = spineIndex,
        progression = fields.progression,
        embeddedFigures = fields.embeddedFigures,
        originFontFamily = originFont,
        textSnippetHtml = null,
    )
    if (!note.isNullOrBlank()) annotationStore.updateNote(created.id, note)
    if (styles.isNotEmpty()) {
        annotationStore.createEmphasis(
            sourceId = sourceId,
            itemId = itemId,
            cfi = fields.cfiRange,
            textSnippet = fields.textSnippet,
            chapterHref = href,
            styles = styles,
            textBefore = fields.textBefore,
            textAfter = fields.textAfter,
            spineIndex = spineIndex,
            progression = fields.progression,
            originFontFamily = originFont,
        )
    }
    navigator.clearSelection()
    return created
}

internal suspend fun toggleIosEmphasis(
    annotation: com.riffle.core.models.Annotation,
    style: EmphasisStyle,
    annotationStore: com.riffle.core.domain.AnnotationStore,
    annotationSession: com.riffle.feature.reader.AnnotationSession,
    sourceId: String,
    itemId: String,
    navigator: ReadiumSwiftNavigator,
) {
    val existing = annotationSession.emphasisPool.value
        .firstOrNull { it.type == com.riffle.core.database.AnnotationEntity.TYPE_EMPHASIS && it.cfi == annotation.cfi }
    val current = existing?.emphasisStyles.orEmpty()
    val next = if (style in current) current - style else current + style
    val originFont = navigator.computedBodyFontFamily()?.takeIf { it.isNotBlank() }
        ?: com.riffle.feature.reader.FALLBACK_ORIGIN_FONT_FAMILY
    when {
        existing == null && next.isNotEmpty() -> annotationStore.createEmphasis(
            sourceId = sourceId,
            itemId = itemId,
            cfi = annotation.cfi,
            textSnippet = annotation.textSnippet,
            chapterHref = annotation.chapterHref,
            styles = next,
            textBefore = annotation.textBefore,
            textAfter = annotation.textAfter,
            spineIndex = annotation.spineIndex,
            progression = annotation.progression,
            originFontFamily = annotation.originFontFamily ?: originFont,
        )
        existing != null && next.isEmpty() -> annotationStore.delete(existing.id)
        existing != null -> annotationStore.updateEmphasisStyles(existing.id, next)
    }
}

internal fun bookmarkOnCurrentPage(
    navigator: ReadiumSwiftNavigator,
    bookmarksController: BookmarksController,
): BookmarksController.BookmarkPosition? {
    val position = navigator.snapshotPosition() ?: return null
    return bookmarksController.existingBookmarkOnPage(position.href, position.progression.toDouble())
}

internal suspend fun toggleBookmark(
    navigator: ReadiumSwiftNavigator,
    annotationStore: com.riffle.core.domain.AnnotationStore,
    bookmarksController: BookmarksController,
    sourceId: String,
    itemId: String,
    spineRef: androidx.compose.runtime.MutableState<SpinePositions>,
    tocEntriesRef: androidx.compose.runtime.MutableState<List<com.riffle.core.models.TocEntry>>,
): Boolean {
    val existing = bookmarkOnCurrentPage(navigator, bookmarksController)
    if (existing != null) {
        annotationStore.delete(existing.id)
        return false
    }
    val position = navigator.snapshotPosition() ?: return false
    val href = position.href
    // Synthetic Annotations View hrefs must never produce real-book bookmarks.
    if (href.startsWith("highlights/")) return false
    val spineHrefs = spineRef.value.hrefs
    val spineIndex = com.riffle.feature.reader.spineIndexOfHref(spineHrefs, href).takeIf { it >= 0 } ?: 0
    val progression = position.progression.toDouble()
    val tocSegments = com.riffle.feature.reader.buildRailSegments(tocEntriesRef.value, spineHrefs = spineHrefs)
    val bookmarkTitle = com.riffle.feature.reader.buildEpubBookmarkTitle(
        tocSegments, href, spineHrefs, progression, position.totalProgression?.toDouble(),
    )
    val originFont = navigator.computedBodyFontFamily()?.takeIf { it.isNotBlank() }
        ?: com.riffle.feature.reader.FALLBACK_ORIGIN_FONT_FAMILY
    annotationStore.createBookmark(
        sourceId = sourceId,
        itemId = itemId,
        cfi = position.locatorJson,
        textSnippet = "",
        chapterHref = href,
        spineIndex = spineIndex,
        progression = progression,
        bookmarkTitle = bookmarkTitle,
        originFontFamily = originFont,
        fragmentAnchor = navigator.capturePageFragmentAnchor(),
    )
    return true
}

internal suspend fun applyAnnotationDecorations(
    navigator: ReadiumSwiftNavigator,
    annotations: List<com.riffle.core.models.Annotation>,
    emphasis: List<com.riffle.core.models.Annotation>,
    lastEmphasisById: MutableMap<String, Set<EmphasisStyle>> = mutableMapOf(),
) {
    navigator.evaluateJavaScriptForDecorations(
        com.riffle.feature.reader.decorations.installHighlightLeadingObserverJs(),
    )
    val highlights = annotations.filter { it.type == com.riffle.core.database.AnnotationEntity.TYPE_HIGHLIGHT }
    val bookmarks = annotations.filter { it.type == com.riffle.core.database.AnnotationEntity.TYPE_BOOKMARK }
    // Inject emphasis DOM before measuring decoration rects — same ordering as Android's
    // ReadiumHighlightRenderer, so bold/italic spans exist when Readium measures tap targets.
    navigator.evaluateJavaScriptForDecorations(
        com.riffle.feature.reader.EmphasisDomInjector.script(
            emphasis.mapNotNull { annotation ->
                val styles = annotation.emphasisStyles?.filter {
                    it == EmphasisStyle.BOLD || it == EmphasisStyle.ITALIC
                }?.toSet().orEmpty()
                if (styles.isEmpty()) {
                    null
                } else {
                    com.riffle.feature.reader.EmphasisDomInjector.EmphasisRange(
                        id = annotation.id,
                        textSnippet = annotation.textSnippet,
                        textBefore = annotation.textBefore,
                        styles = styles,
                    )
                }
            },
        ),
    )
    // When an existing annotation's emphasis changes, force clear+re-apply so Readium re-measures
    // tap-target rects from the already-reflowed DOM. Without this, applyDecorations is a no-op
    // diff (identical id/locator/style) and tapping a bold/italic annotation stops working.
    val currentEmphasisById = emphasis.associate { it.id to (it.emphasisStyles?.toSet() ?: emptySet()) }
    val emphasisChanged = lastEmphasisById.any { (id, prev) ->
        val cur = currentEmphasisById[id]
        cur != null && cur != prev
    }
    lastEmphasisById.clear()
    lastEmphasisById.putAll(currentEmphasisById)
    val highlightDecorations = highlights.mapNotNull { annotationToHighlightDecoration(it) }
    if (emphasisChanged) {
        navigator.applyDecorations(ReaderDecorationGroups.highlights, emptyList())
    }
    navigator.applyDecorations(ReaderDecorationGroups.highlights, highlightDecorations)
    navigator.applyDecorations(
        ReaderDecorationGroups.noteGlyphs,
        highlights.mapNotNull { annotationToNoteGlyphDecoration(it) },
    )
    navigator.applyDecorations(
        ReaderDecorationGroups.bookmarks,
        bookmarks.map { annotationToBookmarkDecoration(it) },
    )
    navigator.applyDecorations(
        ReaderDecorationGroups.emphasis,
        emphasis.mapNotNull { annotationToEmphasisDecoration(it) },
    )
    navigator.evaluateJavaScriptForDecorations(com.riffle.feature.reader.decorations.figureBorderInjectionJs())
    navigator.evaluateJavaScriptForDecorations(
        com.riffle.feature.reader.decorations.figureBorderApplyJs(
            cssRules = com.riffle.feature.reader.decorations.FigureBorderDecoration.buildCssRules(annotations),
            svgMatches = com.riffle.feature.reader.decorations.FigureBorderDecoration.buildSvgMatches(annotations),
            rasterMarks = com.riffle.feature.reader.decorations.FigureBorderDecoration.buildRasterMarks(annotations),
        ),
    )
}
