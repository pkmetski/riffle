package com.riffle.app.feature.reader

import android.content.res.Configuration
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.windowsizeclass.WindowSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.FragmentContainerView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.fleeksoft.ksoup.nodes.Document
import com.riffle.app.R
import com.riffle.app.feature.audiobook.AudiobookPlayerScreen
import com.riffle.core.domain.cadence.isSpeedAdjustable
import com.riffle.feature.library.ui.ScreenScopedViewModelHost
import com.riffle.feature.player.AudiobookPlayerViewModel
import org.koin.core.parameter.parametersOf
import org.koin.mp.KoinPlatform
import com.riffle.feature.reader.FigureLongPressPayload
import com.riffle.app.feature.reader.navigator.AndroidEpubNavigator
import com.riffle.feature.reader.EpubNavigatorInterface
import com.riffle.feature.reader.FootnoteContent
import com.riffle.feature.reader.LocatorJson
import com.riffle.feature.reader.NavigatorSearchMatch
import com.riffle.feature.reader.FootnoteResolver
import com.riffle.feature.reader.decorations.FigureBorderDecoration
import com.riffle.feature.reader.highlights.ReaderSource
import com.riffle.feature.reader.highlights.shouldShowOpenInBook
import com.riffle.feature.reader.highlights.shouldShowReadaloudUi
import com.riffle.feature.reader.highlights.shouldShowShareHighlights
import com.riffle.app.feature.reader.presenter.ContinuousPresenter
import com.riffle.app.feature.reader.presenter.NavigationOptions
import com.riffle.app.feature.reader.presenter.NavigationTarget
import com.riffle.app.feature.reader.presenter.PageDirection
import com.riffle.app.feature.reader.presenter.ReaderPresenter
import com.riffle.app.feature.reader.presenter.ReadiumPresenter
import com.riffle.app.feature.reader.readaloud.PlayerCoordinator
import com.riffle.feature.downloads.formatBytesOrUnknown
import com.riffle.feature.player.ui.ReadaloudDownloadDialog
import com.riffle.feature.player.ui.ReadaloudMiniPlayer
import com.riffle.feature.player.ui.ReadaloudPeek
import com.riffle.app.feature.reader.renderer.DefaultRendererBridge
import com.riffle.app.feature.reader.renderer.RendererBridge
import com.riffle.app.feature.reader.sentence.SentencePlaybackController
import com.riffle.feature.settings.ui.readersettings.TocPanel
import com.riffle.feature.settings.ui.readersettings.formatting.RenderCapabilities
import com.riffle.feature.source.ui.CornerBookmarkIndicator
import com.riffle.feature.source.ui.RiffleSnackbarHost
import com.riffle.feature.source.ui.TransientMessages
import com.riffle.feature.settings.ui.readersettings.palette
import com.riffle.feature.settings.ui.readersettings.swatchBackdropColor
import com.riffle.app.ui.toScreenDimensionBucket
import com.riffle.core.common.TimeRemaining
import com.riffle.core.domain.FormattingPreferences
import com.riffle.core.domain.ReaderOrientation
import com.riffle.core.domain.ReaderTheme
import com.riffle.core.domain.SentenceQuote
import com.riffle.core.domain.effectiveOrientation
import com.riffle.core.models.HighlightColor
import com.riffle.feature.designsystem.RiffleIcons
import com.riffle.feature.designsystem.RiffleTheme
import com.riffle.feature.designsystem.TestTags
import com.riffle.feature.designsystem.generated.resources.Res as DsRes
import com.riffle.feature.designsystem.generated.resources.ui_could_not_sync_reading_progress
import com.riffle.feature.designsystem.generated.resources.ui_readaloud
import org.jetbrains.compose.resources.stringResource as dsStringResource
import com.riffle.feature.reader.NOTE_GLYPH_DECORATION_GROUP
import com.riffle.feature.reader.NarratedColumnProgression
import com.riffle.feature.reader.RailSegment
import com.riffle.feature.reader.VolumeNavEvent
import com.riffle.feature.reader.chapterMapVisible
import com.riffle.feature.reader.toCssRgba
import com.riffle.feature.reader.ui.ChapterMapOverlay
import com.riffle.feature.reader.ui.NoteEditorSheet
import com.riffle.feature.reader.ui.PullChip
import com.riffle.feature.reader.ui.annotationSheetLabels
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import org.readium.r2.navigator.DecorableNavigator
import org.readium.r2.navigator.HyperlinkNavigator
import org.readium.r2.navigator.epub.EpubNavigatorFactory
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.navigator.input.InputListener
import org.readium.r2.navigator.input.TapEvent
import org.readium.r2.navigator.util.DirectionalNavigationAdapter
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Layout
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.AbsoluteUrl
import java.net.URLEncoder
import com.riffle.feature.reader.withAnnotationNavigationAnchor
import com.riffle.feature.reader.AnnotationSession
import com.riffle.feature.reader.HighlightEditTarget
import com.riffle.feature.reader.HighlightRender
import com.riffle.feature.reader.EmphasisDomInjector
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt


/**
 * A generation counter that increments a few times shortly after [reflowTrigger] changes — so
 * decoration effects keyed on it re-apply against the reflowed layout. Pass a value that changes
 * whenever the layout reflows; in practice the formatting preferences (orientation/scroll mode, font
 * size, margins, line spacing, font family all reflow the page via submitPreferences).
 *
 * Readium does not re-render existing decorations onto a reflowed layout, so a stable highlight —
 * e.g. a paused readaloud sentence, whose activeFragmentRef isn't changing to re-trigger its own
 * effect — ends up painted on the wrong sentence. The relayout settles asynchronously; for an
 * in-place reflow there's no onPageLoaded to hang the re-apply on, so we bump a few times across a
 * short settle window: the bump that lands once the relayout has completed is the one that makes the
 * re-apply stick, and the earlier/duplicate re-applies are idempotent. The settle delays are a
 * heuristic (no engine signal exists for "reflow done"); they're sized for the low-end API-25 devices
 * the feature targets. The first composition is skipped so opening a book triggers no re-apply storm.
 *
 * Extracted (rather than inlined) so the trigger schedule is unit-testable independent of the reader.
 */
