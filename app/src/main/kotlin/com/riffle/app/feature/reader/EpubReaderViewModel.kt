@file:OptIn(org.readium.r2.shared.ExperimentalReadiumApi::class)

package com.riffle.app.feature.reader

import com.riffle.core.domain.cadence.isSpeedAdjustable
import com.riffle.feature.navigation.EPUB_READER
import com.riffle.feature.reader.FigureLongPressPayload
import com.riffle.feature.reader.FigureTapMessageParser
import com.riffle.feature.reader.FigureZoomState
import com.riffle.feature.reader.FootnoteContent
import com.riffle.feature.reader.FootnotePopupState
import com.riffle.feature.reader.PositionSaveCoordinator
import com.riffle.feature.reader.ProgressFlushScope
import com.riffle.feature.reader.RailSegment
import com.riffle.feature.reader.ReaderStateHolder
import com.riffle.feature.reader.bookmarkRailPosition
import com.riffle.feature.reader.buildEpubBookmarkTitle
import com.riffle.feature.reader.buildRailSegments
import com.riffle.feature.reader.findActiveSegmentIndex
import com.riffle.feature.reader.weightSegmentsByChapterLength
import com.riffle.feature.reader.ReaderSyncFactory
import com.riffle.feature.reader.VolumeNavEvent

import com.riffle.core.domain.CfiSpineMap
import com.riffle.core.domain.readOpfSpineHrefs
import com.riffle.feature.reader.repairLegacyCfiPaths
import com.riffle.feature.reader.repairReadingOrderNumberedCfis
import com.riffle.core.domain.normalizeEpubHref
import com.riffle.feature.reader.resolveCadenceStartRef
import android.app.Application
import androidx.compose.ui.unit.IntRect
import com.riffle.feature.reader.AnchorRect
import com.riffle.feature.reader.HighlightEditTarget
import com.riffle.feature.reader.HighlightRender
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.riffle.feature.player.AudiobookHandoffState
import com.riffle.feature.reader.VolumeKeyDispatcher
import com.riffle.app.feature.reader.readaloud.PlayerCoordinator
import com.riffle.app.feature.reader.readaloud.ReadaloudController
import com.riffle.core.data.ReadaloudSidecarStore
import com.riffle.core.data.StorytellerPositionSyncController
import com.riffle.core.data.StorytellerSyncOutcome
import com.riffle.core.models.Annotation
import com.riffle.core.domain.AnnotationStore
import com.riffle.core.common.Clock
import com.riffle.core.models.AudioIdentity
import com.riffle.core.domain.AudioIdentityResolver
import com.riffle.core.domain.AudioPlaybackPreferencesStore
import com.riffle.core.domain.ListeningPreferencesStore
import com.riffle.core.domain.ConnectivityObserver
import com.riffle.core.domain.DispatcherProvider
import com.riffle.core.domain.EpubOpenResult
import com.riffle.core.domain.cfiDocPathToProgression
import com.riffle.core.domain.extractAnchorFromCfi
import com.riffle.core.domain.extractCfiDocPath
import com.riffle.core.domain.progressionToCfiDocPath
import com.riffle.core.domain.VolumeKeyPreferencesStore
import com.riffle.core.domain.WakeLockPreferencesStore
import com.riffle.core.domain.EpubRepository
import com.riffle.core.domain.FormattingPreferences
import com.riffle.feature.reader.AnnotationSession
import com.riffle.feature.reader.session.FormattingSession
import com.riffle.feature.reader.LocatorJson
import com.riffle.feature.reader.NavigatorPosition
import com.riffle.feature.reader.NavigatorSearchMatch
import com.riffle.feature.reader.computeTotalProgression
import com.riffle.feature.reader.session.PositionOrchestrator
import com.riffle.core.domain.LibraryObserver
import com.riffle.core.domain.usecase.UpdateReadingProgress
import com.riffle.core.domain.ReadaloudAudioRepository
import com.riffle.core.domain.ReadaloudLinkRepository
import com.riffle.core.domain.ReaderOrientation
import com.riffle.core.domain.ProgressSyncController
import com.riffle.core.domain.ReadingSessionCoordinator
import com.riffle.core.domain.ReadingSpeedSession
import com.riffle.core.domain.ReadingSessionRepository
import com.riffle.core.models.ServerProgress
import com.riffle.core.domain.SourceRepository
import com.riffle.core.models.HighlightColor
import com.riffle.core.domain.ReadaloudPreferencesStore
import com.riffle.core.domain.ReadaloudResumeStore
import com.riffle.core.domain.HighlightsResumeStore
import com.riffle.core.domain.ReadaloudTrack
import com.riffle.core.domain.ReadingPositionStore
import com.riffle.core.domain.ReadingSpeedStore
import com.riffle.core.models.SessionPayload
import com.riffle.core.domain.TimeProvider
import com.riffle.core.common.TimeRemaining
import com.riffle.core.models.ScreenDimensionBucket
import com.riffle.core.models.TocEntry
import com.riffle.core.domain.TocRepository
import com.riffle.core.domain.resolveEpubHref
import com.riffle.core.database.AnnotationDao
import com.riffle.core.database.AnnotationEntity
import com.riffle.app.feature.reader.highlights.HighlightsPdfExporter
import com.riffle.app.feature.reader.highlights.HighlightsPublicationFactory
import com.riffle.feature.reader.highlights.ReaderSource
import com.riffle.feature.reader.highlights.ChapterElision
import com.riffle.feature.reader.highlights.GENERIC_CSS_FONT_KEYWORDS
import com.riffle.feature.reader.highlights.realCapturedFontOrNull
import com.riffle.core.logging.LogChannel
import com.riffle.core.logging.Logger
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.services.locateProgression
import org.readium.r2.shared.publication.services.positionsByReadingOrder
import org.readium.r2.shared.util.AbsoluteUrl
import org.readium.r2.shared.util.Try
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.asset.AssetRetriever
import org.readium.r2.streamer.PublicationOpener
import java.io.File
import com.riffle.feature.reader.AdjacentCreateMerge
import com.riffle.feature.reader.MergeAnchor
import com.riffle.feature.reader.MergeSide
import com.riffle.feature.reader.MergedDraftFields
import com.riffle.feature.reader.anchorRangeToSnippet
import com.riffle.feature.reader.applyMerge
import com.riffle.feature.reader.buildHighlightAnchor
import com.riffle.feature.reader.buildHighlightCfiRange
import com.riffle.feature.reader.buildHighlightCfiRangeForSelection
import com.riffle.feature.reader.buildMergedDraftFields
import com.riffle.feature.reader.collectMergedEmphasisStyles
import com.riffle.feature.reader.computeAdjacentCreateMerge
import com.riffle.feature.reader.computeOverlapMerge
import com.riffle.feature.reader.figureHrefFilename
import com.riffle.feature.reader.findAdjacency
import com.riffle.feature.reader.findAnyMergeableNeighbor
import com.riffle.feature.reader.findEnclosedFiguresInHtml
import com.riffle.feature.reader.highlightStartProgression
import com.riffle.feature.reader.rangeStartDocPath
import com.riffle.core.domain.CfiChapterDocument
import com.riffle.feature.reader.highlightsWithEmphasisStyles
import com.riffle.feature.reader.locateSnippetInBody
import com.riffle.feature.reader.mergeEnclosedFigures
import com.riffle.feature.reader.planHighlightCommit
import com.riffle.feature.reader.readableBodyText
import com.riffle.feature.reader.readableTextBetween
import com.riffle.feature.reader.snippetEndCharInBody
import com.riffle.feature.reader.toMergeAnchor
import com.riffle.feature.reader.validatedMergedSnippet
import com.riffle.feature.reader.toCssRgba
import com.riffle.feature.reader.highlightOverlapsAtSamePosition
import com.riffle.feature.reader.estimatedBookTimeRemaining
import com.riffle.feature.reader.estimatedChapterTimeRemaining
import com.riffle.feature.reader.railCursorPositionForTotalProgression
import com.riffle.feature.reader.totalRailWeight

// The audiobook follows the live audio on a tighter cadence than the 30s ebook reconcile, so a
// listen reaches the server within seconds rather than only on the next ebook tick.
// Debounce window for persisting a playback-speed change, so a granular scrub/slide settles to a
// single write rather than one per intermediate 0.05× value.
private const val SPEED_SAVE_DEBOUNCE_MS = 400L

// Placeholder `font-family` sentinel written on the entity when no live WebView probe value was
// available at annotation-create time (rare selection-teardown race, bookmarks toggled without a
// prior selection, TYPE_IMAGE caption highlights). The store contract requires a non-blank
// string, so we keep the sentinel; render-time callers (plurality + per-<p> emitter) treat this
// exact value as "no captured font" and fall back to the book-body probe / ReadiumCSS default.
// Aliased to [com.riffle.feature.reader.FALLBACK_ORIGIN_FONT_FAMILY] so tests and
// factory logic reference a single source of truth. Issue #484.
private const val FALLBACK_ORIGIN_FONT_FAMILY =
    com.riffle.feature.reader.FALLBACK_ORIGIN_FONT_FAMILY

/** Convenience for the merge-inherit path: returns [Annotation.originFontFamily] on the
 *  domain projection, or null when the annotation predates issue #484 and hasn't been touched
 *  by lazy backfill yet, OR when the stored value is the [FALLBACK_ORIGIN_FONT_FAMILY] sentinel
 *  (which is not a real captured font and must not propagate through merges). */
private fun entityFontFamily(annotation: Annotation): String? =
    realCapturedFontOrNull(annotation.originFontFamily)

/** Plurality (mode) `originFontFamily` across every annotation in [chapters], skipping blanks
 *  AND the [FALLBACK_ORIGIN_FONT_FAMILY] sentinel — a book whose annotations were all created
 *  before the WebView probe fired would otherwise plurality-vote the sentinel and force the
 *  elided view's chapter titles + body to render as bare `serif`, defeating the "inherit the
 *  origin's face" contract of issue #484.
 *  Returns null when nothing has a real captured value yet — callers layer the in-memory
 *  body-font probe on top, then emit no `font-family` at all if that too is unknown. Ties
 *  broken by first-seen order. */
/**
 * ADR 0056 §4: derive the styles the draft commit should carry, given the per-book preset and
 * the chip the user just tapped. Set union is wrong when the tapped chip is already pre-selected
 * — tapping a highlighted-preset chip must TOGGLE it off, not re-add it (a chip user taps to
 * deselect otherwise commits with the style still applied). A null tap (a colour swatch pick,
 * not a chip) just carries the preset through unchanged. Extracted so the toggle vs. union
 * decision is JVM-testable without standing up the ViewModel.
 */
internal fun combineDraftEmphasisStyles(
    preset: Set<com.riffle.core.models.EmphasisStyle>,
    tapped: com.riffle.core.models.EmphasisStyle?,
): Set<com.riffle.core.models.EmphasisStyle> = when {
    tapped == null -> preset
    tapped in preset -> preset - tapped
    else -> preset + tapped
}

/**
 * Heals every row whose stored `originFontFamily` is a bare generic CSS keyword — not only the
 * `serif` sentinel — to the probed real face [fontFamily]. Rows written as `sans-serif` (etc.)
 * by captures made while a reader Font pref was active are equally "no real captured value" and
 * must converge to the publisher's face once the book is next opened in Original mode
 * (elided-view-always-sans regression, *Taking Charge of ADHD*). The caller guarantees
 * [fontFamily] is itself never a generic ([noteBookBodyFontFamily]'s refusal guard), so this
 * can't churn sync on a book whose CSS legitimately computes to a bare generic. Top-level so a
 * JVM test can exercise the loop against [AnnotationStore] without standing up the ViewModel
 * (Readium's `Url` needs the real `android.net.Uri`).
 */
internal suspend fun healGenericOriginFonts(
    annotationStore: com.riffle.core.domain.AnnotationStore,
    sourceId: String,
    itemId: String,
    fontFamily: String,
): Int {
    // The store heal is an exact-match UPDATE, so enumerate every concrete form a polluted
    // capture can take: the bare keyword (paginated mode — Readium serializes generics
    // unquoted) plus single/double-quoted variants (continuous mode's
    // [ContinuousStyleInjector.buildHtmlStyleAttr] quotes every stack entry, and Chromium's
    // computed value preserves the quoting). Cased variants can't be produced by either
    // injector; render-side [realCapturedFontOrNull] still filters them defensively.
    val sentinels = GENERIC_CSS_FONT_KEYWORDS.flatMap { generic ->
        listOf(generic, "\"$generic\"", "'$generic'")
    }
    return sentinels.sumOf { sentinel ->
        runCatching {
            annotationStore.healSentinelOriginFontFamily(
                sourceId = sourceId,
                itemId = itemId,
                sentinel = sentinel,
                fontFamily = fontFamily,
            )
        }.getOrElse { 0 }
    }
}

internal fun pluralityOriginFont(chapters: List<ChapterElision>): String? =
    chapters.asSequence()
        .flatMap { it.highlights.asSequence() }
        .mapNotNull {
            // Skip bare generic keywords, not just the sentinel — a row stamped `sans-serif`
            // (captured while a reader font pref was active) must not win the vote and pin the
            // whole book's elided view to the pref face (elided-view-always-sans regression).
            realCapturedFontOrNull(it.originFontFamily)
        }
        .groupingBy { it }
        .eachCount()
        .maxByOrNull { it.value }
        ?.key
// Characters of textAfter used to build each highlight's context window for position
// disambiguation in the overlap-detection logic (see createHighlight).

/**
 * Whether Reading-Session tracking, ABS progress-sync PATCHes, and highlight/bookmark creation
 * gestures should run for this reader instance (ADR 0048, Task 8). Highlights mode displays a
 * synthesised, elided Publication built from stored highlights — it is not "reading" the real
 * book, so none of these side effects should fire against the ABS item or the annotation store.
 */
internal fun shouldRunReadingSideEffects(source: ReaderSource): Boolean =
    source != ReaderSource.Highlights

/**
 * Whether the continuous reader for [source] renders the elided (Highlights-mode) publication.
 * Wired into [EpubReaderScreen]'s `EpubNavigatorView` call so [ContinuousReaderView.chaptersBehind]
 * is raised for the elided path only (fix: prevent the short-middle-chapter backward↔forward
 * oscillation). `internal` + top-level so this exact mapping is unit-testable without a Composable
 * host — a regression that silently flipped this predicate would re-open the oscillation bug on
 * every elided open with no other visible symptom.
 */
internal fun isElidedContinuousReader(source: ReaderSource): Boolean =
    source == ReaderSource.Highlights


sealed class ReaderState {
    data object Loading : ReaderState()
    data class Ready(
        val publication: Publication,
        val title: String,
        val initialLocator: Locator?,
        /** The annotation id when this open was triggered by an annotation tap (openAtCfi flow).
         *  Continuous mode uses it to anchor the initial scroll against the DOM mark for the
         *  annotation — the precise post-reflow Y instead of char-fraction × measured-height. */
        val initialFocusAnnotationId: String? = null,
    ) : ReaderState()
    data class Error(val message: String) : ReaderState()
}

private const val PREPARING_MESSAGE = "Preparing narration…"
private const val PREPARING_SLOW_TIMEOUT_MS = 15_000L