@Composable
internal fun rememberReflowReapplyGeneration(reflowTrigger: Any?): Int {
    val generation = remember { mutableStateOf(0) }
    var settled by remember { mutableStateOf(false) }
    LaunchedEffect(reflowTrigger) {
        if (!settled) {
            settled = true
            return@LaunchedEffect
        }
        for (settleMs in longArrayOf(150L, 350L, 700L)) {
            delay(settleMs)
            generation.value += 1
        }
    }
    return generation.value
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EpubReaderScreen(
    windowSizeClass: WindowSizeClass,
    onNavigateBack: () -> Unit,
    viewModel: EpubReaderViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsState()
    // Optional "Preparing book… N/M" during a Source that must build the book before opening
    // (O'Reilly synthesis). Null for every Source that opens instantly → plain spinner.
    val bookPreparation by koinInject<com.riffle.core.domain.BookPreparationProgress>().state.collectAsState()
    // Raw user-picked prefs — feeds the FormattingPanel chip selection (so Auto stays
    // highlighted even though the page renders in the resolved palette).
    val pickedPrefs by viewModel.formattingPreferences.collectAsState()
    // Resolved prefs — `theme` is always concrete. Feeds Readium, the chapter rail
    // backdrop, and any palette consumer.
    val formattingPrefs by viewModel.effectiveFormattingPreferences.collectAsState()
    // False until the loaded prefs have propagated to effectiveFormattingPreferences. Gates
    // navigator construction so first paint never uses the StateFlow's default.
    val formattingPreferencesReady by viewModel.formattingPreferencesReady.collectAsState()
    val hasBookOverrides by viewModel.hasBookOverrides.collectAsState()
    val keepScreenOn by viewModel.keepScreenOn.collectAsState()
    val volumeKeyNavigationEnabled by viewModel.volumeKeyNavigationEnabled.collectAsState()
    val invertVolumeKeys by viewModel.invertVolumeKeys.collectAsState()
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var showFormattingPanel by remember { mutableStateOf(false) }
    val immersiveState = rememberImmersiveModeState()
    val isImmersive by immersiveState.isImmersive.collectAsState()

    // Error state never loads a WebView, so immersive's auto-hide path is never reached.
    // Force-show system bars + TopAppBar so the Back button is reachable.
    LaunchedEffect(state) {
        if (state is ReaderState.Error) immersiveState.show()
    }

    // Push the reader viewport width to the VM so Auto-Scroll can compute words-per-line from
    // the actual on-screen column. Re-fires on rotation / configuration changes.
    val configuration = LocalConfiguration.current
    val displayDensity = context.resources.displayMetrics.density
    LaunchedEffect(configuration.screenWidthDp, displayDensity) {
        viewModel.setReaderViewportWidthPx((configuration.screenWidthDp * displayDensity).toInt())
    }

    // Push the screen-dimension bucket so formatting prefs are keyed by the actual on-screen
    // window size class. Fires on first composition and whenever the device folds or rotates.
    LaunchedEffect(windowSizeClass) {
        viewModel.setScreenDimensionBucket(windowSizeClass.toScreenDimensionBucket())
    }

    // Push the resolved onSurfaceVariant colour to the VM so the elided-view emphasis bar and
    // the annotation-list hollow circle use the exact same colour token.
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    SideEffect { viewModel.setEmphasisBarCss(onSurfaceVariant.toArgb().toCssRgba()) }

    // Close reading session when screen is disposed (navigation away)
    DisposableEffect(viewModel) {
        onDispose { viewModel.onReaderClosed() }
    }

    // Pause/resume periodic sync with app lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    viewModel.onReaderClosed()
                    // Else the ticker scrolls on off-screen, advancing the position unseen.
                    viewModel.pauseAutoScrollIfRunning(com.riffle.core.domain.autoscroll.PauseCause.AppBackgrounded)
                }
                Lifecycle.Event.ON_START -> {
                    viewModel.onReaderResumed()
                    viewModel.resumeAutoScrollIfPausedBy(com.riffle.core.domain.autoscroll.PauseCause.AppBackgrounded)
                }
                else -> {}
            }
        }
        lifecycle.addObserver(observer)
        // If already started (e.g. after config change), restart sync explicitly
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) viewModel.onReaderResumed()
        onDispose { lifecycle.removeObserver(observer) }
    }

    // Pause auto-scroll while the screen is off and resume when the screen comes back on.
    DisposableEffect(viewModel) {
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(ctx: android.content.Context, intent: android.content.Intent) {
                when (intent.action) {
                    android.content.Intent.ACTION_SCREEN_OFF ->
                        viewModel.pauseAutoScrollIfRunning(com.riffle.core.domain.autoscroll.PauseCause.ScreenOff)
                    android.content.Intent.ACTION_SCREEN_ON ->
                        viewModel.resumeAutoScrollIfPausedBy(com.riffle.core.domain.autoscroll.PauseCause.ScreenOff)
                }
            }
        }
        val filter = android.content.IntentFilter().apply {
            addAction(android.content.Intent.ACTION_SCREEN_OFF)
            addAction(android.content.Intent.ACTION_SCREEN_ON)
        }
        context.registerReceiver(receiver, filter)
        onDispose { context.unregisterReceiver(receiver) }
    }

    // Screen wake lock — gated on user preference
    DisposableEffect(keepScreenOn) {
        val window = (context as? FragmentActivity)?.window
        if (keepScreenOn) window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    // Prevent window resizing on keyboard show/hide — avoids layout jumps when dismissing
    // the search keyboard while the reader is open.
    DisposableEffect(Unit) {
        val window = (context as? FragmentActivity)?.window
        window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING)
        onDispose {
            window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_UNSPECIFIED)
        }
    }

    val syncProgressError = dsStringResource(DsRes.string.ui_could_not_sync_reading_progress)
    val messages = remember { TransientMessages() }

    LaunchedEffect(viewModel) {
        viewModel.syncErrorEvents.collect { messages.show(syncProgressError) }
    }

    val skipIntervalSec by viewModel.skipIntervalSec.collectAsState()
    val rewindIntervalSec by viewModel.rewindIntervalSec.collectAsState()
    val isSearchActive by viewModel.isSearchActive.collectAsState()
    val searchQuery by viewModel.searchQuery.collectAsState()
    val searchResults by viewModel.searchResults.collectAsState()
    val currentSearchIndex by viewModel.currentSearchIndex.collectAsState()
    val title = (state as? ReaderState.Ready)?.title ?: ""
    val tocVisible by viewModel.tocVisible.collectAsState()
    val footnotePopup by viewModel.footnotePopup.collectAsState()

    val annotationsAvailable by viewModel.annotationsAvailable.collectAsState()
    val annotationsPanelVisible by viewModel.annotationsPanelVisible.collectAsState()
    // Set by [EpubNavigatorView]'s onSelectionActiveChanged callback (paged/vertical fire the
    // Readium selectionActionModeCallback; continuous fires ContinuousReaderView's own callback).
    // Combined with [highlightToEdit] / [noteEditorTarget] below to gate Auto-Scroll / Cadence.
    var readerSelectionActive by remember { mutableStateOf(false) }
    val annotations by viewModel.annotations.collectAsState()
    val emphasisPool by viewModel.emphasisPool.collectAsState()
    val lastUsedEmphasisStyles by viewModel.lastUsedEmphasisStyles.collectAsState()
    val lastUsedHighlightColor by viewModel.lastUsedHighlightColor.collectAsState()
    val draftColorCleared by viewModel.draftColorCleared.collectAsState()
    // ADR 0056 §4: draft-time preview needs the pending selection's text + last-used styles so
    // the DOM emphasis injector can wrap the range BEFORE commit — otherwise a chip that's
    // pre-selected (from the per-book preset) shows checked in the sheet but the text isn't
    // bold on screen ("selection restored in modal, not applied to text").
    val draftAnnotation by viewModel.draftAnnotation.collectAsState()
    val isCurrentPageBookmarked by viewModel.isCurrentPageBookmarked.collectAsState()
    val highlightRenders by viewModel.highlightRenders.collectAsState()
    val highlightToEdit by viewModel.highlightToEdit.collectAsState()
    val isExporting by viewModel.isExporting.collectAsState()
    val noteEditorTarget by viewModel.noteEditorTarget.collectAsState()
    val railSegments by viewModel.railSegments.collectAsState()
    val readaloudAvailable by viewModel.readaloudAvailable.collectAsState()
    val readaloudVisible by viewModel.readaloudVisible.collectAsState()
    val readaloudOpen by viewModel.readaloudOpen.collectAsState()
    val playbackState by viewModel.playbackState.collectAsState()
    val audiobookItemId by viewModel.audiobookItemId.collectAsState()
    val activeFragmentRef by viewModel.activeFragmentRef.collectAsState()
    val sentenceQuotes by viewModel.sentenceQuotes.collectAsState()
    val readaloudHighlightColor by viewModel.readaloudHighlightColor.collectAsState()
    val sentenceChapters by viewModel.sentenceChapters.collectAsState()
    val downloadPromptBytes by viewModel.downloadPromptBytes.collectAsState()
    val readaloudBarMessage by viewModel.readaloudBarMessage.collectAsState()
    val downloadProgress by viewModel.downloadProgress.collectAsState()
    val lookupTarget by viewModel.lookupTarget.collectAsState()
    // Starting (or resuming) readaloud is a "lean back and listen" intent, so drop into
    // immersive mode. See ImmersiveOnReadaloudPlay for the why (hides system bars + TopAppBar
    // together, one-way, plays nicely with rotation/sleep-resume restore).
    ImmersiveOnReadaloudPlay(
        isReadaloudPlaying = playbackState.isPlaying,
        immersiveState = immersiveState,
    )

    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val effectiveOrientation = formattingPrefs.effectiveOrientation(isLandscape)

    // Reserve a fixed bottom strip for the readaloud mini-player only while the player is actually
    // open. Books whose match was never started render edge-to-edge with no wasted bottom space.
    // When the player opens, the CSS reserve repaginates the page and EpubNavigatorView navigates
    // back to the saved locator to avoid a column-boundary jump. Scroll mode needs no reserve (the
    // player floats over a freely-scrollable page). See ReadaloudReserve.kt.
    val readaloudReservePx: Int = readaloudReserveDp(
        readaloudOpen = readaloudOpen,
        paginated = effectiveOrientation == ReaderOrientation.Horizontal,
    )

    // Track the rendered height of the chapter rail overlay so its pixels can be added to the CSS
    // reserve, preventing Readium from paginating text behind the overlay in paged mode.
    var railOverlayHeightPx by remember { mutableStateOf(0) }
    val density = LocalDensity.current
    val paginated = effectiveOrientation != ReaderOrientation.Vertical
    val railReserveCssPx: Int = if (paginated) {
        (railOverlayHeightPx / density.density).roundToInt()
    } else 0
    val totalReserveCssPx: Int = readaloudReservePx + railReserveCssPx

    // TopAppBar floats as an overlay so its show/hide never resizes the content area —
    // eliminates the compound flicker that Scaffold's topBar slot caused by reflowing the
    // WebView simultaneously with the system-bar animation.
    //
    // The WebView is intentionally NOT padded by navigationBarsPadding: with transparent
    // system bars (see MainActivity.enableEdgeToEdge + themes.xml), the page extends edge
    // to edge and the nav bar floats over the last sliver of content. Padding would carve
    // out a solid strip behind the bar that doesn't blend with any reader theme — exactly
    // the "white/black bar" the user reported when exiting Immersive mode.

    // `showAudiobookOverlay` drives visibility; the overlay composable itself is always mounted
    // when `audiobookItemId != null` so AudiobookPlayerViewModel pre-warms in the background.
    var showAudiobookOverlay by rememberSaveable { mutableStateOf(false) }

    // Dismiss the audiobook overlay when the system back button is pressed, rather than
    // navigating back through the outer NavHost (which would exit the reader entirely).
    BackHandler(enabled = showAudiobookOverlay) {
        showAudiobookOverlay = false
        viewModel.onAudiobookOverlayDismissed()
    }

    // Auto-Scroll HUD pill lives at the outer Box so it overlays the chapter rail and
    // ContinuousReaderView, and survives Immersive Mode (which only hides the TopAppBar).
    val autoScrollStateForPill by viewModel.autoScrollState.collectAsState()

    Box(modifier = Modifier.fillMaxSize()) {
        // Status bar insets are consumed at the AndroidView root (see
        // ViewCompat.setOnApplyWindowInsetsListener in EpubNavigatorView) so they never
        // reach Readium's WebViews. The floating TopAppBar carries its own
        // TopAppBarDefaults.windowInsets to position itself below the status bar when visible.
        Box(modifier = Modifier.fillMaxSize()) {
            when (val s = state) {
                ReaderState.Loading -> {
                    Column(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.testTag(TestTags.READER_LOADING))
                        bookPreparation?.let { p ->
                            Text(
                                text = stringResource(R.string.ui_preparing_book_progress, p.done, p.total),
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(top = 16.dp),
                            )
                        }
                    }
                }
                // Prefs haven't propagated to effectiveFormattingPreferences yet — keep
                // the spinner up rather than constructing the Readium navigator with the
                // StateFlow's FormattingPreferences() default. Without this gate, fast/cached
                // opens occasionally rendered the first chapter with no typography overrides
                // applied (tiny unstyled text at the top-left of the page), surviving until
                // the user closed and reopened the book.
                is ReaderState.Ready -> if (!formattingPreferencesReady) {
                    CircularProgressIndicator(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .testTag(TestTags.READER_LOADING),
                    )
                } else {
                    val locatorHref by viewModel.currentLocatorHref.collectAsState()
                    val tocHref by viewModel.currentTocHref.collectAsState()
                    val tocEntries by viewModel.tocEntries.collectAsState()
                    // Holds the RendererBridge created inside EpubNavigatorView so sibling
                    // composables (e.g. CornerBookmarkIndicator) can invoke bridge methods
                    // without being placed inside EpubNavigatorView itself.
                    val rendererBridgeRef = remember {
                        mutableStateOf<RendererBridge?>(null)
                    }
                    LaunchedEffect(tocVisible, showFormattingPanel) {
                        if (tocVisible || showFormattingPanel) viewModel.closeSearch()
                        viewModel.onPanelStateChanged(tocVisible || showFormattingPanel)
                    }
                    // Pause Auto-Scroll while any reader panel is open (TOC / Formatting /
                    // Search / Annotations); resume on close. Per ADR 0053.
                    LaunchedEffect(tocVisible, showFormattingPanel, isSearchActive, annotationsPanelVisible) {
                        val anyOpen = tocVisible || showFormattingPanel || isSearchActive || annotationsPanelVisible
                        viewModel.setAutoScrollPaused(
                            paused = anyOpen,
                            cause = com.riffle.core.domain.autoscroll.PauseCause.PanelOpen,
                        )
                    }
                    // Pause Auto-Scroll AND Cadence while text is being selected or the resulting
                    // annotation popup / note editor is open — selection handles are invisible if
                    // the viewport keeps advancing under them. Scoped resume (see
                    // FormattingSession.setAutoScrollPaused / EpubReaderViewModel.setCadencePaused)
                    // guarantees this can't un-park a longer-lived cause (e.g. PanelOpen) that
                    // started mid-selection. Applies to all three reader modes.
                    LaunchedEffect(readerSelectionActive, highlightToEdit, noteEditorTarget) {
                        val anyOn = readerSelectionActive ||
                            highlightToEdit != null ||
                            noteEditorTarget != null
                        viewModel.setAutoScrollPaused(
                            paused = anyOn,
                            cause = com.riffle.core.domain.autoscroll.PauseCause.TextSelection,
                        )
                        viewModel.setCadencePaused(
                            paused = anyOn,
                            cause = com.riffle.core.domain.cadence.PauseCause.TextSelection,
                        )
                    }
                    val spinePositions by viewModel.spinePositionCounts.collectAsState()
                    // Mutual-exclusion OR for the sentence-highlight pipeline (issue #403): when
                    // Cadence is running, its currentFragment / quotes / colour replace
                    // Readaloud's. Both features rely on the same
                    // [SentencePlaybackController.Attach] machinery downstream — the only thing
                    // that changes is which source is authoritative.
                    val cadenceCurrentFragment by viewModel.cadenceCurrentFragment.collectAsState()
                    val cadenceQuotesForPaint by viewModel.cadenceQuotes.collectAsState()
                    val cadenceIsActiveForPaint = cadenceCurrentFragment != null
                    val effectiveActiveFragmentRef =
                        if (cadenceIsActiveForPaint) cadenceCurrentFragment else activeFragmentRef
                    val effectiveSentenceQuotes =
                        if (cadenceIsActiveForPaint) cadenceQuotesForPaint else sentenceQuotes
                    val effectiveHighlightColor =
                        if (cadenceIsActiveForPaint) formattingPrefs.cadenceHighlightColor else readaloudHighlightColor
                    EpubNavigatorView(
                        state = s,
                        formattingPrefs = formattingPrefs,
                        railSegments = railSegments,
                        spinePositions = spinePositions,
                        // Use formattingPreferences (= _formattingPreferences, set synchronously by
                        // loadFormattingPreferences()) rather than effectiveFormattingPreferences.
                        // effectiveFormattingPreferences propagates through a combine→stateIn chain
                        // that updates asynchronously, so its .value may still be the default
                        // FormattingPreferences() (Horizontal) when the startup nav event fires on a
                        // fast (cached) epub open — causing the handler to take the paged path and
                        // consume the event without calling view.navigateTo(). formattingPreferences
                        // carries the user's actual orientation as soon as loadFormattingPreferences()
                        // returns, with no async hop.
                        formattingPrefsProvider = { viewModel.formattingPreferences.value },
                        onPositionChanged = { locator ->
                            if (!isSearchActive) immersiveState.dismissOverlay()
                            viewModel.onPositionChanged(locator)
                            viewModel.dismissFootnotePopup()
                        },
                        onViewportFractionMeasured = viewModel::putViewportFraction,
                        onNavigationEvents = viewModel.navigationEvents,
                        serverLocatorEvents = viewModel.serverLocatorEvents,
                        searchNavigationEvents = viewModel.searchNavigationEvents,
                        annotationNavigationEvents = viewModel.annotationNavigationEvents,
                        searchResults = searchResults,
                        currentSearchIndex = currentSearchIndex,
                        bindSearch = viewModel::bindSearch,
                        // While Cadence is running, volume keys nudge WPM instead of turning pages
                        // (issue #403). We intercept at the outer flow: if Cadence is Running when
                        // an event arrives, we route it to viewModel.nudgeCadence and swallow the
                        // event so the underlying page-turn machinery inside EpubNavigatorView never
                        // sees it. STEP_WPM matches the Settings-slider and Auto-Scroll HUD step so
                        // the nudge feels the same across features.
                        volumeNavEvents = remember(viewModel) {
                            viewModel.volumeNavEvents.transform { event ->
                                val running = viewModel.cadenceState.value.isSpeedAdjustable
                                if (running) {
                                    val step = com.riffle.core.domain.autoscroll.AutoScrollSpeed.STEP_WPM
                                    viewModel.nudgeCadence(if (event == VolumeNavEvent.Forward) step else -step)
                                } else {
                                    emit(event)
                                }
                            }
                        },
                        onTap = immersiveState::toggle,
                        onScrollStart = immersiveState::dismissOverlay,
                        onUserInteracted = viewModel::onUserInteracted,
                        onSelectionEnded = {
                            // Belt-and-braces: sticky IMMERSIVE (see immersiveSystemBarsBehavior)
                            // handles the ActionMode-dismiss reveal on its own — the OS auto-hides
                            // bars without our involvement. hide(force = true) here keeps our own
                            // isImmersive/systemBarsHidden state model in sync with the OS in case
                            // any prior path drifted, without triggering the direct decor-view
                            // reapply that would visibly flash bars during the ActionMode-close
                            // transition on pre-R.
                            if (immersiveState.isImmersive.value) immersiveState.hide(force = true)
                        },
                        onSelectionActiveChanged = { active -> readerSelectionActive = active },
                        latestLocator = { viewModel.latestLocator },
                        onFootnoteTapped = viewModel::showFootnotePopup,
                        returnNavEvents = viewModel.returnNavEvents,
                        onCaptureReturnTarget = viewModel::captureReturnTarget,
                        onFollowInternalLink = viewModel::followInternalLink,
                        activeFragmentRef = effectiveActiveFragmentRef,
                        sentenceQuotes = effectiveSentenceQuotes,
                        sentenceChapters = sentenceChapters,
                        // Same mutex-OR as effectiveActiveFragmentRef: when Cadence is running,
                        // its ticker-progress drives the intra-column follow (turn the page
                        // mid-sentence when a cd-N span wraps across columns); otherwise
                        // Readaloud's audio-clock progress does.
                        narrationProgress = if (cadenceIsActiveForPaint) viewModel.cadenceNarrationProgress else viewModel.narrationProgress,
                        pageTopProbeRequests = viewModel.pageTopProbeRequests,
                        onPageTopResolved = viewModel::onPageTopResolved,
                        onPlayFromHere = viewModel::playFromHere,
                        onEnsureSentenceQuotesReady = viewModel::ensureSentenceQuotesReady,
                        isElidedContinuous = isElidedContinuousReader(viewModel.readerSource),
                        readaloudAvailable = readaloudAvailable,
                        readaloudReservePx = totalReserveCssPx,
                        readaloudHighlightColor = effectiveHighlightColor,
                        // Suppress the "Highlight" action on text-selection long-press when the
                        // reader is showing the elided highlight-only view — new highlights aren't
                        // creatable here (createHighlight is a no-op in Highlights mode, ADR 0048),
                        // so surfacing the option would be dead UI.
                        annotationsAvailable = annotationsAvailable && viewModel.readerSource != ReaderSource.Highlights,
                        annotations = annotations,
                        highlightRenders = highlightRenders,
                        onHighlight = viewModel::createHighlight,
                        highlightToEdit = highlightToEdit,
                        noteEditorTarget = noteEditorTarget,
                        onOpenHighlightActions = viewModel::openHighlightActions,
                        onOpenNoteReader = viewModel::openNoteReader,
                        onDismissHighlightActions = viewModel::dismissHighlightActions,
                        onOpenNoteEditor = viewModel::openNoteEditor,
                        onCommitNoteEdit = viewModel::commitNoteEdit,
                        onCancelNoteEdit = viewModel::cancelNoteEdit,
                        onRecolorHighlight = viewModel::recolorHighlight,
                        onRemoveHighlightColor = viewModel::removeHighlightColor,
                        onDeleteHighlight = viewModel::deleteHighlight,
                        onUpdateHighlightNote = viewModel::updateHighlightNote,
                        onToggleEmphasis = viewModel::toggleEmphasisStyle,
                        emphasisPool = emphasisPool,
                        lastUsedEmphasisStyles = lastUsedEmphasisStyles,
                        lastUsedHighlightColor = lastUsedHighlightColor,
                        draftColorCleared = draftColorCleared,
                        draftAnnotation = draftAnnotation,
                        highlightDomPatches = viewModel.highlightDomPatches,
                        showOpenInBook = shouldShowOpenInBook(viewModel.readerSource),
                        onOpenInBook = viewModel::openHighlightInSourceBook,
                        autoScrollDeltas = viewModel.autoScrollScrollDeltas,
                        // Cadence chapter-load DOM tokenisation hook (issue #403). Runs the
                        // feature-detect + tokenise JS in the freshly-loaded chapter's WebView.
                        // Wired only when Cadence is enabled AND the platform gate passes; the
                        // hook itself also short-circuits on unsupported returns.
                        onCadenceInstallChapterHook = if (formattingPrefs.showCadence) {
                            { wv ->
                                val locale = s.publication.metadata.languages.firstOrNull()
                                wv.evaluateJavascript(
                                    com.riffle.feature.reader.cadence.CadenceDomScript
                                        .FEATURE_DETECT_JS,
                                ) { supportedRaw ->
                                    val normalized = supportedRaw?.trim()?.trim('"')
                                    val explicitlyTrue = normalized == "true"
                                    val explicitlyFalse = normalized == "false"
                                    android.util.Log.d(com.riffle.core.logging.LogChannel.Cadence.tag, "continuous featureDetect raw='$supportedRaw' explicitlyTrue=$explicitlyTrue")
                                    // Only flip to false on explicit false — null returns leave the
                                    // icon visible (transient / race).
                                    if (explicitlyFalse) viewModel.setCadencePlatformSupported(false)
                                    else if (explicitlyTrue) viewModel.setCadencePlatformSupported(true)
                                    if (!explicitlyTrue) return@evaluateJavascript
                                    wv.evaluateJavascript(
                                        com.riffle.feature.reader.cadence.CadenceDomScript
                                            .tokeniseChapterJs(wv.chapterHref, locale),
                                    ) { rawJson ->
                                        android.util.Log.d(com.riffle.core.logging.LogChannel.Cadence.tag, "continuous tokenise rawLen=${rawJson?.length}")
                                        when (
                                            val parsed = com.riffle.feature.reader.cadence
                                                .CadenceInjector.parse(rawJson)
                                        ) {
                                            is com.riffle.feature.reader.cadence.CadenceInjector.Result.Ready -> {
                                                android.util.Log.d(com.riffle.core.logging.LogChannel.Cadence.tag, "continuous READY quotes=${parsed.quotes.size}")
                                                viewModel.onCadenceChapterTokenised(
                                                    parsed.quotes, parsed.chapterHrefs,
                                                )
                                            }
                                            com.riffle.feature.reader.cadence.CadenceInjector.Result.Unsupported -> {
                                                // Per-chapter parse failure — don't hide the icon.
                                                android.util.Log.d(com.riffle.core.logging.LogChannel.Cadence.tag, "continuous UNSUPPORTED — parse rejected this chapter's JSON")
                                            }
                                        }
                                    }
                                }
                            }
                        } else null,
                        cadenceEndOfChapterEvents = viewModel.cadenceEndOfChapterEvents,
                        publicationLanguageTag = s.publication.metadata.languages.firstOrNull(),
                        onLookupWord = { word, lang -> viewModel.onLookupWord(word, lang) },
                        onCadenceChapterTokenised = if (formattingPrefs.showCadence) {
                            { quotes, hrefs -> viewModel.onCadenceChapterTokenised(quotes, hrefs) }
                        } else null,
                        onCadencePlatformSupportedChanged = if (formattingPrefs.showCadence) {
                            { supported -> viewModel.setCadencePlatformSupported(supported) }
                        } else null,
                        cadencePageTopProbeRequests = viewModel.cadencePageTopProbeRequests,
                        onCadencePageTopResolved = viewModel::onCadencePageTopResolved,
                        onReachedEndOfBook = viewModel::reachedEndOfBookForAutoScroll,
                        onAutoScrollPause = viewModel::pauseAutoScroll,
                        onAutoScrollResume = viewModel::resumeAutoScrollIfPaused,
                        onFigureTap = viewModel::onFigureTapPayload,
                        onFigureLongPress = { payload, anchorRect ->
                            viewModel.viewModelScope.launch { viewModel.onFigureLongPress(payload, anchorRect) }
                        },
                        onBookBodyFontFamily = viewModel::noteBookBodyFontFamily,
                        dispatchers = viewModel.dispatchers,
                        logger = viewModel.logger,
                        onRendererBridgeCreated = { rendererBridgeRef.value = it },
                        currentLocatorHref = { viewModel.currentLocatorHref.value },
                        onContinuousCacheSave = viewModel::maybeSaveChapterCache,
                        loadColdOpenCache = viewModel::loadColdOpenCache,
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag(TestTags.READER_READY)
                            .semantics {
                                contentDescription = buildString {
                                    append(locatorHref ?: "")
                                    append(" theme:")
                                    append(formattingPrefs.theme.name.lowercase())
                                    append(" wake-lock:")
                                    append(if (keepScreenOn) "on" else "off")
                                }
                            },
                    )
                    if (tocVisible) {
                        TocPanel(
                            entries = tocEntries,
                            activeHref = tocHref,
                            // Jumping to a location is a "start reading there" intent, so drop
                            // straight into immersive mode (system bars + TopAppBar hidden) the
                            // same way opening the book does.
                            onEntryClick = { entry ->
                                viewModel.navigateToEntry(entry)
                                immersiveState.hide()
                            },
                            onDismiss = viewModel::closeToc,
                        )
                    }
                    if (annotationsPanelVisible) {
                        com.riffle.feature.reader.ui.SharedAnnotationsPanel(
                            annotations = annotations,
                            onNavigate = { id -> viewModel.navigateToAnnotation(id) },
                            onDelete = { id -> viewModel.deleteAnnotation(id) },
                            onRename = { id, title -> viewModel.renameBookmark(id, title) },
                            onDismiss = viewModel::closeAnnotationsPanel,
                            figureContent = { dataUri, _, imgModifier ->
                                AndroidFigureImage(href = dataUri, publication = null, modifier = imgModifier)
                            },
                        )
                    }
                    lookupTarget?.let { target ->
                        WordLookupSheet(
                            target = target,
                            resultFlow = remember(target) { viewModel.observeLookupResult(target) },
                            onDismiss = viewModel::dismissLookup,
                            onEnqueueDownload = { entry -> viewModel.enqueuePackDownload(entry) },
                        )
                    }
                    // Corner bookmark ribbon: must live inside this inner Box (sibling of
                    // EpubNavigatorView) so it sits above the AndroidView in the Compose hit-test
                    // tree. Placing it in the outer Box means the fillMaxSize AndroidView consumes
                    // all touches before Compose's outer-box elements ever see them.
                    // `isVisible = annotationsAvailable` omits the `state is ReaderState.Ready`
                    // guard deliberately — we're already inside that branch, so it's implicit.
                    // `graphicsLayer { }` forces the ribbon into its own GPU layer so it composites
                    // above Readium's hardware-accelerated WebView surface — Compose Box child
                    // order alone doesn't beat the WebView, which paints from its own RenderNode
                    // and otherwise hides the ribbon once the page settles.
                    CornerBookmarkIndicator(
                        isBookmarked = isCurrentPageBookmarked,
                        isVisible = annotationsAvailable,
                        onToggle = {
                            viewModel.toggleBookmark {
                                // MODE-FORK: capturePageFragmentAnchor is a paginated/vertical JS
                                // probe; skip it in Continuous mode which has no rendererBridge JS
                                // seam. Tracked by ReaderModeForkGuardTest — bump MAX_MODE_BRANCHES
                                // if you add another fork nearby.
                                rendererBridgeRef.value
                                    ?.takeIf { effectiveOrientation != ReaderOrientation.Continuous }
                                    ?.capturePageFragmentAnchor()
                            }
                        },
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(end = 12.dp)
                            .graphicsLayer { }
                            .testTag(TestTags.READER_BOOKMARK),
                    )
                    // Dismiss-tap scrim: must live inside this inner Box (sibling of
                    // EpubNavigatorView, placed AFTER it so it wins the z-order) for the same
                    // reason CornerBookmarkIndicator does — a fillMaxSize AndroidView in a Box
                    // consumes all touches before any outer-Box Compose element sees them.
                    // Consuming every pointer at PointerEventPass.Initial blocks the WebView from
                    // receiving the dismiss tap and calling onTap → onToggleImmersive(), which
                    // would shift the layout and reposition the popup to the bottom of the screen.
                    if (highlightToEdit != null) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(Unit) {
                                    awaitPointerEventScope {
                                        while (true) {
                                            val event = awaitPointerEvent(PointerEventPass.Initial)
                                            event.changes.forEach { it.consume() }
                                            if (event.changes.any { it.pressed && !it.previousPressed }) {
                                                viewModel.dismissHighlightActions()
                                            }
                                        }
                                    }
                                },
                        )
                    }
                }
                is ReaderState.Error -> {
                    Text(
                        s.message,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .testTag(TestTags.READER_ERROR_STATE),
                    )
                }
            }
        }

        // Bottom stack (player bar above the chapter rail), both anchored to the absolute screen
        // bottom in one Column so the readaloud bar floats directly above the rail. The system nav
        // bar overlays this column without shifting it up.
        val showRailOverlay = state is ReaderState.Ready && chapterMapVisible(formattingPrefs)
        val showReadaloudUi = shouldShowReadaloudUi(viewModel.readerSource)
        if (state is ReaderState.Ready && ((readaloudOpen && showReadaloudUi) || showRailOverlay)) {
            Column(
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (readaloudOpen && showReadaloudUi) {
                    // Reference the reader-theme palette so the player matches the chapter-rail
                    // overlay backdrop (which paints readerTheme.palette.background) and the two
                    // read as one continuous, theme-following strip.
                    //
                    // In paginated mode the page reserves this bar's height at the bottom (see
                    // readaloudReservePx / ReadaloudReserve.kt), so the player sits over an empty strip
                    // rather than live text. The backdrop is kept slightly translucent so that in the
                    // cases without a reserve — scroll mode, or when the chapter rail also shows and
                    // lifts the bar above the reserved strip — the covered text and the narrated
                    // highlight still read through. Controls are Surface CONTENT, unaffected by the
                    // alpha, so they stay opaque.
                    val readerPalette = formattingPrefs.theme.palette
                    // Swiping the bar up switches to the single large player (the audiobook player),
                    // continuing from the current listen position. Only when this title has an
                    // audiobook to switch to; otherwise the swipe does nothing.
                    ReadaloudPeek(
                        handleColor = readerPalette.foreground,
                        enabled = audiobookItemId != null,
                        onSwipeUp = {
                            if (audiobookItemId != null) {
                                viewModel.prepareAudiobookHandoff()
                                showAudiobookOverlay = true
                            }
                        },
                        onDragHint = { viewModel.hintAudiobookHandoff() },
                        onDragAbandoned = { viewModel.cancelHandoffHint() },
                    ) {
                        ReadaloudMiniPlayer(
                            isPlaying = playbackState.isPlaying,
                            speed = playbackState.speed,
                            skipIntervalSeconds = skipIntervalSec.toInt(),
                            rewindIntervalSeconds = rewindIntervalSec.toInt(),
                            barMessage = readaloudBarMessage,
                            downloadProgress = downloadProgress,
                            canPreviousChapter = playbackState.currentChapterIndex > 0,
                            canNextChapter = playbackState.currentChapterIndex >= 0 &&
                                playbackState.currentChapterIndex < playbackState.chapterCount - 1,
                            containerColor = readerPalette.background.copy(alpha = 0.65f),
                            contentColor = readerPalette.foreground,
                            onPlayPause = viewModel::togglePlayPause,
                            onSpeedChange = viewModel::setSpeed,
                            onRewind = viewModel::rewind,
                            onForward = viewModel::forward,
                            onPreviousChapter = viewModel::previousChapter,
                            onNextChapter = viewModel::nextChapter,
                            onClose = viewModel::closeReadaloud,
                        )
                    }
                }
                if (showRailOverlay) {
                    EpubChapterRailOverlay(
                        viewModel = viewModel,
                        showRail = formattingPrefs.showChapterMap,
                        coloredChapterMap = formattingPrefs.coloredChapterMap,
                        showProgressLabels = formattingPrefs.showReadingProgressLabels,
                        showChapterNameLabel = formattingPrefs.showCurrentChapterLabel,
                        showReadingTimeEstimate = formattingPrefs.showReadingTimeEstimate,
                        readerTheme = formattingPrefs.theme,
                        modifier = Modifier.onSizeChanged { railOverlayHeightPx = it.height },
                    )
                }
            }
        }

        if (showReadaloudUi) {
            downloadPromptBytes?.let { bytes ->
                ReadaloudDownloadDialog(
                    sizeLabel = formatBytesOrUnknown(bytes),
                    onConfirm = { wifiOnly -> viewModel.confirmDownloadAudio(wifiOnly) },
                    onDismiss = viewModel::dismissDownloadPrompt,
                )
            }
        }

        if (!isImmersive && isSearchActive) {
            com.riffle.feature.reader.ui.SharedSearchTopBar(
                query = searchQuery,
                resultCount = searchResults.size,
                currentIndex = currentSearchIndex,
                onQueryChange = viewModel::onSearchQueryChanged,
                onPrev = viewModel::prevSearchResult,
                onNext = viewModel::nextSearchResult,
                onClose = viewModel::closeSearch,
                onNavigateBack = onNavigateBack,
            )
        }
        com.riffle.feature.reader.ui.ReaderTopBar(
            visible = !isImmersive && !isSearchActive,
            title = title,
            isReady = state is ReaderState.Ready,
            onBack = onNavigateBack,
            onSearch = viewModel::openSearch,
            onToc = viewModel::openToc,
            onAnnotations = viewModel::openAnnotationsPanel,
            onFormat = { showFormattingPanel = true },
            extraActions = {
                if (state is ReaderState.Ready) {
                    val autoScrollState by viewModel.autoScrollState.collectAsState()
                    if (formattingPrefs.showAutoScroll &&
                        (effectiveOrientation == ReaderOrientation.Vertical || effectiveOrientation == ReaderOrientation.Continuous)
                    ) {
                        com.riffle.feature.reader.ui.AutoScrollToggleIcon(
                            isRunning = autoScrollState is com.riffle.core.domain.autoscroll.AutoScrollState.Running,
                            modifier = Modifier.testTag(TestTags.READER_AUTOSCROLL),
                            onClick = {
                                if (autoScrollState is com.riffle.core.domain.autoscroll.AutoScrollState.Running) {
                                    viewModel.stopAutoScroll()
                                } else {
                                    viewModel.startAutoScroll()
                                }
                            },
                        )
                    }
                    val cadenceState by viewModel.cadenceState.collectAsState()
                    val cadencePlatformSupported by viewModel.cadencePlatformSupported.collectAsState()
                    if (formattingPrefs.showCadence && cadencePlatformSupported) {
                        val cadenceRunning = cadenceState is com.riffle.core.domain.cadence.CadenceState.Running
                        com.riffle.feature.reader.ui.CadenceToggleIcon(
                            isRunning = cadenceRunning,
                            modifier = Modifier.testTag(TestTags.READER_CADENCE),
                            onClick = {
                                if (cadenceRunning) viewModel.stopCadence()
                                else viewModel.startCadence()
                            },
                        )
                    }
                    if (readaloudVisible && showReadaloudUi) {
                        IconButton(
                            onClick = viewModel::openReadaloud,
                            enabled = readaloudAvailable,
                            modifier = Modifier.testTag(TestTags.READER_READALOUD),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_readaloud),
                                contentDescription = dsStringResource(DsRes.string.ui_readaloud),
                            )
                        }
                    }
                    if (shouldShowShareHighlights(viewModel.readerSource)) {
                        if (isExporting) {
                            Box(
                                modifier = Modifier.size(48.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(24.dp),
                                    strokeWidth = 2.dp,
                                )
                            }
                        } else {
                            IconButton(
                                onClick = viewModel::onShareElidedView,
                                modifier = Modifier.testTag(TestTags.READER_SHARE_HIGHLIGHTS),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Share,
                                    contentDescription = androidx.compose.ui.res.stringResource(com.riffle.app.R.string.ui_share_annotations_as_pdf),
                                )
                            }
                        }
                    }
                }
            },
        )

        if (showFormattingPanel) {
            ReaderSettingsSheet(
                prefs = pickedPrefs,
                capabilities = RenderCapabilities.EPUB,
                hasBookOverrides = hasBookOverrides,
                onPrefsChange = { viewModel.updateFormatting(it) },
                onReset = { viewModel.resetToGlobalDefaults() },
                onDismiss = { showFormattingPanel = false },
            )
        }
        footnotePopup?.let { popupState ->
            val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
            com.riffle.feature.reader.ui.FootnotePopup(
                state = popupState,
                onDismiss = viewModel::dismissFootnotePopup,
                onLinkTap = { url ->
                    // Capture the reading position BEFORE the external app launches: in paginated mode,
                    // the popup overlay + the external launch leave Readium pinned at the chapter top on
                    // resume (the popup's tap cancels the WebView's column-snap mid-flight). We restore
                    // the captured position in EpubReaderViewModel.onReaderResumed.
                    viewModel.captureFootnotePopupLinkOrigin()
                    viewModel.dismissFootnotePopup()
                    uriHandler.openUri(url)
                },
            )
        }
        val returnTarget by viewModel.returnTarget.collectAsState()
        if (returnTarget != null) {
            com.riffle.feature.reader.ui.ReturnToPositionCard(
                onReturn = viewModel::returnToCapturedPosition,
                onDismiss = viewModel::dismissReturnTarget,
            )
        }
        // Always mount the overlay when an audiobook is linked so AudiobookPlayerViewModel
        // can pre-warm (session open, metadata load) while the user reads. The overlay is
        // rendered at size 0 when hidden, making it invisible and non-interactive.
        audiobookItemId?.let { abItemId ->
            AudiobookPlayerOverlay(
                sourceId = viewModel.audiobookSourceId.orEmpty(),
                itemId = abItemId,
                visible = showAudiobookOverlay,
                windowSizeClass = windowSizeClass,
                onDismiss = {
                    showAudiobookOverlay = false
                    viewModel.onAudiobookOverlayDismissed()
                },
                onSwitchToReadaloud = { atSec ->
                    showAudiobookOverlay = false
                    viewModel.startReadaloudAtSecond(atSec)
                },
            )
        }
        // Auto-Scroll HUD pill — overlays everything else and survives Immersive Mode.
        com.riffle.feature.reader.ui.AutoScrollHudPill(
            state = autoScrollStateForPill,
            labels = com.riffle.feature.reader.ui.speedHudLabels(),
            onPause = { viewModel.pauseAutoScrollFromPill() },
            onResume = { viewModel.resumeAutoScrollFromPill() },
            onSlower = { viewModel.nudgeAutoScroll(by = -com.riffle.core.domain.autoscroll.AutoScrollSpeed.STEP_WPM) },
            onFaster = { viewModel.nudgeAutoScroll(by = com.riffle.core.domain.autoscroll.AutoScrollSpeed.STEP_WPM) },
        )
        // Cadence HUD pill — same shape/anchor as Auto-Scroll's pill (mutual exclusion guarantees
        // only one is visible at a time). Volume keys also nudge cadence WPM via the outer
        // volumeNavEvents transform; this pill is the on-screen equivalent for touch users.
        val cadenceStateForPill by viewModel.cadenceState.collectAsState()
        com.riffle.feature.reader.ui.CadenceHudPill(
            state = cadenceStateForPill,
            labels = com.riffle.feature.reader.ui.cadenceHudLabels(),
            onPause = { viewModel.pauseCadence(com.riffle.core.domain.cadence.PauseCause.PanelOpen) },
            onResume = { viewModel.resumeCadenceIfPaused() },
            onSlower = { viewModel.nudgeCadence(by = -com.riffle.core.domain.autoscroll.AutoScrollSpeed.STEP_WPM) },
            onFaster = { viewModel.nudgeCadence(by = com.riffle.core.domain.autoscroll.AutoScrollSpeed.STEP_WPM) },
        )
        KoFiNudgeOverlay(
            viewModel = viewModel,
            modifier = androidx.compose.ui.Modifier.align(androidx.compose.ui.Alignment.BottomCenter),
        )
        // Figure-zoom overlay — mounted at the outermost Box so it dims and covers every reader
        // mode, all reader chrome, and every bottom stack element (readaloud, chapter rail).
        val figureZoom by viewModel.figureZoom.collectAsState()
        val figurePublication = (state as? ReaderState.Ready)?.publication
        com.riffle.feature.reader.ui.FigureZoomOverlay(
            state = figureZoom,
            onDismiss = viewModel::dismissFigureZoom,
            theme = formattingPrefs.theme,
            imageContent = { href, imgModifier ->
                AndroidFigureImage(href = href, publication = figurePublication, modifier = imgModifier)
            },
            svgContent = { svgMarkup, imgModifier ->
                AndroidSvgWebView(svgMarkup = svgMarkup, modifier = imgModifier)
            },
        )
        RiffleSnackbarHost(messages)
    }
}

// Isolated scope: cursorPosition updates only recompose this composable, not sibling EpubNavigatorView.
@Composable
private fun EpubChapterRailOverlay(
    viewModel: EpubReaderViewModel,
    showRail: Boolean,
    coloredChapterMap: Boolean,
    showProgressLabels: Boolean,
    showChapterNameLabel: Boolean,
    showReadingTimeEstimate: Boolean,
    readerTheme: ReaderTheme,
    modifier: Modifier = Modifier,
) {
    val railSegments by viewModel.railSegments.collectAsState()
    val activeRailSegmentIndex by viewModel.activeRailSegmentIndex.collectAsState()
    val cursorPosition by viewModel.railCursorPosition.collectAsState()
    val bookmarkPositions by viewModel.bookmarkRailPositions.collectAsState()
    val totalProgress by viewModel.currentLocatorTotalProgression.collectAsState()
    val labelProgress = totalProgress?.takeIf { it > 0f } ?: cursorPosition
    val chapterTimeRemaining by viewModel.chapterTimeRemaining.collectAsState()
    val bookTimeRemaining by viewModel.bookTimeRemaining.collectAsState()

    ChapterMapOverlay(
        segments = railSegments,
        activeIndex = activeRailSegmentIndex,
        cursorPosition = cursorPosition,
        totalProgress = labelProgress,
        readerTheme = readerTheme,
        showRail = showRail,
        coloredChapterMap = coloredChapterMap,
        showCurrentChapterLabel = showChapterNameLabel,
        showProgressLabels = showProgressLabels,
        showReadingTimeEstimate = showReadingTimeEstimate,
        templates = com.riffle.feature.reader.ui.chapterMapProgressLabelTemplates(),
        chapterTimeRemaining = chapterTimeRemaining,
        bookTimeRemaining = bookTimeRemaining,
        bookmarkPositions = bookmarkPositions,
        onSegmentClick = viewModel::navigateToSegment,
        modifier = modifier,
        railHeight = 3.dp,
    )
}

// Singleton so the EpubNavigatorFactory only creates one DataStore for formatting_preferences
// per process — creating multiple instances triggers a DataStore "multiple active" crash.
private val sharedEpubNavigatorConfig by lazy { EpubNavigatorFactory.Configuration() }

private const val BOUNDARY_POLL_INTERVAL_MS = 120L

// How long to keep the navigation cover up after go(), to hide the new chapter's opener/white-blank
// flash while it loads and paints. Correctness of the landing no longer depends on this timing:
// [snapToTargetColumnJs] keeps the target pinned to its column through the async typography reflow
// (which can finish well after this), so the cover is purely cosmetic.
private const val NAV_COVER_SETTLE_MS = 250L

/**
 * Builds a Readium [Locator] from a readaloud fragment ref — "href#fragId", or a bare "href" when
 * the ref carries no fragment. The cssSelector targets the fragment id so Readium's EPUB decorator
 * and navigator resolve the same DOM range. Shared by the synced-highlight decoration and the
 * auto-follow so both always point at the same element.
 *
 * When a [quote] is supplied, the locator also carries the sentence's text (with neighbouring
 * context as prefix/suffix). Readium's decoration positioner uses the cssSelector when it resolves,
 * and otherwise falls back to a TextQuoteAnchor search over the document body — so the highlight
 * still lands when Readium has stripped the sentence span from the rendered (ABS) EPUB.
 */
private fun fragmentLocator(ref: String, quote: SentenceQuote? = null): Locator? =
    Locator.fromJSON(readaloudLocatorJson(ref, quote))

/**
 * The narrated sentences (span id → text) to feed [resolveSelectionSentenceJs] for a "Play from here"
 * tap, scoped to the chapter being read ([currentHref]). The resolver locates a tapped sentence by
 * searching the rendered page for each sentence's short text prefix; handed the WHOLE book it can match
 * a FOREIGN chapter's sentence whose text recurs inside a current-chapter sentence (The Martian ch16's
 * "…I'd… He thought for a moment." contains ch8's standalone "He thought for a moment.") and seek that
 * chapter instead. Scoping to [currentHref] removes the cross-chapter matches. Falls back to the whole
 * book when no sentence maps to this chapter (e.g. the rendered href can't be reconciled with the
 * bundle), preserving behaviour rather than yielding an empty resolver.
 */
internal fun scopeSentencesToChapter(
    quotes: Map<String, SentenceQuote>,
    chapters: Map<String, String>,
    currentHref: String,
): List<Pair<String, String>> {
    fun base(h: String) = h.substringBefore('#').substringAfterLast('/')
    val cur = base(currentHref)
    val scoped = quotes.entries.filter { base(chapters[it.key] ?: "") == cur && cur.isNotEmpty() }
    val use = if (scoped.isNotEmpty()) scoped else quotes.entries.toList()
    return use.map { it.key to it.value.highlight }
}

/**
 * The Readium Locator JSON for a readaloud fragment ref. Extracted (and `internal`) so the
 * text-anchoring contract is unit-testable without a navigator: when a [quote] is present the JSON
 * MUST carry a `text` block (highlight + before/after), because that's what lets Readium position
 * the highlight by text search after it strips the sentence span from the served HTML. The
 * cssSelector is kept as the fast path for when the span does survive.
 */
internal fun readaloudLocatorJson(ref: String, quote: SentenceQuote?): JSONObject =
    // The JSON itself is built by `feature:reader`'s [sentenceLocatorJson], shared with iOS —
    // both platforms must anchor the same sentence at the same place, and a second copy of this
    // shape is exactly how they would stop doing so. Only the org.json wrapper is Android's.
    JSONObject(com.riffle.feature.reader.sentenceLocatorJson(ref, quote))

/**
 * NavigationOptions for an annotation-panel tap. In continuous mode, [alignToTop] depends on
 * annotation type:
 *
 *  - **Bookmarks** → `alignToTop = true`. A page-level bookmark marks "I was here" — landing
 *    the saved position at the viewport TOP places the reader at the start of what they were
 *    reading, with the already-read content scrolled off above. Landing at the midpoint (the
 *    prior behaviour) placed the bookmark in the middle of the viewport, which readers found
 *    confusing.
 *  - **Highlights / notes** → `alignToTop = false`. A text-anchored annotation is context-
 *    dependent; centring on the mark preserves reading context above the anchor.
 *
 * The previous unified midpoint policy existed because landing bookmarks at the top produced a
 * ribbon-vs-landing offset — the `isCurrentPageBookmarked` indicator's stored midpoint
 * progression didn't match the arrival scrollY. Issue #399's live viewport-fraction eps closes
 * that gap: on `alignToTop=true` the arrival midpoint can drift up to one full
 * `viewportFraction` from the saved midpoint (the saved anchor could sit anywhere in the saved
 * viewport, top edge to bottom edge). Continuous eps is widened to full `viewportFraction` for
 * exactly this reason (see `BookmarksController.bookmarkEpsFor`), so the boundary-inclusive
 * `<= eps` check keeps the indicator lit on arrival regardless of where in the saved viewport
 * the anchor sat.
 */
internal fun annotationNavigationOptions(
    isBookmark: Boolean,
    annotationId: String? = null,
): NavigationOptions =
    NavigationOptions(
        landAtStartWhenNoTarget = false,
        snapProgressionToNearestColumn = isBookmark,
        alignToTop = isBookmark,
        // Bookmarks have no note-glyph decoration in the WebView ("annotation-notes" group).
        // Passing focusAnnotationId for a bookmark makes the rAF tracker wait 600 frames (~10s)
        // for a decoration that never arrives, overriding page turns the whole time.
        focusAnnotationId = annotationId.takeIf { !isBookmark },
    )