class EpubReaderViewModel constructor(
    application: Application,
    itemId: String,
    source: com.riffle.feature.reader.highlights.ReaderSource,
    startReadaloudAtSecParam: Double,
    openAtCfiParam: String?,
    openAnnotationIdParam: String?,
    startTocHrefParam: String?,
    navServerIdParam: String?,
    private val libraryObserver: LibraryObserver,
    private val updateReadingProgressUseCase: UpdateReadingProgress,
    private val epubRepository: EpubRepository,
    private val assetRetriever: AssetRetriever,
    private val publicationOpener: PublicationOpener,
    private val readingSessionRepository: ReadingSessionRepository,
    private val timeProvider: TimeProvider,
    private val readerStateHolder: ReaderStateHolder,
    private val readaloudAudioRepository: ReadaloudAudioRepository,
    private val streamingSessionFactory: com.riffle.app.feature.reader.readaloud.ReadaloudStreamingSessionFactory,
    private val playerCoordinator: PlayerCoordinator,
    private val storytellerSyncController: StorytellerPositionSyncController,
    private val sourceRepository: SourceRepository,
    private val readaloudLinkRepository: ReadaloudLinkRepository,
    private val audioIdentityResolver: AudioIdentityResolver,
    private val audioPlaybackPreferencesStore: AudioPlaybackPreferencesStore,
    private val listeningPreferencesStore: ListeningPreferencesStore,
    private val connectivityObserver: ConnectivityObserver,
    private val readerSyncFactory: ReaderSyncFactory,
    private val readingPositionStore: ReadingPositionStore,
    // Sync-store views of the same position rows for the matched dual-write (ADR 0036): read this
    // book's reading row stamps and mirror the translated audiobook second onto the sibling row.
    private val readingSyncStore: com.riffle.core.domain.SyncPositionStore<String>,
    private val audioSyncStore: com.riffle.core.domain.SyncPositionStore<Double>,
    // While this reader is open it drives the book's reconciliation; the durable sweep must skip it
    // so it can't absorb a cross-device server-win the visible reader hasn't jumped to (ADR 0036).
    private val openReconcileTargets: com.riffle.core.sync.OpenReconcileTargets,
    private val readaloudResumeStore: ReadaloudResumeStore,
    private val annotationStore: AnnotationStore,
    private val emphasisPreferencesStore: com.riffle.core.domain.EmphasisPreferencesStore,
    private val annotationSyncController: com.riffle.core.data.AnnotationSyncController,
    private val nowPlayingStore: com.riffle.feature.player.NowPlayingStore,
    private val progressFlushScope: ProgressFlushScope,
    private val readaloudPreferencesStore: ReadaloudPreferencesStore,
    private val readingSpeedStore: ReadingSpeedStore,
    private val audiobookHandoffState: AudiobookHandoffState,
    private val sidecarStore: com.riffle.core.data.ReadaloudSidecarStore,
    private val formattingSessionFactory: FormattingSession.Factory,
    private val bookmarksControllerFactory: com.riffle.feature.reader.BookmarksController.Factory,
    private val searchControllerFactory: com.riffle.feature.reader.controllers.SearchController.Factory,
    private val wakeLockControllerFactory: com.riffle.feature.reader.controllers.WakeLockController.Factory,
    private val volumeKeyDispatcher: VolumeKeyDispatcher,
    private val cadenceController: com.riffle.feature.reader.cadence.CadenceController,
    private val positionOrchestratorFactory: PositionOrchestrator.Factory,
    private val annotationSessionFactory: com.riffle.feature.reader.AnnotationSession.Factory,
    private val readaloudSessionFactory: com.riffle.feature.reader.ReadaloudSession.Factory,
    private val readerSessionLifecycleFactory: com.riffle.app.feature.reader.session.ReaderSessionLifecycle.Factory,
    internal val logger: Logger,
    private val clock: Clock,
    val dispatchers: DispatcherProvider,
    private val highlightsPublicationFactory: HighlightsPublicationFactory,
    private val annotationDao: AnnotationDao,
    private val libraryItemDao: com.riffle.core.database.LibraryItemDao,
    private val highlightsResumeStore: HighlightsResumeStore,
    private val tocRepository: TocRepository,
    private val figuresInRangeResolver: FiguresInRangeResolver,
    private val catalogRegistry: com.riffle.core.catalog.CatalogRegistry,
    private val epubDownloadsStore: com.riffle.core.domain.LocalStore,
    private val epubCacheStore: com.riffle.core.domain.LocalStore,
    private val pdfExporter: HighlightsPdfExporter,
    private val dictionaryRepository: com.riffle.core.dictionary.DictionaryRepository,
    private val packStore: com.riffle.core.dictionary.PackStore,
    private val packDownloader: com.riffle.core.dictionary.PackDownloaderInterface,
    private val downloadManager: com.riffle.app.feature.library.DownloadManager,
    private val progressSweep: com.riffle.core.sync.ProgressSweep,
    private val readerChapterCache: ReaderChapterCache,
    private val publicationWarmCache: PublicationWarmCache,
) : AndroidViewModel(application) {

    private val _showKoFiNudge = MutableStateFlow(false)
    val showKoFiNudge: StateFlow<Boolean> = _showKoFiNudge

    // ReadingSessionCoordinator's per-call enabled gate reads this atomic; init below flips it once
    // the active Catalog's capability set is known (issue #439). Starts false so a coordinator tick
    // that fires before init completes stays a no-op — the coordinator won't heartbeat/flush until
    // the capability is confirmed.
    private val readingSessionsEnabled = java.util.concurrent.atomic.AtomicBoolean(false)

    // Once-per-(VM, book) flags + helper for the caption-annotation sweep. Split into two
    // separate flags — one for the Highlights-mode cleanup-only pass, one for the FullBook
    // full sweep (cleanup + legacy TYPE_IMAGE upgrade) — so a Highlights-first open followed
    // by a FullBook open in the same VM still runs the legacy upgrade. A single shared flag
    // would let whichever branch fired first consume it and skip the other. Declared BEFORE
    // the init block that launches openBook via viewModelScope so property initialization
    // (which runs in declaration order) can't leave them null when the launched coroutine
    // reads them (crash 2026-07-14).
    private val captionHighlightCleanupAttempted = java.util.concurrent.atomic.AtomicBoolean(false)
    private val legacyImageUpgradeAttempted = java.util.concurrent.atomic.AtomicBoolean(false)
    private val orphanEmphasisCleanupAttempted = java.util.concurrent.atomic.AtomicBoolean(false)
    private val captionHighlightUpgrader by lazy {
        CaptionHighlightUpgrader(annotationStore, spineStepOf = { spineIndex -> cfiSpineMap().spineStep(spineIndex) })
    }
    private var cfiSpineMapCache: Pair<Publication, CfiSpineMap>? = null
    private val cfiSpineRepairAttempted = java.util.concurrent.atomic.AtomicBoolean(false)

    // Set by the WebView-side body-font probe injected in [SELECTION_SPAN_TRACKER_JS] (issue
    // #484). Set-once — the first non-blank value the reader reports for the current book,
    // triggers a DB backfill of every legacy null-font row for the same book, and is cached so
    // subsequent chapter loads (which re-fire the tracker install) don't re-write the DB.
    //
    // Also consulted from [loadHighlightsPublication] as the fallback for `elidedBodyFontFamily`
    // when annotation-plurality yields no real captured font (issue: elided view forced to
    // serif when every existing annotation was stamped with the [FALLBACK_ORIGIN_FONT_FAMILY]
    // sentinel). Hoisted next to the other pre-init AtomicRefs so the `viewModelScope.launch {
    // openBook() }` in `init` doesn't touch a null field when Main.immediate reaches the
    // Highlights branch before this property has been initialised — same crash class as the
    // `legacyImageUpgradeAttempted` regression this comment block also documents at its
    // original site.
    private val bookBodyFontFamilyReported = java.util.concurrent.atomic.AtomicReference<String>("")

    // Formatting/typography/auto-scroll orchestrator — constructed with viewModelScope so
    // teardown is deterministic (the orchestrator's coroutines cancel when the VM is cleared).
    private val formatting: FormattingSession = formattingSessionFactory.create(viewModelScope).also {
        it.setDeviceDensity(application.resources.displayMetrics.density)
    }

    // WakeLock controller — derives keepScreenOn from prefs + hands-free running states
    // (Auto-Scroll + Cadence, issue #403). Cadence's state is attached separately because
    // WakeLockController's factory takes only the AutoScroll flow.
    private val wakeLock: com.riffle.feature.reader.controllers.WakeLockController =
        wakeLockControllerFactory.create(viewModelScope, formatting.autoScrollState).also {
            it.attachCadenceState(cadenceController.state)
        }

    // Bookmark observation + page-bookmarked detection. onScheduleSync delegates to
    // scheduleAnnotationSync() which is resolved lazily at call time.
    private val bookmarks: com.riffle.feature.reader.BookmarksController =
        bookmarksControllerFactory.create(viewModelScope, onScheduleSync = { scheduleAnnotationSync() })

    // Search execution, debounce, result navigation. Bound to the host navigator once the reader
    // screen constructs the AndroidEpubNavigator around the open publication (via [bindSearch]).
    private val search: com.riffle.feature.reader.controllers.SearchController =
        searchControllerFactory.create(viewModelScope)

    // Position orchestrator — owns the canonical reading-position stream and all hot-path state
    // (lastLocator, serverLocatorChannel, pendingServerJumpStamp, suppressNextServerLocator, etc.).
    private val position: PositionOrchestrator = positionOrchestratorFactory.create(viewModelScope)

    // Session lifecycle — owns Publication/epubFile/epubZip, matched-book cross-sync state
    // (readerSync + audiobookFollow + sourceId), and the close-sync guard. The VM keeps the
    // Compose-facing composer role: after lifecycle.open() returns Ready, the VM binds the
    // per-book collaborators (readaloud, position, bookmarks, annotationSession).
    private val lifecycle: com.riffle.app.feature.reader.session.ReaderSessionLifecycle =
        readerSessionLifecycleFactory.create(
            openPublication = { file -> openPublication(file) },
            cfiStringToLocator = { cfi -> cfiStringToLocator(cfi) },
            openLazy = { sourceId, itemId -> openLazyPublication(sourceId, itemId) },
        )

    // Readaloud session — owns readaloud state and leaf controls. Full extraction happens across
    // sub-tasks 8.1–8.5; each sub-task lifts more logic here from the VM.
    private val readaloud: com.riffle.feature.reader.ReadaloudSession =
        readaloudSessionFactory.create(
            scope = viewModelScope,
            snapshotPosition = { position.snapshotLastLocator()?.toReadaloudPosition() },
        ).also { session ->
            // Option-B provider seam (sub-task 8.2): session reads VM's live vars without setters.
            // itemId is wired in init {} because it is declared after readaloud in the class body.
            session.readerSyncProvider = { lifecycle.matchedSync.value?.readerSync }
            session.audiobookFollowProvider = { lifecycle.matchedSync.value?.audiobookFollow }
        }

    // Annotation session — owns highlight/annotation state, panel visibility, navigation channel,
    // sync lifecycle (syncOnOpen, live-pull loop, syncOnClose). Publication-dependent operations
    // (createHighlight, toggleBookmark, CFI build, annotationToRender) stay in the VM and are
    // injected as resolver lambdas at bind() time so the session stays Readium-import-free.
    private val annotationSession: AnnotationSession =
        annotationSessionFactory.create(
            scope = viewModelScope,
            startLiveSync = { sid, ns, iid ->
                annotationSyncController.startLiveSync(sid, ns, iid)
            },
            scheduleSync = { sid, ns, iid ->
                annotationSyncController.scheduleDebounce(sid, ns, iid)
            },
            syncOnOpen = { sid, ns, iid ->
                annotationSyncController.syncOnOpen(sid, ns, iid)
            },
            syncOnClose = { sid, ns, iid ->
                annotationSyncController.syncOnClose(sid, ns, iid)
            },
            mergeAfterEdit = { id, color, note ->
                mergeAdjacentIntoHighlight(id, color, note)
            },
            commitDraftWithNote = { note -> commitDraftFromNoteEditor(note) },
        )

    private val itemId: String = itemId

    // Which content this reader instance displays (ADR 0048).
    private val source: ReaderSource = source

    /** Public read of [source] for the screen layer to gate Readaloud/Rail UI (Task 9, ADR 0048). */
    val readerSource: ReaderSource get() = source

    private val startReadaloudAtSec: Double = startReadaloudAtSecParam
    private val openAtCfi: String? = openAtCfiParam
    private val openAnnotationId: String? = openAnnotationIdParam
    private val startTocHref: String? = startTocHrefParam
    private val navServerId: String? = navServerIdParam

    // Resolved source ID for this book, set in onOpenReady(). navServerId is preferred (it comes
    // directly from the nav arg); resolvedReaderServerId is the fallback for ABS-only books opened
    // without a sourceId nav arg. Used to thread the correct sourceId into runSyncCycle() so
    // progress is pushed even when sourceRepository.getActive() returns null.
    private var syncSourceId: String? = navServerId

    private val _state = MutableStateFlow<ReaderState>(ReaderState.Loading)
    val state: StateFlow<ReaderState> = _state

    private val _footnotePopup = MutableStateFlow<FootnotePopupState?>(null)
    val footnotePopup: StateFlow<FootnotePopupState?> = _footnotePopup

    // Fullscreen figure-zoom overlay state (feature: pressing on a figure opens it in a zoomed
    // viewer with dimmed background). Set from a JS hit-test payload posted by FigureTapScript;
    // reset when the user dismisses the overlay (tap-outside / system back).
    private val _figureZoom = MutableStateFlow<FigureZoomState?>(null)
    internal val figureZoom: StateFlow<FigureZoomState?> = _figureZoom

    /** Called by the reader glue with the raw JSON emitted by figure-tap.js. Parses and opens the
     *  overlay; malformed payloads are silently ignored (the JS may drift ahead of Kotlin). */
    fun onFigureTapPayload(payload: String) {
        val state = FigureTapMessageParser.parse(payload) ?: return
        _figureZoom.value = state
    }

    /** Dismiss the figure-zoom overlay (user tapped outside, pressed Back, etc). Idempotent. */
    fun dismissFigureZoom() {
        _figureZoom.value = null
    }

    private val _syncErrorEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val syncErrorEvents: SharedFlow<Unit> = _syncErrorEvents.asSharedFlow()

    // Highlights mode (ADR 0048) live DOM patch bus. Each per-annotation store change turns into
    // one [HighlightsDomPatch]; the screen collects and dispatches through the RendererBridge.
    // BUFFERED replay=0 — patches are stateless deltas; on subscribe we don't want stale events.
    // The extra buffer keeps rapid bursts (e.g. sync inserts N highlights) from suspending the
    // observer coroutine before the screen collector runs its first tick.
    private val _highlightDomPatches =
        MutableSharedFlow<com.riffle.feature.reader.highlights.HighlightsDomPatch>(
            extraBufferCapacity = 32,
        )
    val highlightDomPatches: SharedFlow<com.riffle.feature.reader.highlights.HighlightsDomPatch> =
        _highlightDomPatches.asSharedFlow()

    // Nav events the screen can't service itself — e.g. leaving the elided Highlights-mode reader
    // to open the real source book at a tapped highlight's CFI (Task 9, ADR 0048).
    private val _readerNavEvents = Channel<ReaderNavEvent>(Channel.BUFFERED)
    val readerNavEvents: Flow<ReaderNavEvent> = _readerNavEvents.receiveAsFlow()

    // Delegates to the session — the channel lives there now (sub-task 8.3).
    val pageTopProbeRequests: Flow<String> get() = readaloud.pageTopProbeRequests

    // Shared sync seam — same construction pattern in every reader ViewModel (#528).
    private val syncSession = ProgressSyncController(
        itemId = itemId,
        repository = readingSessionRepository,
        scope = viewModelScope,
        onSyncError = { _syncErrorEvents.tryEmit(Unit) },
    )

    private val readingSessionCoordinator = ReadingSessionCoordinator(
        scope = viewModelScope,
        enabled = { readingSessionsEnabled.get() },
    )

    private val readingSpeedSession = ReadingSpeedSession(
        clock = clock,
        readingSpeedStore = readingSpeedStore,
        scope = viewModelScope,
        enabled = { readingSessionsEnabled.get() },
    )

    private val positionSaveCoordinator = PositionSaveCoordinator<NavigatorPosition>(
        savePosition = { pos ->
            val cfi = pos.locatorJson
            val sid = navServerId ?: sourceRepository.getActive()?.id
            if (sid != null) epubRepository.saveReadingPosition(sid, itemId, cfi)
            // Matched book: reading is also listening — persist the translated audiobook position
            // locally so the durable sweep pushes the audio record too, without reopening (ADR 0036).
            readaloud.mirrorReadingToAudiobook(cfi)
        },
        updateProgress = { progress ->
            val sid = navServerId ?: sourceRepository.getActive()?.id
            if (sid != null) updateReadingProgressUseCase(sid, itemId, progress)
            else updateReadingProgressUseCase(itemId, progress)
        },
    )

    // ---- PositionOrchestrator delegations ---------------------------------------------------

    val serverLocatorEvents: Flow<Locator> = position.serverLocatorEvents.mapNotNull { it.toLocator() }
    val currentLocatorHref: StateFlow<String?> = position.currentLocatorHref
    val currentLocatorProgression: StateFlow<Float?> = position.currentLocatorProgression
    val currentLocatorTotalProgression: StateFlow<Float?> = position.currentLocatorTotalProgression
    val latestLocator: Locator? get() = position.snapshotLastLocator()?.toLocator()

    // The full href — possibly including a #fragment — of the last TOC entry the user
    // explicitly tapped. Readium's locator never carries fragments, so the TOC panel would
    // otherwise only highlight the parent chapter, never a subchapter anchored within the same
    // resource. Stale cross-resource hints are suppressed inside activeTocHref(), not here.
    private val _lastTocNavigatedHref = MutableStateFlow<String?>(null)

    // Best TOC href for the current position: prefers the fragment-carrying last-navigated hint
    // while the reader stays within the same resource; falls back to the bare locator href once
    // the user moves to a different spine item.
    val currentTocHref: StateFlow<String?> = combine(
        position.currentLocatorHref,
        _lastTocNavigatedHref,
    ) { locatorHref, lastTocHref ->
        com.riffle.feature.reader.activeTocHref(locatorHref, lastTocHref)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    // -----------------------------------------------------------------------------------------

    // publication, epubFile, epubZip, closeSyncDone, readerSync, audiobookFollow, readerSyncServerId
    // now live on [lifecycle] (issue #376). Reads route through lifecycle.publication.value and
    // lifecycle.matchedSync.value; teardown via lifecycle.onCleared().
    private val chapterHtmlCache = mutableMapOf<Int, String>()
    private val cfiChapterDocCache = mutableMapOf<Int, CfiChapterDocument>()

    // Key for the annotation render result cache — covers every field that affects the output of
    // annotationToRender so cache hits are only returned when the render would be byte-identical.
    private data class AnnotationRenderKey(
        val cfi: String,
        val textSnippet: String,
        val textBefore: String,
        val textAfter: String,
        val embeddedFigures: List<com.riffle.core.models.EmbeddedFigure>?,
        val color: String,
        val note: String?,
        val emphasisStyles: Set<com.riffle.core.models.EmphasisStyle>,
    )
    private val annotationRenderCache =
        mutableMapOf<String, Pair<AnnotationRenderKey, List<HighlightRender>>>()

    // Highlights mode only (Task 10, ADR 0048): the chapter grouping + resolved server id from the
    // last [openBook] build, kept so the resume-position collector below can map a synthesised-href
    // locator update back to a highlight id without rebuilding the Publication. Null in FullBook mode.
    private var lazyContainer: com.riffle.app.feature.source.oreilly.OReillyLazyContainer? = null
    private val _isLazyPublication = kotlinx.coroutines.flow.MutableStateFlow(false)

    private var highlightsResumeChapters: List<ChapterElision>? = null
    private var highlightsResumeServerId: String? = null
    // Plurality [AnnotationEntity.originFontFamily] across the currently-loaded elided chapters
    // (issue #484). Recomputed on every full elided rebuild in [loadHighlightsPublication] and
    // re-used as the `bookBodyFontFamily` fallback on partial re-renders (post-edit setChapterBytes)
    // so a chapter refreshed after a recolour keeps the same fallback face as its neighbours. Null
    // when no annotation on the book has a captured font yet — factory then emits no
    // font-family and the elided reader falls back to ReadiumCSS default (pre-fix behaviour).
    private var elidedBodyFontFamily: String? = null
    private var elidedBookTitle: String? = null
    // Highlights mode only: subscription to annotationStore.observeAnnotations so the elided
    // reader updates live when annotations change (colour/note/delete edits from anywhere, and
    // additions arriving via AnnotationSyncController's remote pull). Kept alive across the
    // per-chapter openBook() reruns that a structural rebuild triggers.
    private var highlightsObserverJob: Job? = null
    // Full snapshot of each annotation currently rendered in the elided reader — keyed by id.
    // The observer compares an incoming emission against this snapshot per-id to decide whether
    // to emit a targeted [HighlightsDomPatch] (colour/note/delete, in-chapter add) or fall back
    // to a full [reloadHighlightsView] rebuild (new-chapter add, chapter emptied, spine shape
    // change). Updated at the end of every openBook() and after each successful patch dispatch.
    private var highlightsRenderedById: Map<String, AnnotationEntity> = emptyMap()
    // Emphasis snapshot parallel to [highlightsRenderedById]: the union of EmphasisStyle values from
    // all live TYPE_EMPHASIS rows at each highlight's CFI, keyed by highlight id. Used to detect
    // emphasis changes between observer emissions so a SetEmphasis DOM patch is emitted and the
    // chapter bytes are rewritten without a full reload.
    private var highlightsRenderedEmphasisById: Map<String, Set<com.riffle.core.models.EmphasisStyle>> = emptyMap()
    // Handle to the currently-loaded Highlights Publication, kept so per-annotation patches can
    // rewrite ONE chapter's synthesised HTML in place (see [HighlightsPublicationHandle.setChapterBytes])
    // — so a subsequent chapter-back navigation still renders the fresh state without a rebuild.
    private var highlightsPublicationHandle:
        com.riffle.app.feature.reader.highlights.HighlightsPublicationHandle? = null
    // True after the navigator emits its first locator (the restored position on open).
    // The first emission is not new user progress — the position is already in DB — so we skip
    // the DB write to avoid stomping localUpdatedAt before the initial sync cycle runs.
    // Snapshot of the reading position taken when a FootnotePopup is shown; the popup's link-tap path
    // (see EpubReaderScreen + captureFootnotePopupLinkOrigin) promotes this into the pending field
    // before the external browser launches. Capturing here — not at link-tap — avoids reading a
    // [lastLocator] that the popup's overlay layout has already nudged off the user's page.
    private var footnotePopupOriginLocator: Locator? = null

    // Hold the screen on whenever EITHER the global preference says to OR Auto-Scroll is running
    // (ADR 0053 — a sleeping screen would visibly break a hands-free session).
    val keepScreenOn: StateFlow<Boolean> = wakeLock.keepScreenOn

    // ---- FormattingSession delegations ---------------------------------------------------------

    val autoScrollState: StateFlow<com.riffle.core.domain.autoscroll.AutoScrollState> =
        formatting.autoScrollState

    val autoScrollScrollDeltas: kotlinx.coroutines.flow.Flow<Int> = formatting.autoScrollScrollDeltas

    fun setAutoScrollPaused(paused: Boolean, cause: com.riffle.core.domain.autoscroll.PauseCause) =
        formatting.setAutoScrollPaused(paused, cause)

    fun reachedEndOfBookForAutoScroll() {
        formatting.reachedEndOfBookForAutoScroll()
    }

    fun dismissKoFiNudge() {
        _showKoFiNudge.value = false
    }

    fun startAutoScroll() {
        // Three-way mutual exclusion via the pure arbiter (ADR 0053 + issue #403). Compute the
        // fan-out first, apply it, then start the local feature. Routing through the arbiter
        // keeps the "who pauses whom" truth-table in one place — the reducer stays feature-local.
        applyArbiter(com.riffle.core.domain.cadence.Feature.AutoScroll)
        formatting.startAutoScroll()
    }

    fun stopAutoScroll() = formatting.stopAutoScroll()

    fun nudgeAutoScroll(by: Int) = formatting.nudgeAutoScroll(itemId, by)

    fun pauseAutoScroll(cause: com.riffle.core.domain.autoscroll.PauseCause) =
        formatting.pauseAutoScroll(cause)

    fun pauseAutoScrollIfRunning(cause: com.riffle.core.domain.autoscroll.PauseCause) =
        formatting.pauseAutoScrollIfRunning(cause)

    fun resumeAutoScrollIfPaused() = formatting.resumeAutoScrollIfPaused()

    fun resumeAutoScrollIfPausedBy(cause: com.riffle.core.domain.autoscroll.PauseCause) =
        formatting.resumeAutoScrollIfPausedBy(cause)

    fun pauseAutoScrollFromPill() = formatting.pauseAutoScrollFromPill()

    fun resumeAutoScrollFromPill() = formatting.resumeAutoScrollIfPaused()

    fun setReaderViewportWidthPx(px: Int) = formatting.setViewportWidthPx(px)

    private val _screenDimensionBucket = MutableStateFlow<ScreenDimensionBucket?>(null)

    /**
     * Called from the screen whenever [WindowSizeClass] changes (first composition + fold/rotate).
     * The initial call unblocks the init coroutine that awaits the first non-null value before
     * binding formatting prefs. Subsequent calls with a different bucket re-bind the formatting
     * session so each screen dimension gets its own independent row of preferences.
     */
    fun setScreenDimensionBucket(bucket: ScreenDimensionBucket) {
        val previous = _screenDimensionBucket.value
        _screenDimensionBucket.value = bucket
        if (previous != null && previous != bucket) {
            formatting.bindToBook(itemId, bucket)
        }
    }

    // ---- Cadence (issue #403 / ADR 0047) --------------------------------------------------------

    /**
     * The host-independent half of the session — quote accumulation, the `DomSentenceSource`
     * rebind, start-ref resolution and the default-speed binding — lives in `feature:reader`'s
     * [com.riffle.feature.reader.cadence.CadenceSession], shared with iOS.
     */
    private val cadenceSession = com.riffle.feature.reader.cadence.CadenceSession(
        controller = cadenceController,
        scope = viewModelScope,
        logger = logger,
        // Second defect fixed here: a HUD-pill or volume-key nudge moved the live ticker and
        // wrote nothing back, so the speed snapped to the stored `cadenceWpm` on the next open
        // while Auto-Scroll's identical gesture survived (FormattingSession.nudgeAutoScroll).
        persistWpm = { wpm ->
            formatting.updateFormatting(itemId, formatting.formattingPreferences.value.copy(cadenceWpm = wpm))
        },
    ).also { session ->
        // Defect fixed here: `CadenceController.setDefaultSpeed` had no production caller at all,
        // so `FormattingPreferences.cadenceWpm` never reached a running session and Cadence always
        // started at AutoScrollSpeed.Default (250 wpm) no matter what the Settings slider said.
        // Auto-Scroll's equivalent binding is FormattingSession's `autoScrollController
        // .setDefaultSpeed` collector; this is its twin, and it is shared so iOS gets it too.
        session.bindDefaultSpeed(
            formatting.formattingPreferences.map { it.cadenceWpm },
        )
    }

    val cadenceState: StateFlow<com.riffle.core.domain.cadence.CadenceState> = cadenceSession.state
    val cadenceCurrentFragment: StateFlow<String?> = cadenceSession.currentFragment

    val cadenceQuotes: StateFlow<Map<String, com.riffle.core.domain.SentenceQuote>> = cadenceSession.quotes

    /** True iff `Intl.Segmenter` is available in the reader WebView — the top-bar toggle hides when false. */
    private val _cadencePlatformSupported = MutableStateFlow(true)
    val cadencePlatformSupported: StateFlow<Boolean> = _cadencePlatformSupported.asStateFlow()

    /**
     * Fires when Cadence exhausts the current chapter. The reader screen observes this and asks
     * its active presenter (Continuous / Readium) to advance one chapter forward, then re-runs the
     * DOM tokenisation for the new chapter — see [onCadenceChapterTokenised].
     */
    val cadenceEndOfChapterEvents: SharedFlow<Unit> = cadenceSession.endOfChapterEvents

    /**
     * Called by the reader screen after JS returns the tokenised chapter's sentence map.
     * Rebinding a new source replaces the previous chapter's Cadence session — the ticker
     * discards its state, the fragment ordering is refreshed, and the next Start begins at s0.
     *
     * Empty maps are still bound so the top-bar toggle can appear on chapters that happen to have
     * zero readable sentences (unusual — front-matter blank pages); Cadence's onExhausted fires
     * immediately in that case and the reader advances to the next chapter.
     */
    fun onCadenceChapterTokenised(
        quotes: Map<String, com.riffle.core.domain.SentenceQuote>,
        hrefs: Map<String, String>,
    ) = cadenceSession.onChapterTokenised(quotes, hrefs)

    /**
     * Report the WebView's Intl.Segmenter feature-detect result. Updates the in-memory flag that
     * drives the reader's top-bar toggle AND persists the same flag to [FormattingPreferencesStore]
     * so the Settings screen (which can be opened before any book) hides its Cadence entry when
     * the current device's WebView doesn't support the feature.
     */
    fun setCadencePlatformSupported(supported: Boolean) {
        _cadencePlatformSupported.value = supported
        formatting.persistCadencePlatformSupported(supported)
    }

    /**
     * Carries chapter-href requests to the reader screen so it can probe the current page-top
     * sentence against the WebView. Mirrors Readaloud's `pageTopProbeRequests` (issue #403 spec:
     * "start from the sentence currently on screen — same as Readaloud"). The screen replies via
     * [onCadencePageTopResolved].
     */
    private val _cadencePageTopProbeChannel = kotlinx.coroutines.channels.Channel<String>(
        kotlinx.coroutines.channels.Channel.CONFLATED,
    )
    val cadencePageTopProbeRequests: Flow<String> = _cadencePageTopProbeChannel.receiveAsFlow()

    /**
     * Called by the reader screen once the WebView resolves the first Cadence-tokenised sentence
     * visible on [href]'s current page (`fragmentId` = "cd-N", or null when none could be
     * located). Starts Cadence from there.
     *
     * When the probe fails ([fragmentId] is null/blank) we fall back to the first fragment of
     * the CURRENT chapter — see [resolveCadenceStartRef]. Falling through to the ticker's own
     * "startIndex = 0" default would jump to cd-0 of the merged cross-chapter history, i.e. the
     * first sentence of whichever chapter was tokenised first this session — usually several
     * pages behind the user, which then triggers a Readium auto-scroll to the decoration.
     */
    fun onCadencePageTopResolved(href: String, fragmentId: String?) =
        cadenceSession.onPageTopResolved(href, fragmentId)

    /**
     * Start Cadence — pauses Readaloud and Auto-Scroll first (mutual exclusion per issue #403),
     * then emits a page-top probe request. The reader screen resolves the current page's first
     * visible sentence and replies via [onCadencePageTopResolved], which finally dispatches the
     * Start event. Mirrors Readaloud's `startReadaloud` flow — same plumbing, same semantics.
     */
    fun startCadence() {
        applyArbiter(com.riffle.core.domain.cadence.Feature.Cadence)
        val href = position.currentLocatorHref.value
        logger.d(com.riffle.core.logging.LogChannel.Cadence) {
            "VM.startCadence currentLocatorHref=$href " +
                "tokenisedChapters=${cadenceSession.chapterHrefs.values.distinct().size}"
        }
        if (href == null) {
            // No known locator yet — dispatch Start directly; ticker falls back to cd-0.
            cadenceSession.startWithoutProbe()
            return
        }
        _cadencePageTopProbeChannel.trySend(href)
    }

    fun stopCadence() = cadenceSession.stop()

    /**
     * Nudge the live Cadence speed AND persist the result, exactly as [nudgeAutoScroll] does.
     *
     * The nudge used to be live-only: the HUD pill's ±, and the volume keys while Cadence runs,
     * moved the ticker but wrote nothing back, so the speed snapped to the stored `cadenceWpm`
     * on the next book open while Auto-Scroll's identical gesture survived.
     */
    fun nudgeCadence(by: Int) =
        cadenceSession.nudge(by, formatting.formattingPreferences.value.cadenceWpm)

    fun pauseCadence(cause: com.riffle.core.domain.cadence.PauseCause) =
        cadenceSession.pauseFor(cause)

    fun resumeCadenceIfPaused() = cadenceSession.resumeIfPaused()

    fun setCadencePaused(
        paused: Boolean,
        cause: com.riffle.core.domain.cadence.PauseCause,
    ) = cadenceSession.setPaused(paused, cause)

    /**
     * Snapshot the currently-running feature and apply [com.riffle.core.domain.cadence.onStart]'s
     * pause fan-out. Called before dispatching a Start event to [starting]'s own controller.
     *
     * The current-feature snapshot has an at-most-one invariant guaranteed by the arbiter itself
     * — the last successful startX() call would have paused any prior running feature. In the
     * event of a race we pick the highest-priority winner (Cadence > AutoScroll > Readaloud) so
     * the pause fan-out is deterministic.
     */
    private fun applyArbiter(starting: com.riffle.core.domain.cadence.Feature) {
        // Park every other occupying feature before [starting] activates (fan-out, not single
        // winner — a Cadence paused by a now-playing Readaloud means two can be non-Idle at once).
        // Cadence/Auto-Scroll are stopped (no cross-feature auto-resume, else the HUD pill lingers
        // resumable into a double-run); Readaloud is paused (its audio resumes where it was, and its
        // own playback-state collector re-parks the others on resume — ADR 0044 / issue #403).
        com.riffle.core.domain.cadence.runArbiterOnStart(
            starting = starting,
            cadence = cadenceSession.state.value,
            autoScroll = formatting.autoScrollState.value,
            readaloudPlaying = playerCoordinator.state.value.connected && playerCoordinator.state.value.isPlaying,
            stopAutoScroll = formatting::stopAutoScroll,
            stopCadence = cadenceSession::stop,
            pauseReadaloud = playerCoordinator::pause,
        )
    }

    // ---- VolumeKeyDispatcher delegations -----------------------------------------------------------

    val volumeKeyNavigationEnabled = volumeKeyDispatcher.volumeKeyNavigationEnabled
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    val invertVolumeKeys = volumeKeyDispatcher.invertVolumeKeys
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val skipIntervalSec: StateFlow<Double> = listeningPreferencesStore.skipIntervalSeconds
        .map { it.toDouble() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, ListeningPreferencesStore.DEFAULT_SKIP_INTERVAL_SECONDS.toDouble())

    val rewindIntervalSec: StateFlow<Double> = listeningPreferencesStore.rewindIntervalSeconds
        .map { it.toDouble() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, ListeningPreferencesStore.DEFAULT_REWIND_INTERVAL_SECONDS.toDouble())

    private val rewindOnResumeSec: StateFlow<Double> = listeningPreferencesStore.rewindOnResumeSeconds
        .map { it.toDouble() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, ListeningPreferencesStore.DEFAULT_REWIND_ON_RESUME_SECONDS.toDouble())

    val volumeNavEvents: SharedFlow<VolumeNavEvent> = volumeKeyDispatcher.volumeNavEvents

    // Raw user-picked prefs (theme = Auto stays as Auto) — feeds the FormattingPanel chip selection.
    val formattingPreferences: StateFlow<FormattingPreferences> = formatting.formattingPreferences

    // Resolved prefs (Auto theme replaced by concrete colour) — feeds Readium and the palette.
    val effectiveFormattingPreferences: StateFlow<FormattingPreferences> =
        formatting.effectiveFormattingPreferences

    val hasBookOverrides: StateFlow<Boolean> = formatting.hasBookOverrides

    val formattingPreferencesReady: StateFlow<Boolean> = formatting.formattingPreferencesReady

    // ---- SearchController delegations -----------------------------------------------------------

    val isSearchActive: StateFlow<Boolean> = search.isSearchActive
    val searchQuery: StateFlow<String> = search.searchQuery
    val searchResults: StateFlow<List<NavigatorSearchMatch>> = search.searchResults
    val currentSearchIndex: StateFlow<Int> = search.currentSearchIndex
    val searchNavigationEvents: Flow<LocatorJson> = search.searchNavigationEvents

    /**
     * Bind the shared [SearchController] to the host navigator. Called by [EpubReaderScreen] once the
     * [AndroidEpubNavigator] wrapping the open publication + presenter exists, so queries route
     * through [EpubNavigatorInterface.search] (navigator-agnostic, shared with iOS).
     */
    fun bindSearch(navigator: com.riffle.feature.reader.EpubNavigatorInterface) = search.bind(navigator)

    /** True when the open publication is a lazy (per-chapter streaming) O'Reilly book.
     *  Lazy publications have no search service — use this to show a "Download to search" hint. */
    val isLazyPublication: kotlinx.coroutines.flow.StateFlow<Boolean> = _isLazyPublication

    // ---- Readaloud (ADR 0027) ----------------------------------------------------------------

    // isStorytellerService and readerServerId now live on [lifecycle] (issue #376). The single
    // remaining read site (annotation binding) captures activeServer + isStorytellerService from
    // the Ready payload directly.

    // ---- Annotations (ADR 0028 / ADR 0029) -------------------------------------------------------

    // The ABS server hosting this item; annotations key on it together with itemId. Resolved once
    // the active server is known. Null on the Storyteller-only / Readaloud side, where annotations
    // are absent.
    private var annotationServerId: String? = null

    // ABS-side stable account identity for [annotationServerId], used by AnnotationSyncController
    // as the cross-device sync namespace (the local servers.id is a per-device UUID and would
    // hide other devices' files). Resolved alongside [annotationServerId] on book open;
    // remains null if the active server isn't ABS, the row hasn't been backfilled, or the
    // backfill /api/me call fails offline — in which case sync is skipped, not broken.
    private var annotationNamespace: String? = null

    // ---- AnnotationSession delegations -------------------------------------------------------

    // Highlights exist only while reading the ABS side. False on a Storyteller-only book — the
    // "Highlight" affordance must not appear there (ADR 0028).
    val annotationsAvailable: StateFlow<Boolean> = annotationSession.annotationsAvailable

    val highlightRenders: StateFlow<List<HighlightRender>> = annotationSession.highlightRenders

    /** ADR 0056: live emphasis rows for the current book. Screen reads this to derive which
     *  B/I/U/S chips are active for the highlight the sheet is open on. Kept out of
     *  [annotations] to keep the review-surface panel piggyback-clean. */
    val emphasisPool: StateFlow<List<com.riffle.core.models.Annotation>> = annotationSession.emphasisPool

    /** ADR 0056 §4: per-book last-used emphasis set, delegated so the screen can preview it as
     *  chip pre-selection when the sheet opens on a draft. */
    val lastUsedEmphasisStyles: StateFlow<Set<com.riffle.core.models.EmphasisStyle>> =
        annotationSession.lastUsedEmphasisStyles

    /** ADR 0056 §4: per-book last-used highlight colour, delegated so the screen can preview it
     *  as the swatch row's pre-selection when the sheet opens on a draft. Pair with
     *  [draftColorCleared] — when true the ∅ swatch is pre-selected instead. */
    val lastUsedHighlightColor: StateFlow<com.riffle.core.models.HighlightColor> =
        annotationSession.lastUsedHighlightColor

    /** `true` only while the user has explicitly cleared the CURRENT draft's colour (∅ swatch), so
     *  the swatch row pre-selects the crossed circle. Draft-local and non-persisted — deliberately
     *  not a per-book sticky preference, which used to make every new highlight discard on close. */
    val draftColorCleared: StateFlow<Boolean> = annotationSession.draftColorCleared

    /** ADR 0056 §4: the in-flight [AnnotationSession.DraftAnnotation], if any. The screen reads
     *  this so the DOM emphasis injector can preview bold/italic on the pending selection using
     *  the draft's [AnnotationSession.DraftAnnotation.textSnippet] + [AnnotationSession.DraftAnnotation.textBefore]
     *  before commit. Without this, the sheet's chip pre-selection wouldn't visually match the
     *  text ("chip is checked, but the text isn't bold"). */
    val draftAnnotation: StateFlow<AnnotationSession.DraftAnnotation?> =
        annotationSession.draftAnnotation

    /** Highlight whose actions popup should be open (just-created or tapped), else null. */
    val highlightToEdit: StateFlow<HighlightEditTarget?> = annotationSession.highlightToEdit

    private fun IntRect.toAnchorRect() = AnchorRect(left, top, right, bottom)

    fun openHighlightActions(id: String, anchorRect: IntRect) =
        annotationSession.openHighlightActions(annotationIdOf(id), anchorRect.toAnchorRect())

    /** ADR 0056 §4: commitDraft-only variant that marks the target as "just created from a
     *  draft", so the tombstone-on-empty check in [AnnotationSession.dismissHighlightActions]
     *  knows this row is a candidate for GC if the user leaves it empty. Existing annotations
     *  opened by a tap use the plain overload above and never get auto-tombstoned. */
    private fun openHighlightActionsJustCreated(id: String, anchorRect: IntRect) =
        openHighlightActionsJustCreated(id, anchorRect.toAnchorRect())

    private fun openHighlightActionsJustCreated(id: String, anchorRect: AnchorRect) =
        annotationSession.openHighlightActions(
            annotationIdOf(id),
            anchorRect,
            justCreatedFromDraft = true,
        )

    /** Opens the popup in note-only read mode (no colour pickers, no delete). Used by the margin glyph. */
    fun openNoteReader(id: String, anchorRect: IntRect) =
        annotationSession.openNoteReader(annotationIdOf(id), anchorRect.toAnchorRect())

    /**
     * Strip the segment suffix (`#segN`) from a decoration id so tap dispatch resolves to the
     * underlying annotation. A cross-figure highlight paints as multiple decorations — one per
     * text segment either side of the figure — with ids `"<annotationId>#seg0"`, `"…#seg1"`, …;
     * see `annotationToRender`. Non-segmented decorations pass through unchanged.
     */
    private fun annotationIdOf(decorationId: String): String = decorationId.substringBefore('#')

    /**
     * Dismiss the highlight-actions popup.
     *
     * ADR 0056 §4 (updated 2026-07-19): for a pending DRAFT, dismissing without an explicit swatch
     * or chip tap now COMMITS the draft in the per-book last-used state — colour = last-used
     * colour (or `∅` if the user's last pick was ∅), emphasis = last-used set — instead of
     * discarding. Only a preset of `∅` + no emphasis discards; otherwise the pre-selected state
     * shown in the popup would be a lie ("chip checked but annotation vanished on tap-outside").
     * The trash icon still routes through [deleteHighlight] → [AnnotationSession.discardDraft].
     */
    fun dismissHighlightActions() {
        val target = annotationSession.highlightToEdit.value
        if (target?.id == com.riffle.feature.reader.AnnotationSession.DRAFT_ANNOTATION_ID) {
            val draftColorCleared = annotationSession.draftColorCleared.value
            val presetEmphasis = annotationSession.lastUsedEmphasisStyles.value
            if (shouldAutoCommitDraftOnDismiss(draftColorCleared, presetEmphasis)) {
                val colorToken = if (draftColorCleared) "" else annotationSession.lastUsedHighlightColor.value.token
                // Clear the edit target synchronously so the popup disappears on the next frame
                // without waiting for the commitDraft suspend chain (readChapterHtml + Room writes +
                // DataStore writes). The draft itself is cleared by consumeDraft() inside commitDraft.
                annotationSession.forceCloseHighlightEditTarget()
                viewModelScope.launch { commitDraft(initialColor = colorToken, keepSheetOpen = false) }
                return
            }
        }
        annotationSession.dismissHighlightActions()
    }

    /** Note-editor target — non-null while the note-editor dialog is open. */
    val noteEditorTarget: StateFlow<HighlightEditTarget?> = annotationSession.noteEditorTarget

    fun openNoteEditor(id: String, anchorRect: IntRect) =
        annotationSession.openNoteEditor(id, anchorRect.toAnchorRect())

    fun commitNoteEdit(id: String, note: String?) {
        viewModelScope.launch { annotationSession.commitNoteEdit(id, note) }
    }

    fun cancelNoteEdit() = annotationSession.cancelNoteEdit()

    // ---- Readaloud state delegations (state now lives in the session) -----------------------

    val readaloudAvailable: StateFlow<Boolean> get() = readaloud.readaloudAvailable

    val readaloudVisible: StateFlow<Boolean> get() = readaloud.readaloudVisible

    val readaloudOpen: StateFlow<Boolean> get() = readaloud.readaloudOpen

    val audiobookItemId: StateFlow<String?> get() = readaloud.audiobookItemId

    /** SourceId for the linked audiobook — same source as the ebook being read. */
    val audiobookSourceId: String? get() = navServerId

    // Mirrors the controller's playback state for the mini-player controls.
    val playbackState: StateFlow<ReadaloudController.PlaybackState> = playerCoordinator.state

    // The text fragment currently narrated — drives the synced highlight. Null clears it.
    val activeFragmentRef: StateFlow<String?> = playerCoordinator.activeFragmentRef

    // How far the live position has advanced through the narrated sentence — drives intra-sentence
    // page turns when a sentence spans more than one paginated column.
    val narrationProgress: StateFlow<PlayerCoordinator.NarrationProgress?> = playerCoordinator.narrationProgress

    /**
     * Cadence's analogue of [narrationProgress]: fuses the current cd-N fragment with the
     * ticker's dwell-progress fraction so the intra-column-follow LaunchedEffect can drive
     * page turns mid-sentence in paginated mode the same way Readaloud does. When Cadence
     * isn't running this stays null and the screen's mutex-OR selects Readaloud's flow instead.
     *
     * Reuses [PlayerCoordinator.NarrationProgress] verbatim — the intra-column-follow effect
     * only cares about `(fragmentRef, fraction)` and treats both drivers identically. Any short
     * `cd-N` sentence whose text wraps across the column boundary will get its second half
     * revealed on the next column just before the ticker advances — same behaviour readers
     * already have with Readaloud.
     */
    val cadenceNarrationProgress: StateFlow<PlayerCoordinator.NarrationProgress?> = combine(
        cadenceSession.currentFragment,
        cadenceSession.currentProgress,
    ) { ref, fraction ->
        if (ref != null && fraction != null) PlayerCoordinator.NarrationProgress(ref, fraction) else null
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    // ---- Readaloud state delegations (state now lives in the session — sub-task 8.3) -------------

    val sentenceQuotes: StateFlow<Map<String, com.riffle.core.domain.SentenceQuote>> get() = readaloud.sentenceQuotes

    val readaloudHighlightColor: StateFlow<HighlightColor>
        get() = readaloud.readaloudHighlightColor

    val sentenceChapters: StateFlow<Map<String, String>> get() = readaloud.sentenceChapters

    val downloadPromptBytes: StateFlow<Long?> get() = readaloud.downloadPromptBytes

    val readaloudBarMessage: StateFlow<String?> get() = readaloud.readaloudBarMessage

    val downloadProgress: StateFlow<Float?> get() = readaloud.downloadProgress

    init {
        // Propagate isPlaying changes from the session to ReaderStateHolder (volume-key routing).
        // The sentence-quote build on isPlaying is now handled by the session's own init observer.
        readaloud.onAudioPlayingChanged = { isPlaying -> readerStateHolder.isAudioPlaying = isPlaying }
        viewModelScope.launch {
            cadenceState.collect { readerStateHolder.isCadenceSpeedAdjustable = it.isSpeedAdjustable }
        }
        // Wire the Storyteller pulled-locator callback once — position is constructed by this point.
        readaloud.storytellerServerLocatorCallback = { locatorJson ->
            try {
                val locator = org.readium.r2.shared.publication.Locator.fromJSON(org.json.JSONObject(locatorJson))
                if (locator != null) position.requestServerJump(locator.toNavigatorPosition())
            } catch (_: Exception) { }
        }
        // Issue #439: ReadingSessionCoordinator no-ops until the active Source is confirmed to
        // provide ReadingSessionsCapability. LocalFiles (no capability) never enables sessions;
        // ABS flips it on once its Catalog resolves.
        viewModelScope.launch {
            // Key on the book's own Source, not the currently-active one — a reader can outlive
            // a Source switch (issue #439 / ADR 0048). Fall back to the active Source when nav
            // didn't carry a sourceId (normal FullBook open), matching the resolution pattern
            // used elsewhere in this VM. Raw `is` check in place of the inline has<T>() extension —
            // see LibraryItemsViewModel.tabVisibility for the JVM-target rationale.
            val sourceId = navServerId ?: sourceRepository.getActive()?.id
            val catalog = sourceId?.let { catalogRegistry.forSourceId(it) }
            readingSessionsEnabled.set(catalog is com.riffle.core.catalog.ReadingSessionsCapability)
        }
        // Lazy-publication prefetch: when the reader is on a lazy publication (O'Reilly), kick off
        // background download of the next chapter each time the current chapter href changes.
        viewModelScope.launch {
            position.currentLocatorHref.collect { href ->
                val c = lazyContainer ?: return@collect
                val index = c.pub.spine.indexOfFirst { it.fullPath == href }
                if (index >= 0) c.prefetchNext(index)
            }
        }
        viewModelScope.launch {
            com.riffle.feature.designsystem.collectKoFiProgressionNudge(currentLocatorTotalProgression) {
                _showKoFiNudge.value = true
            }
        }
        viewModelScope.launch {
            // Sequential: formatting prefs must be available before openBook() so the
            // navigator never sees the stateIn default on first paint (FormattingSession.bindToBook
            // waits for effectiveFormattingPreferences to reflect the loaded value).
            // Await the screen's first WindowSizeClass push so prefs are keyed by the actual
            // on-screen dimension from the first frame rather than a guess.
            _screenDimensionBucket.filterNotNull().first()
            // Re-read the current value: a rotation may have pushed a newer bucket between the
            // time first() returned and now. setScreenDimensionBucket only calls bindToBook when
            // previous!=null, so the init coroutine must pick up the latest value here rather
            // than the stale one captured by first().
            // Key formatting on the book's own source, not the currently-active one — a book
            // opened from the Riffle source view carries its real sourceId in navServerId.
            val formattingSourceId = navServerId ?: sourceRepository.getActive()?.id
            formatting.bindToBook(itemId, checkNotNull(_screenDimensionBucket.value), formattingSourceId)
            openBook()
        }
        // Readaloud start ⇒ stop Auto-Scroll (mutual exclusion, ADR 0044). Stop (not Pause):
        // pausing would leave an invisible Auto-Scroll session waiting to silently resume on
        // Readaloud stop — the surprise the ADR was written to head off.
        viewModelScope.launch {
            playerCoordinator.state
                .map { it.isPlaying }
                .distinctUntilChanged()
                .collect { playing ->
                    formatting.onPlaybackStateChanged(playing)
                    // Cadence half of the mutual-exclusion pair (issue #403): Readaloud playing
                    // pauses a running Cadence. Pause (not Stop): a Readaloud tap-pause should
                    // let the user resume Cadence exactly where it was.
                    if (playing) {
                        cadenceSession.pauseFor(
                            com.riffle.core.domain.cadence.PauseCause.ReadaloudStarted,
                        )
                    }
                }
        }
        // Panel-open pause/resume is driven from the screen layer (it knows about
        // showFormattingPanel / tocVisible / annotationsPanelVisible / isSearchActive),
        // see [setAutoScrollPaused] below.
        viewModelScope.launch {
            if (!shouldRunReadingSideEffects(source)) return@launch
            syncSession.serverPositionEvents.collect { serverProgress ->
                val locator = serverProgressToLocator(serverProgress) ?: return@collect
                // An explicit openAtCfi (annotation tap / search hit) takes precedence over server
                // sync on first open — otherwise ABS's last-read position races in and yanks the
                // reader away from the annotation to wherever the user was reading last.
                // Suppress/emit logic delegated to the orchestrator.
                position.requestServerJumpWithSuppressCheck(
                    locator.toNavigatorPosition(),
                    serverStamp = serverProgress.lastUpdate.takeIf { it > 0L },
                )
            }
        }
        // Highlights mode only (Task 10, ADR 0048): persist the highlight the reader is currently
        // showing so reopening the book resumes near it. Device-local — never synced. Chapter-level
        // precision only: see [highlightsResumeAnnotationIdForHref]'s docstring for why a stable
        // per-highlight href isn't available.
        viewModelScope.launch {
            if (source != ReaderSource.Highlights) return@launch
            highlightsResumeHrefUpdates(position.currentLocator.mapNotNull { it?.href })
                .collect { href ->
                    val sourceId = highlightsResumeServerId ?: return@collect
                    val chapters = highlightsResumeChapters ?: return@collect
                    val annotationId = highlightsResumeAnnotationIdForHref(chapters, href) ?: return@collect
                    highlightsResumeStore.setLastHighlightId(sourceId, itemId, annotationId)
                }
        }
        // NOTE: The sentence-quote build on isPlaying and the audiobook-follow push loop are now
        // owned by ReadaloudSession's own init block (sub-task 8.4). The isPlaying→ReaderStateHolder
        // bridge is wired above via readaloud.onAudioPlayingChanged.
        // NOTE: Source resolution + readaloud.bind() + annotation bind() are all done inside
        // openBook() (Option α), so they run sequentially in a single suspending coroutine.
    }

    private suspend fun openBook() {
        // Clear per-chapter and render caches so reloadHighlightsView() picks up the rebuilt
        // spine rather than returning Documents/renders from the previous publication layout.
        chapterHtmlCache.clear()
        cfiChapterDocCache.clear()
        annotationRenderCache.clear()
        // Highlights mode (ADR 0048): the reader displays a synthesised, elided Publication built
        // from this book's stored highlights rather than the real ABS EPUB container. Diverted
        // before lifecycle.open() so the ABS fetch, matched-sync resolution, readaloud binding, and
        // annotation-sync wiring (all Task 8/9 concerns) never run for this reader instance.
        if (source == ReaderSource.Highlights) {
            val sourceId = navServerId ?: sourceRepository.getActive()?.id
            if (sourceId == null) {
                _state.value = ReaderState.Error("No active source")
                return
            }
            // Duplicate-caption cleanup (2026-07-14, follow-up to the caption-annotation shape).
            // FullBook's onOpenReady runs the full sweep, but Highlights mode is opened directly
            // from the Annotations tab and never hits onOpenReady — without this pass, duplicate
            // caption HIGHLIGHTs the FullBook path could produce stay stacked in the elided view
            // ("the captions are still doubled" reproduced on AVD 5554). Fires once per (VM,
            // book) via [captionHighlightCleanupAttempted]'s CAS. Uses a DIFFERENT flag from
            // FullBook's [legacyImageUpgradeAttempted] so a Highlights-first-then-FullBook open
            // in the same VM still runs the legacy upgrade.
            if (captionHighlightCleanupAttempted.compareAndSet(false, true)) {
                val liveAnnotations = runCatching {
                    annotationStore.observeAnnotations(sourceId, itemId).first()
                }.getOrDefault(emptyList())
                val merged = runCatching {
                    captionHighlightUpgrader.cleanupDuplicatesOnly(liveAnnotations)
                }.getOrDefault(0)
                if (merged > 0) {
                    logger.d(LogChannel.HighlightMerge) {
                        "caption-highlight cleanup (highlights-mode) sourceId=$sourceId itemId=$itemId merged=$merged"
                    }
                    scheduleAnnotationSync()
                }
            }
            val rows = annotationDao.getForItem(sourceId, itemId)
            val toc = tocRepository.getCachedToc(sourceId, itemId)?.second.orEmpty()
            // Join TYPE_EMPHASIS styles onto their paired TYPE_HIGHLIGHT rows so the elided view
            // renders user-applied formatting (bold/italic/underline/strike) and omits the accent
            // bar for ∅-color emphasis-only annotations (see appendTextHighlight).
            val rowsForElided = joinEmphasisStylesToHighlights(rows)
            val chapters = buildChapterElisions(rowsForElided, toc)
            // Belt-and-braces guard against Readium's EpubNavigatorFragment hard-crashing on an
            // empty readingOrder ("List is empty" at EpubNavigatorFragment.<init>). Same
            // guard we already use post-delete via [reloadOrCloseHighlightsAfterDelete] — here
            // it fires on INITIAL open if the DAO handed us an all-soft-deleted book.
            if (chapters.isEmpty()) {
                _readerNavEvents.send(ReaderNavEvent.CloseEmptyHighlights)
                return
            }
            highlightsResumeChapters = chapters
            highlightsResumeServerId = sourceId
            // Snapshot what we just rendered so the observer can diff each incoming emission
            // per-annotation and pick the right response: targeted DOM patch for a colour/note/
            // delete/in-chapter-add, or a full rebuild for a structural change. Filter to
            // TYPE_HIGHLIGHT and TYPE_IMAGE (both are rendered in the elided view); exclude
            // TYPE_BOOKMARK / TYPE_EMPHASIS so a bookmark add/remove or emphasis row doesn't appear
            // as a "removed" id on the first emission and trigger the structural-change path that
            // would loop reloadHighlightsView (issue: elided-view infinite load + repeated WebDAV
            // pushes when the book has bookmarks).
            val emphasisByCfi = rows
                .filter { it.type == AnnotationEntity.TYPE_EMPHASIS && !it.deleted }
                .groupBy { it.cfi }
                .mapValues { (_, emphRows) ->
                    emphRows.flatMap {
                        com.riffle.core.models.EmphasisStyle.decode(it.emphasisStyles).orEmpty()
                    }.toSet()
                }
            highlightsRenderedById = rows
                .filter {
                    (it.type == AnnotationEntity.TYPE_HIGHLIGHT || it.type == AnnotationEntity.TYPE_IMAGE) &&
                        !it.deleted
                }
                .associateBy { it.id }
            highlightsRenderedEmphasisById = highlightsRenderedById.mapValues { (_, ann) ->
                emphasisByCfi[ann.cfi] ?: emptySet()
            }
            // Start observing (once per (sourceId, itemId)). Kept alive across the openBook()
            // reruns triggered by reloadHighlightsView, since cancelling and re-launching each
            // rebuild would drop emissions during the Loading→Ready gap.
            ensureHighlightsObserver(sourceId, itemId)
            // Book title composed as "<real title> — Annotations" so the reader's own top-bar
            // label makes clear which book's highlights are shown. Falls back to plain "Annotations"
            // when the local library_items row is gone (orphaned book).
            val realBookTitle = libraryItemDao.getById(sourceId, itemId)?.title
            elidedBookTitle = realBookTitle
            // Fallback body-font for excerpts whose annotation has null `originFontFamily`
            // (legacy rows, W3C sync ingest). Pick the plurality font across the captured set —
            // it converges to the book's dominant face as the user creates new annotations.
            // When plurality is null (every captured value is blank or the sentinel), fall back
            // to whatever the full-book WebView reported this VM session; this heals books whose
            // annotation set is dominated by sentinel-stamped rows (bookmarks / caption
            // highlights created without a prior selection). Only null (both plurality AND
            // in-memory probe unknown) means "emit no `font-family`, ReadiumCSS default wins" —
            // pre-issue-484 behaviour and the pre-regression rendering for chapter titles.
            elidedBodyFontFamily = pluralityOriginFont(chapters)
                ?: realCapturedFontOrNull(
                    bookBodyFontFamilyReported.get(),
                )
            // Serve figure bytes from the source EPUB (if it's been downloaded) so annotated
            // figures render as their real image in the elided view instead of the "[figure
            // image not captured]" placeholder. Highlights mode never runs the normal
            // lifecycle.open() path, so the reader has no Readium `Publication` in hand —
            // ZipEpubResourceFetcher bypasses Readium and reads entries directly from the local
            // EPUB. Fetcher lives only across [buildHandle] since bytes are staged/encoded
            // during that call; safe to close immediately after.
            // Prefer the downloaded copy (persisted, guaranteed present); fall back to the cache
            // (short-lived, populated on every reader open for streaming books). Either works to
            // extract raster bytes for the elided view.
            val localEpub = epubDownloadsStore.get(sourceId, itemId)
                ?: epubCacheStore.get(sourceId, itemId)
            val figureFetcher = localEpub?.let(
                com.riffle.app.feature.reader.highlights.ZipEpubResourceFetcher::open,
            )
            val handle = try {
                highlightsPublicationFactory.buildHandle(
                    sourceId = sourceId,
                    itemId = itemId,
                    bookTitle = realBookTitle?.let { "$it — Annotations" },
                    chapters = chapters,
                    bookBodyFontFamily = elidedBodyFontFamily,
                    resourceFetcher = figureFetcher
                        ?: com.riffle.app.feature.reader.highlights.ResourceFetcher { null },
                    emphasisBarCss = emphasisBarCss,
                )
            } finally {
                figureFetcher?.close()
            }
            highlightsPublicationHandle = handle
            val pub = handle.publication
            // Per-device resume (Task 10, ADR 0048): jump back to the chapter containing the
            // last-viewed highlight, at chapter-level precision. The synthesised Publication's
            // hrefs ("highlights/ch$index.xhtml") are rebuilt fresh every open from `chapters`'
            // index order, so resuming needs to re-derive the same index — there's no stable
            // per-highlight href to store directly.
            val lastId = highlightsResumeStore.lastHighlightId(sourceId, itemId)
            val resumeHref = lastId?.let { highlightsResumeChapterHref(chapters, it, pub.readingOrder.size) }
            val initialLocator = resumeHref?.let { href ->
                runCatching {
                    Locator.fromJSON(
                        JSONObject()
                            .put("href", href)
                            .put("type", "application/xhtml+xml"),
                    )
                }.getOrNull()
            }
            _state.value = ReaderState.Ready(
                publication = pub,
                title = pub.metadata.title ?: "Annotations",
                initialLocator = initialLocator,
            )
            // Bind the annotation session so the highlight-actions popup works in Highlights mode
            // (a prior gap: this branch used to return before binding at all, leaving
            // highlightRenders permanently empty and recolor/delete/note edits silent no-ops).
            // annotationServerId is read by scheduleAnnotationSync() (recolor/delete/note edits) and
            // by openHighlightInSourceBook()'s fallback.
            annotationServerId = sourceId
            // Same namespace resolution as the FullBook path (see onOpenReady) — recolor/delete/note
            // edits still need a real ABS account id to push through AnnotationSyncController's
            // scheduleDebounce; a blank namespace with a resolvable WebDAV target would otherwise
            // build a malformed remote path instead of cleanly no-op'ing (only a null target is a
            // documented no-op — see AnnotationSyncController.syncOnOpen/scheduleDebounce).
            val namespace = (sourceRepository.ensureSyncNamespace(sourceId)
                as? com.riffle.core.domain.SyncNamespace.Configured)?.value
            annotationNamespace = namespace
            annotationSession.bind(
                sourceId = sourceId,
                namespace = namespace ?: "",
                itemId = itemId,
                highlightRenderResolver = { a -> highlightsAnnotationToRender(chapters, a) },
                cfiLocatorResolver = { _ -> null },
            )
            return
        }
        val outcome = lifecycle.open(
            com.riffle.app.feature.reader.session.ReaderSessionLifecycle.OpenParams(
                itemId = itemId,
                openAtCfi = openAtCfi,
                openAnnotationId = openAnnotationId,
                startTocHref = startTocHref,
                sourceId = navServerId,
            ),
        )
        when (outcome) {
            is com.riffle.app.feature.reader.session.ReaderSessionLifecycle.OpenOutcome.Error -> {
                val displayMessage = if (outcome.message == "Book not found") {
                    getApplication<android.app.Application>().getString(com.riffle.app.R.string.reader_book_not_found)
                } else {
                    outcome.message
                }
                _state.value = ReaderState.Error(displayMessage)
            }
            is com.riffle.app.feature.reader.session.ReaderSessionLifecycle.OpenOutcome.Ready ->
                onOpenReady(outcome)
        }
    }

    private suspend fun onOpenReady(
        o: com.riffle.app.feature.reader.session.ReaderSessionLifecycle.OpenOutcome.Ready,
    ) {
        val pub = o.publication

        // Mirror the resolved speed into the readaloud session before bind() so its startup state
        // uses the right value.
        readaloud.initialSpeed = o.resolvedInitialSpeed

        // ── Bind the readaloud session — must happen before position.bindBook() ────────
        // All per-book readaloud wiring is consolidated here (Option α). After this call,
        // availability flags are set and background work (pre-warm, sidecar, quotes) is launched.
        readaloud.bind(
            sourceId = o.resolvedReaderServerId ?: "",
            itemId = itemId,
            isStorytellerService = o.isStorytellerService,
            audioBookId = o.resolvedAudioBookId,
            audioServerId = o.resolvedAudioServerId,
            audioSettingsIdentity = o.resolvedAudioSettingsIdentity,
            audiobookItemId = o.resolvedAudiobookItemId,
            effectiveFormattingPreferencesFlow = formatting.effectiveFormattingPreferences,
            readerSyncProvider = { lifecycle.matchedSync.value?.readerSync },
            audiobookFollowProvider = { lifecycle.matchedSync.value?.audiobookFollow },
        )

        // Bind the position orchestrator so it can save positions for this book.
        // Use the item's own sourceId (navServerId) for timestamp writes so server-jump stamps land
        // under the same key as the position rows written by positionSaveCoordinator. Fall back to
        // resolvedReaderServerId for ABS-only books opened without a sourceId nav arg.
        position.bindBook(
            itemId = itemId,
            sourceId = navServerId ?: o.resolvedReaderServerId ?: "",
            positionSaveCoordinator = positionSaveCoordinator,
            readingPositionStore = readingPositionStore,
            spinePositionCounts = spinePositionCounts,
        )
        // When openAtCfi resolved, an ABS server-progress event arriving right after open must not
        // stomp the explicit nav intent (annotation tap / search hit). Drop the first
        // server-locator that follows; subsequent syncs (peer / live progress) still apply normally.
        if (o.openAtLocator != null) position.markSuppressNextServerLocator()

        // ── Annotation binding — ABS-side only (ADR 0028) ────────────────────────────
        // Bind BEFORE _state = Ready so the annotation Flow observer starts subscribing to Room
        // before Compose mounts the reader. Without this ordering, chapters mount and dispatch
        // several wasted `applyAnnotationHighlights` cycles with empty renders while the observer
        // is still starting up (measured ~500ms gap on cold-open with 99 annotations). The
        // sync-namespace (used ONLY by cross-device sync scheduling) resolves in parallel via a
        // separate viewModelScope.launch and lands on the session via updateNamespace().
        val bookSourceId = o.resolvedReaderServerId
        if (!o.isStorytellerService && bookSourceId != null) {
            annotationServerId = bookSourceId
            // Bind the bookmarks controller so it can observe bookmarks and track the current
            // locator for page-bookmark detection.
            bookmarks.bind(
                sourceId = bookSourceId,
                itemId = itemId,
                currentLocator = position.currentLocator
                    .map { it?.toLocator()?.toJSON()?.toString() }
                    .stateIn(viewModelScope, SharingStarted.Eagerly, null),
                spinePositionCounts = spinePositionCounts,
                viewportFractionByHref = viewportFractionByHref,
            )
            // Push orientation changes into the controller via a setter so the page-bookmark
            // indicator's match window re-sizes on a mid-session flip.
            bookmarks.onOrientationChanged(formatting.formattingPreferences.value.orientation)
            viewModelScope.launch {
                formatting.formattingPreferences
                    .map { it.orientation }
                    .distinctUntilChanged()
                    .collect { bookmarks.onOrientationChanged(it) }
            }
            // Bind annotation session eagerly with an EMPTY namespace — the observer subscription
            // is what we want early; sync scheduling stays no-op until updateNamespace() below.
            annotationSession.bind(
                sourceId = bookSourceId,
                namespace = "",
                itemId = itemId,
                highlightRenderResolver = { a -> annotationToRender(a) },
                cfiLocatorResolver = { cfi -> cfiStringToLocator(cfi)?.toJSON()?.toString() },
            )
            // Resolve the source's cross-device annotation-sync namespace (#529) OFF the reader
            // open critical path. Null when the source is LocalOnly (Storyteller peer, anonymous
            // catalog, local files) or its remote id hasn't been fetched yet — sync is skipped
            // this session; DB stays canonical.
            //
            // MUST catch non-cancellation exceptions: an uncaught throw here would take the child
            // coroutine down, `updateNamespace` would never fire, and every subsequent
            // scheduleSync/scheduleDebounce for this session would silently no-op (they read
            // `boundNamespace ?: return`). CancellationException is re-thrown so viewModelScope
            // teardown propagates normally.
            viewModelScope.launch {
                val namespace = try {
                    (sourceRepository.ensureSyncNamespace(bookSourceId)
                        as? com.riffle.core.domain.SyncNamespace.Configured)?.value
                } catch (t: Throwable) {
                    if (t is kotlinx.coroutines.CancellationException) throw t
                    logger.w(LogChannel.HighlightMerge) {
                        "ensureSyncNamespace failed on reader-open for sourceId=$bookSourceId — " +
                            "${t::class.simpleName}: ${t.message}. Sync stays disabled for this session."
                    }
                    null
                }
                annotationNamespace = namespace
                annotationSession.updateNamespace(namespace)
            }
            // Must finish before the sweeps below: the orphan cleanup matches emphasis rows to
            // highlights by exact CFI, and would delete an emphasis whose highlight it saw repaired.
            val spineStepRepair = viewModelScope.async(dispatchers.io) {
                if (!cfiSpineRepairAttempted.compareAndSet(false, true)) return@async
                val rows = runCatching {
                    annotationStore.observeAnnotations(bookSourceId, itemId).first()
                }.getOrDefault(emptyList())
                val spineMap = cfiSpineMap()
                val repaired = runCatching {
                    repairReadingOrderNumberedCfis(rows, spineMap, annotationStore::rewriteCfi) +
                        repairLegacyCfiPaths(
                            annotationStore.observeAnnotations(bookSourceId, itemId).first(),
                            chapterHtml = { annotation -> spineMap.readingOrderIndex(annotation.cfi)?.let { readChapterHtml(it) } },
                            rewriteCfi = annotationStore::rewriteCfi,
                        )
                }.getOrDefault(0)
                if (repaired > 0) {
                    logger.d(LogChannel.HighlightMerge) {
                        "spine-step repair sourceId=$bookSourceId itemId=$itemId rewritten=$repaired"
                    }
                    scheduleAnnotationSync()
                }
            }
            // ADR 0056 §4: orphan-emphasis cleanup (2026-07-18). Pre-2026-07-18 the commit-time
            // overlap-dedup and pre-cascade dismiss paths deleted a TYPE_HIGHLIGHT anchor
            // without removing its sibling TYPE_EMPHASIS rows at the same CFI. Those orphan
            // rows silently accumulate in the pool — the DOM injector keeps painting
            // bold/italic on the text while the annotations panel shows nothing to delete
            // (the panel filters TYPE_EMPHASIS out). This one-shot sweep tombstones any
            // emphasis whose CFI has no live highlight anchor. Fires once per (VM, book) via
            // [orphanEmphasisCleanupAttempted]'s CAS; safe no-op on healthy books.
            if (orphanEmphasisCleanupAttempted.compareAndSet(false, true)) {
                viewModelScope.launch(dispatchers.io) {
                    spineStepRepair.await()
                    val allRows = runCatching {
                        annotationStore.observeAnnotations(bookSourceId, itemId).first()
                    }.getOrDefault(emptyList())
                    val liveHighlightCfis = allRows.asSequence()
                        .filter { it.type == AnnotationEntity.TYPE_HIGHLIGHT }
                        .map { it.cfi }
                        .toSet()
                    val orphans = allRows.filter {
                        it.type == AnnotationEntity.TYPE_EMPHASIS && it.cfi !in liveHighlightCfis
                    }
                    if (orphans.isEmpty()) return@launch
                    orphans.forEach { annotationStore.delete(it.id) }
                    logger.d(LogChannel.HighlightMerge) {
                        "orphan-emphasis cleanup sourceId=$bookSourceId itemId=$itemId deleted=${orphans.size}"
                    }
                    scheduleAnnotationSync()
                }
            }
            // Opportunistic caption-annotation upgrade (2026-07-14). For each legacy
            // TYPE_IMAGE annotation on this book whose figure and caption can both be resolved
            // against the current publication, rewrite it to a TYPE_HIGHLIGHT covering the
            // caption text. Fires once per (VM, book); the store update propagates through
            // the annotation Flow → session → decorations naturally.
            if (legacyImageUpgradeAttempted.compareAndSet(false, true)) {
                viewModelScope.launch(dispatchers.io) {
                    spineStepRepair.await()
                    val allAnnotations = runCatching {
                        annotationStore.observeAnnotations(bookSourceId, itemId).first()
                    }.getOrDefault(emptyList())
                    val legacy = allAnnotations.filter { it.type == AnnotationEntity.TYPE_IMAGE }
                    // Caption highlights carrying a figure also need the sweep: the mispaired-
                    // caption repair (phase 3) applies to them even when no legacy row is left.
                    val hasCaptionHighlights = allAnnotations.any {
                        it.type == AnnotationEntity.TYPE_HIGHLIGHT && !it.embeddedFigures.isNullOrEmpty()
                    }
                    if (legacy.isEmpty() && !hasCaptionHighlights) return@launch
                    val result = runCatching {
                        captionHighlightUpgrader.sweep(
                            annotations = allAnnotations,
                            readChapterHtml = { spineIndex -> readChapterHtml(spineIndex) },
                        )
                    }.getOrNull()
                    if (result != null && result.total > 0) {
                        logger.d(LogChannel.HighlightMerge) {
                            "caption-highlight sweep sourceId=$bookSourceId itemId=$itemId " +
                                "merged=${result.merged} upgraded=${result.upgraded} " +
                                "repaired=${result.repaired} legacy=${legacy.size}"
                        }
                        scheduleAnnotationSync()
                    }
                }
            }
        }

        // NOW signal the reader UI to mount. The annotation Flow observer has already started
        // subscribing above; its first emission arrives close to when chapters mount, so the
        // reader gets decorations in the same layout pass instead of after several wasted
        // apply-clear cycles.
        _state.value = ReaderState.Ready(
            publication = pub,
            title = o.title,
            initialLocator = o.initialLocator,
            initialFocusAnnotationId = o.initialFocusAnnotationId,
        )

        // Cache the publication's TOC from the already-open publication so the elided view
        // shows real chapter names even when the detail screen was never visited on this device
        // (root cause of "part0010"-style headings in the Highlights reader).
        val tocFromPub = pub.tableOfContents.toTocEntries()
        val readerServerId = o.resolvedReaderServerId
        if (tocFromPub.isNotEmpty() && readerServerId != null) {
            viewModelScope.launch {
                val inode = libraryItemDao.getById(readerServerId, itemId)?.ebookFileIno ?: "unknown"
                tocRepository.saveToc(readerServerId, itemId, inode, tocFromPub)
            }
        }

        // Navigate to the requested TOC entry using the same path as an in-reader TOC tap.
        // formattingPrefsProvider in the nav event handler ensures the correct continuous vs paged
        // path is taken even when Compose state hasn't caught up yet.
        startTocHref?.let { navigateToEntry(TocEntry(title = "", href = it)) }

        // Paged-mode only: after initialLocator opens the right chapter, fire the locator through
        // the annotation-nav channel so the post-go() column-snap runs (the architectural invariant:
        // the paged reader never rests off-grid). Continuous / Vertical are intentionally excluded —
        // they land correctly without this snap.
        if (o.openAtLocator != null &&
            formatting.effectiveFormattingPreferences.value.orientation == ReaderOrientation.Horizontal
        ) {
            annotationSession.emitAnnotationNavigation(
                locatorJson = o.openAtLocator.toJSON().toString(),
                annotationId = o.initialFocusAnnotationId,
            )
        }

        // Audiobook→readaloud handoff: opened by swiping the audiobook player down. Auto-start
        // readaloud from the audiobook's position so narration continues where listening stopped.
        if (startReadaloudAtSec >= 0.0 && readaloud.readaloudAvailable.value) {
            startReadaloudAtSecond(startReadaloudAtSec)
        }

        // Sync immediately while localUpdatedAt is still the genuine stored value — before the
        // navigator restore emits and would stamp localUpdatedAt = now. STAYS ON MAIN:
        // [runReaderSyncCycle] mutates reader state (lastLocator, pendingServerJumpStamp, …) and
        // posts the inbound-jump channel, which per the invariant documented at the close-path
        // caller site is not safe to relocate off Main. Kept both branches on Main for symmetry —
        // the modest saving on the else path isn't worth splitting the dispatcher story here.
        syncSourceId = navServerId ?: o.resolvedReaderServerId
        val syncLocator = o.effectiveInitialLocator
        if (lifecycle.matchedSync.value?.readerSync != null) {
            runReaderSyncCycle(syncLocator)
        } else {
            syncSession.sync(syncLocator?.toPayload() ?: SessionPayload("", 0f), syncSourceId)
        }

        // Heartbeat only — no speed-tracker baseline yet (openBook can fire well before the first
        // onReaderResumed; the lifecycle handler resets the baseline once the reader is visible).
        startReadingSession(initialTotalProgression = null)
    }

    private fun startReadingSession(initialTotalProgression: Float?) {
        if (!shouldRunReadingSideEffects(source)) return
        readingSpeedSession.onResumed(initialTotalProgression = initialTotalProgression)
        readingSessionCoordinator.onResumed(onTick = { syncCurrentPosition() })
    }

    private fun syncCurrentPosition() {
        if (!shouldRunReadingSideEffects(source)) return
        val locator = position.snapshotLastLocator()?.toLocator() ?: return
        viewModelScope.launch {
            // Gate the dirty-check `loadLocalUpdatedAt` on any pending onPositionChanged save.
            // Without this the tick can read a stale localUpdatedAt while the fresh save is still
            // queued, decide ServerWins on the just-superseded server locator, and yank the
            // reader back to the pre-scroll position (the "scroll snaps back" symptom).
            position.withSaveLock {
                if (lifecycle.matchedSync.value?.readerSync != null) runReaderSyncCycle(locator)
                else syncSession.sync(locator.toPayload(), syncSourceId)
            }
        }
    }

    /**
     * One canonical reconciliation cycle (ADR 0023). The canonical position is the displayed-EPUB
     * reading position with its stored timestamp; a remote win jumps the reader (including a
     * genuinely-newer audiobook listened on another device, bridged through the bundle), and the
     * winning timestamp is persisted as the canonical localUpdatedAt. Any failure is isolated here.
     *
     * The audiobook is reconciled **both ways**: the cycle reads it (a cross-device listen wins and
     * moves the reader) and writes it when the reading position wins (reading advances it forward); a
     * separate follow loop (see init) also pushes it from the exact narrated sentence while readaloud
     * plays. Every write records the server's returned timestamp as localUpdatedAt — and a remote-win
     * jump keeps that adopted time instead of re-stamping `now` (pendingServerJumpStamp) — so our own
     * write never reads back as a newer remote and drives the ebook (the loop that erased progress).
     */
    private suspend fun runReaderSyncCycle(locator: Locator?) {
        val ms = lifecycle.matchedSync.value ?: return
        val coordinator = ms.readerSync ?: return
        val sourceId = ms.sourceId ?: return
        val locJson = locator?.toJSON()?.toString() ?: position.snapshotLastLocator()?.locatorJson
        if (locJson != null) {
            val localUpdatedAt = readingPositionStore.loadLocalUpdatedAt(sourceId, itemId)
            // While parked on the sentence readaloud stopped on, readaloud already wrote the precise
            // audiobook position; reconcile the audiobook inbound-only so this page-derived cycle can't
            // regress it to the page top (ADR 0037). Outbound resumes once the user navigates off the page.
            val pushAudio = readaloud.parkedFragmentRef == null
            val result = runCatching { coordinator.runCycle(locJson, localUpdatedAt, pushAudio) }.getOrNull()
            if (result != null) {
                result.jumpLocatorJson?.let { json ->
                    runCatching { Locator.fromJSON(JSONObject(json)) }.getOrNull()?.let { loc ->
                        position.requestServerJump(loc.toNavigatorPosition())
                        // A server sync (e.g. a newer audiobook listen) moved the reader. Make the synced
                        // position the reader's position for EVERY readaloud-start input, not just the
                        // persisted resume row: the tracked locator, and the in-memory close/resume state
                        // the planner reads (both seeded at book-open, before this sync). Without this, a
                        // later "start readaloud" resumes the STALE pre-sync sentence and jumps the reader
                        // (and the synced ebook+audiobook) back to the old position — the erase.
                        // Update the in-memory snapshot so subsequent sync cycles use the jumped position;
                        // the real onPositionChanged from Readium (below) will handle persistence.
                        position.updateLastLocatorSnapshot(loc.toNavigatorPosition())
                        readaloud.clearCloseAndResumeForServerJump()
                        // The jump's own onPositionChanged must keep this adopted server time, not
                        // stamp `now` — else our own sync-move reads back next cycle as a newer local
                        // edit and bounces / pushes the audiobook back. Consumed by that emission.
                        position.setPendingServerJumpStamp(result.canonicalLastUpdate)
                        // The exact narrated sentence at the synced position, so a following "start
                        // readaloud" begins there (not the page top). The column-snap shifts the reader's
                        // progression off the synced point, so the planner's page check can't be relied on
                        // — start from the fragment directly instead. Only when not already narrating.
                        val syncedFragment = coordinator.fragmentForCanonical(json)
                        if (!playerCoordinator.state.value.isPlaying) readaloud.setPendingStartFragmentRef(syncedFragment)
                        persistReadaloudResumePosition(loc, fragmentRef = syncedFragment)
                    }
                }
                if (result.canonicalLastUpdate > localUpdatedAt) {
                    readingPositionStore.updateLocalTimestamp(sourceId, itemId, result.canonicalLastUpdate)
                }
            }
        }
    }

    /**
     * Delegates to [ReadaloudSession.flushReadaloudPositionToStores] (lifted in sub-task 8.2).
     * Kept as a private shim so the VM's existing call sites compile unchanged.
     */
    private suspend fun flushReadaloudPositionToStores(fragmentRef: String?) =
        readaloud.flushReadaloudPositionToStores(fragmentRef)

    /**
     * Delegates to [ReadaloudSession.mirrorReadingToAudiobook] (lifted in sub-task 8.2).
     * Kept as a private shim so the VM's existing call sites compile unchanged.
     * SAFEGUARD: the session implementation never adds startOffsetSec (audiobook double-count fix).
     */
    private suspend fun mirrorReadingToAudiobook(canonicalJson: String) =
        readaloud.mirrorReadingToAudiobook(canonicalJson)

    /**
     * Delegates to [ReadaloudSession.pushAudiobookFromReadingPosition] (lifted in sub-task 8.2).
     * Kept as a private shim so the VM's existing call sites compile unchanged.
     */
    private suspend fun pushAudiobookFromReadingPosition(fragment: String?) =
        readaloud.pushAudiobookFromReadingPosition(fragment)

    fun showFootnotePopup(content: FootnoteContent) {
        // Snapshot the user's reading position before the popup is mounted: this is the value we want
        // to restore them to after they tap an external URL inside the popup and return.
        footnotePopupOriginLocator = position.snapshotLastLocator()?.toLocator()
        _footnotePopup.value = FootnotePopupState(content)
    }

    fun dismissFootnotePopup() {
        _footnotePopup.value = null
        // The origin is only meaningful while the popup is visible — drop it on every dismiss so a
        // later, unrelated backgrounding doesn't trigger the restore path.
        footnotePopupOriginLocator = null
    }

    /** Snapshot the popup's origin position before the URL tap launches the external browser. */
    fun captureFootnotePopupLinkOrigin() {
        position.forceSetReturnAnchor(
            footnotePopupOriginLocator?.toNavigatorPosition() ?: position.snapshotLastLocator(),
        )
    }

    // Return-to-position: when tapping an internal link (an in-document cross-reference like "Figure
    // 4.1", or a cross-chapter reference) lands the reader off the page it was on, we remember that
    // origin so a "Back" card can restore it. The behaviour (single-level, survives page turns, cleared
    // on return/dismiss) lives in [ReturnNavigator] so it's unit-testable; the VM only wires it up.
    private val returnNavigator = ReturnNavigator<Locator>()
    val returnTarget: StateFlow<Locator?> = returnNavigator.target
    val returnNavEvents: Flow<Locator> = returnNavigator.navEvents

    // The in-document cross-reference path (FootnoteAnchorBridge → ColumnSnap) calls this after it has
    // confirmed the snap actually moved the page off [origin].
    fun captureReturnTarget(origin: Locator) {
        returnNavigator.capture(origin)
    }

    // The cross-resource internal-link path (Readium's shouldFollowInternalLink). We drive the
    // navigation ourselves (so we can remember [origin]) instead of letting Readium follow it.
    fun followInternalLink(link: Link, origin: Locator) {
        returnNavigator.capture(origin)
        _navigationEvents.trySend(link)
    }

    // "Back" tapped — navigate to the captured origin and clear the card.
    fun returnToCapturedPosition() {
        returnNavigator.returnToOrigin()
    }

    // "✕" tapped — drop the card (and the captured origin) without navigating.
    fun dismissReturnTarget() {
        returnNavigator.dismiss()
    }

    fun onPositionChanged(locator: Locator) {
        // Delegate park-state clear to the session (lifted in sub-task 8.2).
        readaloud.onPositionBeforeForward(locator.toReadaloudPosition())
        // All hot-path position state is managed by PositionOrchestrator.
        val (spineHrefs, counts) = spinePositionCounts.value
        position.onPositionChanged(locator.toNavigatorPosition(), spineHrefs = spineHrefs, spineCounts = counts)
    }

    fun onReaderResumed() {
        readerStateHolder.isReaderActive = true
        lifecycle.resetCloseSync()
        position.resetInitialLocatorSeen()
        // Arm the speed-tracker baseline unconditionally — pre-refactor set sessionStart{Progression,Ms}
        // on every resume regardless of state, so a session that resumes while still loading and closes
        // before [ReaderState.Ready] still contributes its time delta. The heartbeat ticks here too;
        // they are safe no-ops until a locator exists ([syncCurrentPosition] early-returns on null).
        startReadingSession(initialTotalProgression = currentLocatorTotalProgression.value)
        if (_state.value is ReaderState.Ready) {
            syncCurrentPosition()
            // Re-arm the per-book annotation live-pull loop alongside position sync.
            annotationSession.onReaderResumed()
        }
        // Restore the reading position after returning from background. Readium's WebView (all three
        // modes) consistently resets to the chapter top across the backgrounding round-trip —
        // originally observed via a FootnotePopup URL tap that backgrounded the activity for the
        // external browser, but the same applies to any home-button / app-switcher backgrounding.
        // [onReaderClosed] sets the return anchor via position.setReturnAnchor() on every ON_STOP so
        // this re-emit can fire for both paths. Leave the pending field populated (armReturnRestore
        // does this) and arm the returnRestoreAttempts watcher so [onPositionChanged] can re-fire if
        // Readium's column-snap clobbers our first attempt with a chapter-top emission.
        position.peekReturnAnchor()?.let { origin ->
            position.armReturnRestore(origin)
        }
    }

    /**
     * Called from the reader surface on the first touch of a gesture (ACTION_DOWN). Disarms the
     * post-resume position-restore watcher so a genuine user scroll — including a backward scroll
     * within the same chapter — is never re-fired forward. See [ResumeRestorer.onUserInteracted].
     */
    fun onUserInteracted() {
        position.onUserInteracted()
    }

    fun onReaderClosed() {
        if (shouldRunReadingSideEffects(source)) {
            readingSessionCoordinator.onClosed()
            readingSpeedSession.onClosed(
                currentTotalProgression = currentLocatorTotalProgression.value,
                totalPositions = railSegments.value.fold(0f) { acc, seg -> acc + seg.weight },
            )
        }
        readerStateHolder.isReaderActive = false
        readerStateHolder.isPanelOpen = false
        readerStateHolder.isAudioPlaying = false
        readerStateHolder.isCadenceSpeedAdjustable = false
        // Cancel the Storyteller sync loop while the reader is backgrounded; reopening restarts it
        // when the readaloud player is re-opened. Owned by the session; cancel via method.
        readaloud.cancelStorytellerSync()
        // Cancel the annotation live-pull loop while the reader is backgrounded; onReaderResumed() restarts it.
        annotationSession.onReaderClosed()
        // Arm the resume-restore for the next ON_START. The footnote-popup URL-tap path may have
        // pre-armed this with the pre-popup origin (see captureFootnotePopupLinkOrigin); don't
        // overwrite that with the popup-nudged lastLocator. setReturnAnchor honours this contract.
        position.setReturnAnchor(position.snapshotLastLocator())
        if (!lifecycle.tryClaimCloseSync()) return
        // Leaving the book without first pressing X: persist the sentence narrating now so re-entry
        // resumes there. (Pressing X already persisted via closeReadaloud, which closes the player.)
        // Below the closeSyncDone guard so the ON_STOP + onDispose pair doesn't double-write.
        if (readaloud.readaloudOpen.value) {
            persistReadaloudResumePosition(position.snapshotLastLocator()?.toLocator(), playerCoordinator.activeFragmentRef.value)
        }
        if (!shouldRunReadingSideEffects(source)) return
        val locator = position.snapshotLastLocator() ?: return
        // Persist the last-seen locator on the survivable progressFlushScope so it is guaranteed
        // to land in the DB even when back navigation triggers onCleared() immediately after this
        // call — cancelling viewModelScope before the in-flight onPositionChanged save coroutine
        // (which also runs on viewModelScope) has a chance to execute. Without this flush the
        // local position row can stay stale, and a subsequent pullItem() on reopen finds InSync
        // (nothing changed since last server sync) and opens the book at the old server position
        // instead of the page the user was actually on. ADR 0036 / ProgressFlushScope.
        val locatorJson = locator.locatorJson
        val capturedNavServerId = navServerId
        // The close fraction (book-wide totalProgression) drives library_items.readingProgress.
        // Computed here — identical to Locator.toPayload()'s ebookProgress — so it can be persisted
        // on the survivable scope below without the heavier CFI translation toPayload() also does.
        // finishAwareEbookProgress clamps to 1.0 when on the last page: Readium never emits
        // totalProgression=1 in paginated/vertical mode (last page starts at (N-1)/N), so without
        // the clamp a completed book syncs to ABS as 99% rather than 100%.
        val closeFraction = com.riffle.core.domain.finishAwareEbookProgress(
            totalProgression = locator.totalProgression,
            progression = locator.progression,
            positionCounts = spinePositionCounts.value.second,
        )
        progressFlushScope.flush {
            val sid = capturedNavServerId ?: sourceRepository.getActive()?.id ?: return@flush
            epubRepository.saveReadingPosition(sid, itemId, locatorJson)
            // Persist the readingProgress fraction on the SAME survivable scope as the position.
            // Previously this ran on viewModelScope (via onClose below) and was silently dropped
            // when back navigation cancelled the scope before it executed: the position landed but
            // the fraction did not, so a book marked-read then read past the cover stayed at 100%
            // (readingProgress never dropped from 1.0), and the offline sweep then re-pushed 1.0 to
            // the source — the "progress stuck at 100 after reading a finished book" bug. ADR 0036.
            positionSaveCoordinator.onClose(closeFraction)
        }
        // Stays on viewModelScope: runReaderSyncCycle mutates reader state (lastLocator,
        // pendingServerJumpStamp, …) and posts the inbound-jump channel, which must run on the main
        // thread while the screen is alive — it is not safe to relocate to a background flush scope.
        // The durable reading-position write survives a reopen/the offline sweep (ADR 0036).
        viewModelScope.launch {
            val closeLocator = locator.toLocator() ?: return@launch
            if (lifecycle.matchedSync.value?.readerSync != null) runReaderSyncCycle(closeLocator)
            else syncSession.sync(closeLocator.toPayload(), syncSourceId)
        }
    }

    fun onPanelStateChanged(isOpen: Boolean) {
        readerStateHolder.isPanelOpen = isOpen
    }

    // Translates via character-count CFIs; see EpubCfiTranslator and ADR 0013.
    private suspend fun Locator.toPayload(): SessionPayload = withContext(dispatchers.default) {
        val readingOrder = lifecycle.publication.value?.readingOrder ?: emptyList()
        val spineIndex = readingOrder.indexOfFirst { link ->
            normalizeEpubHref(link.href.toString()) == normalizeEpubHref(href.toString())
        }
        val spineMap = cfiSpineMap()
        val fullCfi = if (spineIndex >= 0) {
            val spineStep = spineMap.spineStep(spineIndex)
            val html = readChapterHtml(spineIndex)
            val docPath = html?.let { progressionToCfiDocPath(locations.progression ?: 0.0, it) }
            if (docPath != null) "epubcfi(/6/$spineStep!$docPath)"
            else buildEpubCfi(readingOrder, href, spineMap)
        } else {
            buildEpubCfi(readingOrder, href, spineMap)
        }
        SessionPayload(
            ebookLocation = fullCfi,
            ebookProgress = com.riffle.core.domain.finishAwareEbookProgress(
                totalProgression = locations.totalProgression?.toFloat(),
                progression = locations.progression?.toFloat() ?: 0f,
                positionCounts = spinePositionCounts.value.second,
            ),
        )
    }

    /**
     * Resolves a raw ABS `epubcfi(...)` to a [Locator] using the open publication. Used by
     * [serverProgressToLocator] (live sync path: ABS always returns epubcfi) and by [openBook]
     * (legacy-row healing for DB rows written before the ADR 0036 translation fix). Returns null
     * when the string isn't an epubcfi or can't be resolved, letting callers fall back.
     */
    private suspend fun cfiStringToLocator(rawCfi: String): Locator? {
        val pub = lifecycle.publication.value ?: return null
        val cfi = rawCfi.takeIf { it.startsWith("epubcfi(") } ?: return null
        val spineIndex = cfiSpineMap().readingOrderIndex(cfi)
        val link = spineIndex?.let { pub.readingOrder.getOrNull(it) }
        val html = spineIndex?.let { readChapterHtml(it) }
        val docPath = extractCfiDocPath(cfi)
        // A comma in the doc-path portion unambiguously marks a range CFI
        // (format: "docBase,startOffset,endOffset" after the resource assertion).
        // extractCfiDocPath strips the resource part first, so commas here are always range delimiters.
        val isRangeCfi = docPath != null && docPath.contains(',')
        val pointDocPath = if (isRangeCfi) rangeStartDocPath(cfi) else docPath
        // Once the CFI names a chapter, never fall back to the book-wide percentage: other clients and
        // Readium measure it on different scales, so it can land a whole book-section away.
        val chapterProgression = when {
            link == null || html == null -> null
            pointDocPath != null -> CfiChapterDocument(html).progressionAtOrNearest(pointDocPath) ?: 0.0
            else -> 0.0
        }
        if (link == null || chapterProgression == null) return null
        // For continuous-mode navigation: if the CFI references a named DOM element, store its
        // ID in locations.fragments so goToContinuous can anchor precisely on it rather than
        // relying on character-count progression (which doesn't account for pixel height variation).
        val anchorId = if (html != null && docPath != null) extractAnchorFromCfi(cfi, html) else null
        return try {
            Locator.fromJSON(
                JSONObject()
                    .put("href", link.href.toString())
                    .put("type", "application/xhtml+xml")
                    .put("locations", JSONObject()
                        .put("progression", chapterProgression)
                        .apply { if (anchorId != null) put("fragments", org.json.JSONArray().put(anchorId)) }
                    )
            )
        } catch (_: Exception) { null }
    }

    private suspend fun serverProgressToLocator(serverProgress: ServerProgress): Locator? {
        val pub = lifecycle.publication.value ?: return null
        cfiStringToLocator(serverProgress.ebookLocation)?.let { return it }
        // Fallback: no usable CFI — navigate via book-wide progress float. A finished record with
        // no CFI is a mark-as-read reset (location="", ebookProgress=1.0), not a request to open
        // at the back cover.
        if (com.riffle.core.domain.isFinishedReadingProgress(serverProgress.ebookProgress)) return null
        val progress = serverProgress.ebookProgress.toDouble().coerceIn(0.0, 1.0)
        return if (progress > 0.0) pub.locateProgression(progress) else null
    }

    // ---- Annotations -------------------------------------------------------------------------

    // (`bookBodyFontFamilyReported` lives up near the constructor-adjacent fields — same
    // pre-init-hoist reason as `legacyImageUpgradeAttempted`; the openBook() launch in `init`
    // touches it via the Highlights branch's `elidedBodyFontFamily` fallback.)

    /**
     * Called by [RiffleSelectionRectBridge.onBookBodyFont] on chapter install. Caches the value
     * on the VM (used as `bookBodyFontFamily` on subsequent elided-view opens) and, on the FIRST
     * non-blank report for the current book, backfills every legacy null-font row on this book
     * (issue #484). Only runs in FullBook mode — the elided view is a synthesised publication
     * whose body font is what we WROTE, not the origin's face.
     */
    fun noteBookBodyFontFamily(fontFamily: String) {
        if (source == ReaderSource.Highlights) return
        val trimmed = fontFamily.trim()
        if (trimmed.isBlank()) return
        // Refuse the sentinel value verbatim (review finding, elided-view-serif-font-regression
        // follow-up). Latching it into `bookBodyFontFamilyReported` via `compareAndSet` would
        // block every subsequent real report for the whole VM session (the atomic is set-once)
        // AND `backfillNullOriginFontFamily` would rewrite every legacy null row on this book
        // to the sentinel string — which every render/plurality site downstream then filters as
        // "no captured value" and drops back to browser-default serif. So on a book whose
        // publisher CSS legitimately sets `p { font-family: serif }`, the effect is the exact
        // regression this whole change is fixing.
        //
        // Skipping the sentinel here is safe: the render path treats "no probed font" and
        // "probed font equals sentinel" identically anyway (both fall through to ReadiumCSS
        // default), and skipping leaves the atomic empty so a later chapter whose computed
        // font is a REAL face (e.g. `Nimbusromno9l, serif` on a chapter that mounts a font
        // stack, not the generic keyword) can still fill it in.
        // Same reasoning for every bare generic keyword, not just the `serif` sentinel: a probe
        // that computed to bare `sans-serif`/`monospace`/… is the ReadiumCSS user-font override
        // (Font pref ≠ Original) leaking through, never a real publisher face — latching it
        // would backfill/heal every row on the book to the pref face and pin the elided view
        // to it permanently (elided-view-always-sans regression, *Taking Charge of ADHD*).
        if (realCapturedFontOrNull(trimmed) == null) return
        // Set-once per (VM lifecycle, book). AtomicReference.compareAndSet returns false when
        // we've already stored a non-blank font — cheap no-op on the many repeat reports the
        // JS tracker fires as chapters install across a reading session.
        if (!bookBodyFontFamilyReported.compareAndSet("", trimmed)) return
        val sourceId = annotationServerId ?: return
        viewModelScope.launch {
            val backfilled = runCatching {
                annotationStore.backfillNullOriginFontFamily(sourceId, itemId, trimmed)
            }.getOrElse { 0 }
            // Also heal rows stamped with the [FALLBACK_ORIGIN_FONT_FAMILY] sentinel — the
            // "no captured value" marker written by legacy create paths whose live selection
            // reported nothing (bookmarks, caption highlights, or a selectionchange race).
            // Without this, a book whose annotations are all sentinel-stamped stays serif in
            // the elided view even after the user opens the source book. The store no-ops
            // when [trimmed] equals the sentinel, so a book whose CSS legitimately sets
            // `body { font-family: serif }` doesn't churn sync.
            val healed = healGenericOriginFonts(annotationStore, sourceId, itemId, trimmed)
            val updated = backfilled + healed
            if (updated > 0) {
                logger.d(LogChannel.HighlightMerge) {
                    "originFontFamily backfill sourceId=$sourceId itemId=$itemId font='$trimmed'" +
                        " nullBackfilled=$backfilled sentinelHealed=$healed"
                }
                scheduleAnnotationSync()
            }
        }
    }

    // Create a highlight at the current text selection in the user's last-used colour (see
    // [AnnotationSession.lastUsedHighlightColor]; falls back to yellow first-run). Anchors on a CFI range built from
    // the selection's start progression + selected text (ADR 0028), capturing the snippet + href.
    // Any existing highlights in the same chapter that overlap the new selection are deleted first —
    // a larger selection subsuming a previously highlighted word replaces that highlight.
    fun createHighlight(selectionLocator: Locator, anchorRect: IntRect) {
        if (source == ReaderSource.Highlights) return
        val sourceId = annotationServerId ?: return
        viewModelScope.launch {
            val pub = lifecycle.publication.value ?: return@launch
            val snippet = selectionLocator.text.highlight?.takeIf { it.isNotBlank() } ?: return@launch
            val href = selectionLocator.href.toString()
            val spineIndex = pub.readingOrder.indexOfFirst {
                normalizeEpubHref(it.href.toString()) == normalizeEpubHref(href)
            }
            if (spineIndex < 0) return@launch
            val html = readChapterHtml(spineIndex) ?: return@launch
            val textBeforeCaptured = selectionLocator.text.before ?: ""
            // Recover the selection's true within-chapter position, build its CFI range and the
            // char range the figure walk uses. Shared with iOS (`feature:reader`'s
            // [buildHighlightAnchor]) so the two platforms anchor the same selection at the same
            // progression and the same CFI — see that function's KDoc for why the navigator's own
            // page-level progression cannot be trusted here.
            val anchor = buildHighlightAnchor(
                html = html,
                spineStep = cfiSpineMap().spineStep(spineIndex),
                snippet = snippet,
                textBefore = textBeforeCaptured,
                pageProgression = selectionLocator.locations.progression ?: 0.0,
            ) ?: return@launch
            val progression = anchor.progression
            val cfiRange = anchor.cfiRange

            // ADR 0056 §4: overlapping-highlight dedup used to happen here at create time. It's
            // now deferred to commitDraft — if the user cancels the sheet without picking a
            // colour/emphasis, we don't want to have already deleted their existing highlights.
            val newAfter = selectionLocator.text.after ?: ""

            // NOTE: create-time auto-merge was removed after the 2026-07-05 initial rollout. It
            // surprised users who wanted to keep a fresh selection separate from a same-colour
            // neighbour (to recolour or note it differently). Merging now only fires at *edit*
            // time via [mergeAdjacentIntoHighlight] — recolour to match or note-cleared. See
            // docs/superpowers/specs/2026-07-05-highlight-auto-merge-design.md ("On note-clear").
            // Figures enclosed by the highlight's range. Two independent sources:
            //   1. JS-side stash written by SELECTION_SPAN_TRACKER_JS on selectionchange
            //      (raster figures rasterised via canvas to a data URI, SVG serialised verbatim).
            //      When live, it carries `imageBytes` — best for the elided Highlights view.
            //   2. Kotlin-side walk of the same chapter HTML we already loaded to build the CFI
            //      range. Cannot rasterise (no canvas here), but gives us the enclosed figures'
            //      `href` reliably — the JS walker silently missed enclosed <img>s in paginated
            //      Readium, so this is the source of truth for whether the range crossed a figure.
            // Prefer stash entries for their `imageBytes`; supplement with the Kotlin walk so a
            // figure the JS walker missed still lands on the highlight (border-only, no bytes).
            val stashFigures = SelectionFiguresStash.consume()
            // The range is anchored to the snippet's actual position in the body text —
            // progression is too imprecise (off by 40-60 chars mid-chapter), which pushes the
            // endpoint one char short of an enclosed figure and misses it entirely. See
            // anchorRangeToSnippet's KDoc; [buildHighlightAnchor] already did the walk.
            val htmlFigures = findEnclosedFiguresInHtml(
                html,
                anchor.figureRangeStartChar,
                anchor.figureRangeEndChar,
            )
            // The Kotlin walker finds the href but has no way to rasterise (no canvas). Load the
            // image bytes straight from the Readium publication so the annotations list can render
            // a thumbnail — without bytes, rowKindFor drops back to the color-dot Highlight row and
            // the figure never surfaces visually in the list. Best-effort: any failure keeps the
            // walker entry as-is (border still draws in the reader; the list just shows the dot).
            // Image srcs in EPUB XHTML are relative to the chapter file, so we try both the raw href
            // and the chapter-directory-resolved form. The Publication resolves against its manifest
            // root, so a bare "image_rsrc2H6.jpg" from a chapter at "OEBPS/part0006.xhtml" needs to
            // become "OEBPS/image_rsrc2H6.jpg" before pub.get() will hand back the bytes.
            val chapterDir = href.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
            val htmlFiguresWithBytes = htmlFigures.map { fig ->
                val figHref = fig.href
                if (fig.imageBytes != null || figHref == null) return@map fig
                val candidates = listOf(figHref, chapterDir + figHref).distinct()
                val bytes = candidates.firstNotNullOfOrNull { candidate ->
                    runCatching {
                        val url = org.readium.r2.shared.util.Url(candidate) ?: return@runCatching null
                        pub.get(url)?.read()?.getOrNull()
                    }.getOrNull()
                } ?: return@map fig
                val mime = when {
                    figHref.endsWith(".png", ignoreCase = true) -> "image/png"
                    figHref.endsWith(".gif", ignoreCase = true) -> "image/gif"
                    figHref.endsWith(".webp", ignoreCase = true) -> "image/webp"
                    else -> "image/jpeg"
                }
                val base64 = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
                fig.copy(imageBytes = "data:$mime;base64,$base64")
            }
            val embeddedFigures = mergeEnclosedFigures(stashFigures, htmlFiguresWithBytes)
            // Origin font-family at the selection start (issue #484). Non-blank contract on the
            // store — fall back through two layers when the WebView side happened to return empty
            // (rare selection-teardown race, or a paginated selectionchange that raced the Highlight
            // tap): (a) the book's computed body font this VM session already probed, (b) the
            // [FALLBACK_ORIGIN_FONT_FAMILY] sentinel. Preferring (a) means the elided view's
            // per-excerpt `<p>` still renders in the publisher's face for annotations created in
            // rare-race sessions, avoiding the pre-fix "elided body forced to browser serif" bug.
            val originFont = realCapturedFontOrNull(SelectionFontStash.consume())
                ?: bookBodyFontFamilyReported.get().takeIf { it.isNotBlank() }
                ?: FALLBACK_ORIGIN_FONT_FAMILY
            // Inline-formatted excerpt HTML (issue: elided view drops italics). Empty string means
            // the extractor found no publisher formatting on top of the plaintext — persist null
            // so the render side takes its plain textSnippet path unambiguously.
            val snippetHtml = SelectionSnippetHtmlStash.consume().takeIf { it.isNotBlank() }

            // ADR 0056 §4: build a draft — nothing persists until the user taps a swatch or
            // emphasis chip. `commitDraft*` in this VM performs the delayed store writes
            // (highlight, sibling emphasis, figure absorption dedup) once the sheet's first
            // real action fires.
            val draft = AnnotationSession.DraftAnnotation(
                sourceId = sourceId,
                itemId = itemId,
                cfiRange = cfiRange,
                textSnippet = snippet,
                textBefore = textBeforeCaptured,
                textAfter = newAfter,
                chapterHref = href,
                spineIndex = spineIndex,
                progression = progression,
                embeddedFigures = embeddedFigures,
                originFontFamily = originFont,
                textSnippetHtml = snippetHtml,
                anchorRect = anchorRect.toAnchorRect(),
                locatorJson = selectionLocator.toJSON().toString(),
            )
            annotationSession.beginAnnotationDraft(draft)
        }
    }

    /**
     * Note-editor close on a pending draft (see [AnnotationSession.commitNoteEdit]). A non-null
     * [note] always commits — even with the ∅ colour preset and no emphasis, a noted annotation
     * is not a phantom row. A null note (cancel / blank confirm) falls back to the popup-dismiss
     * semantics: auto-commit the per-book preset, or discard when the preset is ∅ + nothing.
     */
    private suspend fun commitDraftFromNoteEditor(note: String?) {
        val draftColorCleared = annotationSession.draftColorCleared.value
        val presetEmphasis = annotationSession.lastUsedEmphasisStyles.value
        if (!shouldCommitDraftOnNoteEditorClose(note, draftColorCleared, presetEmphasis)) {
            annotationSession.discardDraft()
            return
        }
        val colorToken = if (draftColorCleared) "" else annotationSession.lastUsedHighlightColor.value.token
        commitDraft(initialColor = colorToken, note = note, keepSheetOpen = false)
    }

    /**
     * ADR 0056 §4: persist the pending draft with [initialColor] and (optionally) a sibling
     * emphasis row carrying the per-book last-used styles. Runs the deferred overlapping-highlight
     * dedup and standalone-TYPE_IMAGE absorption here — those side effects were previously done
     * at create time in [createHighlight] but now wait for the user's first swatch/chip pick to
     * ensure a cancelled draft leaves the pre-existing state untouched. After the writes, opens
     * the sheet on the newly-created id so the popup switches from draft to persisted mode.
     */
    private suspend fun commitDraft(
        initialColor: String,
        addEmphasisStyle: com.riffle.core.models.EmphasisStyle? = null,
        keepSheetOpen: Boolean = true,
        note: String? = null,
    ) {
        val draft = annotationSession.draftAnnotation.value ?: return
        // Compute combinedStyles early so we can guard against a phantom empty row (∅ colour +
        // no emphasis + no note) before doing any DB work. A cold-cache StateFlow reading {} is
        // safe here: if the DataStore truly has e.g. {BOLD}, combinedStyles becomes {BOLD} and
        // the guard does not fire; if the cache is stale-empty AND the store is also empty, the
        // result is the same as the dismiss path's shouldAutoCommitDraftOnDismiss(true, {}) = false
        // (discard) — consistent behaviour in both places.
        val presetStyles = annotationSession.lastUsedEmphasisStyles.value
        val combinedStyles = combineDraftEmphasisStyles(presetStyles, addEmphasisStyle)
        if (shouldDiscardPhantomDraftCommit(initialColor, combinedStyles, note)) {
            // ∅ + nothing: no row created, draft stays alive; the clear is held draft-locally in
            // [AnnotationSession.draftColorCleared], never as a per-book ∅ preference.
            return
        }
        // Deferred overlap MERGE — a new selection that partially or fully overlaps existing
        // highlights in the same chapter is unioned with them into ONE highlight covering
        // `[min(starts), max(ends))`. Pre-fix behaviour (before 2026-07-19) required snippet
        // substring containment and only DELETED the victim without extending the draft's range,
        // which left a genuine partial overlap (new begins inside existing, extends past its tail)
        // untouched — both rows persisted and painted a double-strength wash over the shared span.
        // The new detector [computeOverlapMerge] uses char-offset ranges resolved via
        // [locateSnippetInBody], so any true positional overlap merges.
        //
        // ADR 0056 §4 cascade: MUST cascade sibling emphasis rows at each victim's CFI, or the
        // merge leaks a TYPE_EMPHASIS row with no live anchor. Users who iterated on layered
        // bold/italic annotations accumulated N orphan emphasis rows (observed 2026-07-18 — 29
        // orphans on a debug device); manifested as "annotations don't show in the panel and the
        // underlying text stays formatted forever" (panel filters TYPE_EMPHASIS out, DOM injector
        // does not).
        val html = readChapterHtml(draft.spineIndex)
        val candidates = annotationSession.annotations.value
            .filter { it.type == com.riffle.core.database.AnnotationEntity.TYPE_HIGHLIGHT }
            .filter { normalizeEpubHref(it.chapterHref) == normalizeEpubHref(draft.chapterHref) }
        // Overlap merge, then adjacency merge, then standalone-TYPE_IMAGE absorption — one
        // shared decision so iOS commits a draft exactly the way Android does. See
        // [planHighlightCommit] for what each step means and why the order is load-bearing.
        val plan = planHighlightCommit(
            html = html,
            draftFields = draft.toDraftFields(),
            draftSpineIndex = draft.spineIndex,
            draftSpineStep = cfiSpineMap().spineStep(draft.spineIndex),
            draftChapterHref = draft.chapterHref,
            draftColor = initialColor,
            draftEmphasisStyles = combinedStyles,
            candidates = candidates,
            emphasisPool = annotationSession.emphasisPool.value,
            imageAnnotations = annotationSession.annotations.value
                .filter { it.type == com.riffle.core.database.AnnotationEntity.TYPE_IMAGE }
                .filter { normalizeEpubHref(it.chapterHref) == normalizeEpubHref(draft.chapterHref) },
        )
        // Emphasis siblings first: a cascade that runs after its anchor is gone would have
        // nothing to match on (ADR 0056 §4).
        plan.deleteEmphasisIds.forEach { annotationStore.delete(it) }
        plan.deleteHighlightIds.forEach { annotationStore.delete(it) }
        plan.deleteImageIds.forEach { annotationStore.delete(it) }
        val mergedFields = plan.fields
        val created = annotationStore.createHighlight(
            sourceId = draft.sourceId,
            itemId = draft.itemId,
            cfi = mergedFields.cfiRange,
            textSnippet = mergedFields.textSnippet,
            chapterHref = draft.chapterHref,
            textBefore = mergedFields.textBefore,
            textAfter = mergedFields.textAfter,
            color = initialColor,
            spineIndex = draft.spineIndex,
            progression = mergedFields.progression,
            embeddedFigures = mergedFields.embeddedFigures,
            originFontFamily = draft.originFontFamily,
            // Only carry inline-formatted HTML when this is a plain (no-merge) create. On any
            // merge (overlap or adjacency), textSnippet spans more than the draft's original
            // selection and the draft's HTML only covers the narrow selection — grafting it in
            // would misalign formatting against the wider text.
            textSnippetHtml = if (plan.carrySnippetHtml) draft.textSnippetHtml else null,
        )
        if (note != null) {
            annotationStore.updateNote(created.id, note)
        }
        if (combinedStyles.isNotEmpty()) {
            annotationStore.createEmphasis(
                sourceId = draft.sourceId,
                itemId = draft.itemId,
                cfi = mergedFields.cfiRange,
                textSnippet = mergedFields.textSnippet,
                chapterHref = draft.chapterHref,
                textBefore = mergedFields.textBefore,
                textAfter = mergedFields.textAfter,
                styles = combinedStyles,
                spineIndex = draft.spineIndex,
                progression = mergedFields.progression,
                originFontFamily = draft.originFontFamily,
            )
        }
        // ADR 0056 §4: persist the final emphasis set as the per-book default so the NEXT
        // annotation on this book opens with the same chips pre-selected. Applies whether the
        // user tapped a chip on the draft (combinedStyles contains it) or picked a colour only
        // (combinedStyles is empty — clears the preset so a plain-color book stops nagging with
        // an unrelated emphasis preset). Runs from the draft path too, not just from
        // toggleEmphasisStyle, so the very first emphasis a user creates on a book teaches the
        // preset for the next.
        emphasisPreferencesStore.setLastUsedStyles(draft.sourceId, draft.itemId, combinedStyles)
        // ADR 0056 §4 (2026-07-20 fix): persist the committed COLOUR as the per-book default
        // too — sibling to the emphasis persistence above. Without this, tapping a swatch on a
        // draft was committed correctly but the next draft opened on the OLD last-used colour;
        // the user's most recent pick was forgotten ("the latest selection on the annotation
        // dialog must be remembered").
        annotationSession.persistLastUsedColorToken(initialColor)
        // Swap the sheet from the draft sentinel to the real annotation id so the popup rebinds
        // to the persisted row for subsequent edits — UNLESS the caller is the dismiss-auto-
        // commit path (2026-07-19 fix), where the user's intent is to close the popup entirely.
        // Reopening on the persisted row after a first tap-outside required a second tap to
        // actually close ("first tap doesn't close the modal").
        if (keepSheetOpen) {
            // Tag as just-created so a subsequent dismiss-with-nothing-picked cleans up the
            // phantom row (see tombstone check in [AnnotationSession.dismissHighlightActions]).
            openHighlightActionsJustCreated(created.id, draft.anchorRect)
        } else {
            // Dismiss path — close the sheet outright. The row is persisted with the preset
            // colour + emphasis; no follow-up edit target is needed.
            annotationSession.forceCloseHighlightEditTarget()
            // Wait for Room to emit the committed annotation before consuming the draft.
            // Without this, consumeDraft() clears _draftAnnotation before Room's Flow
            // emits the new row, leaving the chapter with an empty decoration list for
            // one frame — the highlight mark flashes away and then reappears.
            annotationStore.observeAnnotations(draft.sourceId, draft.itemId)
                .first { annotations -> annotations.any { it.id == created.id } }
        }
        // Clear the draft last — the [beginAnnotationDraft] path set both draft and edit target;
        // openHighlightActions above (or forceClose in the dismiss branch) already reset the
        // edit target, so we just clean the draft.
        annotationSession.consumeDraft()
        scheduleAnnotationSync()
    }

    /**
     * Called by [AnnotationSession] after a recolour or note-clear that could newly make the row
     * merge-eligible with a same-chapter neighbour (spec: 2026-07-05-highlight-auto-merge-design.md).
     * Publication-dependent, so it lives here and is passed in as a factory param.
     *
     * [effectiveColor] and [effectiveNote] describe the post-mutation state so we don't race the
     * DAO Flow emit that refreshes [AnnotationSession.annotations].
     */
    private suspend fun mergeAdjacentIntoHighlight(
        id: String,
        effectiveColor: String,
        effectiveNote: String?,
    ) {
        logger.d(LogChannel.HighlightMerge) {
            "edit-merge entry id=$id color=$effectiveColor note=${effectiveNote?.let { "'${it.take(20)}'" }}"
        }
        if (!effectiveNote.isNullOrBlank()) {
            logger.d(LogChannel.HighlightMerge) { "edit-merge skip id=$id reason=note-still-present" }
            return
        }
        val sourceId = annotationServerId ?: run {
            logger.d(LogChannel.HighlightMerge) { "edit-merge skip id=$id reason=no-sourceId" }
            return
        }
        val current = annotationSession.annotations.value.firstOrNull { it.id == id }
        if (current == null) {
            logger.d(LogChannel.HighlightMerge) {
                "edit-merge skip id=$id reason=not-in-annotations poolSize=${annotationSession.annotations.value.size}"
            }
            return
        }
        if (current.type != AnnotationEntity.TYPE_HIGHLIGHT) {
            // Standalone TYPE_IMAGE (long-press-created) popups dismiss without any merge check
            // — a figure only becomes part of a highlight when the user's single selection
            // covers text on both sides of the figure at creation time. Symmetric on the text
            // side: [hasFigureInGap] rejects text-adjacency across a figure. (Revised 2026-07-10.)
            logger.d(LogChannel.HighlightMerge) { "edit-merge skip id=$id reason=type=${current.type}" }
            return
        }
        val unfilteredPool = annotationSession.annotations.value
        val currentEmphasisStyles = collectMergedEmphasisStyles(
            pool = annotationSession.emphasisPool.value,
            cascadeCfis = setOf(current.cfi),
        )
        // Highlight and Emphasis are independent axes (ADR 0056). Only merge highlight ranges
        // whose sibling emphasis sets are identical; otherwise a plain range adjacent to a bold
        // range would collapse into one edit target and formatting would spread across the union.
        val pool = highlightsWithEmphasisStyles(
            candidates = unfilteredPool,
            emphasisPool = annotationSession.emphasisPool.value,
            expectedStyles = currentEmphasisStyles,
        )
        // Trial-run the merge WITHOUT touching the DB. Track the leftmost source highlight as we
        // chain-absorb — its stored textBefore is our anchor for text-searching the actual char
        // position of the merged range in the chapter DOM. We can NOT use the stored progression
        // (or the CFI derived from it): Readium's `Locator.locations.progression` from a paginated
        // selection is the PAGE's progression, not the selection's, so every highlight on the same
        // page shares the same stored start position — useless for locating the merged range.
        var trialAnchor = current.toMergeAnchor().copy(color = effectiveColor, note = null)
        // Track leftmost + rightmost source highlights separately so we can text-search each
        // endpoint's position in the DOM. We can NOT compute `endChar = leftmost.start + composed.length`
        // because composed includes whitespace from Readium's textAfter (paragraph boundaries,
        // NBSP, etc.) that our readable-text char model does NOT count — the composed string is
        // longer than the actual DOM span for cross-paragraph merges.
        var leftmost: MergeAnchor = trialAnchor
        var rightmost: MergeAnchor = trialAnchor
        val toAbsorb = mutableListOf<Annotation>()
        val absorbedIds = mutableSetOf(id)
        logger.d(LogChannel.HighlightMerge) {
            "edit-merge anchor snippet='${trialAnchor.textSnippet.take(30)}' " +
                "before='${trialAnchor.textBefore.takeLast(30)}' after='${trialAnchor.textAfter.take(30)}' " +
                "poolSize=${pool.size}"
        }
        // Load the chapter HTML up front so figure-adjacency can inspect the DOM. Cross-figure
        // merges are FIRST-CLASS supported — a figure between two same-colour text highlights is
        // absorbed into the merged annotation, not rejected. See memory
        // `annotations-text-graph-symmetric`.
        val html = readChapterHtml(trialAnchor.spineIndex)
        if (html == null) {
            logger.d(LogChannel.HighlightMerge) { "edit-merge FAIL id=$id reason=no-html spine=${trialAnchor.spineIndex}" }
            return
        }
        while (true) {
            val match = findAnyMergeableNeighbor(
                trialAnchor,
                pool,
                excludeIds = absorbedIds,
                html = html,
            ) ?: break
            logger.d(LogChannel.HighlightMerge) {
                "edit-merge absorb neighborId=${match.neighbor.id} type=${match.neighbor.type} " +
                    "side=${match.side} neighborSnippet='${match.neighbor.textSnippet.take(30)}'"
            }
            when (match.side) {
                MergeSide.CANDIDATE_BEFORE_ANCHOR -> leftmost = match.neighbor.toMergeAnchor()
                MergeSide.CANDIDATE_AFTER_ANCHOR -> rightmost = match.neighbor.toMergeAnchor()
            }
            toAbsorb += match.neighbor
            absorbedIds += match.neighbor.id
            trialAnchor = applyMerge(trialAnchor, match)
        }
        if (toAbsorb.isEmpty()) {
            debugLogNoMergeReasons(trialAnchor, pool, id)
            return
        }
        val totalChars = com.riffle.core.domain.countBodyChars(org.jsoup.Jsoup.parse(html).body())
        if (totalChars <= 0) {
            logger.d(LogChannel.HighlightMerge) { "edit-merge FAIL id=$id reason=totalChars=0" }
            return
        }
        // Locate both endpoints of the merged range in the chapter's readable text via anchored
        // searches. Rightmost's endChar is *not* startChar + composed.length: composed carries
        // Readium's raw whitespace between snippets (newlines at paragraph boundaries, NBSP, etc.)
        // that our readable char model does not count.
        val startChar = locateSnippetInBody(html, leftmost.textSnippet, leftmost.textBefore)
        if (startChar == null) {
            logger.d(LogChannel.HighlightMerge) {
                "edit-merge FAIL id=$id reason=leftmost-not-locatable " +
                    "snippet='${leftmost.textSnippet.take(30)}' " +
                    "beforeTail='${leftmost.textBefore.takeLast(30)}'"
            }
            return
        }
        val rightmostStart = locateSnippetInBody(html, rightmost.textSnippet, rightmost.textBefore)
        if (rightmostStart == null) {
            logger.d(LogChannel.HighlightMerge) {
                "edit-merge FAIL id=$id reason=rightmost-not-locatable " +
                    "snippet='${rightmost.textSnippet.take(30)}' " +
                    "beforeTail='${rightmost.textBefore.takeLast(30)}'"
            }
            return
        }
        // Non-whitespace walk (2026-07-20): rightmost.textSnippet may span a paragraph boundary
        // whose separator isn't in the readable body stream — raw `.length` would overshoot.
        val endChar = snippetEndCharInBody(html, rightmostStart, rightmost.textSnippet)
            .coerceAtMost(totalChars)
        if (endChar <= startChar) {
            logger.d(LogChannel.HighlightMerge) {
                "edit-merge FAIL id=$id reason=invalid-range startChar=$startChar endChar=$endChar"
            }
            return
        }
        val domSnippet = readableTextBetween(html, startChar, endChar)
        if (domSnippet.isNullOrEmpty()) {
            logger.d(LogChannel.HighlightMerge) { "edit-merge FAIL id=$id reason=dom-text-empty startChar=$startChar endChar=$endChar" }
            return
        }
        // Safety: our composed snippet and the DOM text must agree modulo whitespace. On success,
        // retain the composed Readium TextQuote rather than the flattened DOM text: paragraph and
        // <br> boundaries have zero width in the readable-char model, but their captured newline
        // is required for the merged decoration to resolve in all three reader modes.
        val mergedSnippet = validatedMergedSnippet(domSnippet, trialAnchor.textSnippet)
        if (mergedSnippet == null) {
            logger.d(LogChannel.HighlightMerge) {
                "edit-merge FAIL id=$id reason=dom-mismatch " +
                    "dom='${domSnippet.take(60)}' composed='${trialAnchor.textSnippet.take(60)}'"
            }
            return
        }
        val spineStep = cfiSpineMap().spineStep(trialAnchor.spineIndex)
        val cfiRange = buildHighlightCfiRange(spineStep, html, startChar, endChar - 1L)
        if (cfiRange == null) {
            logger.d(LogChannel.HighlightMerge) { "edit-merge FAIL id=$id reason=cfi-build-null" }
            return
        }
        val storedProgression = startChar.toDouble() / totalChars.toDouble()
        // Build the merged highlight's embeddedFigures by walking the merged range. Under the
        // revised merge rule (2026-07-10) the merged range can only contain figures that were
        // already inside one of the source highlights' individual ranges — [hasFigureInGap]
        // rejects any merge that would newly annotate a figure. Bytes/svg are inherited from
        // the anchor's own row if it carried them.
        val mergedEmbeddedFigures = buildMergedEmbeddedFigures(
            html = html,
            mergedStartChar = startChar,
            mergedEndChar = endChar,
            anchorId = id,
            pool = pool,
            absorbedHighlights = toAbsorb,
        )
        // All computations succeeded — commit: delete neighbours, then replace the anchor row.
        // ADR 0056 §4: cascade sibling emphasis rows for every anchor/neighbour we tombstone so
        // the merge doesn't leak an orphan TYPE_EMPHASIS row into `emphasisPool` (the DOM
        // injector reads directly from the pool and would keep painting bold/italic on a
        // no-longer-existent range). Same cascade the panel-delete + overlap-dedup paths do.
        val anchorCfi = pool.firstOrNull { it.id == id }?.cfi
        val cascadeCfis = toAbsorb.map { it.cfi }.toSet() + (anchorCfi?.let { setOf(it) } ?: emptySet())
        // Every source passed the identical-emphasis gate above. Capture that shared set BEFORE
        // deleting the rows so the replacement keeps the same formatting; otherwise the cascade
        // below would wipe the sibling emphasis and leave the merged range plain.
        val mergedEmphasisStyles = collectMergedEmphasisStyles(
            pool = annotationSession.emphasisPool.value,
            cascadeCfis = cascadeCfis,
        )
        if (cascadeCfis.isNotEmpty()) {
            annotationSession.emphasisPool.value
                .filter { it.cfi in cascadeCfis }
                .forEach { annotationStore.delete(it.id) }
        }
        toAbsorb.forEach { annotationStore.delete(it.id) }
        annotationStore.delete(id)
        // The merged row inherits the anchor's origin font-family (issue #484); if the anchor was
        // a legacy row with none, fall back to the first non-null neighbour, then to the plain
        // serif default the elided view falls through to anyway.
        val anchorRow = pool.firstOrNull { it.id == id }
        val mergedOriginFont = anchorRow?.let { entityFontFamily(it) }
            ?: toAbsorb.firstNotNullOfOrNull { entityFontFamily(it) }
            ?: FALLBACK_ORIGIN_FONT_FAMILY
        val created = annotationStore.createHighlight(
            sourceId = sourceId,
            itemId = itemId,
            cfi = cfiRange,
            textSnippet = mergedSnippet,
            chapterHref = trialAnchor.chapterHref,
            textBefore = trialAnchor.textBefore,
            textAfter = trialAnchor.textAfter,
            color = trialAnchor.color,
            spineIndex = trialAnchor.spineIndex,
            progression = storedProgression,
            embeddedFigures = mergedEmbeddedFigures,
            originFontFamily = mergedOriginFont,
        )
        if (mergedEmphasisStyles.isNotEmpty()) {
            annotationStore.createEmphasis(
                sourceId = sourceId,
                itemId = itemId,
                cfi = cfiRange,
                textSnippet = mergedSnippet,
                chapterHref = trialAnchor.chapterHref,
                textBefore = trialAnchor.textBefore,
                textAfter = trialAnchor.textAfter,
                styles = mergedEmphasisStyles,
                spineIndex = trialAnchor.spineIndex,
                progression = storedProgression,
                originFontFamily = mergedOriginFont,
            )
        }
        logger.d(LogChannel.HighlightMerge) {
            "edit-merge done anchorReplaced=$id newId=${created.id} absorbedText=${toAbsorb.size} " +
                "figures=${mergedEmbeddedFigures?.size ?: 0} " +
                "emphasisStyles=$mergedEmphasisStyles " +
                "snippetLen=${mergedSnippet.length} startChar=$startChar"
        }
    }

    /**
     * Walk the merged range in the chapter DOM to compute embedded figures with position offsets
     * relative to the merged start. Under the revised merge rule (2026-07-10), the merged range
     * can only contain figures that were already inside one of the source highlights, because
     * [hasFigureInGap] blocks any merge whose gap would newly enclose a figure. Bytes/svg carried
     * on the pre-merge anchor row (if any) are correlated back onto the walked figures by
     * [figureHrefFilename] so a merge doesn't lose already-captured raster data.
     *
     * Returns null iff no figures — normalized to null on the persisted entity by AnnotationStore.
     */
    private fun buildMergedEmbeddedFigures(
        html: String,
        mergedStartChar: Long,
        mergedEndChar: Long,
        anchorId: String,
        pool: List<Annotation>,
        absorbedHighlights: List<Annotation> = emptyList(),
    ): List<com.riffle.core.models.EmbeddedFigure>? {
        val walked = findEnclosedFiguresInHtml(html, mergedStartChar, mergedEndChar - 1L)
        if (walked.isEmpty()) return null
        // Index bytes/svg from every source row's embeddedFigures so a re-walk of the merged
        // range doesn't drop image data that was already captured at create time. Absorbed
        // neighbours count: an absorbed text-figure-text highlight carries the figure's imageBytes
        // even when the anchor row itself had none.
        val bytesByFilename = mutableMapOf<String, String>()
        val svgByFilename = mutableMapOf<String, String>()
        fun indexRow(ann: Annotation?) {
            ann?.embeddedFigures.orEmpty().forEach { fig ->
                val key = fig.href?.let(::figureHrefFilename) ?: return@forEach
                fig.imageBytes?.takeIf { it.isNotBlank() }?.let { bytesByFilename.putIfAbsent(key, it) }
                fig.svg?.takeIf { it.isNotBlank() }?.let { svgByFilename.putIfAbsent(key, it) }
            }
        }
        indexRow(pool.firstOrNull { it.id == anchorId })
        absorbedHighlights.forEach(::indexRow)
        return walked.mapIndexed { i, fig ->
            val key = fig.href?.let(::figureHrefFilename)
            fig.copy(
                order = i,
                imageBytes = fig.imageBytes ?: key?.let(bytesByFilename::get),
                svg = fig.svg ?: key?.let(svgByFilename::get),
            )
        }
    }

    /** Per-neighbour reason line, so a "why no merge?" can be answered from a single logcat grep. */
    private fun debugLogNoMergeReasons(anchor: MergeAnchor, pool: List<Annotation>, anchorId: String) {
        val sameChapterOthers = pool.filter { it.id != anchorId && it.spineIndex == anchor.spineIndex }
        logger.d(LogChannel.HighlightMerge) {
            "edit-merge no-neighbor anchorId=$anchorId sameChapterOthers=${sameChapterOthers.size}"
        }
        for (n in sameChapterOthers) {
            val reason = when {
                n.type != AnnotationEntity.TYPE_HIGHLIGHT -> "type=${n.type}"
                !anchor.color.equals(n.color, ignoreCase = true) -> "color-mismatch anchor=${anchor.color} n=${n.color}"
                !n.note.isNullOrBlank() -> "neighbor-has-note"
                findAdjacency(anchor, n) == null -> "not-adjacent " +
                    "anchorAfterHead='${anchor.textAfter.take(40)}' " +
                    "anchorBeforeTail='${anchor.textBefore.takeLast(40)}' " +
                    "nSnippet='${n.textSnippet.take(30)}' " +
                    "nBeforeTail='${n.textBefore.takeLast(40)}' " +
                    "nAfterHead='${n.textAfter.take(40)}'"
                else -> "should-have-matched?"
            }
            logger.d(LogChannel.HighlightMerge) { "edit-merge candidate id=${n.id} reason=$reason" }
        }
    }

    /**
     * Toggle the bookmark for the reader's current page. If the page is already bookmarked (within
     * the page-aware eps [BookmarksController.bookmarkEpsFor] returns for the current chapter),
     * removes it; otherwise creates a new bookmark anchored to the top-of-viewport CFI with the
     * surrounding text as snippet.
     */
    fun toggleBookmark(fragmentAnchorProvider: suspend () -> String? = { null }) {
        if (source == ReaderSource.Highlights) return
        val sourceId = annotationServerId ?: return
        viewModelScope.launch {
            val locator = position.snapshotLastLocator()?.toLocator() ?: return@launch
            val href = locator.href.toString()
            val hrefNorm = normalizeEpubHref(href)
            val prog = locator.locations.progression ?: 0.0
            // Reuse the indicator's eps so "am I already bookmarked?" matches "is the indicator
            // lit?". A wider eps here would delete a nearby bookmark instead of creating a new
            // one on this specific page.
            val existing = bookmarks.existingBookmarkOnPage(hrefNorm, prog)
            if (existing != null) {
                annotationStore.delete(existing.id)
                scheduleAnnotationSync()
            } else {
                val pub = lifecycle.publication.value ?: return@launch
                val spineIdx = pub.readingOrder.indexOfFirst { normalizeEpubHref(it.url().toString()) == normalizeEpubHref(href) }.coerceAtLeast(0)
                val totalProg = locator.locations.totalProgression
                val spineHrefs = pub.readingOrder.map { it.url().toString() }
                val title = buildEpubBookmarkTitle(railSegments.value, href, spineHrefs, prog, totalProg)
                val cfi = locator.toPayload().ebookLocation
                val snippet = locator.text.before?.take(200).orEmpty()
                // Bookmarks have no live text selection to read a range font from — fall back
                // through the last captured selection font, then the book's computed body font
                // this VM session already probed (issue: elided view forced browser serif when
                // the entire book was bookmark-only). Only if both are unknown do we stamp the
                // [FALLBACK_ORIGIN_FONT_FAMILY] sentinel; the sentinel is filtered at render time
                // and healed by the next full-book open. Issue #484.
                val bookmarkFont = realCapturedFontOrNull(SelectionFontStash.consume())
                    ?: bookBodyFontFamilyReported.get().takeIf { it.isNotBlank() }
                    ?: FALLBACK_ORIGIN_FONT_FAMILY
                val fragmentAnchor = fragmentAnchorProvider()
                annotationStore.createBookmark(
                    sourceId = sourceId,
                    itemId = itemId,
                    cfi = cfi,
                    textSnippet = snippet,
                    chapterHref = href,
                    spineIndex = spineIdx,
                    progression = prog,
                    bookmarkTitle = title,
                    originFontFamily = bookmarkFont,
                    fragmentAnchor = fragmentAnchor,
                )
                scheduleAnnotationSync()
            }
        }
    }

    /**
     * Handle a figure long-press from either paged/vertical's [FigureTapBridge] or continuous's
     * [ContinuousReaderView.onFigureLongPress] — both dispatch the same parsed
     * [FigureLongPressPayload] via the callback threaded through `EpubReaderScreen.kt`, along with
     * [anchorRect] (the figure's on-screen rect, already translated from the payload's CSS-px rect
     * by [ChapterWebViewBinder] / the paged DisposableEffect in `EpubReaderScreen.kt`).
     *
     * First looks up whether the figure already has a live `TYPE_IMAGE` annotation in the current
     * chapter via [AnnotationStore.findImageAnnotationForFigure]. If so, this is a re-long-press on
     * an already-annotated figure: skip creating a duplicate and open [openHighlightActions] on the
     * existing annotation so the user can edit it. Otherwise, creates a new `TYPE_IMAGE` annotation
     * anchored to the current reading position, mirroring [toggleBookmark]'s point-CFI machinery (a
     * figure long-press has no text selection to build a range from), then opens the same popup on
     * the freshly created annotation — matching [createHighlight]'s create-then-open-popup pattern.
     *
     * Exactly one of [FigureLongPressPayload.href] / [FigureLongPressPayload.svg] is non-null —
     * `href` for `img`/`picture` targets, `svg` for inline `<svg>` targets — and that split is
     * threaded straight through to both the lookup and [AnnotationStore.createImageAnnotation]'s
     * imageHref/imageSvg.
     */
    internal suspend fun onFigureLongPress(payload: FigureLongPressPayload, anchorRect: IntRect) {
        if (source == ReaderSource.Highlights) return
        val sourceId = annotationServerId ?: return
        val pub = lifecycle.publication.value ?: return
        val locator = position.snapshotLastLocator()?.toLocator() ?: return
        val href = locator.href.toString()

        val existing = annotationStore.findImageAnnotationForFigure(
            sourceId = sourceId,
            itemId = itemId,
            chapterHref = href,
            imageHref = payload.href,
            imageSvg = payload.svg,
        )
        if (existing != null) {
            openHighlightActions(existing.id, anchorRect)
            return
        }

        // Also check for a HIGHLIGHT whose embeddedFigures cover this figure — the text
        // highlight and its enclosed figure are ONE annotation; long-pressing the outlined
        // figure should route to the same edit popup, so a subsequent delete removes both the
        // text highlight AND the figure's border together. Match by filename (raster) or by
        // SVG-prefix (inline SVG) — mirrors FigureBorderDecoration's newest-wins matcher.
        val payloadFilename = payload.href?.let(::figureHrefFilename)
        val payloadSvgPrefix = payload.svg?.take(200)
        val enclosingHighlight = annotationSession.annotations.value.firstOrNull { a ->
            a.type == com.riffle.core.database.AnnotationEntity.TYPE_HIGHLIGHT &&
                normalizeEpubHref(a.chapterHref) == normalizeEpubHref(href) &&
                a.embeddedFigures.orEmpty().any { fig ->
                    val figHref = fig.href
                    val figSvg = fig.svg
                    when {
                        payloadFilename != null && figHref != null ->
                            figureHrefFilename(figHref) == payloadFilename
                        payloadSvgPrefix != null && figSvg != null ->
                            figSvg.take(200) == payloadSvgPrefix
                        else -> false
                    }
                }
        }
        if (enclosingHighlight != null) {
            openHighlightActions(enclosingHighlight.id, anchorRect)
            return
        }

        val spineIndex = pub.readingOrder.indexOfFirst {
            normalizeEpubHref(it.href.toString()) == normalizeEpubHref(href)
        }.coerceAtLeast(0)
        val progression = locator.locations.progression ?: 0.0
        val cfi = locator.toPayload().ebookLocation

        // Caption-highlight path: when the JS long-press payload resolved the figure's caption to
        // a real DOM element (figcaption or a nearby "Figure N…" block), persist the figure as a
        // TYPE_HIGHLIGHT that covers the caption text, with the figure carried as an
        // embeddedFigure. This makes the caption a first-class annotated span — tap/select over
        // the caption routes to this annotation, and a fresh highlight can't land on top of it.
        // Falls back to the TYPE_IMAGE path below if the caption can't be located Kotlin-side
        // (e.g. the JS payload had captionRange but jsoup couldn't disambiguate two identical
        // captions in the same chapter).
        val captionRange = payload.captionRange
        if (captionRange != null) {
            val spineStep = cfiSpineMap().spineStep(spineIndex)
            val html = readChapterHtml(spineIndex)
            val startChar = html?.let { locateSnippetInBody(it, captionRange.text, captionRange.textBefore) }
            val cfiRange = if (html != null && startChar != null) {
                buildHighlightCfiRange(
                    spineStep = spineStep,
                    html = html,
                    startChar = startChar,
                    endChar = (startChar + captionRange.text.length - 1L).coerceAtLeast(startChar),
                )
            } else null
            if (cfiRange != null) {
                // caption="" — the highlight's textSnippet already carries the caption text, and
                // the elided-view renderer would otherwise emit both the figure's own <figcaption>
                // and an outer <p> for the same string (the "text doubled under each graph" bug
                // observed on 2026-07-14). Leaving the field empty keeps the DB clean for new
                // caption-highlights; existing rows are handled render-side.
                val figure = com.riffle.core.models.EmbeddedFigure(
                    href = payload.href,
                    svg = payload.svg,
                    caption = "",
                    order = 0,
                    imageBytes = payload.imageBytes,
                    charOffset = 0L,
                )
                // Dedup: a same-chapter HIGHLIGHT already covering the caption text (by CFI
                // equality or normalized-textSnippet equality) absorbs the new figure into its
                // `embeddedFigures` instead of stacking a duplicate row. Catches both (a) a
                // re-long-press of the same figure whose first attempt landed as a bare-text
                // caption HIGHLIGHT with empty embeddedFigures — the "1.5s duplicate" the user
                // reproduced on 2026-07-14 — and (b) a pre-existing text-selection highlight of
                // the caption that should upgrade in place instead of getting shadowed.
                // Dedup by CFI equality only. A textSnippet-equality fallback would collide
                // when two figures in the same chapter share a short caption like "Fig. 1"
                // (common in ranges "Fig. 1a"/"Fig. 1b" or footnote-numbered plates) — the
                // second long-press would fold figure B into figure A's annotation, leaving
                // the user with one annotation carrying both figures and no way to distinguish
                // them. CFI equality is exact: two DIFFERENT captions at the same DOM range
                // don't exist. A separate text-selection highlight of the caption text sits at
                // a different CFI range (Readium's text selection uses different boundaries
                // than jsoup's element-bounds range) and stays separate — the intended cleanup
                // for that case is the sweep's per-chapter merge phase (safer, has full DAO
                // context) rather than an eager guess here.
                val existingRows = runCatching {
                    annotationDao.getForItem(sourceId, itemId)
                }.getOrDefault(emptyList())
                val existingHighlight = existingRows.firstOrNull { row ->
                    row.type == com.riffle.core.database.AnnotationEntity.TYPE_HIGHLIGHT &&
                        normalizeEpubHref(row.chapterHref) == normalizeEpubHref(href) &&
                        row.cfi == cfiRange
                }
                if (existingHighlight != null) {
                    annotationStore.mergeFiguresIntoHighlight(existingHighlight.id, listOf(figure))
                    openHighlightActions(existingHighlight.id, anchorRect)
                    scheduleAnnotationSync()
                    return
                }
                val created = annotationStore.createHighlight(
                    sourceId = sourceId,
                    itemId = itemId,
                    cfi = cfiRange,
                    textSnippet = captionRange.text,
                    chapterHref = href,
                    textBefore = captionRange.textBefore,
                    textAfter = captionRange.textAfter,
                    color = annotationSession.lastUsedHighlightColor.value.token,
                    spineIndex = spineIndex,
                    progression = progression,
                    embeddedFigures = listOf(figure),
                    // Caption highlight originates from a long-press on the figure, never a live
                    // text selection — the range font is inferred from the book's computed body
                    // font this VM session already probed; sentinel only if that's still empty.
                    originFontFamily = bookBodyFontFamilyReported.get().takeIf { it.isNotBlank() }
                        ?: FALLBACK_ORIGIN_FONT_FAMILY,
                )
                // ADR 0056 §4: this is a fresh anchor created without a swatch/chip pick, so
                // dismissing without further interaction must GC the phantom row — same shape as
                // the text draft path (see commitDraft's [openHighlightActionsJustCreated]).
                openHighlightActionsJustCreated(created.id, anchorRect)
                scheduleAnnotationSync()
                return
            }
        }

        // No visible caption (alt/aria-label-only, or bare image with no nearby caption block):
        // create a TYPE_IMAGE annotation as before. These carry no persisted text range, so their
        // figcaption tint (if any) remains the render-side CSS pass in FigureBorderInjection.
        val created = annotationStore.createImageAnnotation(
            sourceId = sourceId,
            itemId = itemId,
            cfi = cfi,
            textSnippet = payload.caption,
            chapterHref = href,
            spineIndex = spineIndex,
            progression = progression,
            imageHref = payload.href,
            imageSvg = payload.svg,
            imageBytes = payload.imageBytes,
            color = annotationSession.lastUsedHighlightColor.value.token,
        )
        // ADR 0056 §4: fresh anchor with no user pick yet — flag for tombstone-on-empty like
        // the text draft path so a dismiss-without-interaction doesn't leak a phantom row.
        openHighlightActionsJustCreated(created.id, anchorRect)
        scheduleAnnotationSync()
    }

    /** Recolour an existing highlight; annotationStore re-emits → decoration re-applies.
     *  Highlights mode: the observer diffs the store re-emit and dispatches a targeted DOM
     *  patch via [highlightDomPatches], so the accent bar refreshes in place — no rebuild. */
    fun recolorHighlight(id: String, color: HighlightColor) {
        viewModelScope.launch {
            // ADR 0056 §4: sheet action on a pending draft → commit now with the tapped colour
            // and (optionally) any last-used emphasis pre-selection.
            if (id == com.riffle.feature.reader.AnnotationSession.DRAFT_ANNOTATION_ID) {
                commitDraft(initialColor = color.token)
                return@launch
            }
            annotationSession.recolorHighlight(id, color)
        }
    }

    /**
     * ADR 0056: toggle a single emphasis style over the range of an existing highlight [highlightId].
     *
     * The gesture routes through the highlight's action sheet: the user has a highlight target
     * open, taps a B/I/U/S chip, and this method resolves-or-creates the sibling emphasis row
     * at the same CFI range as the highlight.
     *
     * State transitions:
     *  - No emphasis row exists → create one with `{style}`.
     *  - Emphasis row exists and does NOT carry [style] → update styles = existing + style.
     *  - Emphasis row exists and DOES carry [style] → if the new set would be empty, tombstone
     *    the row; otherwise update styles = existing - style.
     *
     * A single [EpubReaderViewModel] scope with the current book's [annotationSession] holds the
     * pool from which we resolve the target row. Same-CFI equality is deliberate — this method is
     * scoped to the "layered on this highlight" gesture; freeform emphasis-only creation from a
     * bare selection is a separate flow (see createHighlight for the model).
     */
    /** Serializes rapid chip taps so `toggleEmphasisStyle` reads-then-writes atomically — two
     *  taps landing in the same annotations-flow tick would otherwise both observe `existing=null`
     *  and each create a fresh emphasis row at the identical CFI. See code-review F4. */
    private val emphasisToggleMutex = kotlinx.coroutines.sync.Mutex()

    fun toggleEmphasisStyle(highlightId: String, style: com.riffle.core.models.EmphasisStyle) {
        // ADR 0056 §4: draft emphasis tap → commit with the per-book pre-selected colour
        // (respecting ∅) + the tapped style. Color and emphasis are INDEPENDENT dimensions —
        // reported 2026-07-19: hardcoding initialColor="" here wiped the swatch-row pre-selection
        // when the user toggled a chip on the draft popup ("clearing the font formatting also
        // cleared the colour"). Preserves any last-used emphasis pre-selection as the base, then
        // adds the tapped chip on top.
        if (highlightId == com.riffle.feature.reader.AnnotationSession.DRAFT_ANNOTATION_ID) {
            val presetColor = if (annotationSession.draftColorCleared.value) ""
                else annotationSession.lastUsedHighlightColor.value.token
            viewModelScope.launch { commitDraft(initialColor = presetColor, addEmphasisStyle = style) }
            return
        }
        val sourceId = annotationServerId ?: return
        val itemId = this.itemId
        viewModelScope.launch {
            emphasisToggleMutex.lock()
            try {
                val highlight = annotationSession.annotations.value.firstOrNull { it.id == highlightId }
                    ?: return@launch
                if (highlight.type != AnnotationEntity.TYPE_HIGHLIGHT) return@launch
                val existing = annotationSession.emphasisPool.value.firstOrNull {
                    it.cfi == highlight.cfi
                }
                val resultingStyles: Set<com.riffle.core.models.EmphasisStyle> = if (existing != null) {
                    val current = existing.emphasisStyles.orEmpty()
                    val next = if (style in current) current - style else current + style
                    if (next.isEmpty()) {
                        // ADR 0056 §4 envisions "empty-set GC on sheet dismiss" to preserve
                        // provenance across in-flight edits; that requires sheet-lifecycle
                        // plumbing not yet wired. As an interim we tombstone; the trade-off is
                        // provenance churn on toggle-off-then-on. Follow-up: sheet-dismiss GC.
                        annotationStore.delete(existing.id)
                    } else {
                        annotationStore.updateEmphasisStyles(existing.id, next)
                    }
                    next
                } else {
                    // realCapturedFontOrNull, not a bare isNotBlank(): copying a polluted
                    // generic (`sans-serif` captured under a font pref) from the source
                    // highlight into a NEW emphasis row would re-spread the very value the
                    // heal path is trying to retire (elided-view-always-sans regression).
                    val originFont = realCapturedFontOrNull(highlight.originFontFamily)
                        ?: FALLBACK_ORIGIN_FONT_FAMILY
                    annotationStore.createEmphasis(
                        sourceId = sourceId,
                        itemId = itemId,
                        cfi = highlight.cfi,
                        textSnippet = highlight.textSnippet,
                        chapterHref = highlight.chapterHref,
                        styles = setOf(style),
                        textBefore = highlight.textBefore,
                        textAfter = highlight.textAfter,
                        spineIndex = highlight.spineIndex,
                        progression = highlight.progression,
                        originFontFamily = originFont,
                    )
                    setOf(style)
                }
                // ADR 0056: persist the resulting styles set as the per-book default for the
                // next annotate gesture. On empty (tombstone path), we reset to empty; that
                // way "off, off, off, ..." on many highlights teaches the app "this book
                // doesn't want emphasis by default."
                //
                // MUST derive from the just-written intent (not re-read emphasisPool.value)
                // — the Room Flow that feeds emphasisPool hasn't emitted the write yet at this
                // point, so a re-read here would capture the STALE pre-write set. That
                // previously wiped the preset every time the user turned a chip on ("last
                // annotation selection not saved").
                emphasisPreferencesStore.setLastUsedStyles(sourceId, itemId, resultingStyles)
                scheduleAnnotationSync()
            } finally {
                emphasisToggleMutex.unlock()
            }
        }
    }

    /**
     * Reload the Highlights-mode reader so the synthesised chapters re-render against the
     * updated annotation store (colour, note text, deletions). A back-to-back
     * `Loading→Ready(newPub)` set through StateFlow can be coalesced — the collector may only
     * see the last value and never leave composition, so the new Publication is handed to the
     * SAME Readium fragment instance and its diff-check treats it as a no-op. The delay yields
     * one frame so Compose observes the Loading state and unmounts before the fresh Ready
     * arrives.
     */
    private suspend fun reloadHighlightsView() {
        _state.value = ReaderState.Loading
        kotlinx.coroutines.delay(16)
        openBook()
    }

    /**
     * Subscribe (once) to the annotation store for this book. Each emission is diffed
     * per-annotation against [highlightsRenderedById]:
     *  - **Colour edited** ⇒ emit [HighlightsDomPatch.Recolor] + rewrite the chapter's bytes.
     *  - **Note edited** ⇒ emit [HighlightsDomPatch.SetNote] + rewrite the chapter's bytes.
     *  - **Removed (deleted OR missing from the new set)** ⇒ if the highlight was the LAST one
     *    on its chapter, the spine shrinks → fall back to [reloadHighlightsView] (or to the
     *    empty-book close event via [reloadOrCloseHighlightsAfterDelete]); otherwise emit
     *    [HighlightsDomPatch.Remove] + rewrite bytes.
     *  - **Added and its chapter is already in the current spine** ⇒ TODO — for now fall back
     *    to [reloadHighlightsView] so the insert lands in CFI order without complex DOM math.
     *    Adds are the least-common case (sync inserts) and the rebuild is only visible for
     *    that one event.
     *  - **Added into a brand-new chapter** ⇒ [reloadHighlightsView] (structural change).
     * The by-id snapshot is refreshed at the end of every dispatch so the next emission's diff
     * is against what's actually on screen — this suppresses the redundant echo emission that
     * every local write triggers via Room's Flow.
     */
    private fun ensureHighlightsObserver(sourceId: String, itemId: String) {
        if (highlightsObserverJob?.isActive == true) return
        highlightsObserverJob = viewModelScope.launch {
            // Debounce to coalesce sync-driven emission bursts. Without this, the Room-backed
            // flow re-emits per row-insert during a sync burst (observed: 8 openBook cycles in
            // ~2.5 s on the elided view of a book with 11 chapters and 74 highlights, each cycle
            // firing a `reloadHighlightsView` because the diff saw new adds every time). The
            // window is short enough (<300 ms) that direct user edits still feel instant.
            debouncedHighlightsFlow(
                annotationDao.observeAnnotationsByPosition(sourceId, itemId),
            ).collect { annotations ->
                // Filter to displayed annotation types only (TYPE_HIGHLIGHT + TYPE_IMAGE). Exclude
                // TYPE_BOOKMARK so a bookmark add/remove doesn't appear as "removed" on the first
                // emission and trigger the structural-change loop (issue: elided-view infinite load
                // + repeated WebDAV pushes). TYPE_EMPHASIS rows drive a separate emphasis snapshot
                // below and are intentionally excluded from incomingById.
                val incomingById = annotations
                    .asSequence()
                    .filter {
                        (it.type == AnnotationEntity.TYPE_HIGHLIGHT || it.type == AnnotationEntity.TYPE_IMAGE) &&
                            !it.deleted
                    }
                    .associateBy { it.id }
                // Build a per-highlight emphasis snapshot: union of EmphasisStyle values from all
                // live TYPE_EMPHASIS rows whose CFI matches the highlight's CFI.
                val emphasisByCfi = annotations
                    .asSequence()
                    .filter { it.type == AnnotationEntity.TYPE_EMPHASIS && !it.deleted }
                    .groupBy { it.cfi }
                    .mapValues { (_, emphRows) ->
                        emphRows.flatMap {
                            com.riffle.core.models.EmphasisStyle.decode(it.emphasisStyles).orEmpty()
                        }.toSet()
                    }
                val incomingEmphasisById = incomingById.mapValues { (_, ann) ->
                    emphasisByCfi[ann.cfi] ?: emptySet()
                }
                if (sameById(incomingById, highlightsRenderedById) &&
                    incomingEmphasisById == highlightsRenderedEmphasisById
                ) return@collect

                val handle = highlightsPublicationHandle
                val previous = highlightsRenderedById

                // Empty set — close the reader; the elided Publication would need an empty spine
                // and Readium crashes on that.
                if (incomingById.isEmpty()) {
                    if (reloadOrCloseHighlightsAfterDelete()) return@collect
                    reloadHighlightsView(); return@collect
                }

                val removedIds = previous.keys - incomingById.keys
                val addedIds = incomingById.keys - previous.keys
                val changedIds = incomingById.keys.intersect(previous.keys).filter { id ->
                    val prev = previous.getValue(id)
                    val next = incomingById.getValue(id)
                    prev.color != next.color ||
                        prev.note != next.note ||
                        prev.chapterHref != next.chapterHref ||
                        (incomingEmphasisById[id] ?: emptySet<com.riffle.core.models.EmphasisStyle>()) !=
                            (highlightsRenderedEmphasisById[id] ?: emptySet<com.riffle.core.models.EmphasisStyle>())
                }

                // Structural changes → full rebuild.
                //   * Any add whose chapterHref isn't already in the spine (new chapter needs adding).
                //   * Any add at all (in-chapter insert not yet implemented — falls back to rebuild).
                //   * Any remove that empties its chapter.
                //   * Any change that moved a highlight between chapters (rare — sync-only reorder).
                val structural = addedIds.isNotEmpty() ||
                    removedIds.any { id ->
                        val chapterHref = previous.getValue(id).chapterHref
                        val livePeersInChapter = incomingById.values.count { it.chapterHref == chapterHref }
                        livePeersInChapter == 0
                    } ||
                    changedIds.any { id ->
                        previous.getValue(id).chapterHref != incomingById.getValue(id).chapterHref
                    }
                if (structural || handle == null) {
                    if (reloadOrCloseHighlightsAfterDelete()) return@collect
                    reloadHighlightsView()
                    return@collect
                }

                // Partial path — recolour / note / delete on chapters that already exist.
                val touchedChapters = mutableSetOf<String>()
                for (id in removedIds) {
                    _highlightDomPatches.tryEmit(
                        com.riffle.feature.reader.highlights.HighlightsDomPatch.Remove(id),
                    )
                    previous[id]?.chapterHref?.let(touchedChapters::add)
                }
                for (id in changedIds) {
                    val next = incomingById.getValue(id)
                    val previousRow = previous.getValue(id)
                    val accent = highlightAccentCssRgba(next.color)
                    val barPx = if (next.color.isBlank()) "1.5px" else "4px"
                    if (previousRow.color != next.color) {
                        _highlightDomPatches.tryEmit(
                            com.riffle.feature.reader.highlights.HighlightsDomPatch.Recolor(id, accent, barPx),
                        )
                    }
                    if (previousRow.note != next.note) {
                        _highlightDomPatches.tryEmit(
                            com.riffle.feature.reader.highlights.HighlightsDomPatch
                                .SetNote(id, accent, next.note),
                        )
                    }
                    val prevEmphasis = highlightsRenderedEmphasisById[id] ?: emptySet()
                    val nextEmphasis = incomingEmphasisById[id] ?: emptySet()
                    if (prevEmphasis != nextEmphasis) {
                        _highlightDomPatches.tryEmit(
                            com.riffle.feature.reader.highlights.HighlightsDomPatch.SetEmphasis(
                                id,
                                com.riffle.feature.reader.highlights.buildEmphasisInlineCss(nextEmphasis),
                            ),
                        )
                    }
                    touchedChapters += next.chapterHref
                }

                // Rewrite bytes for every touched chapter so a subsequent chapter-back
                // navigation surfaces the updated HTML instead of the pre-edit baked snapshot.
                if (touchedChapters.isNotEmpty()) {
                    val incomingByChapter = incomingById.values.groupBy { it.chapterHref }
                    // Chapter titles were derived at open-time from the TOC — reuse them.
                    val titleByHref =
                        highlightsResumeChapters?.associate { it.href to it.title } ?: emptyMap()
                    // Emphasis-join for partial rewrite path: the incomingById snapshot only carries
                    // TYPE_HIGHLIGHT entities; read the live emphasis pool to re-join styles so a
                    // recolour or note edit doesn't strip user-applied emphasis from the chapter bytes.
                    val encodedEmphasisByCfi = annotationSession.emphasisPool.value
                        .groupBy { it.cfi }
                        .mapValues { (_, pool) ->
                            com.riffle.core.models.EmphasisStyle.encode(
                                pool.firstOrNull()?.emphasisStyles.orEmpty(),
                            )
                        }
                    for (chapterHref in touchedChapters) {
                        val livePeers = incomingByChapter[chapterHref].orEmpty()
                            .sortedWith(compareBy({ it.spineIndex }, { it.progression }, { it.createdAt }, { it.id }))
                            .map { row ->
                                val styles = encodedEmphasisByCfi[row.cfi] ?: return@map row
                                row.copy(emphasisStyles = styles)
                            }
                        if (livePeers.isEmpty()) continue // Empty chapter would be structural — handled above.
                        val chapter = ChapterElision(
                            href = chapterHref,
                            title = titleByHref[chapterHref] ?: chapterHref,
                            highlights = livePeers,
                        )
                        val freshHtml = highlightsPublicationFactory.renderChapterHtml(
                            chapter = chapter,
                            bookBodyFontFamily = elidedBodyFontFamily,
                            dataUriByHref = highlightsPublicationHandle?.figureBytesByHref.orEmpty(),
                            publisherFontFaceCss = highlightsPublicationHandle
                                ?.publisherFontFaceCss.orEmpty(),
                        )
                        handle.setChapterBytes(chapterHref, freshHtml)
                    }
                }

                // Refresh both snapshots to what's now on screen. Without this the NEXT emission
                // would re-observe the same "changed" annotation and re-emit the same patch on
                // every Room re-emit.
                highlightsRenderedById = incomingById
                highlightsRenderedEmphasisById = incomingEmphasisById
            }
        }
    }

    /** Compare two id-keyed AnnotationEntity maps by the fields the elided reader actually
     *  renders (colour, note, chapterHref, position within chapter). A pure-equality check on
     *  the full entity would over-trigger on unrelated bumps to `updatedAt` / `lastSyncedAt` /
     *  provenance fields — those get rewritten on every sync round-trip and would cause the
     *  observer to think "changed" every time. */
    private fun sameById(a: Map<String, AnnotationEntity>, b: Map<String, AnnotationEntity>): Boolean {
        if (a.size != b.size) return false
        for ((id, aRow) in a) {
            val bRow = b[id] ?: return false
            if (aRow.color != bRow.color) return false
            if (aRow.note != bRow.note) return false
            if (aRow.chapterHref != bRow.chapterHref) return false
        }
        return true
    }

    // Theme-derived CSS for the ∅-colour bar — set from Compose via setEmphasisBarCss() so the
    // elided bar and the annotation-list hollow circle use the exact same onSurfaceVariant colour.
    @Volatile private var emphasisBarCss: String =
        com.riffle.feature.reader.highlights.EMPHASIS_ONLY_BAR_COLOR

    /** Called from EpubReaderScreen via SideEffect with MaterialTheme.colorScheme.onSurfaceVariant. */
    fun setEmphasisBarCss(css: String) { emphasisBarCss = css }

    /** Palette CSS the elided reader paints an accent bar / note border with. Kept identical to
     *  what [HighlightsPublicationFactory.renderChapterHtml] bakes into the initial HTML so a
     *  live recolour lands on the SAME colour a fresh page load would produce. */
    private fun highlightAccentCssRgba(colorToken: String): String =
        if (colorToken.isBlank()) emphasisBarCss
        else com.riffle.core.models.HighlightColor.fromToken(colorToken).argb.toCssRgba()

    /** Soft-delete a highlight; annotationStore re-emits without it → decoration is removed.
     *  Highlights mode: the observer sees the id disappear and dispatches a Remove DOM patch
     *  (or, if the chapter empties, falls back to reloadOrCloseHighlightsAfterDelete). */
    fun deleteHighlight(id: String) {
        // ADR 0056 §4: draft trash tap → discard the pending selection without persisting.
        if (id == com.riffle.feature.reader.AnnotationSession.DRAFT_ANNOTATION_ID) {
            annotationSession.discardDraft()
            return
        }
        viewModelScope.launch {
            // ADR 0056 §4: the sheet's Delete removes "every annotation the range carries" — both
            // the highlight and every sibling emphasis on the same CFI. Do the emphasis cascade
            // first so that if the highlight delete races with UI teardown, the emphasis rows
            // still land; the store's tombstone is idempotent.
            val highlight = annotationSession.annotations.value.firstOrNull { it.id == id }
            if (highlight != null) {
                annotationSession.emphasisPool.value
                    .filter { it.cfi == highlight.cfi }
                    .forEach { annotationStore.delete(it.id) }
            }
            annotationSession.deleteHighlight(id)
        }
    }

    /** ADR 0056 §4: `∅` swatch — set the highlight's color to empty so the yellow overlay stops
     *  painting while the row (and every layered emphasis at the same CFI) survives. */
    fun removeHighlightColor(id: String) {
        viewModelScope.launch {
            if (id == com.riffle.feature.reader.AnnotationSession.DRAFT_ANNOTATION_ID) {
                // Draft ∅ pick → record the draft-local clear so dismiss discards, then commit empty.
                annotationSession.markDraftColorCleared()
                commitDraft(initialColor = "")
                return@launch
            }
            annotationSession.recolorHighlightRaw(id, "")
        }
    }

    /** Navigate the reader to the annotation with [id], then close the annotations panel. */
    fun navigateToAnnotation(id: String) = annotationSession.navigateToAnnotation(id)

    /** Rename a bookmark; delegates to BookmarksController which calls scheduleAnnotationSync. */
    fun renameBookmark(id: String, title: String) = bookmarks.renameBookmark(id, title)

    /** Soft-delete any annotation (highlight, bookmark, or image); clears highlight-edit state
     *  if needed. Highlights mode: observer takes over as with [deleteHighlight]. Sibling
     *  emphasis cascade is handled in [AnnotationSession.deleteAnnotation]. */
    fun deleteAnnotation(id: String) {
        annotationRenderCache.remove(id)
        viewModelScope.launch {
            annotationSession.deleteAnnotation(id)
        }
    }

    /**
     * After a delete in Highlights mode: if the book has no live highlights left, emit
     * [ReaderNavEvent.CloseEmptyHighlights] so the nav host can pop this reader off the back stack,
     * and return `true` — the synthesised Publication would otherwise be built with an empty
     * readingOrder and Readium's navigator crashes on that. Returns `false` when at least one
     * highlight remains, meaning the caller should proceed with the normal reload.
     */
    private suspend fun reloadOrCloseHighlightsAfterDelete(): Boolean {
        val sourceId = annotationServerId ?: return false
        val rows = annotationDao.getForItem(sourceId, itemId)
        if (!highlightsShouldCloseAfterDelete(rows)) return false
        _readerNavEvents.send(ReaderNavEvent.CloseEmptyHighlights)
        return true
    }

    /** Save (or clear) the note on a highlight; blank text is treated as null (removes the note).
     *  Highlights mode: observer emits a SetNote DOM patch (add / update / remove aside). */
    fun updateHighlightNote(id: String, note: String?) {
        viewModelScope.launch {
            annotationSession.updateHighlightNote(id, note)
        }
    }

    /**
     * Highlights mode only (Task 9, ADR 0048): tapping "Open in book" on a highlight in the
     * synthesised, elided reader navigates OUT to the full-book reader at that highlight's CFI.
     * Falls back to the active server if [annotationServerId] hasn't resolved yet — a race that
     * shouldn't occur in practice, since Highlights mode had to load highlights (and thus resolve
     * a server) before any highlight could be tapped.
     */
    fun openHighlightInSourceBook(annotationId: String) {
        viewModelScope.launch {
            val row = annotationDao.getById(annotationId) ?: return@launch
            _readerNavEvents.send(
                ReaderNavEvent.OpenInSourceBook(
                    sourceId = row.sourceId,
                    itemId = row.itemId,
                    cfi = row.cfi,
                    chapterHref = row.chapterHref,
                    progression = row.progression,
                    annotationId = row.id,
                ),
            )
        }
    }

    /** Debounced push of the local non-deleted annotations to the WebDAV target (#76). No-op when
     *  sync is not configured or the ABS namespace hasn't been resolved (Storyteller-only, offline
     *  backfill failure). [annotationServerId] and [annotationNamespace] are set together on book
     *  open, so checking the namespace also guarantees the sourceId is present.
     *
     *  Still needed by createHighlight and toggleBookmark which are publication-dependent and stay in VM. */
    private fun scheduleAnnotationSync() {
        val sid = annotationServerId ?: return
        val ns = annotationNamespace ?: return
        annotationSyncController.scheduleDebounce(sid, ns, itemId)
    }

    // Reconstruct a persisted highlight into a renderable Readium locator. The CFI start re-anchors
    // the within-chapter position; the text snippet lets Readium's decorator locate the range.
    // Called as the highlightRenderResolver injected into annotationSession.bind().
    /**
     * Emit one HighlightRender per contiguous text segment of the annotation. For a highlight
     * that doesn't cross a figure this is a single render (unchanged behaviour). For a highlight
     * whose snippet crosses one or more figures — captured via each figure's `charOffset` — this
     * emits N+1 renders, one per text segment either side of the figures. Each segment carries
     * its OWN snippet (a run of contiguous text that actually exists in the DOM) so Readium's
     * decoration matcher can locate + paint it; the segments share the same base annotation id
     * with a `#segN` suffix so `annotationIdOf` can strip it back at tap-dispatch time.
     */
    private suspend fun annotationToRender(a: Annotation): List<HighlightRender> {
        // ADR 0056: union every TYPE_EMPHASIS row whose CFI matches this highlight's CFI.
        // Computed first so it feeds the cache key — a style toggle invalidates the cache entry.
        val emphasisStyles = annotationSession.emphasisPool.value
            .filter { it.cfi == a.cfi }
            .flatMap { it.emphasisStyles.orEmpty() }
            .toSet()

        // Return the cached result when nothing affecting the render has changed. This makes
        // repeated emissions (live-sync re-upserts unchanged rows, store-combine re-fires when
        // the editing target or draft changes) free for annotations that haven't moved.
        val cacheKey = AnnotationRenderKey(
            cfi = a.cfi,
            textSnippet = a.textSnippet,
            textBefore = a.textBefore,
            textAfter = a.textAfter,
            embeddedFigures = a.embeddedFigures,
            color = a.color,
            note = a.note,
            emphasisStyles = emphasisStyles,
        )
        annotationRenderCache[a.id]?.let { (key, renders) ->
            if (key == cacheKey) return renders
        }

        val pub = lifecycle.publication.value ?: return emptyList()
        val spineIndex = cfiSpineMap().readingOrderIndex(a.cfi) ?: return emptyList()
        val link = pub.readingOrder.getOrNull(spineIndex) ?: return emptyList()
        val html = readChapterHtml(spineIndex) ?: return emptyList()
        val cfiChapter = cfiChapterDocCache.getOrPut(spineIndex) { CfiChapterDocument(html) }
        val progression = rangeStartDocPath(a.cfi)
            ?.let { cfiChapter.progressionAt(it, expectedProgression = a.progression) }
            ?: return emptyList()
        val href = link.href.toString()
        // Split points inside the snippet where a figure sits. Legacy rows without offsets → one
        // segment covering the whole snippet (v1 behaviour).
        val offsets = a.embeddedFigures
            ?.sortedBy { it.order }
            ?.mapNotNull { it.charOffset }
            .orEmpty()
        val segments: List<String> = if (offsets.isEmpty()) {
            listOf(a.textSnippet)
        } else {
            splitSnippetForFiguresAt(a.textSnippet, offsets)
        }
        // textBefore/textAfter must attach to the first/last NON-BLANK segment, not raw index 0 /
        // lastIndex — splitSnippetForFiguresAt yields a blank boundary segment when a figure sits at
        // the start (["", caption]) or the end (["text", ""]) of the highlight. Keying on raw indices
        // drops the context onto a skipped blank segment, degrading Readium's TextQuoteSelector
        // disambiguation the same way on both ends.
        val contexts = annotationSegmentContexts(segments, a.textBefore, a.textAfter)
        val renders = segments
            .mapIndexedNotNull { index, segmentText ->
                if (segmentText.isBlank()) return@mapIndexedNotNull null
                val (before, after) = contexts.getValue(index)
                val locator = buildAnnotationRenderLocator(
                    href = href,
                    cfi = a.cfi,
                    progression = progression,
                    before = before,
                    highlight = segmentText,
                    after = after,
                ) ?: return@mapIndexedNotNull null
                val decorationId = if (segments.size == 1) a.id else "${a.id}#seg$index"
                HighlightRender(decorationId, locator.toJSON().toString(), a.color, a.note, emphasisStyles = emphasisStyles)
            }
        annotationRenderCache[a.id] = cacheKey to renders
        return renders
    }

    private suspend fun cfiSpineMap(): CfiSpineMap {
        val pub = lifecycle.publication.value ?: return CfiSpineMap(emptyList(), opfSpineHrefs = null)
        cfiSpineMapCache?.let { (cachedFor, map) -> if (cachedFor === pub) return map }
        val opfSpine = withContext(dispatchers.io) {
            val zip = lifecycle.zip() ?: return@withContext null
            runCatching {
                readOpfSpineHrefs { path -> zip.getEntry(path)?.let { zip.getInputStream(it).bufferedReader().readText() } }
            }.getOrNull()
        }
        return CfiSpineMap(pub.readingOrder.map { it.href.toString() }, opfSpine)
            .also { cfiSpineMapCache = pub to it }
    }

    private suspend fun readChapterHtml(spineIndex: Int): String? {
        chapterHtmlCache[spineIndex]?.let { return it }
        return withContext(dispatchers.io) {
            val pub = lifecycle.publication.value ?: return@withContext null
            val link = pub.readingOrder.getOrNull(spineIndex) ?: return@withContext null
            val entryPath = normalizeEpubHref(link.href.toString())
            val zip = lifecycle.zip() ?: return@withContext null
            try {
                zip.getEntry(entryPath)?.let { entry ->
                    zip.getInputStream(entry).bufferedReader().readText()
                }?.also { chapterHtmlCache[spineIndex] = it }
            } catch (_: Exception) { null }
        }
    }


    override fun onCleared() {
        super.onCleared()
        // Stop Cadence. CadenceController is @Singleton so it survives this VM; without this
        // unbind, a running ticker would keep advancing past book-close and the SAME session
        // would resume when the user reopens the book. Also drops the merged quotes/hrefs
        // accumulator held by the source so the next book starts fresh.
        cadenceSession.reset()
        // Stop any in-flight Auto-Scroll so the next book open starts idle, not auto-scrolling
        // mid-session into someone else's text.
        formatting.onBookClosed()
        // Push any pending annotation edits to the WebDAV sync target (#76). Delegated to
        // annotationSession which uses progressFlushScope so the PATCH survives viewModelScope
        // cancellation at teardown.
        annotationSession.onBookClosed()
        // Tear down all readaloud session background jobs (pre-warm, sidecar obs, sync, speed debounce).
        readaloud.onBookClosed()
        // Release openReconcile claims, close the zip and publication.
        // Extract the Publication before onCleared() closes it so it can survive in the warm cache
        // for the next cold open of the same book, skipping the EPUB ZIP parse entirely.
        lifecycle.extractPublicationForWarmCache()?.let { publicationWarmCache.put(itemId, it) }
        lifecycle.onCleared()
        // Flush dirty progress rows to WebDAV in-process (ADR 0063), same as ReconnectSyncKicker —
        // WorkManager sweeps are gated on OS network constraints and can stall up to one hour.
        progressFlushScope.flush { runCatching { progressSweep.run() } }
        // Tear down the audio session so it doesn't outlive the reader (clears the highlight too).
        playerCoordinator.close()
        // Readaloud can't outlive the reader, so this session is no longer playing.
        nowPlayingStore.clearIf { it is com.riffle.feature.player.NowPlaying.Readaloud && it.itemId == itemId }
        // NOTE: do NOT call playerCoordinator.dispose() here. PlayerCoordinator is a Koin singleton
        // (see AppKoinModules.kt + PlayerCoordinatorScopeTest). Cancelling its internal scope would
        // permanently kill the AudioClockTicker coroutine that drives activeFragmentRef, so every
        // subsequent readaloud session would see a permanently-null fragment ref and no highlight.
    }

    /**
     * True when one of this item's bookmarks falls on the reader's current page.
     * Delegated to [BookmarksController] which does the reactive combination.
     */
    val isCurrentPageBookmarked: StateFlow<Boolean> = bookmarks.isCurrentPageBookmarked

    private val _tocVisible = MutableStateFlow(false)
    val tocVisible: StateFlow<Boolean> = _tocVisible

    private val _isExporting = MutableStateFlow(false)
    val isExporting: StateFlow<Boolean> = _isExporting.asStateFlow()

    private val _lookupTarget = MutableStateFlow<LookupTarget?>(null)
    val lookupTarget: StateFlow<LookupTarget?> = _lookupTarget.asStateFlow()

    fun openToc() {
        annotationSession.closeAnnotationsPanel()
        _tocVisible.value = true
    }
    fun closeToc() { _tocVisible.value = false }

    fun onShareElidedView() {
        if (_isExporting.value) return
        val chapters = highlightsResumeChapters ?: return
        val handle = highlightsPublicationHandle ?: return
        viewModelScope.launch {
            _isExporting.value = true
            try {
                val result = pdfExporter.export(
                    chapters = chapters,
                    bookTitle = elidedBookTitle,
                    itemId = itemId,
                    figureBytesByHref = handle.figureBytesByHref,
                    publisherFontFaceCss = handle.publisherFontFaceCss,
                    bookBodyFontFamily = elidedBodyFontFamily,
                )
                _readerNavEvents.send(ReaderNavEvent.ShareHighlights(result.uri, result.fileName))
            } catch (e: Exception) {
                _readerNavEvents.send(ReaderNavEvent.ExportError)
            } finally {
                _isExporting.value = false
            }
        }
    }

    val annotationsPanelVisible: StateFlow<Boolean> = annotationSession.annotationsPanelVisible

    val annotations: StateFlow<List<com.riffle.core.models.Annotation>> = annotationSession.annotations

    val annotationNavigationEvents: Flow<AnnotationSession.AnnotationNavigationEvent> = annotationSession.annotationNavigationEvents

    val syncBanner = annotationSession.syncBanner

    fun openAnnotationsPanel() {
        _tocVisible.value = false
        annotationSession.openAnnotationsPanel()
    }

    fun closeAnnotationsPanel() = annotationSession.closeAnnotationsPanel()

    val tocEntries: StateFlow<List<TocEntry>> = state
        .map { (it as? ReaderState.Ready)?.publication?.tableOfContents?.toTocEntries() ?: emptyList() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /**
     * Per-spine-resource position counts (Readium-computed), paired with their spine hrefs.
     * Drives book-wide totalProgression in continuous mode (see [computeTotalProgression]) and
     * feeds [railSegments] weighting. Exposed so the continuous reader can build correctly
     * scaled locators when a rail segment spans multiple spine resources.
     */
    private val _viewportFractionByHref = MutableStateFlow<Map<String, Double>>(emptyMap())

    /**
     * Live per-chapter `viewportSize / chapterSize` fractions. Populated by [putViewportFraction]
     * from `ReaderPresenter.viewportFractionEvents` in `EpubReaderScreen`, and read by
     * `BookmarksController.bookmarkEpsFor` as the geometrically-correct half-viewport bound
     * for the bookmark indicator (issue #399). Only changes when a chapter's measurement
     * changes — never on scroll.
     */
    val viewportFractionByHref: StateFlow<Map<String, Double>> = _viewportFractionByHref

    /**
     * Record a fresh viewport-fraction measurement for [href]. No-ops when the incoming value
     * equals the currently stored one — this per-entry distinct-until-changed guard is what
     * lets the bookmark combine avoid the scroll-driven recomposition churn that flaked
     * `HighlightRepaintOrientationHarnessTest` in the prior attempt (see issue #399).
     */
    fun putViewportFraction(href: String, fraction: Double) {
        if (href.isEmpty() || fraction <= 0.0 || !fraction.isFinite()) return
        val current = _viewportFractionByHref.value
        if (current[href] == fraction) return
        _viewportFractionByHref.value = current + (href to fraction)
    }

    val spinePositionCounts: StateFlow<Pair<List<String>, List<Int>>> = state
        .map { s ->
            val ready = s as? ReaderState.Ready ?: return@map emptyList<String>() to emptyList<Int>()
            val pub = ready.publication
            val positions: List<List<Locator>> = try {
                pub.positionsByReadingOrder()
            } catch (_: Throwable) {
                emptyList()
            }
            val spineHrefs = pub.readingOrder.map { it.url().toString() }
            val counts = positions.map { it.size }
            spineHrefs to counts
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList<String>() to emptyList<Int>())

    // Inputs to buildRailSegments are stable within a Ready session (TOC / title / spine
    // hrefs / positions), so squash `state` down to just those before combining. Keeps rail
    // computation out of the per-page-turn hot path and avoids the initial rail flicker that
    // would otherwise occur while spinePositionCounts is still emptyList — the length rule
    // silently degrades to the no-positions fallback and produces a different (usually more
    // collapsed) rail than the second emission moments later.
    private data class RailInputs(
        val toc: List<TocEntry>,
        val title: String,
        val spineHrefs: List<String>,
        val positionCounts: List<Int>,
    )

    val railSegments: StateFlow<List<RailSegment>> = combine(state, spinePositionCounts) { s, (spineHrefs, counts) ->
        val ready = s as? ReaderState.Ready ?: return@combine null
        if (spineHrefs.isEmpty() || counts.isEmpty()) return@combine null
        RailInputs(ready.publication.tableOfContents.toTocEntries(), ready.title, spineHrefs, counts)
    }
        .filterNotNull()
        .distinctUntilChanged()
        .map { inputs ->
            val base = buildRailSegments(
                inputs.toc,
                inputs.title,
                spineHrefs = inputs.spineHrefs,
                positionCounts = inputs.positionCounts,
            )
            weightSegmentsByChapterLength(base, inputs.spineHrefs, inputs.positionCounts)
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val activeRailSegmentIndex: StateFlow<Int> = combine(
        railSegments,
        currentLocatorHref,
        currentLocatorProgression,
        state,
    ) { segments, href, progression, s ->
        if (href == null) return@combine 0
        val spineHrefs = (s as? ReaderState.Ready)?.publication?.readingOrder
            ?.map { it.url().toString() }
            .orEmpty()
        findActiveSegmentIndex(segments, href, spineHrefs, progression)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, 0)

    // Cursor position within the rail (0..1). Driven by totalProgression (monotonically
    // increasing across the whole book) rather than chapterProgression (resets to 0 at each
    // new spine resource). Using chapterProgression caused the cursor to jump backward every
    // time a new spine resource loaded within the same segment (e.g. reading SOL 376 → SOL 380
    // inside a single "Chapter 20" segment). totalProgression is converted to a within-segment
    // fraction so the cursor stays inside the active segment's bounds.
    val railCursorPosition: StateFlow<Float> = combine(
        activeRailSegmentIndex,
        railSegments,
        currentLocatorTotalProgression,
    ) { activeIndex, segments, totalProg ->
        railCursorPositionForTotalProgression(activeIndex, segments, totalProg)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, 0f)

    val bookmarkRailPositions: StateFlow<List<Float>> = combine(
        bookmarks.bookmarkPositions,
        railSegments,
        spinePositionCounts,
    ) { bookmarkPositions, segments, (spineHrefs, _) ->
        bookmarkPositions.mapNotNull { bookmark ->
            bookmarkRailPosition(
                segments = segments,
                chapterHref = bookmark.chapterHref,
                progression = bookmark.progression,
                spineHrefs = spineHrefs,
            )
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    // ---- Time-remaining estimates -------------------------------------------------------------
    // Reading-speed tracking now lives in [readingSessionCoordinator]; the time-remaining
    // computations below still read [readingSpeedStore] for the persisted speed.

    private data class PositionSnapshot(
        val totalProgression: Float?,
        val chapterProgression: Float?,
        val segments: List<RailSegment>,
        val activeSegmentIndex: Int,
    )

    private val positionSnapshot: Flow<PositionSnapshot> = combine(
        currentLocatorTotalProgression,
        currentLocatorProgression,
        railSegments,
        activeRailSegmentIndex,
    ) { tp, cp, segs, idx -> PositionSnapshot(tp, cp, segs, idx) }

    val chapterTimeRemaining: StateFlow<TimeRemaining?> = combine(
        positionSnapshot,
        playbackState,
        readaloud.readaloudTrackFlow,
        readingSpeedStore.speedSecPerPosition,
    ) { snap, pbState, raTrack, speed ->
        val segments = snap.segments
        val segIdx = snap.activeSegmentIndex

        if (totalRailWeight(segments) == 0f) return@combine null

        if (pbState.connected && raTrack != null) {
            val posGlobal = pbState.positionGlobalSec
            val chapterIdx = pbState.currentChapterIndex
            val chapterEndSec = if (chapterIdx >= 0 && chapterIdx + 1 < raTrack.chapterStartsSec.size) {
                raTrack.chapterStartsSec[chapterIdx + 1]
            } else {
                raTrack.totalDurationSec
            }
            val sec = (chapterEndSec - posGlobal).toLong().coerceAtLeast(0L)
            return@combine TimeRemaining.Exact(sec)
        }

        // The estimate itself is shared (ChapterMapDerivations) so iOS's chapter map reads the
        // same number; only the exact-from-audio branch above is host-specific.
        estimatedChapterTimeRemaining(segments, segIdx, snap.totalProgression, speed)
    }.distinctUntilChanged().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val bookTimeRemaining: StateFlow<TimeRemaining?> = combine(
        positionSnapshot,
        playbackState,
        readaloud.readaloudTrackFlow,
        readingSpeedStore.speedSecPerPosition,
    ) { snap, pbState, raTrack, speed ->
        val segments = snap.segments

        if (totalRailWeight(segments) == 0f) return@combine null

        if (pbState.connected && raTrack != null) {
            val posGlobal = pbState.positionGlobalSec
            val sec = (raTrack.totalDurationSec - posGlobal).toLong().coerceAtLeast(0L)
            return@combine TimeRemaining.Exact(sec)
        }

        estimatedBookTimeRemaining(segments, snap.totalProgression, speed)
    }.distinctUntilChanged().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    // ---- SearchController delegations ----------------------------------------------------------

    fun openSearch() = search.openSearch()
    fun closeSearch() = search.closeSearch()
    fun onSearchQueryChanged(query: String) = search.onSearchQueryChanged(query)
    fun nextSearchResult() = search.nextSearchResult()
    fun prevSearchResult() = search.prevSearchResult()

    private val _navigationEvents = Channel<Link>(Channel.CONFLATED)
    val navigationEvents: Flow<Link> = _navigationEvents.receiveAsFlow()

    fun navigateToEntry(entry: TocEntry) {
        val pub = (state.value as? ReaderState.Ready)?.publication ?: return
        val link = pub.tableOfContents.findLinkByHref(entry.href) ?: return
        // Remember the full href (including any #fragment) so currentTocHref can highlight
        // the specific subchapter rather than just the parent chapter resource.
        _lastTocNavigatedHref.value = entry.href
        // A deliberate TOC jump is a "go somewhere new" gesture, not a link tap — drop any pending
        // return card so it can't linger pointing back to a pre-jump position.
        returnNavigator.dismiss()
        _navigationEvents.trySend(link)
        _tocVisible.value = false
    }

    fun navigateToSegment(segment: RailSegment) {
        val pub = (state.value as? ReaderState.Ready)?.publication ?: return
        val link = pub.tableOfContents.findLinkByHref(segment.href) ?: return
        returnNavigator.dismiss()
        _navigationEvents.trySend(link)
    }

    private fun List<Link>.findLinkByHref(href: String): Link? {
        for (link in this) {
            if (link.href.toString() == href) return link
            link.children.findLinkByHref(href)?.let { return it }
        }
        return null
    }

    private suspend fun openPublication(file: File): Publication? {
        publicationWarmCache.take(itemId)?.let { return it }
        val url = AbsoluteUrl("file://${file.absolutePath}") ?: return null
        val asset = when (val r = assetRetriever.retrieve(url)) {
            is Try.Success -> r.value
            is Try.Failure -> return null
        }
        val injectingAsset = (asset as? org.readium.r2.shared.util.asset.ContainerAsset)?.let {
            org.readium.r2.shared.util.asset.ContainerAsset(it.format, it.container.injectingReaderTypographyCss())
        } ?: asset
        return when (val r = publicationOpener.open(injectingAsset, allowUserInteraction = false)) {
            is Try.Success -> r.value
            is Try.Failure -> null
        }
    }

    private suspend fun openLazyPublication(sourceId: String, itemId: String): Pair<Publication, String?>? {
        val cap = catalogRegistry.forSourceId(sourceId)
            as? com.riffle.core.catalog.LazyPublicationCapability
            ?: return null
        val shape = cap.lazyPublication(itemId) ?: return null
        val cacheDir = getApplication<android.app.Application>().cacheDir.resolve("oreilly_lazy/$itemId")
        val container = com.riffle.app.feature.source.oreilly.OReillyLazyContainer(
            pub = shape,
            cacheDir = cacheDir,
            fetchChapter = { _, path, expectedSize -> cap.fetchChapterForLazy(itemId, path, expectedSize) ?: "" },
            fetchAsset = { _, path -> cap.fetchAssetForLazy(itemId, path) },
            scope = viewModelScope,
        )
        lazyContainer = container
        container.startBackgroundPrefetch(onAllCached = { epub ->
            // Write the assembled EPUB to the cache store so the book shows as available offline.
            // The guard inside cacheEpub() prevents double-writes on subsequent opens.
            (epubRepository as? com.riffle.core.domain.OpenableEpubRepository)
                ?.cacheEpub(sourceId, itemId, epub)
        })
        _isLazyPublication.value = true
        val publication = com.riffle.app.feature.source.oreilly.OReillyPublicationBuilder.build(container)
        val lastPosition = com.riffle.feature.reader.loadPositionWithActiveFallback(
            store = readingPositionStore,
            sourceRepository = sourceRepository,
            sourceId = sourceId,
            itemId = itemId,
        )
        // Stored locators from a previously-assembled EPUB carry "OEBPS/"-prefixed hrefs (e.g.
        // "OEBPS/ch09.html"), but the lazy publication's reading order uses the bare API paths
        // ("ch09.html"). Strip the prefix when the bare path matches a publication link so
        // Readium's go() can find the right resource in setCurrent().
        val normalizedLastPosition = normalizeLazyLocator(lastPosition, publication)
        return Pair(publication, normalizedLastPosition)
    }

    private fun normalizeLazyLocator(lastPosition: String?, publication: Publication): String? {
        if (lastPosition == null) return null
        val knownHrefs = publication.readingOrder.map { it.url().toString() }.toSet()
        return normalizeLocatorHrefForLazyPub(lastPosition, knownHrefs)
    }

    fun updateFormatting(prefs: FormattingPreferences) = formatting.updateFormatting(itemId, prefs)

    fun resetToGlobalDefaults() = formatting.resetToGlobalDefaults(itemId)

    fun setKeepScreenOn(value: Boolean) {
        viewModelScope.launch { wakeLock.setKeepScreenOn(value) }
    }

    fun setVolumeKeyNavigationEnabled(value: Boolean) {
        viewModelScope.launch { volumeKeyDispatcher.setVolumeKeyNavigationEnabled(value) }
    }

    fun setInvertVolumeKeys(value: Boolean) {
        viewModelScope.launch { volumeKeyDispatcher.setInvertVolumeKeys(value) }
    }

    // ---- Readaloud playback --------------------------------------------------------------------

    fun openReadaloud() = readaloud.openReadaloud()

    fun closeReadaloud() = readaloud.closeReadaloud()

    private fun persistReadaloudResumePosition(locator: Locator?, fragmentRef: String?) {
        viewModelScope.launch { readaloud.persistReadaloudResumePosition(locator?.toReadaloudPosition(), fragmentRef) }
    }

    fun togglePlayPause() = readaloud.togglePlayPause()

    fun setSpeed(speed: Float) = readaloud.setSpeed(speed)

    /** Persist a debounced-but-not-yet-written speed immediately, so the value a user picks just
     * before dismissing the player isn't lost inside the debounce window. */
    private fun flushPendingSpeed() = readaloud.flushPendingSpeed()

    fun rewind() = readaloud.rewind()

    fun forward() = readaloud.forward()

    /** Delegates to [ReadaloudSession.prepareAudiobookHandoff] (lifted in sub-task 8.4). */
    fun prepareAudiobookHandoff(): Double = readaloud.prepareAudiobookHandoff()

    /** Delegates to [ReadaloudSession.onAudiobookOverlayDismissed] (lifted in sub-task 8.4). */
    fun onAudiobookOverlayDismissed() = readaloud.onAudiobookOverlayDismissed()

    /** Called when the user starts dragging up (before the threshold) — reserved for future pre-warm. */
    fun hintAudiobookHandoff() = readaloud.hintAudiobookHandoff()

    /** Discard any pre-warm state if the drag was abandoned. */
    fun cancelHandoffHint() = readaloud.cancelHandoffHint()

    fun previousChapter() = readaloud.previousChapter()

    fun nextChapter() = readaloud.nextChapter()

    fun onPlayTapped() = readaloud.onPlayTapped()

    fun startReadaloudAtSecond(globalSec: Double) = readaloud.startReadaloudAtSecond(globalSec)

    fun playFromHere(fragmentRef: String) = readaloud.playFromHere(fragmentRef)

    /**
     * Blocks until the sentence-quote map has been built from the SMIL sidecar (or bundle).
     * The "Play from here" selection handler awaits this before resolving the tapped word to a
     * SMIL sentence id — without it, a first-play tap resolves against an empty quote map, falls
     * back to Readium's HTML anchor, and the player restarts the chapter.
     */
    suspend fun ensureSentenceQuotesReady() = readaloud.ensureSentenceQuotesReady()

    fun confirmDownloadAudio(wifiOnly: Boolean) = readaloud.confirmDownloadAudio(wifiOnly)

    fun dismissDownloadPrompt() = readaloud.dismissDownloadPrompt()

    fun onPageTopResolved(href: String, fragmentId: String?) = readaloud.onPageTopResolved(href, fragmentId)

    fun onLookupWord(text: String, languageTag: String) {
        val word = text.trim().split(Regex("\\s+")).firstOrNull()?.take(60) ?: return
        val normalizedTag = languageTag.substringBefore('-')
        _lookupTarget.value = LookupTarget(word, normalizedTag)
    }

    fun dismissLookup() {
        _lookupTarget.value = null
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun observeLookupResult(target: LookupTarget): kotlinx.coroutines.flow.Flow<LookupUiState> =
        packStore.observePackState(target.languageTag)
            .flatMapLatest { packState ->
                kotlinx.coroutines.flow.flow {
                    emit(LookupUiState.Loading)
                    when (packState) {
                        com.riffle.core.dictionary.DictionaryPackState.INSTALLED -> {
                            val entries = dictionaryRepository.lookup(target.text, target.languageTag)
                            if (entries.isNotEmpty()) {
                                dictionaryRepository.recordLookup(target.text, target.languageTag)
                            }
                            val recents = dictionaryRepository
                                .observeRecentLookups(target.languageTag)
                                .first()
                            emit(resolveLookupUiState(packState, target.text, target.languageTag, entries, recents))
                        }
                        com.riffle.core.dictionary.DictionaryPackState.NOT_INSTALLED,
                        com.riffle.core.dictionary.DictionaryPackState.FAILED -> {
                            val catalogEntry = com.riffle.core.dictionary.LanguageCatalog.entryFor(target.languageTag)
                            emit(resolveLookupUiState(packState, target.text, target.languageTag, emptyList(), emptyList(), catalogEntry))
                        }
                        else -> emit(resolveLookupUiState(packState, target.text, target.languageTag, emptyList(), emptyList()))
                    }
                }
            }

    fun enqueuePackDownload(entry: com.riffle.core.dictionary.LanguageCatalogEntry) {
        downloadManager.start(com.riffle.feature.settings.ui.dictionary.DictionaryPacksViewModel.downloadKey(entry.languageTag)) { onProgress ->
            if (packDownloader.download(entry, onProgress)) com.riffle.feature.library.DownloadState.Downloaded
            else com.riffle.feature.library.DownloadState.NotDownloaded
        }
    }

    fun maybeSaveChapterCache(
        heightPx: Int,
        xhtmlBytes: ByteArray?,
        blockOffsetsPx: List<Int> = emptyList(),
        blockPaths: List<String> = emptyList(),
        measuredWidthPx: Int = 0,
    ) {
        viewModelScope.launch(dispatchers.io + NonCancellable) {
            val href = currentLocatorHref.value ?: return@launch
            val prefs = effectiveFormattingPreferences.value
            val bytes = xhtmlBytes ?: run {
                val pub = lifecycle.publication.value ?: return@launch
                val spineIndex = pub.readingOrder.indexOfFirst { link ->
                    normalizeEpubHref(link.href.toString()) == normalizeEpubHref(href)
                }.takeIf { it >= 0 } ?: return@launch
                val rawHtml = chapterHtmlCache[spineIndex] ?: readChapterHtml(spineIndex) ?: return@launch
                ContinuousStyleInjector.injectInto(rawHtml, prefs).toByteArray(Charsets.UTF_8)
            }
            readerChapterCache.save(
                itemId = itemId,
                chapterHref = normalizeEpubHref(href),
                prefsFingerprint = prefs.fingerprint(),
                xhtmlBytes = bytes,
                heightPx = heightPx,
                blockOffsetsPx = blockOffsetsPx,
                blockPaths = blockPaths,
                measuredWidthPx = measuredWidthPx,
            )
        }
    }

    fun loadColdOpenCache(chapterHref: String): CachedChapterEntry? =
        readerChapterCache.load(
            itemId = itemId,
            chapterHref = normalizeEpubHref(chapterHref),
            prefsFingerprint = effectiveFormattingPreferences.value.fingerprint(),
        )

    private fun FormattingPreferences.fingerprint(): String = formattingPreferencesFingerprint(this)
}

/**
 * Decodes the `?source=` nav arg (see MainScreen's EPUB_READER route) into a [ReaderSource],
 * matching case-insensitively against the enum's declared name. [raw] is null for every FullBook
 * open (the arg is omitted entirely) and `"highlights"` for a Highlights-mode open.
 *
 * Deliberately NOT `raw?.replaceFirstChar(Char::uppercase)` + [ReaderSource.valueOf] (the prior
 * implementation): `replaceFirstChar` only touches the FIRST character, so `"fullbook"` normalises
 * to `"Fullbook"` — which does not match the enum entry `FullBook`'s internally-capitalised `B` —
 * while `"FullBook"` only ever matched because no caller passes that literal today. Matching
 * case-insensitively against [ReaderSource.entries] sidesteps the whole class of casing bugs.
 * `internal` so it's unit-testable without constructing [EpubReaderViewModel] (Robolectric-only
 * constraint — see [EpubReaderViewModelHighlightsSourceTest]'s file docstring).
 */
internal fun formattingPreferencesFingerprint(prefs: com.riffle.core.domain.FormattingPreferences): String {
    val crc = java.util.zip.CRC32()
    crc.update(prefs.toString().toByteArray(Charsets.UTF_8))
    return crc.value.toString(16)
}

internal fun decodeReaderSource(raw: String?): ReaderSource =
    raw?.let { r -> ReaderSource.entries.firstOrNull { it.name.equals(r, ignoreCase = true) } }
        ?: ReaderSource.FullBook

/**
 * Filters a stream of locator hrefs down to the ones that should trigger a
 * [HighlightsResumeStore] write (Important #3 fix, ADR 0048 Task 10). Two transforms:
 *  - [Flow.distinctUntilChanged] — collapse same-chapter position updates within a chapter to one
 *    write per chapter entered (chapter-level resume precision only, see
 *    [highlightsResumeAnnotationIdForHref]'s docstring).
 *  - [Flow.drop] the first emission — the navigator's own restore of the locator [openBook] just
 *    set as `initialLocator` (read from this exact store moments earlier), not new user progress.
 *    Without this, EVERY Highlights-mode open re-persisted the value it had just read, a wasted
 *    DataStore write on every single open.
 * `internal` (top-level, not inlined into the init block) so this exact transform is
 * unit-testable without constructing [EpubReaderViewModel] (Robolectric-only constraint).
 */
internal fun highlightsResumeHrefUpdates(hrefs: Flow<String>): Flow<String> =
    hrefs.distinctUntilChanged().drop(1)

/**
 * Elided-view observer flow with a debounce window applied. Room's `observeAnnotationsByPosition`
 * flow re-emits on every row-write in the observed set: during an annotation sync burst (up to a
 * few dozen inserts landing in one HTTP round), every emission that reaches the observer's
 * diff-check contains new adds vs the previously-rendered snapshot → structural change →
 * [EpubReaderViewModel.reloadHighlightsView]. Without a debounce, the reader open-close-reopens
 * once per emission (observed: ~8 cycles in ~2.5 s on the elided view of a book with 11 chapters
 * / 74 highlights when the sync ran during initial open).
 *
 * Tradeoff: `Flow.debounce` also delays the FIRST emission by the window (~15 frames at 60 Hz),
 * so a direct user edit (colour change, note add) applies its DOM patch ~250 ms after the DB
 * write, not immediately. That's above the ~100 ms "feels instant" threshold but below the
 * ~500 ms threshold where users start second-guessing their tap; acceptable in exchange for
 * killing the storm. If the delay ever becomes user-visible enough to matter, the fix is to
 * bypass the debounce for direct-edit-shaped emissions (single-row diff) while keeping it for
 * multi-row bursts. `internal` so the flow-op wiring is unit-testable with `runTest` virtual
 * time.
 */
internal const val HIGHLIGHTS_OBSERVER_DEBOUNCE_MS = 250L

@OptIn(kotlinx.coroutines.FlowPreview::class)
internal fun <T> debouncedHighlightsFlow(
    source: Flow<T>,
    windowMs: Long = HIGHLIGHTS_OBSERVER_DEBOUNCE_MS,
): Flow<T> = source.debounce(windowMs)

/**
 * Highlights-mode counterpart to [EpubReaderViewModel.annotationToRender] (Critical #1 fix, ADR
 * 0048). The synthesised Publication has no CFI-addressable ABS EPUB backing it —
 * `lifecycle.publication` and `lifecycle.zip()` are both null in this mode by design (openBook's
 * Highlights branch never calls `lifecycle.open()`) — so the CFI→progression path
 * [EpubReaderViewModel.annotationToRender] uses can never resolve here. Instead this builds the
 * [EpubReaderViewModel.HighlightRender]'s [Locator] directly from [chapters] (the same grouping
 * [HighlightsPublicationFactory] rendered the Publication from): the href is the synthesised
 * chapter's own href, and the locator carries no `locations.progression` at all — Readium's
 * DecorableNavigator falls back to text-based matching against `text.highlight`, which is exactly
 * [a]'s snippet, rendered into that chapter's HTML verbatim (see
 * [HighlightsPublicationFactory.renderChapterHtml] — the `<p class="riffle-hl">` body IS the
 * snippet), so the match is unambiguous. `internal` (top-level, not a VM method) so it's
 * unit-testable without constructing [EpubReaderViewModel].
 *
 * [urlFactory] mirrors [HighlightsPublicationFactory.build]'s same-named parameter: production
 * uses the real `Url(String)` (works fine on-device); JVM tests substitute a factory that builds
 * [Url] instances via `Unsafe.allocateInstance` + `android.net.FakeUri`, because `Url(String)`
 * funnels through `android.net.Uri.parse`, unmocked under this module's stock (non-Robolectric)
 * Android unit-test stub jar (see [HighlightsPublicationFactory]'s class docstring for the same
 * constraint).
 */
internal fun highlightsAnnotationToRender(
    chapters: List<ChapterElision>,
    a: Annotation,
    urlFactory: (String) -> Url? = { Url(it) },
): List<HighlightRender> {
    val nonEmptyChapters = chapters.filter { it.highlights.isNotEmpty() }
    val chapterIndex = nonEmptyChapters.indexOfFirst { chapter -> chapter.highlights.any { it.id == a.id } }
    if (chapterIndex < 0) return emptyList()
    val href = "highlights/ch$chapterIndex.xhtml"
    val url = urlFactory(href) ?: return emptyList()
    val locator = Locator(
        href = url,
        mediaType = org.readium.r2.shared.util.mediatype.MediaType.XHTML,
        locations = Locator.Locations(),
        text = Locator.Text(highlight = a.textSnippet),
    )
    // useAccentBarStyle = true routes the highlight through the accent-bar rendering path: no
    // Readium decoration in paginated/vertical, transparent <mark> in continuous, and tap dispatch
    // owned by the injected accent-bar span in the synthesised HTML (see HighlightsPublicationFactory
    // + AnnotationTapUrl). FullBook's annotationToRender leaves this false so tinted highlights and
    // whole-selection tap targets stay unchanged.
    return listOf(HighlightRender(a.id, locator.toJSON().toString(), a.color, a.note, useAccentBarStyle = true))
}

/**
 * Fallback chapter title for Highlights mode (ADR 0048) — the href basename with its directory and
 * extension stripped (e.g. "OEBPS/ch03.xhtml" -> "ch03"). [HighlightsPublicationFactory] renders
 * whatever title string it's given verbatim (see [HighlightsPublicationFactoryTest]'s docstring);
 * this is where the actual fallback is computed. `internal` so it's unit-testable from `app:test`.
 */
internal fun deriveChapterTitle(href: String): String =
    com.riffle.feature.reader.highlights.deriveChapterTitle(href)

/**
 * Elided-reader chapter heading, in priority order (ADR 0048 follow-up):
 *  1. Cached TOC entry title (real book chapter name).
 *  2. `deriveChapterTitle(href)` — unless it looks unhelpful (UUID, "unknown", etc.), which
 *     happens for Storyteller-aligned chapters where `chapterHref` is an alignment UUID.
 *  3. `"Chapter N"` fallback using the 1-based position in the elided reading order.
 *
 * `internal` so it's unit-testable from `app:test`.
 */
internal fun elidedChapterTitle(href: String, derived: String, toc: List<TocEntry>, elidedIndex: Int): String =
    com.riffle.feature.reader.highlights.elidedChapterTitle(href, derived, toc, elidedIndex)

internal fun looksUnhelpfulTitle(title: String): Boolean =
    com.riffle.feature.reader.highlights.looksUnhelpfulTitle(title)

internal fun resolveChapterTitle(href: String, toc: List<TocEntry>): String? =
    com.riffle.feature.reader.highlights.resolveChapterTitle(href, toc)

/**
 * Filters [rows] down to live highlights, sorts them by reading position (spineIndex, progression,
 * createdAt — see [AnnotationDao.observeAnnotationsByPosition] for the same tie-break order), and
 * groups them into one [ChapterElision] per distinct `chapterHref`, preserving first-encounter
 * order so chapters appear in the synthesised Publication in the order the reader would meet them.
 * `internal` so [EpubReaderViewModel.openBook]'s grouping logic is unit-testable from `app:test`
 * without constructing the (Android-dependency-laden) ViewModel itself.
 */
/**
 * Highlights-mode delete decision (ADR 0048 follow-up): given the DB rows for this book *after*
 * a soft-delete has been applied, returns `true` when the reader should be closed instead of
 * reloaded. Closing is required whenever no live highlights remain — the synthesised Publication
 * would otherwise be built with an empty readingOrder and Readium's navigator crashes on that
 * (reproduced by deleting the last remaining annotation in the annotations reading view).
 *
 * Bookmarks and soft-deleted highlights don't keep the view alive — [buildChapterElisions] already
 * strips both — so a book whose only remaining rows are bookmarks or `deleted=true` highlights is
 * still "empty" from Highlights-mode's perspective.
 *
 * `internal` so this decision is unit-testable from `app:test` without constructing the ViewModel.
 */
internal fun highlightsShouldCloseAfterDelete(rows: List<AnnotationEntity>): Boolean =
    buildChapterElisions(rows).isEmpty()

/**
 * Copies [AnnotationEntity.emphasisStyles] from each TYPE_EMPHASIS row onto its paired
 * TYPE_HIGHLIGHT (matched by [AnnotationEntity.cfi]). The elided view's rendering path
 * ([appendTextHighlight]) reads `emphasisStyles` on the highlight entity to apply user-applied
 * CSS (bold/italic/underline/strike) and to decide whether the accent bar should be omitted
 * (∅-color emphasis-only annotations have `color = ""`). Called on the full row list from the
 * DAO so both types are available for joining before [buildChapterElisions] filters to highlights.
 */
internal fun joinEmphasisStylesToHighlights(rows: List<AnnotationEntity>): List<AnnotationEntity> =
    com.riffle.feature.reader.highlights.joinEmphasisStylesToHighlights(rows)

internal fun buildChapterElisions(rows: List<AnnotationEntity>, toc: List<TocEntry> = emptyList()): List<ChapterElision> =
    com.riffle.feature.reader.highlights.buildChapterElisions(rows, toc)

/**
 * Resumes to chapter-level precision only (Task 10, ADR 0048): the synthesised Publication's
 * [HighlightsPublicationFactory] hrefs — `"highlights/ch$index.xhtml"` — are rebuilt fresh on every
 * open from [chapters]' index order (filtered to non-empty chapters, matching the factory), so
 * there is no stable per-highlight href to persist directly. Instead this re-derives the index of
 * the chapter that contains [lastAnnotationId] and returns that chapter's synthesised href, or null
 * if the highlight no longer exists (deleted since last visit) or [chapters] is empty.
 * [readingOrderSize] guards against an out-of-range index if the two computations ever disagree.
 * `internal` so this chapter-index arithmetic is unit-testable without a real Publication.
 */
internal fun highlightsResumeChapterHref(
    chapters: List<ChapterElision>,
    lastAnnotationId: String,
    readingOrderSize: Int,
): String? = com.riffle.feature.reader.highlights.highlightsResumeChapterHref(chapters, lastAnnotationId, readingOrderSize)

/**
 * Inverse of [highlightsResumeChapterHref] (Task 10, ADR 0048): given the synthesised href the
 * navigator just landed on (`"highlights/ch$index.xhtml"`) and the same [chapters] grouping used to
 * build the Publication, returns the id of the first highlight in that chapter — the id persisted
 * as this book's resume position. Returns null for a malformed/out-of-range href (defensive; the
 * navigator should only ever report hrefs the factory itself generated).
 */
internal fun highlightsResumeAnnotationIdForHref(chapters: List<ChapterElision>, href: String): String? =
    com.riffle.feature.reader.highlights.highlightsResumeAnnotationIdForHref(chapters, href)

/**
 * Builds the Readium [Locator] for a persisted annotation's [HighlightRender].
 *
 * CFI is intentionally NOT in `locations.fragments`: the CFI is built by ksoup from the raw XHTML,
 * but Readium serves a modified DOM (injected scripts/CSS) with different element indices, causing
 * silent decoration failures. Readium falls back to text search, which works once whitespace is
 * normalised.
 *
 * All three text fields — before, highlight, after — are whitespace-normalised (collapsing `\n`
 * and other whitespace runs to a single space) so Readium's TextQuoteSelector can find them even
 * when the annotation was created in continuous mode (where `window.getSelection().toString()`
 * captures literal `\n` between paragraphs, but Readium's DOM text-search concatenates adjacent
 * block nodes without any separator). Un-normalised `\n` in the highlight field extends the matched
 * range past the intended endpoint.
 *
 * `internal` so the normalisation contract is unit-testable without constructing the ViewModel.
 * [locatorFromJson] is injected so tests can bypass `android.net.Uri` (unavailable in JVM stubs).
 */
/**
 * Maps each non-blank segment index to the (before, after) context it should carry.
 *
 * [textBefore] goes to the first non-blank segment and [textAfter] to the last non-blank segment;
 * every segment in between gets empty context. Blank boundary segments (produced by
 * [splitSnippetForFiguresAt] when a figure sits at the very start or end of a highlight) are
 * excluded from the map so the context never lands on a segment that is skipped at render time.
 */
internal fun annotationSegmentContexts(
    segments: List<String>,
    textBefore: String,
    textAfter: String,
): Map<Int, Pair<String, String>> {
    val nonBlank = segments.indices.filter { segments[it].isNotBlank() }
    val first = nonBlank.firstOrNull()
    val last = nonBlank.lastOrNull()
    return nonBlank.associateWith { index ->
        (if (index == first) textBefore else "") to (if (index == last) textAfter else "")
    }
}

internal fun buildAnnotationRenderLocator(
    href: String,
    cfi: String,
    progression: Double,
    before: String,
    highlight: String,
    after: String,
    locatorFromJson: (org.json.JSONObject) -> org.readium.r2.shared.publication.Locator? =
        { json -> org.readium.r2.shared.publication.Locator.fromJSON(json) },
): org.readium.r2.shared.publication.Locator? = try {
    // Whitespace-normalize before/highlight/after so Readium's text-search can match them even
    // when the annotation was created in continuous mode (where window.getSelection() captures
    // literal \n between paragraphs, but Readium's DOM text-search concatenates adjacent block
    // nodes without any separator). Normalizing only before/after while leaving \n in highlight
    // caused the TextQuoteSelector to extend the matched range past the intended endpoint.
    val normalizedBefore = before.replace(Regex("\\s+"), " ")
    val normalizedHighlight = highlight.replace(Regex("\\s+"), " ")
    val normalizedAfter = after.replace(Regex("\\s+"), " ")
    locatorFromJson(
        org.json.JSONObject()
            .put("href", href)
            .put("type", "application/xhtml+xml")
            .put("locations", org.json.JSONObject()
                .put("progression", progression))
            .put("text", org.json.JSONObject()
                .put("before", normalizedBefore)
                .put("highlight", normalizedHighlight)
                .put("after", normalizedAfter)),
    )
} catch (_: Exception) {
    null
}