@OptIn(ExperimentalReadiumApi::class)
@Composable
private fun EpubNavigatorView(
    state: ReaderState.Ready,
    formattingPrefs: FormattingPreferences,
    railSegments: List<RailSegment>,
    spinePositions: Pair<List<String>, List<Int>>,
    formattingPrefsProvider: () -> FormattingPreferences,
    onPositionChanged: (Locator) -> Unit,
    onViewportFractionMeasured: (href: String, fraction: Double) -> Unit,
    onNavigationEvents: Flow<Link>,
    serverLocatorEvents: Flow<Locator>,
    searchNavigationEvents: Flow<LocatorJson>,
    annotationNavigationEvents: Flow<AnnotationSession.AnnotationNavigationEvent>,
    searchResults: List<NavigatorSearchMatch>,
    currentSearchIndex: Int,
    bindSearch: (EpubNavigatorInterface) -> Unit,
    volumeNavEvents: Flow<VolumeNavEvent>,
    onTap: () -> Unit,
    onUserInteracted: () -> Unit,
    onSelectionEnded: () -> Unit,
    onSelectionActiveChanged: (Boolean) -> Unit,
    latestLocator: () -> Locator?,
    onFootnoteTapped: (content: FootnoteContent) -> Unit,
    returnNavEvents: Flow<Locator>,
    onCaptureReturnTarget: (Locator) -> Unit,
    onFollowInternalLink: (Link, Locator) -> Unit,
    activeFragmentRef: String?,
    sentenceQuotes: Map<String, SentenceQuote>,
    sentenceChapters: Map<String, String>,
    narrationProgress: Flow<PlayerCoordinator.NarrationProgress?>,
    pageTopProbeRequests: Flow<String>,
    onPageTopResolved: (href: String, fragmentId: String?) -> Unit,
    onPlayFromHere: (fragmentRef: String) -> Unit,
    onEnsureSentenceQuotesReady: suspend () -> Unit,
    readaloudAvailable: Boolean,
    readaloudReservePx: Int = 0,
    readaloudHighlightColor: HighlightColor,
    annotationsAvailable: Boolean,
    annotations: List<com.riffle.core.models.Annotation>,
    highlightRenders: List<HighlightRender>,
    onHighlight: (Locator, androidx.compose.ui.unit.IntRect) -> Unit,
    highlightToEdit: HighlightEditTarget?,
    noteEditorTarget: HighlightEditTarget?,
    onOpenHighlightActions: (String, androidx.compose.ui.unit.IntRect) -> Unit,
    onOpenNoteReader: (String, androidx.compose.ui.unit.IntRect) -> Unit,
    onDismissHighlightActions: () -> Unit,
    onOpenNoteEditor: (String, androidx.compose.ui.unit.IntRect) -> Unit,
    onCommitNoteEdit: (String, String?) -> Unit,
    onCancelNoteEdit: () -> Unit,
    onRecolorHighlight: (String, HighlightColor) -> Unit,
    /** ADR 0056 §4: `∅` swatch — remove the highlight color while preserving layered emphasis. */
    onRemoveHighlightColor: (String) -> Unit = {},
    onDeleteHighlight: (String) -> Unit,
    onUpdateHighlightNote: (String, String?) -> Unit,
    /** ADR 0056: toggle a single emphasis style (bold/italic/underline/strike) over a highlight's range. */
    onToggleEmphasis: (String, com.riffle.core.models.EmphasisStyle) -> Unit = { _, _ -> },
    /** ADR 0056: live pool of emphasis rows for the current book, used to derive the popup's
     *  chip active-state. Kept separate from `annotations` so the review-surface panel stays
     *  piggyback-clean (see AnnotationSession). */
    emphasisPool: List<com.riffle.core.models.Annotation> = emptyList(),
    /** ADR 0056 §4: per-book last-used emphasis set, used to preview chip pre-selection while
     *  the sheet is open on a pending draft. */
    lastUsedEmphasisStyles: Set<com.riffle.core.models.EmphasisStyle> = emptySet(),
    /** ADR 0056 §4: per-book last-used highlight colour; used to pre-select the swatch in the popup
     *  when the sheet is open on a pending draft. [draftColorCleared] overrides it with ∅ only when
     *  the user has explicitly cleared the current draft's colour. */
    lastUsedHighlightColor: HighlightColor = HighlightColor.DEFAULT,
    draftColorCleared: Boolean = false,
    /** ADR 0056 §4: the in-flight draft, if any. Threaded down so the DOM emphasis injector
     *  can preview bold/italic on the pending selection BEFORE commit (chip pre-selected
     *  from the per-book preset must visually match the text). */
    draftAnnotation: AnnotationSession.DraftAnnotation? = null,
    highlightDomPatches: Flow<com.riffle.feature.reader.highlights.HighlightsDomPatch>,
    showOpenInBook: Boolean = false,
    onOpenInBook: (String) -> Unit = {},
    autoScrollDeltas: Flow<Int>,
    onReachedEndOfBook: () -> Unit,
    onAutoScrollPause: (com.riffle.core.domain.autoscroll.PauseCause) -> Unit,
    onAutoScrollResume: () -> Unit,
    onFigureTap: (payload: String) -> Unit,
    onFigureLongPress: (FigureLongPressPayload, androidx.compose.ui.unit.IntRect) -> Unit,
    // Called once per chapter install with the source book's computed `document.body`
    // font-family (issue #484). Routed from the JS tracker via both the paginated
    // RiffleSelBridge and the continuous ChapterWebView probe.
    onBookBodyFontFamily: (String) -> Unit,
    dispatchers: com.riffle.core.domain.DispatcherProvider,
    logger: com.riffle.core.logging.Logger,
    // Cadence per-chapter hook (issue #403). Non-null in the outer caller when Cadence is enabled;
    // installed on the ContinuousReaderView when it materialises so every chapter entering the
    // sliding window fires DOM tokenisation. The lambda is invoked with the loaded WebView and is
    // expected to run [CadenceDomScript.tokeniseChapterJs] via wv.evaluateJavascript.
    onCadenceInstallChapterHook: ((com.riffle.app.feature.reader.ChapterWebViewLike) -> Unit)? = null,
    // Cadence chapter-exhausted stream — the outer VM emits when the current chapter's ticker
    // drains; we page forward through the active presenter so all three orientations get the
    // same acceptance-line semantics.
    cadenceEndOfChapterEvents: Flow<Unit> = kotlinx.coroutines.flow.emptyFlow(),
    // Cadence paginated/vertical (Readium) hand-offs — parallel to the Continuous hook. Wired
    // only when the outer caller has Cadence enabled; the paginationListener invokes the
    // tokenise result callback and the platform-supported gate.
    publicationLanguageTag: String? = null,
    onLookupWord: ((word: String, languageTag: String) -> Unit)? = null,
    onCadenceChapterTokenised: ((Map<String, SentenceQuote>, Map<String, String>) -> Unit)? = null,
    onCadencePlatformSupportedChanged: ((Boolean) -> Unit)? = null,
    // Cadence page-top probe — mirrors Readaloud's [pageTopProbeRequests]/[onPageTopResolved]
    // pair (issue #403 spec: "start from the sentence currently visible — same as Readaloud").
    cadencePageTopProbeRequests: Flow<String> = kotlinx.coroutines.flow.emptyFlow(),
    onCadencePageTopResolved: (href: String, fragmentId: String?) -> Unit = { _, _ -> },
    /** True when the reader is showing the elided (Highlights-mode) synthesised publication. Used
     *  to raise the continuous-mode sliding-window `chaptersBehind` so tiny synthetic chapters
     *  don't trigger backward↔forward oscillation. Defaults to false so the full-book path keeps
     *  its memory-capped configuration. */
    isElidedContinuous: Boolean = false,
    onScrollStart: () -> Unit = {},
    /** Notified once per publication with the [RendererBridge] that was just created. Callers that
     *  need to capture the bridge for use outside this composable (e.g. the `CornerBookmarkIndicator`
     *  sibling in `EpubReaderScreen`) can stash it in a `mutableStateOf`. */
    onRendererBridgeCreated: (RendererBridge) -> Unit = {},
    currentLocatorHref: () -> String? = { null },
    onContinuousCacheSave: (heightPx: Int, xhtmlBytes: ByteArray?, blockOffsetsPx: List<Int>, blockPaths: List<String>, measuredWidthPx: Int) -> Unit = { _, _, _, _, _ -> },
    loadColdOpenCache: (chapterHref: String) -> CachedChapterEntry? = { null },
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val appName = androidx.compose.ui.res.stringResource(com.riffle.app.R.string.app_name)
    val fragmentActivity = context as? FragmentActivity ?: return
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val effectiveOrientation = formattingPrefs.effectiveOrientation(isLandscape)
    val isFixedLayout = state.publication.metadata.layout == Layout.FIXED
    val coroutineScope = rememberCoroutineScope()
    val continuousViewRef = remember { mutableStateOf<ContinuousReaderView?>(null) }
    val isContinuous = effectiveOrientation == ReaderOrientation.Continuous
    val fragmentRef = remember { mutableStateOf<EpubNavigatorFragment?>(null) }

    val chapterCacheLifecycle = LocalLifecycleOwner.current.lifecycle
    // rememberUpdatedState so the observer always reads the live isContinuous value even if
    // it changed since the DisposableEffect was first created (e.g. user switched mode in settings).
    val currentIsContinuousState = rememberUpdatedState(isContinuous)
    DisposableEffect(chapterCacheLifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && currentIsContinuousState.value) {
                val href = currentLocatorHref() ?: return@LifecycleEventObserver
                val height = continuousViewRef.value?.measuredHeightForHref(href)
                    ?: return@LifecycleEventObserver
                val bytes = continuousViewRef.value?.getServedHtmlBytesForHref(href)
                val offsets = continuousViewRef.value?.sliceOffsetsForHref(href)
                onContinuousCacheSave(
                    height, bytes,
                    offsets?.first ?: emptyList(),
                    offsets?.second ?: emptyList(),
                    offsets?.third ?: 0,
                )
            }
        }
        chapterCacheLifecycle.addObserver(observer)
        onDispose {
            chapterCacheLifecycle.removeObserver(observer)
            // Back-navigation save is handled in AndroidView.onRelease (below), where the view
            // is still alive. By the time this onDispose runs, continuousViewRef is already null.
        }
    }

    // Per-publication ReadiumPresenter (#300 step 2). Owns the seam between paginated/vertical
    // rendering and the rest of the reader. Step 2 routes decoration application through it; the
    // remaining concerns (typography, navigation, page-load + position events) cut over in later
    // steps. Continuous mode bypasses the presenter until step 5 introduces ContinuousPresenter.
    // MODE-FORK: Concrete presenter selection. Each adapter wraps a fundamentally different
    // renderer (Readium fragment vs custom NestedScrollView), so the two concrete handles are kept
    // for the few call sites that drive Readium-specific commands (fragment attach, navigateToLink,
    // updateLayoutContext). Mode-agnostic call sites use `readerPresenter` below.
    // Mutable holder for the current reserve so the bridge can read the live value (issue #331:
    // the bridge installs the readaloud-reserve capability on every page load and needs the
    // current value at install time).
    val currentReadaloudReservePxState = remember { mutableStateOf(readaloudReservePx) }
    currentReadaloudReservePxState.value = readaloudReservePx
    val rendererBridge: RendererBridge =
        remember(state.publication, coroutineScope) {
            // Shared across modes: the bridge short-circuits to a no-op when `fragmentProvider`
            // returns null (continuous mode keeps the fragment parked at height=0), so it is safe
            // to construct once per publication and not key on isContinuous.
            DefaultRendererBridge(
                fragmentProvider = { fragmentRef.value },
                readaloudReserveProvider = { currentReadaloudReservePxState.value },
            )
        }
    LaunchedEffect(rendererBridge) { onRendererBridgeCreated(rendererBridge) }
    val readiumPresenter: ReadiumPresenter? = remember(state.publication, isContinuous, coroutineScope) {
        if (isContinuous) null else ReadiumPresenter(coroutineScope, state.publication, rendererBridge, dispatchers.main)
    }
    val continuousPresenter: ContinuousPresenter? = remember(isContinuous) {
        if (isContinuous) ContinuousPresenter() else null
    }
    // Mode-agnostic seam handle: one of the two concrete presenters is non-null for any given mode.
    // Use this for any call that only depends on [ReaderPresenter]'s abstract surface. Use the
    // concrete refs only where the screen still drives Readium/continuous-specific commands.
    //
    // The `!!` is justified by construction: both `remember` blocks above key on the same
    // `isContinuous` and emit one non-null value (continuous when true, Readium when false). Any
    // future third mode must update this derivation to stay non-null — `requireNotNull` would
    // surface the regression as a clear message instead of a generic NPE.
    val readerPresenter: ReaderPresenter = requireNotNull(readiumPresenter ?: continuousPresenter) {
        "ReaderPresenter must be non-null: both concrete adapters were null for isContinuous=$isContinuous"
    }
    DisposableEffect(readiumPresenter, continuousPresenter) {
        onDispose {
            readiumPresenter?.detach()
            continuousPresenter?.detach()
        }
    }

    // The platform-neutral navigator seam (#1490): wraps the current ReaderPresenter + open
    // Publication so the shared SearchController runs its queries through EpubNavigatorInterface
    // (navigator-agnostic, the same path iOS's ReadiumSwiftNavigator drives). The Readium-decoration
    // and DOM-patch seams are wired for paginated/vertical (where the ReadiumPresenter owns them);
    // the continuous equivalents land when the host rewires onto the navigator (#1492).
    val epubNavigator: EpubNavigatorInterface = remember(state.publication, readerPresenter) {
        AndroidEpubNavigator(
            presenter = readerPresenter,
            publication = state.publication,
            scope = coroutineScope,
            dispatchers = dispatchers,
            applyReadiumDecorations = { decorations, group ->
                readiumPresenter?.applyDecorations(decorations, group)
            },
            runDomPatchJs = { script -> readiumPresenter?.evaluateJavascript(script) },
        )
    }
    LaunchedEffect(epubNavigator) { bindSearch(epubNavigator) }

    // The Readium fragment lives inside an AndroidView that stays mounted across every orientation
    // (the factory only runs once — see the "In Continuous mode the fragment is kept alive only to
    // maintain the HTTP server" comment around line 2014). So the factory's one-shot
    // `readiumPresenter?.attach(fragment)` only ever attaches the FIRST presenter — which is null
    // when the book opens in Continuous mode, and goes stale on any later isContinuous flip that
    // rebuilds the presenter. Re-attach here whenever a fresh presenter meets the existing
    // fragment, so decoration applies and currentLocator forwarding land on a live navigator.
    LaunchedEffect(readiumPresenter, fragmentRef.value) {
        val presenter = readiumPresenter ?: return@LaunchedEffect
        val fragment = fragmentRef.value ?: return@LaunchedEffect
        presenter.attach(fragment)
    }

    // Highlights mode (ADR 0048) live DOM patches — recolour / note edit / delete of a single
    // annotation is applied as a targeted `document.querySelector(...)` mutation on the reader's
    // WebView(s), so the Annotations View refreshes IN PLACE instead of transitioning through
    // Loading and rebuilding the whole Publication. Bytes for the affected chapter are rewritten
    // in the InMemoryContainer by the VM, so navigating chapter-back-and-forth still shows the
    // updated HTML. Dispatched via the presenter so continuous mode fans the patch out to every
    // loaded chapter WebView (in paginated/vertical the presenter delegates to the renderer
    // bridge). Routing through the bridge directly would silently drop the patch in continuous
    // because its fragment is parked at height=0 — issue: Annotations View live-update was dead
    // in continuous mode for recolour / note edit / delete.
    LaunchedEffect(readerPresenter, highlightDomPatches) {
        highlightDomPatches.collect { patch ->
            readerPresenter.applyHighlightDomPatch(patch)
        }
    }

    // Forward per-chapter viewport-fraction measurements from the active renderer into the VM's
    // `viewportFractionByHref` map. The VM applies a per-entry distinct-until-changed guard so
    // repeat values do not churn the bookmark combine (issue #399). The producers only emit on
    // measurement/reflow events, never on scroll.
    LaunchedEffect(readerPresenter) {
        readerPresenter.viewportFractionEvents.collect { (href, fraction) ->
            onViewportFractionMeasured(href, fraction)
        }
    }

    // MODE-FORK: Highlight rendering pipeline. ContinuousHighlightRenderer drives custom JS
    // injection per ChapterWebView; ReadiumHighlightRenderer drives DecorableNavigator on the
    // attached fragment. The two pipelines are inherently different — the seam HighlightRenderer
    // type already abstracts the call sites, this `remember` only picks which concrete instance.
    // ADR 0056: keep a live reference to the emphasis pool so the DOM-wrap injector reads the
    // latest set each apply. `remember` below captures at composition; without this indirection
    // the injector would always see the empty initial pool.
    val emphasisPoolState = androidx.compose.runtime.rememberUpdatedState(emphasisPool)
    // ADR 0056 §4: draft + last-used state feeding the DOM emphasis injector so a pending
    // (not-yet-committed) selection previews its bold/italic BEFORE the user picks a colour.
    val draftAnnotationState = androidx.compose.runtime.rememberUpdatedState(draftAnnotation)
    val lastUsedEmphasisStylesState = androidx.compose.runtime.rememberUpdatedState(lastUsedEmphasisStyles)
    val highlightRenderer: HighlightRenderer = remember(isContinuous, readiumPresenter) {
        if (isContinuous) {
            ContinuousHighlightRenderer(targetProvider = { continuousViewRef.value })
        } else {
            val presenter = readiumPresenter!! // by construction: non-null when !isContinuous
            ReadiumHighlightRenderer(
                applyDecorationsBlock = { decorations, group ->
                    presenter.applyDecorations(decorations, group)
                },
                fragmentLocator = ::fragmentLocator,
                evaluateJavascript = { script -> presenter.evaluateJavascript(script) },
                emphasisRangeProvider = {
                    // Filtered to only rows needing DOM mutation (bold/italic); underline/strike
                    // ride the overlay decoration path above.
                    val persisted = emphasisPoolState.value.mapNotNull { a ->
                        val styles = a.emphasisStyles ?: return@mapNotNull null
                        if (styles.none {
                                it == com.riffle.core.models.EmphasisStyle.BOLD ||
                                    it == com.riffle.core.models.EmphasisStyle.ITALIC
                            }) return@mapNotNull null
                        EmphasisDomInjector.EmphasisRange(
                            id = a.id,
                            textSnippet = a.textSnippet,
                            textBefore = a.textBefore,
                            styles = styles,
                        )
                    }
                    // ADR 0056 §4: preview the draft's chip pre-selection on the pending selection
                    // BEFORE commit. Without this, the sheet shows a bold chip pre-selected (from
                    // the per-book last-used preset) but the text on screen isn't bold — commit
                    // hasn't fired, so no emphasis row exists in the pool yet.
                    val draft = draftAnnotationState.value
                    val draftStyles = lastUsedEmphasisStylesState.value
                    val draftRange = if (draft != null && draftStyles.any {
                            it == com.riffle.core.models.EmphasisStyle.BOLD ||
                                it == com.riffle.core.models.EmphasisStyle.ITALIC
                        }) {
                        EmphasisDomInjector.EmphasisRange(
                            id = com.riffle.feature.reader.AnnotationSession.DRAFT_ANNOTATION_ID,
                            textSnippet = draft.textSnippet,
                            textBefore = draft.textBefore,
                            styles = draftStyles,
                        )
                    } else null
                    persisted + listOfNotNull(draftRange)
                },
            )
        }
    }

    // Owns the sentence-highlight + auto-follow LaunchedEffects (see [SentencePlaybackController.Attach]
    // below). Keyed on the three renderer/presenter refs so a mode flip (Paginated/Vertical ↔ Continuous)
    // recreates the controller — the passed lambdas capture the enclosing scope's `val`s at closure-
    // creation time (Kotlin closures capture by value, not by reference to the local variable slot), so
    // without these keys a mode flip would leave the controller invoking the pre-flip renderer while the
    // post-flip WebView surface gets nothing. This was the "highlight paints in previous mode only after
    // switching modes" regression from the ADR-0046 refactor.
    val sentencePlaybackController = remember(highlightRenderer, readerPresenter, readiumPresenter) {
        SentencePlaybackController(
            highlightRenderer = { highlightRenderer },
            readerPresenter = { readerPresenter },
            readiumPresenter = { readiumPresenter },
            fragmentLocator = ::fragmentLocator,
        )
    }

    val containerRef = remember { mutableStateOf<ScrollBoundaryNavigationContainer?>(null) }
    // Caches the most-recent text-selection bounding rect in CSS viewport px, populated by
    // RiffleSelBridge on every selectionchange — before the floating action-mode toolbar fires.
    // Written on the JS background thread; read on the main thread in onGetContentRect.
    val pagedSelectionRectCss = remember { AtomicReference<android.graphics.RectF?>(null) }
    // Set by the touchstart snapshot in SELECTION_SPAN_TRACKER_JS: true if a non-collapsed text
    // selection was live at the start of the current touch. Read in the InputListener.onTap
    // handler so a tap that only dismisses the text-selection popup does not also toggle
    // immersive mode. Written on the JS background thread; consumed on the main thread.
    val pagedSelectionActiveAtDown = remember { AtomicBoolean(false) }
    val pagedSelectionRectBridge = remember {
        RiffleSelectionRectBridge(
            store = pagedSelectionRectCss,
            activeAtDown = pagedSelectionActiveAtDown,
            // Feeds the source book's computed body font to the VM once per chapter install
            // (issue #484). VM caches it as the elided-view fallback and backfills every legacy
            // null-font row on this book so old annotations render in the origin's face.
            onBodyFont = onBookBodyFontFamily,
        )
    }
    // Tracks whether Readium is currently in vertical-scroll mode (scroll=true). Read from the
    // startActionModeForChild wrapper to route the selection popup differently — the JS-captured
    // CSS rect is viewport-relative and works cleanly for paginated columns, but in scroll mode the
    // WebView scrolls internally and the CSS coordinates get mis-mapped by the floating toolbar
    // framework (popup lands below the visible display frame). In scroll mode we bypass the CSS
    // rect and let Readium's native ActionMode callback populate outRect, then only clamp its
    // bottom into the visible band.
    val readiumIsScrollMode = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    // The last onGetContentRect output converted to window/screen coordinates. Stored so the
    // annotation popup can use the same correctly-positioned rect as the action-mode toolbar
    // — the two coordinate paths (paginated: CSS rect × DPR; vertical: Readium's native scroll-
    // aware callback) are already applied by the interceptor and produce a correct screen rect.
    // Written on the main thread inside onGetContentRect; read on the main thread in the action
    // item coroutine.
    val lastActionModeWindowRect = remember { AtomicReference<IntRect?>(null) }
    // Covers the reader with a plain page-coloured screen while a cross-resource jump (TOC/search)
    // loads the new chapter. Readium briefly paints the new resource's opener (a figure/graphic) or
    // a white blank before scrolling to the target, and the column-snap nudges the page a beat after;
    // masking the transition hides all of that so the jump looks instantaneous.
    var navigating by remember { mutableStateOf(false) }
    // Non-State holder for current href — written by the locator coroutine, read inside
    // navigation callbacks. Using a plain array avoids triggering recomposition on scroll.
    val currentHrefHolder = remember { arrayOf<String?>(null) }
    // Tracks the isDoublePage value the current fragment was created with; null = no fragment.
    // Plain array (not MutableState) to avoid triggering recomposition.
    val fragmentDoublePageHolder = remember { arrayOf<Boolean?>(null) }
    // Tracks the viewport (alignedWidthDp, maxHeightDp) the current fragment was created with.
    // When either changes at runtime (e.g. cover-screen aspect-ratio button) the fragment must be
    // recreated so Readium re-computes its column layout for the new viewport size.
    val fragmentViewportHolder = remember { arrayOf<Pair<Float, Float>?>(null) }
    val currentFormattingPrefs by rememberUpdatedState(formattingPrefs)

    // rememberUpdatedState ensures the listener always calls the latest onTap lambda
    // without needing to be re-created when onTap changes.
    val currentOnTap by rememberUpdatedState(onTap)
    val currentOnSelectionEnded by rememberUpdatedState(onSelectionEnded)
    val currentOnSelectionActiveChanged by rememberUpdatedState(onSelectionActiveChanged)
    val currentOnFootnoteTapped by rememberUpdatedState(onFootnoteTapped)
    val currentLatestLocator by rememberUpdatedState(latestLocator)
    val currentOnCaptureReturnTarget by rememberUpdatedState(onCaptureReturnTarget)
    val currentOnFollowInternalLink by rememberUpdatedState(onFollowInternalLink)
    val currentOnPlayFromHere by rememberUpdatedState(onPlayFromHere)
    val currentEnsureSentenceQuotesReady by rememberUpdatedState(onEnsureSentenceQuotesReady)
    val currentSentenceQuotes by rememberUpdatedState(sentenceQuotes)
    val currentSentenceChapters by rememberUpdatedState(sentenceChapters)
    val currentOnHighlight by rememberUpdatedState(onHighlight)
    val currentOnOpenHighlightActions by rememberUpdatedState(onOpenHighlightActions)
    val currentOnOpenNoteReader by rememberUpdatedState(onOpenNoteReader)
    val currentOnUpdateHighlightNote by rememberUpdatedState(onUpdateHighlightNote)
    val currentAnnotationsAvailable by rememberUpdatedState(annotationsAvailable)
    val currentReadaloudAvailable by rememberUpdatedState(readaloudAvailable)
    val currentOnLookupWord by rememberUpdatedState(onLookupWord)
    val labelAnnotate = androidx.compose.ui.res.stringResource(com.riffle.app.R.string.ui_annotate)
    val labelSearch = androidx.compose.ui.res.stringResource(com.riffle.app.R.string.ui_search)
    val labelPlay = androidx.compose.ui.res.stringResource(com.riffle.app.R.string.ui_play)
    val labelShare = androidx.compose.ui.res.stringResource(com.riffle.app.R.string.ui_share)
    val labelLookUp = androidx.compose.ui.res.stringResource(com.riffle.app.R.string.ui_look_up)
    val currentLabelAnnotate by rememberUpdatedState(labelAnnotate)
    val currentLabelSearch by rememberUpdatedState(labelSearch)
    val currentLabelPlay by rememberUpdatedState(labelPlay)
    val currentLabelShare by rememberUpdatedState(labelShare)
    val currentLabelLookUp by rememberUpdatedState(labelLookUp)
    // Latest readaloud bottom reserve, read inside the (remembered-once) pagination listener so each
    // freshly loaded page re-applies the current value.
    val currentPublication by rememberUpdatedState(state.publication)
    // rememberUpdatedState: spinePositions arrives asynchronously (Readium computes positions
    // after publication load). The AndroidView factory captures this reference so the continuous
    // onPositionChanged lambda always reads the latest pair when building the locator.
    val currentSpinePositions by rememberUpdatedState(spinePositions)
    // rememberUpdatedState: readiumPresenter is null when the book opens in Continuous mode and
    // becomes non-null after an isContinuous flip. The onNavigationEvents collector is NOT keyed
    // on readiumPresenter, so its closure would capture the null from launch time and silently
    // drop paginated TOC navigation after a continuous→paginated mode switch.
    val currentReadiumPresenter by rememberUpdatedState(readiumPresenter)
    // Tracks popup visibility for tap-listener guards. Reading .value inside any remembered
    // lambda gives the snapshot value from the last committed composition — stable across a
    // single event dispatch cycle, so a dismiss tap that also fires onTap still sees the popup
    // as visible and the guard fires before onTap can toggle immersive mode.
    val currentHighlightPopupVisible = rememberUpdatedState(highlightToEdit != null)

    // Coordinator created once; lambdas close over rememberUpdatedState delegates so each
    // invocation always reads the latest value, not the value at remember time.
    val coordinator = remember(state.publication) {
        ContinuousReaderCoordinator(
            publication = state.publication,
            spinePositionsProvider = { currentSpinePositions },
            latestLocator = { currentLatestLocator() },
            sentenceQuotesProvider = { currentSentenceQuotes },
            sentenceChaptersProvider = { currentSentenceChapters },
            coroutineScope = coroutineScope,
            ensureSentenceQuotesReady = { currentEnsureSentenceQuotesReady() },
            navigation = object : ContinuousNavigationSink {
                override fun onTap() {
                    if (currentHighlightPopupVisible.value) return
                    currentOnTap()
                }
                override fun onLocator(locator: Locator) = onPositionChanged(locator)
            },
            links = object : ContinuousLinkSink {
                override fun onFollowInternalLink(link: Link, origin: Locator) =
                    currentOnFollowInternalLink(link, origin)
                override fun onExternalLink(url: String) {
                    runCatching {
                        fragmentActivity.startActivity(
                            android.content.Intent(
                                android.content.Intent.ACTION_VIEW,
                                android.net.Uri.parse(url),
                            ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                }
                override fun onFootnote(content: FootnoteContent) = currentOnFootnoteTapped(content)
                override fun captureReturnAnchor(origin: Locator) = currentOnCaptureReturnTarget(origin)
            },
            annotations = object : ContinuousAnnotationSink {
                override fun onAnnotationTap(id: String, rect: IntRect) =
                    currentOnOpenHighlightActions(id, rect)
                override fun onAnnotationNoteTap(id: String, rect: IntRect) =
                    currentOnOpenNoteReader(id, rect)
                override fun onHighlight(locator: Locator, rect: IntRect) =
                    currentOnHighlight(locator, rect)
                override fun onPlayFromHere(fragmentRef: String) =
                    currentOnPlayFromHere(fragmentRef)
            },
        )
    }

    // The text-selection action bar is fully owned by this callback (Readium 3.0.0's
    // selectionActionModeCallback is the only supported hook, and it replaces the WebView's default
    // menu). So besides our "Play from here" item we must re-add the standard Copy / Search / Share
    // actions the user expects, driven off the current selection's text.
    //
    // "Play from here": on click we read currentSelection() and derive a SMIL fragment ref. A
    // free-text selection rarely lands exactly on a SMIL <par> boundary, so we pass the selection's
    // first fragment id (locations.fragments) when present, else the bare href; the player resolves
    // the nearest narrated clip at/after that position (never restarting the book). Gated on
    // readaloudAvailable so it only shows where the toolbar readaloud control is enabled — i.e. a
    // Storyteller book or a matched-ABS book with a downloaded bundle, never a plain EPUB.
    val playFromHereMenuId = remember { View.generateViewId() }
    val highlightMenuId = remember { View.generateViewId() }
    val copyMenuId = remember { View.generateViewId() }
    val searchMenuId = remember { View.generateViewId() }
    val shareMenuId = remember { View.generateViewId() }
    val lookupMenuId = remember { View.generateViewId() }
    val playFromHereActionMode = remember {
        // See [SelectionHandoffLatch]. Latched by the highlightMenuId branch and cleared by the
        // coroutine's `finally`, this bridges the frame-scale gap between mode.finish() (which
        // synchronously fires onDestroyActionMode and would otherwise resume Auto-Scroll) and
        // `highlightToEdit` becoming non-null (which re-latches the LaunchedEffect's pause).
        val handoff = SelectionHandoffLatch()
        object : android.view.ActionMode.Callback {
            override fun onCreateActionMode(mode: android.view.ActionMode, menu: android.view.Menu): Boolean {
                // Selection begins here in paged/vertical mode: pause Auto-Scroll / Cadence so the
                // selection handles are visible while the user drags them. Paired with the
                // onDestroyActionMode → onSelectionActiveChanged(false) below. Continuous mode has
                // its own selection-active plumbing on ContinuousReaderView.
                currentOnSelectionActiveChanged(true)
                handoff.reset()
                menu.add(0, copyMenuId, 0, android.R.string.copy)
                if (currentAnnotationsAvailable) {
                    menu.add(0, highlightMenuId, 1, currentLabelAnnotate)
                        .setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_ALWAYS)
                }
                if (currentReadaloudAvailable) {
                    menu.add(0, playFromHereMenuId, 2, currentLabelPlay)
                        .setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_ALWAYS)
                }
                menu.add(0, searchMenuId, 3, currentLabelSearch)
                menu.add(0, shareMenuId, 4, currentLabelShare)
                if (publicationLanguageTag != null && currentOnLookupWord != null) {
                    menu.add(0, lookupMenuId, 5, currentLabelLookUp)
                        .setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_ALWAYS)
                }
                return true
            }

            override fun onPrepareActionMode(mode: android.view.ActionMode, menu: android.view.Menu) = false

            /** Runs [block] with the current selection's plain text, then clears the selection. */
            private fun withSelectionText(block: (String) -> Unit) {
                val selectable = fragmentRef.value as? org.readium.r2.navigator.SelectableNavigator ?: return
                coroutineScope.launch {
                    val selection = selectable.currentSelection() ?: return@launch
                    selection.locator.text.highlight?.takeIf { it.isNotBlank() }?.let(block)
                    selectable.clearSelection()
                }
            }

            override fun onActionItemClicked(mode: android.view.ActionMode, item: android.view.MenuItem): Boolean {
                when (item.itemId) {
                    copyMenuId -> withSelectionText { text ->
                        val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        clipboard.setPrimaryClip(android.content.ClipData.newPlainText(appName, text))
                    }
                    searchMenuId -> withSelectionText { text ->
                        val intent = android.content.Intent(android.content.Intent.ACTION_WEB_SEARCH)
                            .putExtra(android.app.SearchManager.QUERY, text)
                        if (intent.resolveActivity(context.packageManager) != null) context.startActivity(intent)
                    }
                    shareMenuId -> withSelectionText { text ->
                        val send = android.content.Intent(android.content.Intent.ACTION_SEND)
                            .setType("text/plain")
                            .putExtra(android.content.Intent.EXTRA_TEXT, text)
                        context.startActivity(android.content.Intent.createChooser(send, null))
                    }
                    lookupMenuId -> withSelectionText { text ->
                        publicationLanguageTag?.let { lang -> currentOnLookupWord?.invoke(text, lang) }
                    }
                    highlightMenuId -> {
                        val selectable = fragmentRef.value as? org.readium.r2.navigator.SelectableNavigator
                            ?: return false
                        val container = containerRef.value ?: return false
                        // Suppress the synchronous selection-active clear in onDestroyActionMode
                        // below; defer it to the coroutine's `finally` so `highlightToEdit` has a
                        // chance to become non-null (which re-latches the pause via
                        // [LaunchedEffect]) before selection-active flips off.
                        handoff.beginHighlightHandoff()
                        coroutineScope.launch {
                            try {
                                val selection = selectable.currentSelection() ?: return@launch
                                // Prefer the action-mode toolbar's screen rect: it was already
                                // computed via the correct path (CSS × DPR for paginated, Readium's
                                // native scroll-aware callback for vertical), so it is correct in
                                // both modes. selection.rect.toWindowIntRect() is document-relative
                                // in vertical/scroll mode (WebView native scroll is not reflected in
                                // getBoundingClientRect), placing the popup at the screen bottom.
                                val loc = IntArray(2)
                                container.getLocationOnScreen(loc)
                                val rect = resolveReadiumAnnotationAnchorRect(
                                    lastActionModeWindowRect.get(),
                                    selection.rect,
                                    loc[0], loc[1],
                                ) ?: run { selectable.clearSelection(); return@launch }
                                currentOnHighlight(selection.locator, rect)
                                selectable.clearSelection()
                            } finally {
                                // Runs on all exits — success, early-out on null selection/rect,
                                // and cancellation. If `currentOnHighlight` populated
                                // `highlightToEdit`, the LaunchedEffect stays paused; if not (the
                                // early-out paths), the pause resumes here as intended.
                                handoff.endHighlightHandoff()
                                currentOnSelectionActiveChanged(false)
                            }
                        }
                    }
                    playFromHereMenuId -> {
                        val selectable = fragmentRef.value as? org.readium.r2.navigator.SelectableNavigator
                            ?: return false
                        val nav = fragmentRef.value
                        coroutineScope.launch {
                            val selection = selectable.currentSelection() ?: return@launch
                            val loc = selection.locator
                            // Wait for the sentence-quote map to be built off the SMIL sidecar/bundle.
                            // Without this, a first-play tap resolves against an empty quote map, `byText`
                            // falls to null, and the Readium fallback anchor (e.g. `#d1e770`) reaches
                            // ReadaloudTrack.resolveStartClip — which drops to the first clip of the
                            // chapter, restarting playback. ensureSentenceQuotesReady() is a no-op once
                            // the build has run.
                            currentEnsureSentenceQuotesReady()
                            // We need the narrated-sentence span id (<span id="cNNN-sM">) the SMIL clips key
                            // on; Readium's selection locator carries only text + rect (no fragment id), so
                            // without that id the player can't map the selection to a clip and restarts the
                            // chapter from its first clip.
                            //
                            // Preferred path — resolveSelectionSentenceJs: resolve the span id by POSITION
                            // from the captured locator's text context. This survives Readium stripping the
                            // sentence spans from the served HTML (the common case — the ABS EPUB; see
                            // ReadaloudTextQuotes) because it locates the selection within the rendered prose
                            // by text offset rather than reading a DOM id that isn't there. Needs the
                            // sentence-text map, which is built off-thread after the track loads.
                            //
                            // Fallback — window.__riffleSelSpan: the selectionchange tracker
                            // (SELECTION_SPAN_TRACKER_JS) stashes the enclosing span id, which only exists on
                            // pages whose spans survived (pure-Storyteller rendering) or before the quotes
                            // map is ready. Empty → falls back to the locator fragment, then the bare href
                            // (chapter start).
                            val sentences = scopeSentencesToChapter(
                                currentSentenceQuotes, currentSentenceChapters, loc.href.toString(),
                            )
                            val byText = if (sentences.isNotEmpty() && nav != null) {
                                rendererBridge.resolveSelectionSentence(sentences)
                            } else {
                                null
                            }
                            val spanId = byText
                                ?: nav?.let { rendererBridge.readSelectionSpanId() }
                            val fragId = spanId ?: loc.locations.fragments.firstOrNull()
                            val ref = if (fragId != null) "${loc.href}#$fragId" else loc.href.toString()
                            currentOnPlayFromHere(ref)
                            selectable.clearSelection()
                        }
                    }
                    else -> return false
                }
                mode.finish()
                return true
            }

            override fun onDestroyActionMode(mode: android.view.ActionMode) {
                // See the onSelectionEnded doc on ContinuousReaderView: after ActionMode dismissal
                // the OS leaves the system bars in a transparent-overlay state that the topInset
                // watcher can't see. Force-re-hide restores true immersive.
                currentOnSelectionEnded()
                // Skip the selection-active clear when a highlight is in flight — the
                // highlightMenuId coroutine's `finally` owns it. See [SelectionHandoffLatch].
                if (handoff.shouldClearOnDestroy()) currentOnSelectionActiveChanged(false)
            }
        }
    }
    // ConcurrentHashMap: writes happen on Dispatchers.IO from the locator
    // coroutine; reads happen on the JS binder thread inside resolveAnchorTap.
    val footnoteDocCache = remember { ConcurrentHashMap<String, Document>() }
    val currentReaderPresenter = rememberUpdatedState(readerPresenter)
    val currentEffectiveOrientation = rememberUpdatedState(effectiveOrientation)
    val tapListener = remember {
        object : InputListener {
            override fun onTap(event: TapEvent): Boolean {
                if (consumeSelectionSuppressedTap(pagedSelectionActiveAtDown)) return false
                if (currentHighlightPopupVisible.value) return false
                if (currentEffectiveOrientation.value == ReaderOrientation.Horizontal) {
                    val container = containerRef.value
                    if (container != null) {
                        val dir = pageEdgeTapDirection(
                            x = event.point.x,
                            y = event.point.y,
                            viewWidth = container.width,
                            viewHeight = container.height,
                        )
                        if (dir != null) {
                            coroutineScope.launch { currentReaderPresenter.value.pageBy(dir) }
                            return true
                        }
                    }
                }
                currentOnTap()
                return false
            }
        }
    }
    val fragmentListener = remember {
        object : EpubNavigatorFragment.Listener {
            // Kept as a safety net for EPUBs where Readium's own footnote
            // detection succeeds; the primary path is the JS bridge below,
            // because Readium 3.0.0's selector breaks on dotted IDs.
            override fun shouldFollowInternalLink(
                link: Link,
                context: HyperlinkNavigator.LinkContext?,
            ): Boolean {
                if (context is HyperlinkNavigator.FootnoteContext) {
                    val content = FootnoteResolver.footnoteContent(context.noteContent) ?: return true
                    currentOnFootnoteTapped(content)
                    return false
                }
                // A non-footnote internal link (a cross-resource cross-reference — same-document anchors
                // are intercepted earlier by the JS bridge). Drive the navigation ourselves so we can
                // remember the origin and offer a return; defer to Readium only if we don't yet know
                // where we are. It always lands in another resource, so it's never a same-page jump.
                val origin = currentLatestLocator() ?: return true
                currentOnFollowInternalLink(link, origin)
                return false
            }

            override fun onExternalLinkActivated(url: AbsoluteUrl) {
                // Highlights-mode accent-bar tap: the synthesised HTML's tap span navigates to a
                // riffle:// URL (see HighlightsPublicationFactory), which Readium classifies as
                // external (non-http). Convert the URL's CSS-px rect to a window IntRect anchored
                // on the reader container so [HighlightActionsPopup] positions next to the tap
                // instead of the top-left of the screen (the empty-rect fallback).
                val parts = com.riffle.feature.reader.highlights.parseAnnotationTapUrlParts(
                    url.toString(),
                ) ?: return
                val container = containerRef.value
                val rect = if (parts.hasRect() && container != null) {
                    val loc = IntArray(2)
                    container.getLocationOnScreen(loc)
                    val dpr = container.resources.displayMetrics.density
                    androidx.compose.ui.unit.IntRect(
                        left = loc[0] + (parts.cssLeft!! * dpr).toInt(),
                        top = loc[1] + (parts.cssTop!! * dpr).toInt(),
                        right = loc[0] + (parts.cssRight!! * dpr).toInt(),
                        bottom = loc[1] + (parts.cssBottom!! * dpr).toInt(),
                    )
                } else {
                    androidx.compose.ui.unit.IntRect.Zero
                }
                currentOnOpenHighlightActions(parts.annotationId, rect)
            }
        }
    }

    // Bumps whenever a formatting change (font/margin/spacing/orientation) reflows the layout so the
    // decoration effects and the auto-follow probe below re-apply / re-centre onto the new pagination
    // (see rememberReflowReapplyGeneration). Also keyed on the readaloud reserve so opening or
    // closing the player (which repaginates columns) triggers a decoration re-apply.
    val reflowGeneration = rememberReflowReapplyGeneration(formattingPrefs.withoutPaceSettings() to readaloudReservePx)

    // Bumps every time a page finishes loading. This is the precise "the layout is now settled" signal
    // that reflowGeneration's timer heuristic only approximates — and the only one available after a
    // device rotation, which recreates the Activity (no android:configChanges) and therefore the whole
    // Compose tree: reflowGeneration resets to 0 and its first-composition skip means it never bumps,
    // and the freshly-created fragment applies its initial decorations *before* onPageLoaded fires
    // (proven on device), positioning them against an unsettled layout. The decoration effects key on
    // this so they re-apply once the page has actually loaded. Page turns during normal reading also
    // bump it; the re-applies are idempotent (same decoration id + locator), so that's harmless.
    val pageLoadGeneration = remember { mutableStateOf(0) }

    // Bumps whenever the reader's NavBackStackEntry transitions back to RESUMED — i.e. the user
    // returns from another destination (e.g. Settings reached via the nav drawer). A colour-change
    // made while the reader was in the back stack fires the sentence-highlight LaunchedEffect, but
    // the Readium WebView may be suspended at that moment, causing the decoration call to be
    // silently dropped. Re-keying on this counter ensures the decoration is re-applied the moment
    // the reader is active again, regardless of whether any other key has since changed.
    val resumeGeneration = remember { mutableStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) resumeGeneration.value += 1
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Injects, into each newly loaded reflowable page: the ClientRect.toJSON polyfill (see
    // RECT_TO_JSON_POLYFILL_JS), the selection-span tracker (SELECTION_SPAN_TRACKER_JS), the targeted
    // typography overrides (see TypographyOverride.kt), and the footnote-anchor install script. All are
    // idempotent (typography deduplicates by <style> tag, footnote by window.__riffleFootnoteInstalled,
    // tracker by window.__riffleSelTrackerInstalled, the polyfill by a typeof guard), so repeated
    // firings during reflow are harmless.
    val paginationListener = remember {
        object : EpubNavigatorFragment.PaginationListener {
            override fun onPageLoaded() {
                val fragment = fragmentRef.value ?: return
                coroutineScope.launch {
                    // A backward cross-resource page turn (swipe-back at a chapter start) is handled by
                    // Readium itself in paginated mode — our nav handlers never see it — and Readium
                    // positions the previous resource at its END. Capture that BEFORE the typography
                    // injection below reflows (widens) the page; the end re-snap then tracks the reflow so
                    // the page can't be stranded several columns short of the true end (the "previous
                    // chapter overshoots 4-5 pages back" bug). A forward turn lands at column 0 and a TOC
                    // jump at the chapter top, so neither reports landedAtEnd.
                    //
                    // onPageLoaded fires for offscreen-preloaded resources too, and evaluateJavascript
                    // binds to whatever resource is current at call time — so capture the resource we
                    // measure here and only re-snap below if it is still current, otherwise a swipe during
                    // the awaited injections could end-snap a DIFFERENT chapter (a forward overshoot).
                    val hrefAtLoad = currentHrefHolder[0]
                    val landedAtEnd = rendererBridge.landedAtEnd()
                    // Install every paged/vertical-mode JS capability in dependency order — rect
                    // polyfill, selection tracker, typography, footnote bridge, readaloud reserve,
                    // settle backstop — through the renderer bridge (#331). The capability list is
                    // declared once in DefaultRendererBridge; adding a new one is a registration,
                    // not another evaluateJavascript() at this call site.
                    //
                    // MUST run before bumping [pageLoadGeneration]: the polyfills that ship with the
                    // rect capability (ChildNode.append, Object.entries, ResizeObserver) are the only
                    // reason Readium's `registerDecorationTemplates` doesn't throw on the old-Chromium
                    // WebViews. The annotation re-apply LaunchedEffect keys on pageLoadGeneration; if
                    // we bump before installing polyfills, the re-apply's evaluateJavascript queues
                    // BEFORE ours and Readium's template registration runs against a still-broken
                    // engine — decorations register into an internal map but never emit CSS or DOM.
                    rendererBridge.installPageCapabilities()
                    pageLoadGeneration.value += 1
                    // Cadence per-chapter DOM tokenisation for paginated / vertical (issue #403).
                    // Runs feature-detect + tokenise via the RendererBridge — the two typed
                    // methods forward through the fragment's evaluateJavascript, which is the
                    // only channel the reader is allowed to talk to Readium's WebView with.
                    // The result JSON is parsed by CadenceInjector and handed back to the VM.
                    //
                    // Gate on the paginated-specific tokenised callback (NOT on the Continuous
                    // hook: that's null in paginated/vertical, so the earlier gate silently
                    // suppressed every tokenisation call in these two orientations — the highlight
                    // never appeared because DomSentenceSource stayed empty).
                    if (onCadenceChapterTokenised != null) {
                        android.util.Log.d(com.riffle.core.logging.LogChannel.Cadence.tag, "paginated onPageLoaded: probing Intl.Segmenter")
                        val supportedRaw = rendererBridge.evaluateCadenceFeatureDetect()
                        // Match Readium's own probe idiom: trim JSON quotes too, in case the WebView
                        // wraps the boolean return in an extra string literal.
                        val normalized = supportedRaw?.trim()?.trim('"')
                        val explicitlyTrue = normalized == "true"
                        val explicitlyFalse = normalized == "false"
                        android.util.Log.d(com.riffle.core.logging.LogChannel.Cadence.tag, "featureDetect raw='$supportedRaw' normalized='$normalized' explicitlyTrue=$explicitlyTrue")
                        // Only flip supported → false when the probe explicitly says false. Null
                        // returns (fragment gone / evaluate error / racing page-load) leave the
                        // flag at its default true — otherwise transient errors hide the icon.
                        if (explicitlyFalse) onCadencePlatformSupportedChanged?.invoke(false)
                        else if (explicitlyTrue) onCadencePlatformSupportedChanged?.invoke(true)
                        if (explicitlyTrue) {
                            val localeTag = publicationLanguageTag
                            val hrefForCadence = currentHrefHolder[0] ?: run {
                                android.util.Log.d(com.riffle.core.logging.LogChannel.Cadence.tag, "abort: currentHrefHolder[0] is null")
                                return@launch
                            }
                            android.util.Log.d(com.riffle.core.logging.LogChannel.Cadence.tag, "tokenising href='$hrefForCadence' locale='$localeTag'")
                            val rawJson = rendererBridge.evaluateCadenceTokenise(hrefForCadence, localeTag)
                            android.util.Log.d(com.riffle.core.logging.LogChannel.Cadence.tag, "tokenise rawLen=${rawJson?.length} head=${rawJson?.take(120)}")
                            when (
                                val parsed = com.riffle.feature.reader.cadence.CadenceInjector.parse(rawJson)
                            ) {
                                is com.riffle.feature.reader.cadence.CadenceInjector.Result.Ready -> {
                                    android.util.Log.d(com.riffle.core.logging.LogChannel.Cadence.tag, "READY quotes=${parsed.quotes.size} hrefs=${parsed.chapterHrefs.size}")
                                    onCadenceChapterTokenised.invoke(parsed.quotes, parsed.chapterHrefs)
                                }
                                com.riffle.feature.reader.cadence.CadenceInjector.Result.Unsupported -> {
                                    // Per-chapter tokenisation failure — NOT a platform-support issue.
                                    // Leave the icon visible; the ticker will simply have nothing to
                                    // advance through until the user turns to a chapter that tokenises.
                                    android.util.Log.d(com.riffle.core.logging.LogChannel.Cadence.tag, "UNSUPPORTED — parse rejected this chapter's JSON (leaving platform flag alone)")
                                }
                            }
                        }
                    } else {
                        android.util.Log.d(com.riffle.core.logging.LogChannel.Cadence.tag, "paginated onPageLoaded: skipped — onCadenceChapterTokenised is null (showCadence off?)")
                    }
                    // NOTE: do NOT snap to the column grid here for the general case. The typography
                    // injection above reflows the page asynchronously, so a snap at this point rounds a
                    // pre-reflow position and lands close-but-not-exact. The post-go() snap in the
                    // navigation handlers runs after the reflow has settled and is the authoritative one.
                    //
                    // EXCEPTION: a backward cross-resource turn has no nav handler in paginated mode (it's
                    // Readium's own ViewPager), so there is no post-go snap to keep the end pinned through
                    // the reflow. Re-pin to the last column here; snapToEnd's rAF loop tracks the reflow.
                    if (landedAtEnd && currentHrefHolder[0] == hrefAtLoad) {
                        rendererBridge.snapToEnd()
                    }
                }
            }
        }
    }

    // Push the reserve change to the live page when the player opens or closes, or when the reader
    // switches to/from scroll mode. Applying the reserve repaginates columns (shorter or taller),
    // so the current scrollLeft position can land on the wrong column. Navigate back to the saved
    // locator to pin the reading position across the reflow — the same approach used for the
    // continuous→paginated mode switch (see LaunchedEffect(isContinuous) below).
    LaunchedEffect(readaloudReservePx) {
        if (fragmentRef.value == null) return@LaunchedEffect
        withContext(dispatchers.main) {
            rendererBridge.applyReadaloudReserve(readaloudReservePx)
        }
        delay(200L)
        val locator = currentLatestLocator() ?: return@LaunchedEffect
        val fragment = snapshotFlow { fragmentRef.value }.filterNotNull().first()
        fragment.go(locator, animated = false)
    }

    // Tap on an in-document anchor inside the WebView → look up the target in
    // the cached spine doc. A footnote shows the popup; a regular cross-
    // reference ("Figure 4.1") scrolls to the target's column boundary so the
    // figure lands snapped on the page grid instead of the WebView's default
    // same-document scroll leaving the page split mid-column. In both cases we
    // preventDefault (return true). Only an unresolved target (cache cold / id
    // absent) falls through to the default scroll.
    //
    // We scroll via JS rather than go(): go(cssSelector) lands flush to the
    // element's box (a little inside its column → next-column sliver), go-by-
    // progression is imprecise, and goForward/goBackward report success without
    // moving on Readium 3.3.0. A direct scrollLeft snap holds because the reader
    // is sized so innerWidth == Readium's page-snap pitch (see readerWidthDp).
    // Route paged/vertical figure taps into the ViewModel via the same handler-registry pattern as
    // FootnoteAnchorBridge. Continuous mode routes its figure taps through the per-chapter
    // RiffleChapter bridge already, so it doesn't need this hook.
    DisposableEffect(Unit) {
        FigureTapBridge.setHandler { payload -> onFigureTap(payload) }
        FigureTapBridge.setLongPressHandler { payload ->
            // Translate the payload's CSS-px, WebView-viewport-relative rect to a screen-space
            // IntRect so the popup anchors at the figure — same density*px → screenRectOf(container)
            // pipeline the continuous path runs inside ChapterWebViewBinder, but done here because
            // paged/vertical mode has no ChapterWebView; the Readium fragment's container view (and
            // its density) is only available at this composable's level.
            val container = containerRef.value
            val anchorRect = if (container != null) {
                val density = container.resources.displayMetrics.density
                android.graphics.RectF(
                    payload.rectX * density,
                    payload.rectY * density,
                    (payload.rectX + payload.rectW) * density,
                    (payload.rectY + payload.rectH) * density,
                ).toWindowIntRect(container)
            } else {
                IntRect.Zero
            }
            onFigureLongPress(payload, anchorRect)
        }
        onDispose {
            FigureTapBridge.setHandler(null)
            FigureTapBridge.setLongPressHandler(null)
        }
    }

    DisposableEffect(Unit) {
        FootnoteAnchorBridge.setHandler { fragmentId ->
            when (
                val target = FootnoteResolver.classifyAnchorTap(
                    currentHrefHolder[0], footnoteDocCache, fragmentId,
                )
            ) {
                is FootnoteResolver.AnchorTarget.Footnote -> {
                    // Called from the JS binder thread; hop to main for Compose state.
                    coroutineScope.launch(dispatchers.main) {
                        currentOnFootnoteTapped(target.content)
                    }
                    true
                }
                FootnoteResolver.AnchorTarget.CrossReference -> {
                    // Capture where we are BEFORE the snap; offer a way back only if the target was
                    // actually off-page (the snap reports whether it changed columns).
                    val origin = currentLatestLocator()
                    coroutineScope.launch(dispatchers.main) {
                        val moved = if (fragmentRef.value != null) {
                            rendererBridge.snapToElement(fragmentId)
                        } else {
                            false
                        }
                        if (moved && origin != null) currentOnCaptureReturnTarget(origin)
                    }
                    true
                }
                FootnoteResolver.AnchorTarget.Unresolved -> false
            }
        }
        onDispose { FootnoteAnchorBridge.setHandler(null) }
    }

    LaunchedEffect(onNavigationEvents) {
        onNavigationEvents.collect { link ->
            // In Continuous mode the Readium fragment is a server-keeper only (invisible,
            // height=0): fragment.go() would suspend forever on the invisible WebView, leaving
            // navigating=true and covering the reader with a permanent blank overlay. So TOC entries,
            // chapter-map segments and internal links are routed to ContinuousReaderView.navigateTo
            // instead of the fragment.
            //
            // Read orientation from formattingPrefsProvider() rather than the Compose-collected
            // formattingPrefs: on a startup navigation from item-details, Compose state may not
            // have re-rendered yet. formattingPrefsProvider reads _formattingPreferences directly
            // (set synchronously by loadFormattingPreferences() before openBook() fires the event),
            // so it always carries the correct orientation at this point.
            if (formattingPrefsProvider().effectiveOrientation(isLandscape) == ReaderOrientation.Continuous) {
                // For a cross-window jump (target not in the loaded window), the controller tears
                // down all WebViews and calls openWindowAt, which sets container.visibility=INVISIBLE
                // while the new window builds. Without a cover the user sees a blank flash between
                // the old content and the new chapter landing — the "abrupt jump" symptom on chapter-
                // map taps that fire while the book is still loading its initial position.
                // isTargetInWindow returns false (or view is null) when we need the cover.
                val view = continuousViewRef.value
                val outOfWindow = view?.isTargetInWindow(link.href.toString().substringBefore('#')) != true
                if (outOfWindow) navigating = true
                try {
                    coordinator.onTocNavigation(link)
                    // openWindowAt(smoothTail=true) resets isFirstLoadComplete to false; wait for
                    // postLandAt to reveal the new window before removing the cover.
                    val v = continuousViewRef.value
                    if (outOfWindow && v != null && !v.isFirstLoadComplete.value) {
                        snapshotFlow { v.isFirstLoadComplete.value }.filter { it }.first()
                    }
                } finally {
                    navigating = false
                }
                return@collect
            }
            // Wait for the fragment to be ready — same timing concern as the continuous case above.
            snapshotFlow { fragmentRef.value }.filterNotNull().first()
            // Cover only a cross-resource jump (where the load flash happens); a same-chapter jump
            // is instant and needs no mask.
            val cover = link.href.toString().substringBefore('#') !=
                currentHrefHolder[0]?.substringBefore('#')
            navigating = cover
            try {
                // Navigate and snap onto the target's column, tracked through the new chapter's async
                // typography reflow (ColumnSnap owns the grid math). The cover is just cosmetic now.
                currentReadiumPresenter?.navigateToLink(link)
                if (cover) delay(NAV_COVER_SETTLE_MS)
            } finally {
                navigating = false
            }
        }
    }

    // Background position sync (peer/resume/audiobook handoff). Never covers — a flash
    // mid-reading would be jarring. The background sync carries a within-chapter progression but
    // no DOM fragment, so landAtStartWhenNoTarget=false preserves where go() landed instead of
    // snapping to the chapter top.
    //
    // Awaits the fragment via snapshotFlow before snapping — same race as [goAndSnapWithCover]. On a
    // cold open the resume locator is emitted on Activity ON_START (EpubReaderViewModel.onReaderResumed),
    // which fires BEFORE the AndroidView composition has assigned fragmentRef. A bare `?.let` here
    // silently drops the snap, leaving the page wherever Readium's initialLocator landing rested — which
    // can be off-grid (the "page slightly turned to next" bug on book open). The at-rest backstop
    // [SETTLE_SNAP_INSTALL_JS] doesn't rescue it: it arms on a scroll event, and Readium's programmatic
    // initial landing never fires one.
    // All four nav pipelines below route through the same seam: presenter.navigateTo(target, opts).
    // The screen owns the cover-and-wait-for-fragment policy because that's UI state (the
    // `navigating` cover overlay). The seam owns whether snap / animation / vertical-vs-paginated
    // applies — vertical's snap=true is a no-op since column pagination doesn't apply to scroll
    // mode, so we don't fork the call sites on orientation.

    /** Wait for the renderer to be ready, then drive the seam under the screen-owned cover. */
    val navigateWithCover: suspend (NavigationTarget, NavigationOptions, String) -> Unit = nav@{ target, opts, href ->
        if (!isContinuous) {
            // Paginated/vertical wait for the EpubNavigatorFragment — same race the TOC handler dodges.
            // Continuous mode's view is created synchronously on first composition, so no wait needed.
            snapshotFlow { fragmentRef.value }.filterNotNull().first()
        }
        // Continuous mode: if the destination chapter is already in the sliding window,
        // [ContinuousWindowController.navigateTo] takes the in-window smooth-scroll branch
        // ([ContinuousScrollPort.smoothScrollTo]). Draping the cover over that hides the
        // animation and the user only sees fade-to-snap — the "back link feels abrupt" symptom.
        // Suppress the cover for the in-window case so the smoothScroll is visible; cross-window
        // rebuilds still cover (and the controller does its own smooth-tail on reveal).
        val inWindowContinuous = isContinuous && continuousViewRef.value?.isTargetInWindow(href) == true
        val cover = href.substringBefore('#') != currentHrefHolder[0]?.substringBefore('#') &&
            !inWindowContinuous
        navigating = cover
        try {
            readerPresenter.navigateTo(target, opts)
            if (cover) delay(NAV_COVER_SETTLE_MS)
        } finally {
            navigating = false
        }
    }

    // Key on readerPresenter — see the returnNavEvents effect below for the rationale. Without
    // this, a peer-position update that arrives after a mode flip would drive the OLD presenter
    // (invisible in Continuous) and the peer sync would silently no-op.
    LaunchedEffect(serverLocatorEvents, readerPresenter) {
        // Background server-progress sync: honour the locator's progression (no chapter-top yank),
        // no cover — a flash mid-reading would be jarring.
        serverLocatorEvents.collect { locator ->
            if (!isContinuous) snapshotFlow { fragmentRef.value }.filterNotNull().first()
            readerPresenter.navigateTo(
                NavigationTarget.ToLocatorJson(locator.toJSON().toString()),
                NavigationOptions(landAtStartWhenNoTarget = false, skipIfUserAlreadyInteracted = true),
            )
        }
    }

    // Key on readerPresenter so a mode flip (paginated/vertical ↔ continuous) restarts the collect
    // with the fresh presenter and isContinuous. Without this, navigateWithCover's `if (!isContinuous)`
    // branch and the captured presenter reference stay pinned to whichever presenter was active when
    // the composable first entered the composition — a Back tap after switching modes then drives the
    // OLD (now invisible) navigator instead of the visible one, and the popup does nothing.
    // returnNavEvents is a Channel(CONFLATED) flow, so a pending emission survives a re-launch.
    LaunchedEffect(returnNavEvents, readerPresenter) {
        returnNavEvents.collect { locator ->
            navigateWithCover(
                NavigationTarget.ToLocatorJson(locator.toJSON().toString()),
                NavigationOptions(landAtStartWhenNoTarget = false),
                locator.href.toString(),
            )
        }
    }

    // Key on readerPresenter — same rationale as the returnNavEvents effect above. Tapping a search
    // result after a mode flip must drive the current visible navigator, not the stale one.
    LaunchedEffect(searchNavigationEvents, readerPresenter) {
        searchNavigationEvents.collect { locatorJson ->
            val locator = runCatching { Locator.fromJSON(JSONObject(locatorJson)) }.getOrNull()
                ?: return@collect
            navigateWithCover(
                NavigationTarget.ToLocatorJson(locatorJson),
                NavigationOptions(landAtStartWhenNoTarget = false),
                locator.href.toString(),
            )
            val text = locator.text.highlight?.take(40) ?: ""
            if (text.isNotBlank()) {
                highlightRenderer.highlightSearchMatch(
                    href = locator.href.toString(),
                    text = text,
                )
            }
        }
    }

    // MODE-FORK: annotation-nav landing precision differs by renderer. Readium (paginated + vertical)
    // has DecorableNavigator + fragment-anchored go(), so the paragraph-level Locator lands correctly.
    // Continuous has no equivalent seam — the paragraph anchor is only ~correct, so we look up the
    // actual `<mark data-riffle-ann>` device-Y and centre on it. Cannot live behind ReaderPresenter
    // without leaking Readium/Continuous internals up the stack.
    LaunchedEffect(
        annotationNavigationEvents,
        isContinuous,
        readerPresenter,
        effectiveOrientation,
    ) {
        annotationNavigationEvents.collect { event ->
            val enrichedJson = event.locatorJson.withAnnotationNavigationAnchor(event.annotation)
            val enrichedLocator = Locator.fromJSON(JSONObject(enrichedJson)) ?: return@collect
            val view = continuousViewRef.value
            if (isContinuous && !event.isBookmark && event.annotationId != null && view != null) {
                val locations = enrichedLocator.locations
                val href = enrichedLocator.href.toString()
                val anchor = locations.fragments.firstOrNull()
                val fullHref = if (anchor != null) "$href#$anchor" else href
                view.navigateTo(
                    href = fullHref,
                    progression = locations.progression?.toFloat() ?: 0f,
                    alignToTop = false,
                    focusAnnotationId = event.annotationId,
                    imageSrc = event.imageSrc,
                )
            } else {
                // For TYPE_IMAGE annotations in paginated mode: cfiStringToLocator puts the
                // innermost CFI element id into locations.fragments. For most EPUB figures
                // (O'Reilly, etc.) that element is a containing <section id="ch01"> that spans
                // the whole chapter. ColumnSnap.snapToTargetColumnJs then does
                // getElementById("ch01").getBoundingClientRect().left === 0, snapping to column 0
                // every time. Clear fragments for TYPE_IMAGE so the snap falls back to
                // progression-based column selection, which correctly lands near the figure.
                // Vertical mode has the same section-level anchor problem (its smooth tail would
                // target getElementById("ch01") → chapter top), so the clearing is not gated on
                // orientation; this branch is never continuous.
                val paginatedLocator = if (event.imageSrc != null) {
                    enrichedLocator.copy(
                        locations = enrichedLocator.locations.copy(fragments = emptyList()),
                    )
                } else {
                    enrichedLocator
                }
                navigateWithCover(
                    NavigationTarget.ToLocatorJson(paginatedLocator.toJSON().toString()),
                    annotationNavigationOptions(
                        isBookmark = event.isBookmark,
                        // TYPE_IMAGE annotations have no matching Readium decoration (their border
                        // is a CSS outline, not a ranged decoration). Passing focusAnnotationId
                        // makes the column-snap rAF loop wait 600 frames (~10 s) for a decoration
                        // that never arrives. Skip it so the CFI-progression landing runs normally.
                        annotationId = event.annotationId.takeIf {
                            effectiveOrientation == ReaderOrientation.Horizontal && event.imageSrc == null
                        },
                    ),
                    paginatedLocator.href.toString(),
                )
            }
        }
    }

    // Resolve "top of the current page" when readaloud reopens on a different page: ask the WebView
    // for the first narrated sentence visible on the page (spans are stripped, so we search by the
    // sentence's text — quotes are in reading order and only this chapter's sentences are in the DOM).
    LaunchedEffect(pageTopProbeRequests) {
        pageTopProbeRequests.collect { href ->
            val ordered = currentSentenceQuotes.entries.toList()
            val fragmentId = if (fragmentRef.value != null && ordered.isNotEmpty()) {
                val idx = rendererBridge.firstVisibleSentenceIndex(ordered.map { it.value.highlight })
                idx?.let { ordered.getOrNull(it)?.key }
            } else {
                null
            }
            onPageTopResolved(href, fragmentId)
        }
    }

    // Cadence page-top probe — mirrors the Readaloud effect above (issue #403 spec: same
    // channel/effect/resolved contract). Two differences from Readaloud: (1) it queries the
    // Cadence-injected span ids directly rather than a 12-char text prefix (Cadence-tokenised
    // sentences frequently share common openings — "The problem…", "The solution…"); (2) the
    // resolver is section-aware — it prefers the first heading visible in the viewport so
    // Cadence starts by reading the section title, matching the user's mental model of "start
    // of the section I'm on". See [CadenceDomScript.CADENCE_START_SPAN_ID_JS] for the JS
    // fallback chain.
    LaunchedEffect(cadencePageTopProbeRequests, isContinuous) {
        cadencePageTopProbeRequests.collect { href ->
            val fragmentId = when {
                isContinuous -> {
                    // Continuous mode: the Readium fragment is parked at height=0 and holds no
                    // DOM, so cadenceStartSpanId() on rendererBridge would evaluate against an
                    // empty document. Route to the ContinuousReaderView which has the per-chapter
                    // WebViews and knows the parent scroll position — it projects the reader
                    // viewport into the chapter's DOM before running the resolver JS.
                    val view = continuousViewRef.value
                    if (view == null) {
                        null
                    } else {
                        kotlinx.coroutines.suspendCancellableCoroutine<String?> { cont ->
                            view.cadenceStartSpanId(href) { id ->
                                if (cont.isActive) cont.resumeWith(Result.success(id))
                            }
                        }
                    }
                }
                fragmentRef.value != null -> rendererBridge.cadenceStartSpanId()
                else -> null
            }
            onCadencePageTopResolved(href, fragmentId)
        }
    }

    // Parse the serialized matches once per result-set change, not on every reflow/pageLoad re-apply.
    // The JSON is produced by the navigator from `Locator.toJSON()`, so parsing never drops an entry
    // and `currentSearchIndex` stays aligned to this list.
    val parsedSearchLocators = remember(searchResults) {
        searchResults.mapNotNull { runCatching { Locator.fromJSON(JSONObject(it.locatorJson)) }.getOrNull() }
    }
    LaunchedEffect(highlightRenderer, parsedSearchLocators, currentSearchIndex, reflowGeneration, pageLoadGeneration.value) {
        highlightRenderer.applySearch(parsedSearchLocators, currentSearchIndex)
    }

    // ---- Readaloud synced highlight + auto-follow ------------------------------------------
    // See [SentencePlaybackController.Attach] for the key-list rationale (unchanged from the
    // inline LaunchedEffects this replaces) and the auto-follow behaviour.
    //
    // Cadence + Readaloud are mutually exclusive (issue #403 / ADR 0047). The caller passes an
    // effective fragment/quote/colour triple that is Cadence's when Cadence is live and
    // Readaloud's otherwise; the shared pipeline paints whichever is active. See the call site
    // in the outer screen composable for the OR that produces these values.
    sentencePlaybackController.Attach(
        activeFragmentRef = activeFragmentRef,
        sentenceQuotes = sentenceQuotes,
        readaloudHighlightColor = readaloudHighlightColor,
        reflowGeneration = reflowGeneration,
        pageLoadGeneration = pageLoadGeneration.value,
        resumeGeneration = resumeGeneration.value,
    )

    // ---- Persisted highlights (annotations + note glyphs) ----------------------------------
    // Superset keys: continuous re-keys on activeFragmentRef's base href when a new chapter
    // enters the sliding window; Readium re-applies on reflow/pageLoad events. The
    // [highlightRenderer] key catches an orientation flip mid-session: the renderer is
    // recreated (Readium ↔ Continuous) but none of the other keys necessarily change at that
    // moment, so without keying on the renderer the fresh instance would never be invoked
    // and the previously-applied highlights would stay invisible until the book is reopened.
    // (Continuous mode also has a bootstrap inside LaunchedEffect(continuousView) below,
    // because the ContinuousReaderView ref binds during AndroidView's layout phase and is
    // worth applying to as soon as the ref is non-null — a slot the highlightRenderer key
    // alone doesn't cover.)
    LaunchedEffect(highlightRenderer, highlightRenders, reflowGeneration, pageLoadGeneration.value, activeFragmentRef?.substringBefore('#')) {
        // Readium's annotation pass may mutate/reflow the DOM for bold/italic emphasis. Keep the
        // note-glyph pass in this same coroutine so it measures only the final DOM; separate
        // effects race and can strand the glyph at stale, off-page bounds.
        renderPersistedAnnotations(highlightRenderer, highlightRenders)
    }

    // ---- Figure borders (Task 8) ------------------------------------------------------------
    // MODE-FORK: paginated/vertical only for now — rendererBridge is the only JS seam available
    // at this level (continuous mode owns its WebViews directly via ContinuousReaderView and has
    // no equivalent "apply to the live document" call wired up yet — see Task 8 report). The rule
    // set itself already reflects "newest wins" (FigureBorderDecoration.buildCssRules), so no
    // dedup/ordering work is needed here — just re-push on every relevant reflow/page-load/
    // annotations-change tick, same cadence as the persisted-highlights effect above.
    LaunchedEffect(rendererBridge, isContinuous, continuousViewRef.value, annotations, reflowGeneration, pageLoadGeneration.value) {
        val cssRules = FigureBorderDecoration.buildCssRules(annotations)
        val svgMatches = FigureBorderDecoration.buildSvgMatches(annotations)
        val rasterMarks = FigureBorderDecoration.buildRasterMarks(annotations)
        if (isContinuous) {
            continuousViewRef.value?.applyFigureBorders(cssRules, svgMatches, rasterMarks)
        } else {
            rendererBridge.applyFigureBorders(cssRules, svgMatches, rasterMarks)
        }
    }

    // ---- Decoration tap listener (annotations) ---------------------------------------------
    // Opens the highlight-actions popup when the user taps an existing highlight decoration.
    DisposableEffect(fragmentRef.value) {
        val fragment = fragmentRef.value as? DecorableNavigator
        val listener = object : DecorableNavigator.Listener {
            override fun onDecorationActivated(event: DecorableNavigator.OnActivatedEvent): Boolean {
                if (event.group != "annotations") return false
                val container = containerRef.value ?: return false
                val rawRect = event.rect ?: return false
                val rect = rawRect.toWindowIntRect(container)
                currentOnOpenHighlightActions(event.decoration.id, rect)
                return true
            }
        }
        fragment?.addDecorationListener("annotations", listener)
        onDispose { fragment?.removeDecorationListener(listener) }
    }

    // ---- Decoration tap listener (annotation-notes) ----------------------------------------
    // Tapping the margin note glyph opens the same highlight-actions popup as tapping the
    // highlight text. The glyph lives in the left gutter (outside the text hit area), so the
    // "annotations" listener above does NOT fire for it — this dedicated listener is required.
    DisposableEffect(fragmentRef.value) {
        val fragment = fragmentRef.value as? DecorableNavigator
        val listener = object : DecorableNavigator.Listener {
            override fun onDecorationActivated(event: DecorableNavigator.OnActivatedEvent): Boolean {
                if (event.group != NOTE_GLYPH_DECORATION_GROUP) return false
                val container = containerRef.value ?: return false
                val rawRect = event.rect ?: return false
                val rect = rawRect.toWindowIntRect(container)
                currentOnOpenNoteReader(event.decoration.id, rect)
                return true
            }
        }
        fragment?.addDecorationListener(NOTE_GLYPH_DECORATION_GROUP, listener)
        onDispose { fragment?.removeDecorationListener(listener) }
    }

    // ---- Auto-follow: keep the narrated sentence on screen ---------------------------------
    // Now hosted by [sentencePlaybackController.Attach] above (see that call and
    // [SentencePlaybackController] for the full rationale) — extracted per ADR 0046 so a future
    // non-Readaloud driver (Cadence) can attach the same pipeline.

    // INTRA-sentence page follow (paginated): the effect above snaps to the column holding the
    // sentence's START on each sentence change, but a sentence whose text wraps across the column
    // boundary leaves its tail on the next page while the voice keeps reading it. Read-aloud timing is
    // per-sentence, so we estimate the crossing from the elapsed fraction of the sentence's clip:
    // [NarratedColumnProgression] maps that fraction onto the sentence's measured column layout and
    // tells us when to turn — only ON A CHANGE, so position polls between break points (and a manual
    // page-turn) are left alone, and a backward seek turns back.
    //
    // The sentence is re-measured whenever it changes OR a relayout moves the columns (reflow /
    // rotation / chapter load), so re-keying on those generations also re-asserts the right column
    // after the start-snap above has yanked back to column 0.
    val columnProgression = remember { NarratedColumnProgression() }
    LaunchedEffect(sentenceQuotes, reflowGeneration, pageLoadGeneration.value) {
        var measuredRef: String? = null
        narrationProgress.collect { progress ->
            if (progress == null) { columnProgression.reset(); measuredRef = null; return@collect }
            val ref = progress.fragmentRef
            if (ref.indexOf('#') < 0) return@collect
            val sid = ref.substringAfter('#', "")
            // Cadence keys quotes by the full "href#cd-N" ref; Readaloud keys by the bare "sN".
            val quote = sentenceQuotes[ref] ?: sentenceQuotes[sid] ?: return@collect
            val isCadence = sid.startsWith("cd-")
            if (ref != measuredRef) {
                // New sentence (or a relayout restarted this effect): measure how it spans columns.
                // Cadence uses the id-based JS (getElementById on `cd-N`, chapter-unique) to avoid
                // the text-search-picks-wrong-occurrence bug. Readaloud stays on the text-based
                // path because Readium strips media-overlay span ids on serve.
                // Empty in vertical / continuous — the progression then never advances, which is the
                // correct behaviour for those modes.
                val columns = if (isCadence) readerPresenter.measureCadenceColumns(sid)
                              else readerPresenter.measureReadaloudColumns(quote.highlight)
                columnProgression.onSentence(columns)
                measuredRef = ref
            }
            columnProgression.advance(progress.fraction)?.let { column ->
                if (isCadence) readerPresenter.snapCadenceColumn(sid, column)
                else readerPresenter.snapReadaloudColumn(quote.highlight, column)
            }
        }
    }

    // (Cadence page-top probe is handled at the same layer as Readaloud's probe above — see
    // LaunchedEffect(cadencePageTopProbeRequests).)

    // Chapter auto-advance (issue #403 acceptance): when Cadence exhausts the current chapter's
    // sentences, ask the active presenter to page forward. Works uniformly across all three
    // orientations — ContinuousPresenter and ReadiumPresenter each own their own end-of-chapter
    // page-turn semantics through pageBy(Forward). The Cadence controller's state stays [Running]
    // through the navigation; the JS injection hook re-fires with the new chapter's fragments,
    // rebinds the source, and the ticker resumes ticking (see CadenceController.bind).
    LaunchedEffect(readerPresenter, cadenceEndOfChapterEvents) {
        cadenceEndOfChapterEvents.collect {
            readerPresenter.pageBy(PageDirection.Forward)
        }
    }

    // Key on readerPresenter so a mode flip (paginated/vertical ↔ continuous) restarts the
    // collect with the new presenter. Without this, the closure captures the old detached
    // presenter and pageBy() is a no-op — same rationale as returnNavEvents / searchNavigationEvents.
    LaunchedEffect(volumeNavEvents, readerPresenter) {
        volumeNavEvents.collect { event ->
            val direction = if (event == VolumeNavEvent.Forward) PageDirection.Forward else PageDirection.Backward
            val container = containerRef.value
            // Vertical (scroll) mode is the only path that uses ScrollBoundaryNavigationContainer's
            // smooth in-page scroll: a volume press scrolls a viewport within the chapter unless
            // the user is at the boundary, in which case the container drives a cross-resource
            // turn via its installed JS evaluator. Paginated + continuous fall through to the
            // mode-agnostic presenter.pageBy(); ContinuousPresenter and ReadiumPresenter own the
            // mode-specific turn semantics.
            if (currentFormattingPrefs.effectiveOrientation(isLandscape) == ReaderOrientation.Vertical && container != null) {
                if (fragmentRef.value == null) return@collect
                val boundary = readerPresenter.scrollBoundary()
                val atBoundary = if (direction == PageDirection.Forward) boundary.atForwardBoundary
                else boundary.atBackwardBoundary
                container.handleVolumeScroll(forward = direction == PageDirection.Forward, atBoundary = atBoundary) { js ->
                    launch { rendererBridge.evaluateBoundaryScroll(js) }
                }
            } else {
                readerPresenter.pageBy(direction)
            }
        }
    }

    // fragmentRef.value is a key so the effect re-fires when the fragment becomes available
    // after rotation (isLandscape changes while fragmentRef is null, so the call would be lost).
    LaunchedEffect(formattingPrefs, isLandscape, fragmentRef.value, readiumPresenter) {
        readiumPresenter?.updateLayoutContext(isLandscape = isLandscape, isFixedLayout = isFixedLayout)
        readiumPresenter?.applyTypography(formattingPrefs)
        coordinator.onPreferencesChanged(formattingPrefs)
    }

    // If the user switches TO Continuous mode while a navigating cover was active (the
    // onNavigationEvents LaunchedEffect gets cancelled mid-goAndSnap), navigating would stay
    // true indefinitely. Clear it whenever isContinuous becomes true.
    LaunchedEffect(isContinuous) {
        if (isContinuous) navigating = false
    }

    // Sync the Readium fragment to the continuous reader's position when the user switches
    // FROM Continuous to a Readium-driven mode. In continuous mode the fragment is held alive
    // for its HTTP server only — invisible, height=0 — and TOC/scroll navigation steers
    // ContinuousReaderView via ContinuousPresenter, leaving the fragment parked at
    // wherever the book first opened. Without this, mode-switching showed the user the original
    // book-open chapter instead of the chapter they were actually reading in continuous mode.
    //
    // Suppress the first composition so a fresh open (already initialised with the same
    // locator) doesn't fire a redundant nav. wasContinuous tracks the previous value via
    // rememberSaveable so a config change can't fire a spurious sync.
    var wasContinuous by rememberSaveable { mutableStateOf(isContinuous) }
    LaunchedEffect(isContinuous) {
        val transitionedFromContinuous = wasContinuous && !isContinuous
        wasContinuous = isContinuous
        if (!transitionedFromContinuous) return@LaunchedEffect
        val locator = currentLatestLocator() ?: return@LaunchedEffect
        // Wait for the fragment to be present AND for the AndroidView update block to have
        // flipped its container visibility (mode change → recomposition → update runs). The
        // navigator's WebView only completes go() once visible, so navigating it while still
        // height=0 would suspend forever (the same gotcha called out in onNavigationEvents).
        val fragment = snapshotFlow { fragmentRef.value }.filterNotNull().first()
        fragment.go(locator, animated = false)
    }

    DisposableEffect(tapListener) {
        onDispose { fragmentRef.value?.removeInputListener(tapListener) }
    }

    // Remove the fragment from FM when navigating away (not on rotation) so it doesn't
    // linger in saved state and crash restoration on the next configuration change.
    DisposableEffect(Unit) {
        onDispose {
            if (!fragmentActivity.isChangingConfigurations) {
                fragmentRef.value?.let { frag ->
                    runCatching {
                        fragmentActivity.supportFragmentManager
                            .beginTransaction()
                            .remove(frag)
                            .commitNowAllowingStateLoss()
                    }
                }
            }
        }
    }

    val containerId = rememberSaveable { View.generateViewId() }

    var pullActive by remember { mutableStateOf(false) }
    var pullForward by remember { mutableStateOf(true) }
    var pullProgress by remember { mutableFloatStateOf(0f) }

    // Poll scroll boundaries so ScrollBoundaryNavigationContainer can decide synchronously inside
    // ACTION_MOVE whether the user is wedged against a chapter end. Readium's locator progression
    // value is unreliable for this — it keeps emitting during touch even when scroll position
    // hasn't moved, which broke the previous staleness check. The seam owns the WebView query so
    // the screen stays free of inline JS strings; the loop lifecycle stays here because polling is
    // a UI concern, not a renderer concern.
    LaunchedEffect(fragmentRef.value, effectiveOrientation) {
        if (effectiveOrientation != ReaderOrientation.Vertical) return@LaunchedEffect
        if (fragmentRef.value == null) return@LaunchedEffect
        while (true) {
            val container = containerRef.value
            if (container != null) {
                withContext(dispatchers.main) {
                    val boundary = readerPresenter.scrollBoundary()
                    container.atForwardBoundary = boundary.atForwardBoundary
                    container.atBackwardBoundary = boundary.atBackwardBoundary

                    // No pill at the book's ends: a pull-down on the very first chapter or a
                    // pull-up on the very last has nowhere to go, so don't arm the gesture.
                    val idx = state.publication.readingOrder
                        .indexOfFirst { it.href.toString() == currentHrefHolder[0] }
                    container.canNavigateForward =
                        idx in 0 until state.publication.readingOrder.size - 1
                    container.canNavigateBackward = idx > 0
                }
            }
            delay(BOUNDARY_POLL_INTERVAL_MS)
        }
    }

    // Single-page paginated reflowable is the only mode with horizontal column snapping, so it's
    // the only one exposed to the column-grid drift bug — and the only one we narrow (and paint a
    // page-coloured gutter behind). Scroll / fixed-layout / double-page keep fillMaxSize and the
    // bare modifier, untouched. See reference_reader_right_margin_is_column_snap_bug.
    val composeDensity = LocalDensity.current.density
    val view = LocalView.current
    // Samsung foldables have two density mismatches to resolve:
    // (a) The Activity context carries the primary display's override density (composeDensity),
    //     while the cover screen WebView renders at the cover screen's physical density. We get the
    //     real display density from view.display.getMetrics().
    // (b) On the main display, getMetrics() returns the physical density (e.g. 480dpi→3.0), but
    //     the WebView follows the Activity's override density (e.g. 420dpi→2.625). Clamping to
    //     composeDensity handles this: a display denser than the override cannot drive a higher DPR.
    // Using configuration as an additional remember key ensures we recompute on display switches.
    val configuration = LocalConfiguration.current
    val webViewDpr = remember(view, configuration, composeDensity) {
        val dm = android.util.DisplayMetrics()
        view.display?.getMetrics(dm)
        minOf(composeDensity, dm.density.takeIf { it > 0f } ?: composeDensity)
    }
    val isPaginated = !isFixedLayout && effectiveOrientation == ReaderOrientation.Horizontal
    val isDoublePage = isPaginated && formattingPrefs.doublePageSpread && isLandscape
    // Both single-page and double-page paginated modes align the viewport to a whole-pixel width
    // so the CSS column-snap pitch (window.innerWidth) matches the physical pixel pitch exactly.
    // Without alignment, on non-integer-DPR devices the settle-snap fires a 1-2 CSS px correction
    // after each page turn — the "shifts right before settling" double-page bug.
    val alignViewport = isPaginated
    // MODE-FORK: continuous needs the container's own background painted (see the paginated-only
    // gutter branch above). ContinuousReaderView's NestedScrollView paints only over its child
    // heights; a short chapter (Highlights view with few annotations) leaves the area beneath
    // transparent and the app-chrome grey shows through. Paginated only needs this behind the
    // column gutters (`alignViewport`), so the two conditions live at the same site. This is a
    // Compose UI-lifecycle fork, not a reader behaviour — nothing to route behind ReaderPresenter.
    val containerModifier = if (alignViewport || isContinuous) {
        modifier.background(formattingPrefs.theme.palette.background)
    } else {
        modifier
    }
    BoxWithConstraints(modifier = containerModifier) {
        val alignedWidth = remember(maxWidth, composeDensity, webViewDpr) {
            alignedReaderWidthDp(maxWidth.value, composeDensity, webViewDpr)
        }
        val currentViewport = Pair(alignedWidth, maxHeight.value)
        val readerModifier = if (alignViewport) {
            Modifier
                .width(alignedWidth.dp)
                .fillMaxHeight()
                .align(Alignment.Center)
        } else {
            Modifier.fillMaxSize()
        }
        AndroidView(
            factory = { ctx ->
                ScrollBoundaryNavigationContainer(ctx).apply {
                    // Compose handles all inset-based padding (navigationBarsPadding on the outer
                    // Box, TopAppBarDefaults.windowInsets on the floating TopAppBar). Consuming
                    // insets here prevents Readium's WebViews from applying status-bar padding,
                    // which on physical devices remains non-zero even after controller.hide().
                    ViewCompat.setOnApplyWindowInsetsListener(this) { _, _ -> WindowInsetsCompat.CONSUMED }
                    // FrameLayout wrapper that intercepts the action-mode callback Readium passes
                    // up via startActionModeForChild. Readium's Callback2Wrapper delegates
                    // onGetContentRect to the native WebView callback, which returns wrong
                    // coordinates for selections at the top of the page, placing the floating
                    // toolbar at the bottom of the screen. By wrapping the callback here (above
                    // FragmentContainerView, which is final) we substitute the JS-captured rect
                    // from RiffleSelBridge (written by selectionchange before startActionMode fires)
                    // and the toolbar anchors to the actual selection.
                    val actionModeInterceptor = object : FrameLayout(ctx) {
                        override fun startActionModeForChild(
                            originalView: android.view.View,
                            callback: android.view.ActionMode.Callback?,
                            type: Int,
                        ): android.view.ActionMode? {
                            val inner = callback ?: return super.startActionModeForChild(originalView, null, type)
                            val wrapped = object : android.view.ActionMode.Callback2() {
                                override fun onGetContentRect(
                                    mode: android.view.ActionMode,
                                    view: android.view.View,
                                    outRect: android.graphics.Rect,
                                ) {
                                    // Paginated mode: use the JS-captured CSS rect (Readium's default
                                    // returns wrong coordinates for selections at the top of a page,
                                    // placing the toolbar at the bottom of the screen). Scroll mode:
                                    // the CSS rect from getBoundingClientRect() maps poorly through
                                    // the WebView's internal scroll → the toolbar can land off-screen
                                    // below the visible frame. Fall through to Readium's native
                                    // callback in scroll mode; it already reports the selection in
                                    // whatever coordinate space the framework expects for a scrolled
                                    // WebView.
                                    val cssRect = pagedSelectionRectCss.get()
                                    if (!readiumIsScrollMode.get() && cssRect != null && !cssRect.isEmpty) {
                                        val dpr = view.resources.displayMetrics.density
                                        outRect.set(
                                            (cssRect.left * dpr).toInt(),
                                            (cssRect.top * dpr).toInt(),
                                            (cssRect.right * dpr).toInt(),
                                            (cssRect.bottom * dpr).toInt(),
                                        )
                                    } else if (inner is android.view.ActionMode.Callback2) {
                                        inner.onGetContentRect(mode, view, outRect)
                                    } else {
                                        super.onGetContentRect(mode, view, outRect)
                                    }
                                    // Whichever path populated outRect, pull its bottom into the
                                    // window-visible band if it sticks out below (gesture-bar strip
                                    // on edge-to-edge layouts). Preserves the framework's above-
                                    // placement anchor when the selection is already inside the band.
                                    clampReaderSelectionRectBottom(view, outRect)
                                    // Store outRect in window/screen coordinates so the annotation
                                    // popup can use the same correctly-positioned rect. The action-
                                    // mode interceptor already chose the right path (CSS rect for
                                    // paginated, Readium native for scroll); converting to screen
                                    // coords here makes it usable by the Compose Popup.
                                    val loc = IntArray(2)
                                    view.getLocationOnScreen(loc)
                                    lastActionModeWindowRect.set(
                                        IntRect(
                                            outRect.left + loc[0], outRect.top + loc[1],
                                            outRect.right + loc[0], outRect.bottom + loc[1],
                                        )
                                    )
                                }
                                override fun onCreateActionMode(mode: android.view.ActionMode, menu: android.view.Menu) = inner.onCreateActionMode(mode, menu)
                                override fun onPrepareActionMode(mode: android.view.ActionMode, menu: android.view.Menu) = inner.onPrepareActionMode(mode, menu)
                                override fun onActionItemClicked(mode: android.view.ActionMode, item: android.view.MenuItem) = inner.onActionItemClicked(mode, item)
                                override fun onDestroyActionMode(mode: android.view.ActionMode) = inner.onDestroyActionMode(mode)
                            }
                            return super.startActionModeForChild(originalView, wrapped, type)
                        }
                    }
                    val fragmentContainer = FragmentContainerView(ctx).apply { id = containerId }
                    actionModeInterceptor.addView(fragmentContainer, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
                    addView(actionModeInterceptor, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
                }.also { containerRef.value = it }
            },
            update = { container ->
                // In Continuous mode the fragment is kept alive only to maintain the HTTP server.
                // Collapse it to zero-height so ContinuousReaderView takes the full screen.
                if (effectiveOrientation == ReaderOrientation.Continuous) {
                    container.layoutParams = container.layoutParams?.apply { height = 0 }
                    container.visibility = View.INVISIBLE
                } else {
                    container.layoutParams = container.layoutParams?.apply { height = FrameLayout.LayoutParams.MATCH_PARENT }
                    container.visibility = View.VISIBLE
                }
                container.isScrollMode = effectiveOrientation != ReaderOrientation.Horizontal
                // MODE-FORK: routes the Readium ActionMode-wrapper's coordinate handling —
                // paginated columns want the JS-captured CSS rect, vertical scroll wants Readium's
                // native callback because the CSS rect maps wrong through the WebView's internal
                // scroll. This is a UI-lifecycle fork (framework popup positioning), not domain
                // behaviour, so it doesn't belong behind ReaderPresenter.
                readiumIsScrollMode.set(effectiveOrientation == ReaderOrientation.Vertical)
                // Pull callbacks capture composable-local State vars; re-set on every update so
                // back-stack returns (which re-create the composable but reuse the cached View)
                // always write to the current State instances rather than stale ones.
                container.onPullStarted = { fwd ->
                    pullForward = fwd
                    pullProgress = 0f
                    pullActive = true
                }
                container.onPullEnded = { pullActive = false }
                container.onPullProgress = { p -> pullProgress = p }
                container.onUserTouch = { onUserInteracted() }
                container.onScrollStart = { onScrollStart() }

                val fragmentContainer = (container.getChildAt(0) as? android.view.ViewGroup)
                    ?.getChildAt(0) as? FragmentContainerView
                    ?: return@AndroidView

                val isScrollMode = effectiveOrientation != ReaderOrientation.Horizontal
                val density = container.resources.displayMetrics.density
                val (topPx, bottomPx) = readerContainerPaddingPx(
                    margins = formattingPrefs.margins,
                    density = density,
                    isFixedLayout = isFixedLayout,
                    isScrollMode = isScrollMode,
                )
                if (fragmentContainer.paddingTop != topPx || fragmentContainer.paddingBottom != bottomPx) {
                    fragmentContainer.setPadding(0, topPx, 0, bottomPx)
                }

                val fm = fragmentActivity.supportFragmentManager

                // RS properties (colCount/colWidth) are baked into the fragment at creation time and
                // cannot be changed via submitPreferences. Recreate the fragment whenever the
                // double-page mode or the viewport size changes so the new RS config and column
                // layout take effect. Viewport changes happen e.g. when the Samsung Z Flip cover-
                // screen "aspect ratio" button is pressed, changing the window height.
                val existingFrag = fragmentRef.value
                val viewportChanged = fragmentViewportHolder[0].let { it != null && it != currentViewport }
                if (existingFrag != null && (fragmentDoublePageHolder[0] != isDoublePage || viewportChanged)) {
                    fm.beginTransaction().remove(existingFrag).commitNowAllowingStateLoss()
                    readiumPresenter?.detach()
                    fragmentRef.value = null
                    fragmentDoublePageHolder[0] = null
                    fragmentViewportHolder[0] = null
                }

                // After Activity recreation, the FragmentManager may have restored an
                // EpubNavigatorFragment using the default factory (not EpubNavigatorFactory).
                // Without the factory, the fragment's WebView cannot connect to the Readium
                // streaming server. Remove any such stale fragment so the creation path below
                // can recreate it properly with latestLocator() as the initial position.
                if (fragmentRef.value == null) {
                    fm.findFragmentById(containerId)?.let { stale ->
                        fm.beginTransaction().remove(stale).commitNowAllowingStateLoss()
                    }
                }

                if (fm.findFragmentById(containerId) == null) {
                    val fragmentFactory = EpubNavigatorFactory(
                        publication = state.publication,
                        configuration = sharedEpubNavigatorConfig,
                    ).createFragmentFactory(
                        initialLocator = pickInitialLocator(
                            focusAnnotationId = state.initialFocusAnnotationId,
                            latest = latestLocator(),
                            initial = state.initialLocator,
                        ),
                        initialPreferences = formattingPrefs.toEpubPreferences(isLandscape, isFixedLayout),
                        configuration = formattingPrefs.toFragmentConfiguration(isLandscape, isFixedLayout).apply {
                            registerBundledFonts()
                            registerJavascriptInterface(FootnoteAnchorBridge.JS_NAME) { _ ->
                                FootnoteAnchorBridge.bridge
                            }
                            registerJavascriptInterface(FigureTapBridge.JS_NAME) { _ ->
                                FigureTapBridge.bridge
                            }
                            registerJavascriptInterface("RiffleSelBridge") { _ ->
                                pagedSelectionRectBridge
                            }
                            // Adds the "Play from here" item to the text-selection action bar.
                            selectionActionModeCallback = playFromHereActionMode
                        },
                        listener = fragmentListener,
                        paginationListener = paginationListener,
                    )
                    fm.fragmentFactory = fragmentFactory
                    fm.beginTransaction()
                        .add(containerId, EpubNavigatorFragment::class.java, null)
                        .commitNowAllowingStateLoss()
                    val fragment = fm.findFragmentById(containerId) as? EpubNavigatorFragment
                        ?: return@AndroidView
                    fragmentRef.value = fragment
                    fragmentDoublePageHolder[0] = isDoublePage
                    fragmentViewportHolder[0] = currentViewport
                    // Attach to the ReaderPresenter seam (#300 step 2). Today only decoration
                    // application flows through it; remaining concerns cut over in later steps.
                    readiumPresenter?.attach(fragment)
                    // Readium's built-in ANIMATED page transition (Kotlin toolkit 3.2.0+) for the
                    // hardware-key path (arrow / page / space keys) — keyboard nav still slides
                    // smoothly. Tap-edge page turning is disabled (empty tapEdges) so screen taps
                    // toggle immersive mode (via tapListener) instead of turning the page; swipes
                    // still work via the underlying pager.
                    fragment.addInputListener(createPagedDirectionalNavigationAdapter(fragment))
                    fragment.addInputListener(tapListener)
                    coroutineScope.launch {
                        fragment.currentLocator.collect { locator ->
                            currentHrefHolder[0] = locator.href.toString()
                            // In Continuous mode the EpubNavigatorFragment is held alive only to keep
                            // Readium's HTTP server up (see the height=0 / INVISIBLE collapse above).
                            // Its currentLocator still emits its content-top "initial locator"
                            // (progression=0 with the chapter title) shortly after WebView load —
                            // typically AFTER ContinuousReaderView has already persisted a real
                            // midpoint-derived position via [onRawPosition]. Without this guard, that
                            // delayed Readium emission overwrites the saved position with prog=0,
                            // and the next reopen lands viewport-top at the chapter top instead of
                            // the user's actual reading spot. ContinuousReaderView owns position
                            // tracking in this mode.
                            if (formattingPrefsProvider().effectiveOrientation(isLandscape) != ReaderOrientation.Continuous) {
                                onPositionChanged(locator)
                            }
                            val key = locator.href.removeFragment().toString()
                            if (key.isNotEmpty() && !footnoteDocCache.containsKey(key)) {
                                launch(dispatchers.io) {
                                    val bytes = currentPublication.get(locator.href.removeFragment())
                                        ?.read()?.getOrNull() ?: return@launch
                                    footnoteDocCache[key] = FootnoteResolver.parse(
                                        String(bytes, Charsets.UTF_8)
                                    )
                                }
                            }
                        }
                    }
                }

                fragmentRef.value?.let { _ ->
                    container.onNavigateForward = navigateForward@{
                        val idx = state.publication.readingOrder
                            .indexOfFirst { it.href.toString() == currentHrefHolder[0] }
                        if (idx < 0 || idx >= state.publication.readingOrder.size - 1) return@navigateForward
                        coroutineScope.launch { readiumPresenter?.pageBy(PageDirection.Forward) }
                    }
                    container.onNavigateBackward = navigateBackward@{
                        val idx = state.publication.readingOrder
                            .indexOfFirst { it.href.toString() == currentHrefHolder[0] }
                        if (idx <= 0) return@navigateBackward
                        val prevLink = state.publication.readingOrder[idx - 1]
                        val locator = Locator.fromJSON(
                            JSONObject()
                                .put("href", prevLink.href.toString())
                                .put("type", "application/xhtml+xml")
                                .put("locations", JSONObject().put("progression", 1.0))
                        ) ?: return@navigateBackward
                        coroutineScope.launch {
                            readiumPresenter?.navigateToLocator(locator, snap = false, animated = false)
                        }
                    }
                }
            },
            modifier = readerModifier,
        )
        if (isContinuous) {
            // Readium always serves EPUB resources at https://readium_package/<href>.
            // ChapterWebView intercepts that virtual host and fetches from the Publication object,
            // so we can construct chapter URLs directly without querying the fragment's WebView.
            val chapters = remember {
                state.publication.readingOrder.map { link ->
                    ContinuousReaderView.ChapterEntry(
                        link,
                        "https://readium_package/${link.href.toString().trimStart('/')}",
                    )
                }
            }
            AndroidView(
                factory = { ctx ->
                    ContinuousReaderView(ctx).also { view ->
                        continuousViewRef.value = view
                        // Route continuous decoration + WebView console diagnostics to
                        // LogChannel.ReaderDecoration (RIFFLE_DECO) for the in-app debug screen.
                        view.logger = logger
                        // Elided-view chapters are synthesised excerpts (often < viewport/2). With
                        // chaptersBehind=1 (the memory-capped default full-book continuous mode
                        // needs on Android 7.1 tablets), a backward shift into a tall chapter
                        // sitting behind a short one makes the viewport midpoint overshoot the
                        // short chapter → gap=2 > chaptersBehind → forward shift immediately
                        // undoes the backward one. Raising to 3 absorbs one or two consecutive
                        // short chapters between the target and the new top slot without triggering
                        // this oscillation. Safe because elided chapter WebViews are small — no
                        // renderer-OOM risk that motivates the full-book cap. MUST be set before
                        // `initialize()` — the initial window size derives from it.
                        if (isElidedContinuous) view.chaptersBehind = 3
                        // Wire the presenter BEFORE attach so the coordinator's onRawPosition
                        // handler routes raw-position events through it on the very first scroll.
                        coordinator.presenter = continuousPresenter
                        continuousPresenter?.attach(view)
                        coordinator.attach(view)
                        view.annotationsAvailable = currentAnnotationsAvailable
                        view.readaloudAvailable = currentReadaloudAvailable
                        view.onFigureTap = { payload -> onFigureTap(payload) }
                        view.onFigureLongPress = { payload, anchorRect -> onFigureLongPress(payload, anchorRect) }
                        view.onSelectionEnded = { currentOnSelectionEnded() }
                        view.onSelectionActiveChanged = { active -> currentOnSelectionActiveChanged(active) }
                        view.onUserTouch = { onUserInteracted() }
                        // Continuous-mode body-font probe (issue #484). Fires once per chapter
                        // load with the source book's computed body `font-family`; the VM caches
                        // it as the elided-view fallback and backfills legacy null-font rows.
                        view.onBookBodyFont = onBookBodyFontFamily
                    }
                },
                // Availability flags can flip mid-session; keep the selection menu gates in sync.
                update = {
                    it.annotationsAvailable = annotationsAvailable
                    it.readaloudAvailable = readaloudAvailable
                    it.onUserTouch = { onUserInteracted() }
                },
                // Reset the coordinator's viewFlow when the view leaves composition on a mode
                // switch. Without this, the next continuous-mode entry gets the stale destroyed
                // view from viewFlow immediately (non-null) and navigateTo is silently a no-op.
                onRelease = { view ->
                    // Save cache here, while the view is still alive. By the time
                    // DisposableEffect.onDispose runs, continuousViewRef is already null.
                    val href = currentLocatorHref()
                    val height = href?.let { view.measuredHeightForHref(it) }
                    if (href != null && height != null) {
                        val offsets = view.sliceOffsetsForHref(href)
                        onContinuousCacheSave(
                            height, view.getServedHtmlBytesForHref(href),
                            offsets?.first ?: emptyList(),
                            offsets?.second ?: emptyList(),
                            offsets?.third ?: 0,
                        )
                    }
                    continuousViewRef.value = null
                    coordinator.detach()
                },
                modifier = readerModifier,
            )
            // Cover the container with a full-screen opaque overlay while it is either still
            // INVISIBLE (initial window measuring) or VISIBLE but waiting for Chromium to finish
            // rasterizing tiles at the initial scroll position. Without a full-screen overlay a
            // cold open at a non-zero position shows blank white tiles (Chromium rasterizes
            // asynchronously) around a small spinner for up to a few seconds. Also re-shows
            // during renderer-gone recovery (see recoverFromRendererGone).
            val continuousReaderForSpinner = continuousViewRef.value
            if (continuousReaderForSpinner != null && !continuousReaderForSpinner.isFirstLoadComplete.value) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                        .testTag(TestTags.READER_LOADING),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator()
                }
            }
            // Key on the view ref: AndroidView.factory (which sets continuousViewRef) runs as a
            // layout-phase effect, while LaunchedEffect runs as a composition-phase effect — there
            // is no guaranteed order between the two on first composition. Keying on the ref means
            // this coroutine only fires (or re-fires) once the factory has actually populated it.
            val continuousView = continuousViewRef.value
            // True only on the very first composition of this screen instance. Saved across
            // recompositions and rotation so the annotation-mark anchor is consumed exactly once —
            // it must NOT replay on rotation (where the user has been reading and `latestLocator()`
            // points elsewhere). Reading `latestLocator()` here doesn't work: `runReaderSyncCycle`
            // inside `openBook` writes `lastLocator` BEFORE this LaunchedEffect fires, so it's
            // already non-null at first composition and a takeIf guard against it strips the id.
            var focusIsFresh by rememberSaveable { mutableStateOf(true) }
            LaunchedEffect(continuousView) {
                val view = continuousView ?: return@LaunchedEffect
                val initialLocator = latestLocator() ?: state.initialLocator
                val rawHref = initialLocator?.href?.toString()
                    ?: chapters.firstOrNull()?.link?.href?.toString()
                    ?: return@LaunchedEffect
                val focusId = state.initialFocusAnnotationId?.takeIf { focusIsFresh }
                focusIsFresh = false
                // For annotation navigation (focusId set), append the element anchor so
                // resolveAnchorThenLand can fall back if scrollToFocusAnnotation doesn't resolve.
                // For position restoration (focusId null), never use the anchor: anchor-based
                // landing places the element top at the viewport top, losing position within the
                // element and ignoring the −vh/2 midpoint correction that scrollYForProgression
                // applies. ABS CFI locators populate locations.fragments with DOM element IDs,
                // so without this guard a ServerWins reopen drifts forward by up to a full page.
                val anchor = if (focusId != null) initialLocator?.locations?.fragments?.firstOrNull() else null
                val initialHref = if (anchor != null) "$rawHref#$anchor" else rawHref
                // Bootstrap persisted highlights for this freshly-bound view BEFORE chapters load:
                // the persisted-highlights LaunchedEffect above this block doesn't re-fire on the
                // ref-null→view transition (its keys don't include continuousViewRef.value), so on
                // a paged↔continuous orientation flip the new ContinuousHighlightRenderer would
                // otherwise never be invoked and ContinuousDecorationController's persisted
                // annotation state would stay empty — onPageFinished would skip every chapter as
                // it loaded.
                highlightRenderer.applyAnnotations(highlightRenders)
                // Load cache BEFORE initialize so the bytes can be passed into appendChapter
                // via setColdOpenEntry. appendChapter sets wv.cachedChapterBytes before loadUrl,
                // so shouldInterceptRequest serves from cache without a race.
                // No withContext(IO) here: loadColdOpenCache is a fast synchronous file read.
                // Using withContext(IO) caused the continuation to be resumed off the main thread
                // by Compose's FrameDeferringContinuationInterceptor, breaking WebView creation.
                val cacheEntry = loadColdOpenCache(rawHref)
                // Prime cachedChapterBytes BEFORE initialize calls loadUrl so shouldInterceptRequest
                // on the WebCore thread sees the cached bytes without a race.
                if (cacheEntry != null) {
                    view.setColdOpenEntry(rawHref, cacheEntry.xhtmlBytes)
                    if (cacheEntry.blockOffsetsPx.isNotEmpty()) {
                        view.setColdOpenSliceOffsets(
                            cacheEntry.blockOffsetsPx,
                            cacheEntry.blockPaths,
                            cacheEntry.measuredWidthPx,
                        )
                    }
                }
                view.initialize(
                    chapters = chapters,
                    prefs = formattingPrefs,
                    initialHref = initialHref,
                    initialProgression = initialLocator?.locations?.progression?.toFloat() ?: 0f,
                    publication = state.publication,
                    // Saved reading positions come from locatorAt, which measures progression at the
                    // viewport midpoint. The inverse — scrollYForProgression — places mid-chapter
                    // progressions back at the midpoint. Top-aligning instead drifts the view
                    // forward by half a viewport on every reopen. Annotation-tab opens still land
                    // precisely via the focusAnnotationId mark-anchor path in openWindowAt, which
                    // takes priority over the progression fallback.
                    alignToTop = false,
                    focusAnnotationId = focusId,
                )
                // setColdOpenEntry (called above) + initialize handle bytes priming synchronously
                // in appendChapter, before loadUrl fires.
            }
            // Install the Cadence per-chapter DOM-tokenisation hook so every chapter entering the
            // sliding window runs CadenceDomScript.tokeniseChapterJs and hands the parsed maps back
            // to the ViewModel. Null (Cadence disabled / no callback provided) leaves the hook
            // uninstalled — the reader renders exactly as before.
            LaunchedEffect(continuousView, onCadenceInstallChapterHook) {
                val view = continuousView ?: return@LaunchedEffect
                view.setCadenceOnChapterLoaded(onCadenceInstallChapterHook)
            }

            // Drive Auto-Scroll deltas into the ContinuousReaderView's scrollBy. When the view
            // reaches the bottom of the book the delta is rejected by the NestedScrollView and we
            // dispatch ReachedEndOfBook to stop the controller silently (ADR 0044).
            LaunchedEffect(continuousView) {
                val view = continuousView ?: return@LaunchedEffect
                autoScrollDeltas.collect { delta ->
                    val before = view.scrollY
                    view.scrollBy(0, delta)
                    val maxScroll = (view.getChildAt(0)?.height ?: 0) - view.height
                    if (view.scrollY == before || view.scrollY >= maxScroll - 1) {
                        onReachedEndOfBook()
                    }
                }
            }
        }
        // Vertical (Readium scroll) mode: drive Auto-Scroll deltas via JS `window.scrollBy`
        // because Readium's scroll mode intercepts native View.scrollBy on the inner WebView
        // (the existing volume-key path uses the same JS scroll mechanism, see line ~1810).
        // At chapter end we hand off to fragment.goForward() and use a ~600ms settle window so
        // the next chapter's WebView is painted before the ticker resumes scrolling on it.
        if (effectiveOrientation == ReaderOrientation.Vertical) {
            val verticalFragment = fragmentRef.value
            LaunchedEffect(verticalFragment) {
                if (verticalFragment == null) return@LaunchedEffect
                // JS evaluation is suspending inside the renderer bridge: a delta isn't collected
                // until the previous round-trip resolves, so per-delta dispatch already gets
                // natural backpressure-driven batching (no need to accumulate manually before the
                // call — the accumulator inside the controller only emits whole pixels).
                autoScrollDeltas.collect { flushed ->
                    // null = the WebView is gone mid-tick (chapter swap, fragment recreate): skip
                    // the iteration, the next delta will arrive once the fragment is back. The
                    // original direct-evaluateJavascript path used `?: return@collect` here for
                    // the same reason — must NOT treat it as "stuck at end" and fire end-of-book.
                    val moved = rendererBridge.scrollByPx(flushed) ?: return@collect
                    if (moved) return@collect
                    // Stuck at the bottom of this chapter. Vertical mode stops auto-scroll
                    // rather than auto-advancing — the user's eye is mid-viewport when scrollY
                    // hits max, so an immediate goForward would swap out ~half a viewport of
                    // unread text. The user pulls to advance, then re-taps the toggle on the
                    // next chapter when ready. Continuous mode has no chapter boundary so this
                    // limitation only applies here.
                    onReachedEndOfBook()
                }
            }
        }
        AnimatedVisibility(
            visible = pullActive,
            enter = slideInVertically(initialOffsetY = { if (pullForward) it else -it }) + fadeIn(),
            exit = slideOutVertically(targetOffsetY = { if (pullForward) it else -it }) + fadeOut(),
            modifier = Modifier
                .align(if (pullForward) Alignment.BottomCenter else Alignment.TopCenter)
                .padding(
                    // Clear the chapter rail (~24dp) for forward; the floating top app bar
                    // is hidden during reading so a smaller top inset is enough.
                    bottom = if (pullForward) 56.dp else 0.dp,
                    top = if (pullForward) 0.dp else 56.dp,
                ),
        ) {
            PullChip(forward = pullForward, progress = pullProgress)
        }
        // Masks the load/snap transition during a cross-resource jump. Drawn last so it sits above
        // the reader; the page colour makes it read as a brief blank rather than a flash of the
        // wrong page.
        if (navigating) {
            val loadingContentDescription = androidx.compose.ui.res.stringResource(com.riffle.app.R.string.ui_loading_3)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(formattingPrefs.theme.palette.background)
                    .testTag(TestTags.READER_NAV_COVER)
                    .semantics { contentDescription = loadingContentDescription },
            )
        }

        // Highlight actions sheet — opens when the user taps an existing highlight or immediately
        // after creating one. Floats as an overlay inside the reader so it has access to the
        // reader's BoxWithConstraints scope and sits above the reader content.
        val editTarget = highlightToEdit
        if (editTarget != null) {
            val current = highlightRenders.firstOrNull { it.id == editTarget.id }
            // TYPE_IMAGE annotations don't produce a HighlightRender (they have no text-selection
            // decoration), so `current` above is always null for image annotations. Fall back to
            // the full annotations list so the palette can still show the current colour selected.
            val currentAnnotation = annotations.firstOrNull { it.id == editTarget.id }
            // ADR 0056 §4: swatch + chip pre-selection is derived by [resolveDraftPopupSelection]
            // (pure helper — see its KDoc for the persisted-vs-draft rules; the draft case pre-
            // selects the per-book last-used state so a dismiss-without-explicit-pick auto-commits
            // in the user's remembered colour/emphasis).
            val isDraft = editTarget.id == com.riffle.feature.reader.AnnotationSession.DRAFT_ANNOTATION_ID
            val persistedEmphasisStyles: Set<com.riffle.core.models.EmphasisStyle> = run {
                val hlCfi = currentAnnotation?.cfi
                if (hlCfi.isNullOrEmpty()) emptySet()
                else emphasisPool.firstOrNull { it.cfi == hlCfi }
                    ?.emphasisStyles.orEmpty()
            }
            val popupSelection = resolveDraftPopupSelection(
                isDraft = isDraft,
                persistedColor = current?.color ?: currentAnnotation?.color,
                persistedEmphasisStyles = persistedEmphasisStyles,
                lastUsedHighlightColor = lastUsedHighlightColor,
                draftColorCleared = draftColorCleared,
                lastUsedEmphasisStyles = lastUsedEmphasisStyles,
            )
            val selectedColor = popupSelection.selectedColor
            val currentEmphasisStyles = popupSelection.emphasisStyles
            HighlightActionsPopup(
                anchorRect = editTarget.anchorRect.toIntRect(),
                selected = selectedColor,
                note = current?.note ?: currentAnnotation?.note,
                readerBackground = formattingPrefs.swatchBackdropColor,
                emphasisStyles = currentEmphasisStyles,
                onPick = { color -> onRecolorHighlight(editTarget.id, color) },
                onRemoveColor = { onRemoveHighlightColor(editTarget.id) },
                onToggleEmphasis = { style -> onToggleEmphasis(editTarget.id, style) },
                onDelete = { onDeleteHighlight(editTarget.id) },
                onOpenNoteEditor = { onOpenNoteEditor(editTarget.id, editTarget.anchorRect.toIntRect()) },
                onDismiss = { onDismissHighlightActions() },
                noteOnly = editTarget.noteOnly,
                showOpenInBook = showOpenInBook,
                onOpenInBook = { onOpenInBook(editTarget.id) },
            )
        }
        val noteTarget = noteEditorTarget
        if (noteTarget != null) {
            val current = highlightRenders.firstOrNull { it.id == noteTarget.id }
            val sheetLabels = annotationSheetLabels()
            var currentNoteText by remember(noteTarget.id) { mutableStateOf(current?.note ?: "") }
            val commitCurrent = { onCommitNoteEdit(noteTarget.id, currentNoteText.takeIf { it.isNotBlank() }) }
            BackHandler(enabled = true, onBack = commitCurrent)
            Box(
                modifier = Modifier.fillMaxSize().imePadding(),
                contentAlignment = Alignment.BottomCenter,
            ) {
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
                    initialNote = current?.note ?: "",
                    labels = sheetLabels,
                    onConfirm = { text -> onCommitNoteEdit(noteTarget.id, text.takeIf { it.isNotBlank() }) },
                    onDismiss = onCancelNoteEdit,
                    modifier = Modifier.fillMaxWidth(),
                    onTextChange = { currentNoteText = it },
                )
            }
        }
    }
}

// Maps an annotation colour token to a Readium highlight tint. v1 has only yellow (ADR 0028); a
// later colour-picker slice maps `color` to other tints.
private fun highlightTint(color: String): Int =
    android.graphics.Color.parseColor("#FFFDE68A")

@Composable
private fun KoFiNudgeOverlay(viewModel: EpubReaderViewModel, modifier: Modifier = Modifier) {
    val showKoFiNudge by viewModel.showKoFiNudge.collectAsState()
    com.riffle.feature.designsystem.KoFiNudgeCard(
        visible = showKoFiNudge,
        onNotNow = viewModel::dismissKoFiNudge,
        onSupport = viewModel::dismissKoFiNudge,
        modifier = modifier,
    )
}

@Composable
private fun AudiobookPlayerOverlay(
    sourceId: String,
    itemId: String,
    visible: Boolean,
    windowSizeClass: WindowSizeClass,
    onDismiss: () -> Unit,
    onSwitchToReadaloud: (Double) -> Unit,
) {
    val navController = rememberNavController()
    val encodedSource = URLEncoder.encode(sourceId, "UTF-8")
    val encoded = URLEncoder.encode(itemId, "UTF-8")
    // Always use the PREWARM_SENTINEL (-2f) so the NavBackStackEntry — and therefore
    // AudiobookPlayerViewModel — is created once and kept alive between swipe-up/down cycles.
    // The actual start position arrives via AudiobookHandoffState when the overlay is revealed.
    val startRoute = "overlay_audiobook/$encodedSource/$encoded?startAtSec=-2.0"

    // Slide up on show, slide down on dismiss. `overlayVisible` trails `visible` on the way out —
    // it stays true until the slide-down animation finishes, then flips to false (size 0).
    val slideProgress = remember { Animatable(0f) }
    var overlayVisible by remember { mutableStateOf(false) }
    LaunchedEffect(visible) {
        if (visible) {
            overlayVisible = true
            slideProgress.snapTo(0f)
            slideProgress.animateTo(1f, tween(durationMillis = 320, easing = FastOutSlowInEasing))
        } else {
            slideProgress.animateTo(0f, tween(durationMillis = 280, easing = FastOutSlowInEasing))
            overlayVisible = false
        }
    }

    NavHost(
        navController = navController,
        startDestination = startRoute,
        // size(0.dp) keeps the composable in the tree for pre-warming but makes it invisible.
        modifier = if (overlayVisible) {
            Modifier.fillMaxSize().graphicsLayer {
                translationY = (1f - slideProgress.value) * size.height
            }
        } else {
            Modifier.size(0.dp)
        },
    ) {
        composable(
            route = "overlay_audiobook/{sourceId}/{itemId}?startAtSec={startAtSec}",
            arguments = listOf(
                navArgument("sourceId") { type = NavType.StringType },
                navArgument("itemId") { type = NavType.StringType },
                navArgument("startAtSec") {
                    type = NavType.FloatType
                    defaultValue = -2f
                },
            ),
        ) { backStackEntry ->
            val koin = KoinPlatform.getKoin()
            val argSourceId = backStackEntry.arguments?.getString("sourceId").orEmpty()
            val argItemId = backStackEntry.arguments?.getString("itemId").orEmpty()
            val argStartAtSec = backStackEntry.arguments?.getFloat("startAtSec") ?: -2f
            val host = remember { ScreenScopedViewModelHost() }
            val viewModel: AudiobookPlayerViewModel = remember {
                host.adopt(
                    koin.get {
                        parametersOf(argItemId, argSourceId, null, null, argStartAtSec)
                    }
                )
            }
            DisposableEffect(Unit) { onDispose { host.clear() } }
            AudiobookPlayerScreen(
                windowSizeClass = windowSizeClass,
                onNavigateBack = onDismiss,
                onSwitchToReadaloud = { _, atSec -> onSwitchToReadaloud(atSec) },
                viewModel = viewModel,
            )
        }
    }
}

/**
 * Pull `outRect.bottom` up into the WebView's window-visible display frame, but only if it
 * sticks out below. The `outRect.top` — and therefore the framework's anchor for above-placement —
 * is left untouched whenever the selection is at least partially inside the visible band, so a
 * word visible at the last row still gets a popup that sits right above it rather than jumping up
 * to the visible-frame edge. When the selection is entirely below the visible band (real device
 * with a gesture bar strip painting content the user sees but the system considers off-window),
 * both edges get pulled to the band bottom so the framework's above-placement forces the toolbar
 * back into the visible area instead of falling off-screen below.
 */
internal fun clampReaderSelectionRectBottom(view: android.view.View, outRect: android.graphics.Rect) {
    val wvdf = android.graphics.Rect()
    view.getWindowVisibleDisplayFrame(wvdf)
    val locWin = IntArray(2)
    view.getLocationInWindow(locWin)
    val (newTop, newBottom) = clampReaderSelectionRectBottomYs(
        rectTop = outRect.top,
        rectBottom = outRect.bottom,
        viewportTop = wvdf.top,
        viewportBottom = wvdf.bottom,
        viewLocationInWindowY = locWin[1],
        viewHeight = view.height,
    )
    outRect.top = newTop
    outRect.bottom = newBottom
}

/**
 * Pure y-axis logic for [clampReaderSelectionRectBottom]. Returns the new (top, bottom) pair.
 * Only pulls `rectBottom` (and, if the entire selection is below the band, also `rectTop`) into
 * the visible band; leaves both alone when the selection is already inside the band.
 */
internal fun clampReaderSelectionRectBottomYs(
    rectTop: Int,
    rectBottom: Int,
    viewportTop: Int,
    viewportBottom: Int,
    viewLocationInWindowY: Int,
    viewHeight: Int,
): Pair<Int, Int> {
    val viewportBottomLocal = (viewportBottom - viewLocationInWindowY).coerceAtMost(viewHeight)
    val viewportTopLocal = (viewportTop - viewLocationInWindowY).coerceAtLeast(0)
    if (viewportBottomLocal <= viewportTopLocal) return rectTop to rectBottom
    if (rectBottom <= viewportBottomLocal) return rectTop to rectBottom
    val newBottom = viewportBottomLocal
    val newTop = if (rectTop > viewportBottomLocal) viewportBottomLocal else rectTop
    return newTop to newBottom
}

// Returns true if the tap that just fired should be swallowed because it dismissed an active
// text-selection popup. Consumes the flag (clears it) so subsequent taps toggle immersive
// normally. Extracted for JVM unit-testing — the paged InputListener.onTap wraps around a
// Compose closure that can't be exercised without a live Readium fragment.
internal fun consumeSelectionSuppressedTap(activeAtDown: AtomicBoolean): Boolean =
    activeAtDown.getAndSet(false)

// Builds the DirectionalNavigationAdapter Riffle attaches to paged/vertical mode. Extracted so a
// JVM test can pin the tap-navigation config: tapEdges MUST stay empty so screen taps toggle
// immersive mode instead of turning the page (Readium's default enables horizontal edge taps).
// Keyboard nav and the animated ViewPager transition remain intact.
@OptIn(ExperimentalReadiumApi::class)
private fun com.riffle.feature.reader.AnchorRect.toIntRect() = IntRect(left, top, right, bottom)

internal fun createPagedDirectionalNavigationAdapter(
    navigator: org.readium.r2.navigator.OverflowableNavigator,
): DirectionalNavigationAdapter =
    DirectionalNavigationAdapter(
        navigator = navigator,
        tapEdges = emptySet(),
        animatedTransition = true,
    )

// Fraction of the view width that forms the left/right tap edge zones.
internal const val PAGE_EDGE_TAP_FRACTION = 0.20f

// Fraction of the view height excluded from the top and bottom — taps in those bands do not
// navigate pages so they can still reach the top/bottom UI chrome.
internal const val PAGE_EDGE_TAP_VERTICAL_GUARD = 0.15f

/**
 * Maps a raw tap point inside a paginated view to a page-turn direction, or null when the tap
 * falls outside the edge zones.
 *
 * Left zone (x < [edgeFraction] of width) → [PageDirection.Backward].
 * Right zone (x > 1 − [edgeFraction] of width) → [PageDirection.Forward].
 * Both zones only apply inside the mid-vertical band (excluding the top and bottom
 * [verticalGuard] fractions) so accidental brushes near the app-bar or bottom chrome are ignored.
 */
internal fun pageEdgeTapDirection(
    x: Float,
    y: Float,
    viewWidth: Int,
    viewHeight: Int,
    edgeFraction: Float = PAGE_EDGE_TAP_FRACTION,
    verticalGuard: Float = PAGE_EDGE_TAP_VERTICAL_GUARD,
): PageDirection? {
    if (viewWidth <= 0 || viewHeight <= 0) return null
    val yFrac = y / viewHeight
    if (yFrac < verticalGuard || yFrac > 1f - verticalGuard) return null
    return when {
        x / viewWidth < edgeFraction -> PageDirection.Backward
        x / viewWidth > 1f - edgeFraction -> PageDirection.Forward
        else -> null
    }
}

// Named class (not anonymous) so Android's addJavascriptInterface reflection can discover the
// @JavascriptInterface-annotated methods reliably across all API levels and R8 configurations.
internal class RiffleSelectionRectBridge(
    private val store: java.util.concurrent.atomic.AtomicReference<android.graphics.RectF?>,
    private val activeAtDown: java.util.concurrent.atomic.AtomicBoolean,
    private val onBodyFont: ((String) -> Unit)? = null,
) {
    @android.webkit.JavascriptInterface
    fun onRect(left: Double, top: Double, right: Double, bottom: Double) {
        store.set(android.graphics.RectF(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat()))
    }

    // Called from the touchstart listener in SELECTION_SPAN_TRACKER_JS with the selection state
    // at the start of the touch (before any tap-to-dismiss has cleared it). The paged
    // InputListener.onTap handler consumes this on the same touch to decide whether the tap is
    // a selection-popup dismissal (skip immersive toggle) or a normal tap (toggle as usual).
    @android.webkit.JavascriptInterface
    fun onActiveAtDown(active: Boolean) {
        activeAtDown.set(active)
    }

    /**
     * Called from SELECTION_SPAN_TRACKER_JS on every selectionchange with a JSON array of the
     * figures enclosed by the current live range (raster figures rasterised via canvas to a data
     * URI while the range was still live; SVG serialised verbatim). Fills
     * [SelectionFiguresStash] so [EpubReaderViewModel.createHighlight] picks them up when the user
     * confirms the highlight from Readium's paginated action-mode menu — the paginated path
     * doesn't go through [ChapterWebView.withSelectionTextAndProgression], which is why we bridge
     * the figures here on the paginated Readium WebView too.
     */
    @android.webkit.JavascriptInterface
    fun onFigures(json: String) {
        val figures = mutableListOf<com.riffle.core.models.EmbeddedFigure>()
        try {
            val arr = org.json.JSONArray(json)
            for (i in 0 until arr.length()) {
                val f = arr.optJSONObject(i) ?: continue
                figures += com.riffle.core.models.EmbeddedFigure(
                    href = f.optString("href").takeIf { !f.isNull("href") && it.isNotEmpty() },
                    svg = f.optString("svg").takeIf { !f.isNull("svg") && it.isNotEmpty() },
                    caption = f.optString("caption", ""),
                    order = f.optInt("order", i),
                    imageBytes = f.optString("bytes").takeIf { !f.isNull("bytes") && it.isNotEmpty() },
                )
            }
        } catch (_: Exception) {
            // Malformed payload — drop everything to a defined empty state rather than partial.
            figures.clear()
        }
        SelectionFiguresStash.set(figures)
    }

    /**
     * Called from [ReaderWebViewScripts.SELECTION_SPAN_TRACKER_JS] on every selectionchange with
     * the computed `font-family` at the range's start element (issue #484). Stashed so the
     * paginated action-mode's Highlight handler ([EpubReaderViewModel.createHighlight]) can
     * persist it onto the annotation — the paginated path doesn't route through
     * [ChapterWebView.withSelectionTextAndProgression], which is where continuous mode reads
     * `ff` out of the stashed JSON payload.
     */
    @android.webkit.JavascriptInterface
    fun onFontFamily(fontFamily: String) {
        SelectionFontStash.set(fontFamily)
    }

    /**
     * Called from [ReaderWebViewScripts.SELECTION_SPAN_TRACKER_JS] on every selectionchange with
     * the inline-formatted excerpt HTML for the current live range (issue: elided view drops
     * italics). The extractor emits only the allowlisted inline tags; the render side re-enforces
     * the same allowlist as defence-in-depth. Stashed for the paginated action-mode's Highlight
     * handler ([EpubReaderViewModel.createHighlight]) so the row lands with the formatting
     * preserved — same reason we bridge figures and font-family here for paginated mode.
     */
    @android.webkit.JavascriptInterface
    fun onSnippetHtml(html: String) {
        SelectionSnippetHtmlStash.set(html)
    }

    /**
     * Called from the SELECTION_SPAN_TRACKER_JS installer once per chapter load with the source
     * book's computed body `font-family` (issue #484). Routes into
     * [EpubReaderViewModel.noteBookBodyFontFamily] via [onBodyFont] — the VM caches it as the
     * elided-view fallback and backfills every legacy null-font row on this book at the DB
     * layer so legacy annotations render in the origin's face without waiting for the user to
     * create a new one first.
     */
    @android.webkit.JavascriptInterface
    fun onBookBodyFont(fontFamily: String) {
        onBodyFont?.invoke(fontFamily)
    }
}
