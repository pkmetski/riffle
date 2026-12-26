package com.riffle.app.feature.reader

import android.content.Context
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import androidx.core.view.doOnNextLayout
import com.riffle.core.domain.FormattingPreferences
import com.riffle.core.logging.LogChannel
import com.riffle.core.logging.Logger
import com.riffle.core.logging.NoopLogger
import com.riffle.feature.reader.AboveSlotCompensationGate
import com.riffle.feature.reader.ContinuousMemoryPolicy
import com.riffle.feature.reader.ContinuousPositionTracker
import com.riffle.feature.reader.ContinuousSlotGeometry
import com.riffle.feature.reader.continuousSliceCssInjectionJs
import org.readium.r2.shared.publication.Publication
import com.riffle.feature.reader.AnnotationHighlight

/**
 * The sliding-window state machine behind [ContinuousReaderView].
 *
 * Owns `topIndex`, the live `webViews` list, the parallel `measuredHeights`, the pending-initial-
 * scroll / landing-hold / reapply state, the [ChapterWindowManager] shift decisions, the recycled-
 * WebView pool, and the append/prepend/remove chapter operations. Talks to [NestedScrollView]-flavour
 * scroll primitives via [ContinuousScrollPort] so the algorithm is decoupled from the concrete View —
 * a first step toward JVM-testing the window state in isolation (issue #390).
 *
 * [ContinuousReaderView] retains touch/fling arbitration, `requestChildFocus` / `scrollBy` overrides
 * (the selection-jump fix), the fling cap, and the [android.view.View.computeScroll] override — the
 * pieces that must live on a real [android.view.View]. The View calls [tickLandingHold] each
 * `computeScroll` and [onTouchDown] on `ACTION_DOWN` so the controller can react to those View-only
 * signals without owning them.
 */
internal class ContinuousWindowController(
    private val port: ContinuousScrollPort,
    private val context: Context,
    private val onRawPosition: (href: String, progression: Float) -> Unit,
    /**
     * Publish `viewportHeightPx / measuredHeight` for a chapter when its height first lands
     * or changes. Called from the `onHeightMeasured` callbacks in [appendChapter] and
     * [prependChapter]. Feeds `ContinuousPresenter.feedViewportFraction` (issue #399). MUST
     * NOT be invoked from scroll callbacks — see the flake-avoidance rules in the issue.
     */
    private val onViewportFractionMeasured: (href: String, fraction: Double) -> Unit = { _, _ -> },
    /** Injectable clock so [PageScrollCoalescer]'s validity window is testable without touching
     *  Android SDK time APIs. Defaults to [android.os.SystemClock.uptimeMillis] in production. */
    private val nowMs: () -> Long = { android.os.SystemClock.uptimeMillis() },
) : ContinuousHighlightTarget, ContinuousNavigationView {

    companion object {
        // Window buffers were 3+3 (WINDOW_SIZE=7) with a recycled pool cap of WINDOW_SIZE, so
        // Continuous mode could hold up to 14 stacked ChapterWebViews with fully rasterized tiles
        // (setOffscreenPreRaster=true). On a 1 GB Android 7.1 tablet that is enough to trip the
        // renderer heap and get the app killed with no crash trace. Cut first to 2+2, then to 1+1
        // (the initial-land gate used to wait for EVERY window chapter to measure, so each extra
        // buffer chapter directly extended the cold-open spinner time; it now waits for the
        // target only and loads the neighbours after the reveal — see
        // ContinuousPositionTracker.InitialWindow.pendingMeasureIndices). One behind / one ahead
        // is enough to hide the next chapter boundary from a scroll fling without paying the
        // renderer memory for chapters two removed from the viewport.
        /** Default number of chapters kept behind the viewport midpoint. Full-book continuous
         *  mode uses this; the elided (Highlights-mode) reader raises it — see
         *  [chaptersBehind]. Capped at 1 by memory constraints on Android 7.1 tablets: bigger
         *  buffers OOM the WebView renderer with real EPUB chapters loaded with offscreen
         *  pre-raster. Elided-view chapters are synthesised excerpts, small enough to lift the
         *  cap safely. */
        private const val DEFAULT_CHAPTERS_BEHIND = 1

        /** See [ContinuousReaderView.CHAPTERS_AHEAD]. */
        private const val CHAPTERS_AHEAD = 1

        /** Baseline max detached WebViews retained for reuse across window shifts (full-book
         *  continuous mode: `windowSize == 3`). Pooled views keep the previous page's DOM +
         *  rasterized tiles resident until reuse (recycle() blanks the URL but preRaster still
         *  holds an empty document's tiles), so the cap has to stay tight on the Android 7.1
         *  memory budget. Elided-view mode gets a pool matching its larger `windowSize` via
         *  [recyclePoolMax] — synthetic chapters are small enough to lift the cap safely. */
        internal const val DEFAULT_RECYCLE_POOL_MAX = 2

        /**
         * Upper bound on how long a deferred neighbour load may go without reporting
         * `onPageFinished` before the next deferred load is started anyway, so a stalled or
         * renderer-killed load can't leave the rest of the window unloaded.
         */
        private const val DEFERRED_LOAD_TIMEOUT_MS = 6_000L

        /**
         * Grace period after a window (re)build before the initial scroll is forced to fire even if
         * the target chapter has not measured — so a slow/failed measurement can't strand the
         * reader on a blank position. Sized to cover cold-open of the whole 3-chapter window on a
         * low-memory Android 7.1 tablet, where 700 ms routinely elapsed before even the target
         * chapter reported its real height. When the fallback wins, the initial land happens on
         * placeholder-sum coordinates and later target-remeasures hard-scroll again — visible as
         * content "reshuffling" during the load — so keeping it long enough that measurements win
         * in the common case is worth the extra spinner time on very slow devices.
         */
        private const val INITIAL_SCROLL_FALLBACK_MS = 2500L

        /** How long after the initial land to override framework smooth-scroll restoration of a
         *  stale scrollY. */
        private const val LANDING_HOLD_MS = 600L

        /**
         * Fallback delay after the initial scroll before the reader is revealed unconditionally,
         * in case [ChapterWebView.onCurrentContentPainted] is never delivered (renderer crash,
         * API-level quirk on older devices). Keeps the reader from appearing stuck at a blank
         * screen when the callback is dropped.
         */
        private const val PAINTED_FALLBACK_MS = 2000L


        /**
         * Fixed animation duration for a volume-key page scroll. Matches the Chromium `behavior:
         * 'smooth'` scroll duration used by paginated/vertical mode via [ScrollBoundaryNavigationContainer]
         * closely enough that rapid presses feel the same in both modes. Also the validity window for
         * [PageScrollCoalescer], so a new press coalesces iff its predecessor is still animating.
         */
        internal const val PAGE_SCROLL_DURATION_MS = 300

        /**
         * Upper bound on the loaded window when [ChapterWindowManager.Decision.AppendOnly] is
         * growing it to escape a fits-in-viewport wall-off. Real front-matter sequences (praise,
         * "selected works from…", title, copyright, dedication, contents, author's note) top out
         * well under this; the cap only exists to prevent a pathological all-tiny-chapters book
         * from loading the entire spine at open. Once one chapter measures larger than the
         * remaining viewport space, AppendOnly stops firing naturally regardless of the cap.
         */
        private const val APPEND_ONLY_MAX_WINDOW = 8

        /**
         * Poll interval for retiring a stale [backwardNavigationIntent] after ACTION_UP. The
         * intent must outlive the finger (a backward fling reaches the top clamp after UP), so
         * it can only be dropped once the scroller comes to rest. One frame (~16 ms) would race
         * the posted [maybeShift] that consumes the intent at the clamp; 150 ms is comfortably
         * after it while still far shorter than any deliberate next gesture.
         */
        private const val BACKWARD_INTENT_IDLE_POLL_MS = 150L

        /**
         * Upper bound on how long the backward-prepend scroll floor may wait for Chromium's
         * visual-state (paint) callback after the chapter has measured. Generous because slow
         * GPUs are exactly the case the paint gate exists for; when it expires the floor lifts
         * and behavior degrades to the pre-gate state (scrolling may briefly show unpainted
         * white).
         */
        private const val PREPEND_PAINT_TIMEOUT_MS = 5_000L

    }

    /** The [LinearLayout] the [ContinuousReaderView] wraps; controller owns and mutates its children. */
    val container: LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
    }

    /** Whether the text-selection menu should offer "Highlight" (books with annotations UI). */
    var annotationsAvailable: Boolean = false
        set(value) {
            field = value
            webViews.forEach { it.annotationsAvailable = value }
        }

    /** Whether the text-selection menu should offer "Play" (readaloud books only). */
    var readaloudAvailable: Boolean = false
        set(value) {
            field = value
            webViews.forEach { it.readaloudAvailable = value }
        }

    /**
     * Called on the main thread with (chapter href, selected text, evalJs) when the user taps
     * "Play". See [ContinuousReaderView.onPlayFromHereSelection].
     */
    var onPlayFromHereSelection: ((href: String, selectedText: String, evalJs: (String, (String?) -> Unit) -> Unit) -> Unit)? = null

    /**
     * Set once by the parent [ContinuousReaderView] with the VM callback that consumes the
     * source book's computed body `font-family` on chapter load (issue #484). Chapter WebViews
     * created after this is set forward their probe callback here.
     */
    var onBookBodyFont: ((String) -> Unit)? = null

    /** Set once via [install]. */
    private lateinit var binder: ChapterWebViewBinder

    /** All chapters in reading order. Set once via [initialize]. */
    private var allChapters: List<ContinuousReaderView.ChapterEntry> = emptyList()

    /** Current formatting preferences for CSS injection. */
    private var formattingPrefs: FormattingPreferences = FormattingPreferences()

    // Cold-open cache: set before initialize() so appendChapter can prime the WebView with
    // cachedChapterBytes before loadUrl fires, avoiding a race with shouldInterceptRequest.
    private var coldOpenHref: String? = null
    private var coldOpenBytes: ByteArray? = null
    private var coldOpenOffsets: List<Int> = emptyList()
    private var coldOpenPaths: List<String> = emptyList()
    private var coldOpenWidthPx: Int = 0

    fun setColdOpenEntry(href: String, bytes: ByteArray) {
        coldOpenHref = href.substringBefore('#')
        coldOpenBytes = bytes
    }

    /**
     * Prime the cached slice block offsets for the cold-open target so [rebuildSlices] can tile the
     * chapter instantly instead of re-measuring (which must wait for figure images to decode). Used
     * only when [widthPx] matches the current render width — a different fold-state width would make
     * the cached offsets wrong, so those fall back to a fresh measure.
     */
    fun setColdOpenSliceOffsets(offsetsPx: List<Int>, paths: List<String>, widthPx: Int) {
        coldOpenOffsets = offsetsPx
        coldOpenPaths = paths
        coldOpenWidthPx = widthPx
    }

    // Per-href slice offsets (device-px), paths and measured width, so the host can persist them and prime a future cold open (setColdOpenSliceOffsets).
    private val computedSliceOffsets = mutableMapOf<String, Triple<List<Int>, List<String>, Int>>()

    fun sliceOffsetsForHref(href: String): Triple<List<Int>, List<String>, Int>? =
        computedSliceOffsets[href.substringBefore('#')]

    // onDetachedFromWindow fires before AndroidView.onRelease, so bytes are snapshotted here in
    // onDetach() and getServedHtmlBytesForHref falls back to this map after webViews is cleared.
    private val savedChapterHtmlBytes = mutableMapOf<String, ByteArray>()

    /** Publication used by [ChapterWebView] to serve EPUB resources via shouldInterceptRequest. */
    private var publication: Publication? = null

    /**
     * Index into [allChapters] of the topmost loaded chapter.
     * The window covers [topIndex .. topIndex + loadedCount - 1] (clamped to list bounds),
     * keeping [CHAPTERS_BEHIND] chapters behind the reader and [CHAPTERS_AHEAD] ahead.
     */
    var topIndex: Int = 0
        private set

    /**
     * Parallel list to the loaded WebViews; index i matches container.getChildAt(i), which is the
     * chapter's full-content-height slot ([android.widget.FrameLayout]) hosting the WebView — see
     * [syncChapterWindows] for why the WebView itself is not the slot.
     */
    private val webViews = mutableListOf<ChapterWebView>()

    /**
     * Invoked when the container is first revealed after [initialize] and again after each
     * [recoverFromRendererGone] cycle. Wired from [ContinuousReaderView] to flip a Compose state
     * used by [EpubReaderScreen] to overlay a loading spinner over the still-INVISIBLE container
     * during the measurement gate. Not re-armed on cross-chapter jumps (`smoothTail = true`):
     * those already animate visibly and would look worse under a full-screen spinner.
     */
    internal var onFirstLoadComplete: () -> Unit = {}

    /** Paired with [onFirstLoadComplete]; fired when [recoverFromRendererGone] resets the flag so
     *  the spinner reappears during the rebuild. */
    internal var onFirstLoadRestart: () -> Unit = {}
    private var firstLoadComplete: Boolean = false

    private fun notifyFirstLoadCompleteOnce() {
        // Every reveal path funnels through here, so this is where the neighbours' loads begin —
        // after the target is on screen, never competing with its parse or first raster. Runs
        // ahead of the once-guard because a cross-window nav rebuild reveals without cycling
        // `firstLoadComplete` when the nav cover isn't involved.
        startNextDeferredLoad()
        if (firstLoadComplete) return
        firstLoadComplete = true
        logger.d(LogChannel.Reader) {
            "continuous open: revealed ${nowMs() - windowBuiltAtMs}ms after window build " +
                "(${deferredInitialLoads.size} neighbour chapters still deferred)"
        }
        onFirstLoadComplete()
    }

    /** Wired by [ContinuousReaderView.logger] from the reader ViewModel so decoration-path
     *  diagnostics land in the in-app debug screen (channel [LogChannel.ReaderDecoration]).
     *  Setter propagates to the child [ContinuousDecorationController]. */
    internal var logger: Logger = NoopLogger
        set(value) {
            field = value
            decorations.logger = value
        }

    /** Owns annotation + search decoration state and the apply-to-window loops. */
    private val decorations = ContinuousDecorationController(
        port = object : ContinuousDecorationController.Port {
            override fun forEachLoadedWebView(block: (ChapterWebViewLike) -> Unit) = allLoadedWebViews().forEach(block)
            override fun findLoadedWebView(href: String): ChapterWebViewLike? =
                webViews.firstOrNull { it.chapterHref == href }
            override fun scrollTo(y: Int) = port.scrollTo(y)
            override fun smoothScrollTo(y: Int) = port.smoothScrollTo(y)
            override fun clearLandingHold() = this@ContinuousWindowController.clearLandingHold()
            override fun buildWindow(): List<ContinuousPositionTracker.ChapterSlot> = this@ContinuousWindowController.buildWindow()
            override val viewportHeightPx: Int get() = port.viewportHeightPx
            override val currentScrollY: Int get() = port.currentScrollY
        },
    )

    /**
     * Install a per-chapter Cadence hook that fires whenever a loaded chapter enters the sliding
     * window. See [ContinuousDecorationController.setCadenceOnChapterLoaded]. Called by the reader
     * screen once the Cadence session is bound; null clears the hook.
     */
    fun setCadenceOnChapterLoaded(hook: ((wv: ChapterWebViewLike) -> Unit)?) {
        decorations.setCadenceOnChapterLoaded(hook)
    }

    /**
     * Fan an ADR-0048 Highlights-mode DOM patch out to every loaded chapter WebView in the sliding
     * window. Each patch's JS resolves its target via `data-ann-id` and no-ops on chapters that
     * don't hold the annotation, so the broadcast is safe. Paginated / vertical mode route this
     * through [com.riffle.app.feature.reader.renderer.RendererBridge]; continuous mode must fan
     * out here because the Readium fragment is parked at height=0 and holds no elided DOM.
     */
    override fun applyHighlightDomPatch(patch: com.riffle.feature.reader.highlights.HighlightsDomPatch) {
        val js = patch.applyJs()
        for (wv in allLoadedWebViews()) {
            wv.evaluateJavascript(js, null as ((String?) -> Unit)?)
        }
    }


    /** True while a window-shift operation (removeTop/removeBottom/prependChapter) is in progress. */
    private var shiftInProgress = false

    /** True while a window-shift is scheduled (posted) but not yet executed. */
    private var shiftPending = false

    /** Owns the shift-direction algorithm and the justShiftedForward oscillation guard. */
    private val windowManager = ChapterWindowManager(DEFAULT_CHAPTERS_BEHIND)

    /**
     * Direction of the active manual navigation. A short part-title page can leave the viewport
     * midpoint in the following chapter even at scrollY=0, so geometry cannot distinguish a
     * genuine backward gesture from forward-shift compensation.
     */
    private var backwardNavigationIntent = false

    /**
     * A drag can deliver more ACTION_MOVE events after its first prepend has completed. Those
     * moves still describe the same gesture, so they must not re-arm another prepend while the
     * placeholder-height scroll compensation is settling.
     */
    private var backwardShiftConsumedForTouchGesture = false

    @androidx.annotation.VisibleForTesting
    internal val hasPendingBackwardNavigationIntent: Boolean
        get() = backwardNavigationIntent

    /**
     * Test seam: true once [onTouchDown] has fired after the most recent [openWindowAt]. Drives
     * the regression guard that prevents a late reapply-landing (triggered by an image load
     * completing after initial measurement) from re-arming the landing hold and freezing the
     * reader after the user starts scrolling — the "stuck title page" regression.
     */
    @androidx.annotation.VisibleForTesting
    internal val isReapplyLandingSuperseded: Boolean
        get() = reapplyLandingSuperseded

    /**
     * Test seam: true from every [prependChapter] call until the next [onTouchDown] (after the
     * chapter is measured and painted). With this armed, [backwardPrependScrollFloorY] keeps the
     * scroll floor at the real chapter height through the end of the crossing gesture, preventing
     * the "abrupt jump to Index" regression (2026-08-06).
     */
    @androidx.annotation.VisibleForTesting
    internal val isBoundaryDetentArmed: Boolean
        get() = boundaryDetentArmed

    /**
     * Test seam: true once the first-land reveal was deliberately delayed (via postDelayed or
     * [ChapterWebView.onCurrentContentPainted]) rather than firing on the next animation frame.
     * The regression assertion is that this is true after any initial open: if the fix is reverted
     * (postOnAnimation replaces the delayed reveal), this stays false and the test fails.
     */
    @androidx.annotation.VisibleForTesting
    internal var firstRevealGatedOnPaint: Boolean = false
        private set

    /**
     * Test entry point for triggering a non-smooth initial open at [progression] inside [href].
     * Simulates reopening a book at a saved mid-chapter reading position without using smooth-tail
     * (TOC navigation) semantics. Used by [ContinuousChapterBoundaryHarnessTest] to exercise the
     * timed-reveal code path without requiring a stubbed reading position.
     *
     * Resets [firstLoadComplete] and notifies [onFirstLoadRestart] before the open so that the
     * test's `waitUntil { isFirstLoadComplete.value }` gates on the NEW landing, not on the
     * already-completed initial open (non-smooth opens don't reset firstLoadComplete in production
     * because there is no user-visible spinner between navigations, but in tests we need the wait).
     */
    @androidx.annotation.VisibleForTesting
    internal fun openWindowAtNonSmoothForTest(href: String, progression: Float) {
        firstLoadComplete = false
        onFirstLoadRestart()
        firstRevealGatedOnPaint = false
        // Mirror the cross-window navigateTo teardown so stale WebViews from the initial open do
        // not pollute webViewIndexFor lookups in the next window's postLandAt closure.
        destroyAllSliceSiblings()
        webViews.forEach { it.destroy() }
        webViews.clear()
        measuredHeights.clear()
        container.removeAllViews()
        recycledViews.forEach { it.destroy() }
        recycledViews.clear()
        openWindowAt(href, progression, smoothTail = false)
    }

    /**
     * True while the current touch gesture has already been consumed by a backward prepend.
     * [ContinuousReaderView.fling] checks this to swallow the gesture's release-velocity fling:
     * the top clamp ate the gesture, so letting its momentum restart AFTER the prepend's scroll
     * compensation would carry the reader deep past the chapter boundary the prepend just
     * revealed. Cleared on the next ACTION_DOWN (and every window rebuild / explicit nav).
     */
    val suppressGestureFling: Boolean
        get() = backwardShiftConsumedForTouchGesture

    /**
     * Chapters kept behind the viewport before a forward shift fires. Elided-view opens set this
     * to 2+ (see [DEFAULT_CHAPTERS_BEHIND]) so tiny synthetic chapters don't oscillate. MUST be
     * set before [openWindowAt] — the initial window size derives from it and can't be resized
     * mid-window.
     */
    internal var chaptersBehind: Int
        get() = windowManager.chaptersBehind
        set(value) { windowManager.chaptersBehind = value }

    private val windowSize: Int get() = chaptersBehind + 1 + CHAPTERS_AHEAD

    /**
     * Recycled-WebView pool cap, sized to the current window. The class-comment invariant is that
     * the pool cap should equal `windowSize`; when the elided reader raises `chaptersBehind` to 3
     * (windowSize 5), a hard-coded cap of 2 would destroy 2 WebViews on every shift instead of
     * recycling them.
     */
    private val recyclePoolMax: Int get() = maxOf(DEFAULT_RECYCLE_POOL_MAX, windowSize)

    /** True while rebuilding the window after a WebView renderer-process death. */
    private var rendererRecovering = false

    /** Measured content heights for each WebView in the current window. */
    private val measuredHeights = mutableListOf<Int>()

    /**
     * Window indices (0-based) of chapters that must report their real height before the
     * initial scroll fires. Populated in [openWindowAt]; cleared as each chapter measures.
     */
    private val pendingInitialMeasureIndices = mutableSetOf<Int>()

    private var landedOverPlaceholderAbove = false

    private fun hasPlaceholderAboveTarget(): Boolean {
        val targetIndex = pendingTargetHref?.let { webViewIndexFor(it) } ?: return false
        return (0 until targetIndex).any { measuredHeights.getOrNull(it) == placeholderHeight }
    }

    /**
     * Initial-window chapters whose [ChapterWebView.loadChapter] is held back until the target
     * chapter has been revealed (see [ContinuousPositionTracker.InitialWindow.deferredLoadOrder]).
     * Drained one at a time by [startNextDeferredLoad]; flushed wholesale by an in-window
     * [navigateTo] so a TOC/bookmark jump to a neighbour never waits on the chain.
     */
    private val deferredInitialLoads = ArrayDeque<ChapterWebView>()

    /** The deferred chapter currently loading; the next one starts when it reports page-finished. */
    private var deferredLoadInFlight: ChapterWebView? = null
    private var deferredLoadTimeout: Runnable? = null

    /** Uptime at the last [openWindowAt], for the reveal-latency log line. */
    private var windowBuiltAtMs = 0L

    /**
     * Incremented on every [openWindowAt] call. Captured by paint-gate callbacks (dismissSpinner,
     * revealSmooth) so a stale callback from a previous window that fires after a rebuild becomes
     * a no-op — prevents premature firstLoadComplete notifications from old postDelayed closures.
     */
    private var windowGeneration = 0

    /**
     * True while window slot 0 is a deferred, still-unmeasured behind-neighbour of the target.
     * Feeds the same backward scroll floor / shift hold as an unmeasured backward prepend
     * ([backwardPrependScrollFloorY], [maybeShift]): scrolling up into the blank placeholder would
     * otherwise map blank-dragged pixels onto content the user never saw once the real height
     * lands (the prepend "teleport" of 2026-08-05).
     */
    private var initialTopAwaitingMeasure = false

    /**
     * Deferred initial-window slots ABOVE the target that have not measured yet (the elided
     * reader opens with `chaptersBehind = 3`, so this can be more than slot 0). Their first
     * measurement is compensated after layout so the revealed text never moves, and the
     * backward scroll floor ([deferredAboveFloorY]) covers all of them, not just slot 0.
     */
    private val deferredAboveUnmeasured = mutableSetOf<ChapterWebView>()

    /**
     * Landings requested while an above slot's scroll compensation is still waiting for layout
     * are held until it has been applied — see [AboveSlotCompensationGate] (#1109).
     */
    private val aboveCompensation = AboveSlotCompensationGate()

    /**
     * Lowest scrollY allowed while any above-target deferred slot is still an unmeasured
     * placeholder: the bottom edge of the lowest such slot. Same rationale as
     * [backwardPrependScrollFloorY] — blank-dragged placeholder pixels would otherwise resolve
     * to content the user never saw once the real height lands.
     */
    private val deferredAboveFloorY: Int
        get() {
            val lowest = deferredAboveUnmeasured.maxOfOrNull { webViews.indexOf(it) } ?: return 0
            if (lowest < 0) return 0
            return measuredHeights.take(lowest + 1).sum()
        }

    /**
     * An in-window [navigateTo] whose target slot was still a deferred, unmeasured placeholder
     * when requested. Landing on placeholder geometry would put the reader at the wrong offset
     * (and, for an above-target slot, be shifted again by the measure compensation), so the
     * landing waits for that slot's first measurement.
     */
    private var pendingInWindowNav: Pair<ChapterWebView, () -> Unit>? = null

    /**
     * Closure that performs the initial [android.view.View.scrollTo] once all chapters in
     * [pendingInitialMeasureIndices] have reported their real heights.
     */
    private var pendingInitialScroll: (() -> Unit)? = null

    /** The active safety-net fallback [Runnable] posted by [openWindowAt], or null. */
    private var pendingFallbackRunnable: Runnable? = null

    /** Href of the chapter the initial scroll lands on. Stable across window shifts. */
    private var pendingTargetHref: String? = null

    /**
     * The initial-scroll closure, retained when the safety-net fallback fires it BEFORE the target
     * chapter measured. Re-invoked once the target chapter reports its real height so an
     * annotation/resume landing corrects itself instead of resting near the chapter top.
     */
    private var reapplyLandingAfterFallback: (() -> Unit)? = null

    /** Target chapter height used by the last re-applied landing; re-apply again when it changes. */
    private var reapplyTargetLastHeight: Int = -1

    /**
     * True while a smooth-tail initial land is running (set by [openWindowAt] when
     * `smoothTail = true`). Used to suppress `reapplyLandingAfterFallback` — a target-chapter
     * remeasure during the ~250 ms smooth animation would re-invoke the initial-scroll closure
     * and hard-scrollTo mid-animation, chopping the tween. In smoothTail mode we accept a small
     * position offset from late reflow rather than kill the visible motion. Cleared on
     * [onTouchDown] and by any subsequent [navigateTo].
     */
    private var smoothTailInProgress: Boolean = false

    /**
     * True from the first [onTouchDown] after [openWindowAt] until the next [openWindowAt].
     * Guards against already-posted `postLandAt` closures running after the user has touched:
     * a `reapplyLandingAfterFallback` triggered by a late chapter remeasure (e.g. a cover image
     * loading AFTER the initial height measurement) can have a `port.post { postLandAt }` already
     * queued when `onTouchDown` runs. `onTouchDown` nulls `reapplyLandingAfterFallback` to block
     * FUTURE invocations, but cannot cancel the already-posted message. That queued `postLandAt`
     * re-arms `landingHoldTargetY` for 600 ms, pinning the reader to the chapter's open position
     * while `tickLandingHold` reverts every scroll tick — the "stuck title page" symptom.
     * Checking this flag inside the `port.post { }` body aborts any re-apply that slipped through.
     */
    private var reapplyLandingSuperseded = false

    /** Annotation id to focus on initial open. See [ContinuousReaderView.pendingFocusAnnotationId]. */
    private var pendingFocusAnnotationId: String? = null

    /** Fallback image src for figure annotations (TYPE_IMAGE) when no `<mark>` is in the DOM. */
    private var pendingFocusImageSrc: String? = null

    /**
     * Set to true when [scrollToFocusAnnotation] successfully resolves an annotation offset and
     * takes over the landing. Signals the pending [revealSmooth] closure (from the smooth-tail
     * path in [openWindowAt]) to skip its stale [ContinuousScrollPort.smoothScrollTo] target: the
     * fallback anchor-progression landing pre-computed before decorations were applied is now
     * superseded by the pixel-accurate annotation offset.
     *
     * Without this guard the sequence is:
     *  1. [pendingInitialScroll] fires at DOM-ready (before [onPageFinished]): annotation not in
     *     DOM yet → fallback to CFI anchor → [revealSmooth] prepared for section-top Y.
     *  2. [onAnnotationHighlightsApplied] fires after page-finish: annotation found →
     *     [landOnAnnotationOffset] → correct scroll (user briefly sees the figure).
     *  3. [revealSmooth] fires (onCurrentContentPainted or fallback timer) →
     *     smoothScrollTo(section_top) → reader yanked away to wrong position.
     *
     * Reset to false in [openWindowAt].
     */
    private var smoothTailRevealSuppressed: Boolean = false

    /** The scrollY of the most recent initial land, and the deadline (uptime ms) until which any
     *  off-target scroll movement should be reverted. See [ContinuousReaderView.landingHoldTargetY]. */
    private var landingHoldTargetY: Int = -1
    private var landingHoldUntilUptimeMs: Long = 0L

    /** Disarm the landing hold so a deliberate programmatic scroll isn't reverted. */
    /**
     * GPU maximum renderable height (device px), learned by [ContinuousReaderView.dispatchDraw]
     * from the first hardware canvas. Bounds [ContinuousPositionTracker.chapterWebViewHeight].
     */
    internal var maxRenderableHeightPx: Int = ContinuousPositionTracker.DEFAULT_MAX_RENDERABLE_HEIGHT_PX
        set(value) {
            if (value == field) return
            field = value
            // Chapters measured before the first hardware draw were capped with the conservative
            // default; re-cap them with the real maximum. Posted: this is learned inside a draw.
            if (webViews.isNotEmpty()) {
                port.post {
                    webViews.forEachIndexed { i, wv ->
                        measuredHeights.getOrNull(i)?.let { applyChapterHeight(wv, it) }
                    }
                }
            }
        }

    private var foldingInternalScroll = false

    /** The full-content-height slot hosting [wv] in [container]. */
    private fun slotOf(wv: ChapterWebView): android.view.ViewGroup = wv.parent as android.view.ViewGroup

    /** Wrap a fresh [wv] in its slot; both start at [placeholder] height until the chapter measures. */
    private fun newSlot(wv: ChapterWebView, placeholder: Int): android.widget.FrameLayout =
        android.widget.FrameLayout(context).apply {
            addView(wv, android.widget.FrameLayout.LayoutParams(MATCH_PARENT, placeholder))
        }

    /**
     * Primary chapter WebView → its *currently materialised* sibling slice WebViews, keyed by slice
     * index (1..N-1 into [sliceDefs]; index 0 is the primary's own slice). Sparse by design: a tall
     * chapter slices into dozens of bands, but only the slices intersecting the viewport raster window
     * ([ContinuousPositionTracker.materializedSliceIndices]) have a live WebView at any moment. Each
     * slice WebView loads the FULL chapter document (then CSS-hides all but its band), so keeping all
     * of them live put ~50 full-chapter documents in one renderer process and blew Chromium's shared
     * tile budget (white gaps). [syncChapterWindows] loads a slice when it enters the window and
     * recycles it when it leaves, bounding the live set regardless of chapter height.
     */
    private val sliceSiblings = mutableMapOf<ChapterWebView, MutableMap<Int, ChapterWebView>>()

    /**
     * A sliced primary's slice geometry (index 0 is the primary's own slice, 1..N the siblings in
     * [sliceSiblings] order). Kept so [syncChapterWindows] can compute each slice's content-row span
     * at scroll time and gate which slices stay rasterised. Mirrors [sliceSiblings]' lifecycle.
     */
    private val sliceDefs = mutableMapOf<ChapterWebView, List<ContinuousPositionTracker.ChapterSlice>>()

    /**
     * Structural child-index paths of a sliced primary's flat render blocks, as measured by
     * [ChapterWebView.measureBlockOffsets]. Replayed on each sibling slice WebView via
     * [ContinuousStyleInjector.stampFlatBlocksJs] so every per-slice document stamps the same blocks the
     * slicer measured — without this a sibling has no `data-rfl-blk` stamps and [sliceHideJs] hides
     * everything (blank). Mirrors [sliceSiblings]' lifecycle.
     */
    private val slicePaths = mutableMapOf<ChapterWebView, List<String>>()

    /** Content height a chapter's slices were last built for, to avoid rebuilding on every re-measure. */
    private val slicedAtHeight = mutableMapOf<ChapterWebView, Int>()

    /** A sliced primary's original height-measured handler, restored when the chapter is un-sliced. */
    private val savedHeightHandlers = mutableMapOf<ChapterWebView, (Int) -> Unit>()

    /** Every live chapter WebView, primaries and their materialised sibling slices, for broadcast loops. */
    private fun allLoadedWebViews(): List<ChapterWebView> = webViews + sliceSiblings.values.flatMap { it.values }

    /** Destroy and forget every sibling slice WebView across all chapters (teardown paths only). */
    private fun destroyAllSliceSiblings() {
        sliceSiblings.values.flatMap { it.values }.forEach { sib ->
            (sib.parent as? android.view.ViewGroup)?.removeView(sib)
            sib.destroy()
        }
        sliceSiblings.clear()
        sliceDefs.clear()
        slicePaths.clear()
        slicedAtHeight.clear()
        savedHeightHandlers.clear()
    }

    /**
     * Apply a measured chapter height. The slot grows to the full [contentPx] so the outer scroll
     * geometry ([buildWindow], [ContinuousPositionTracker]) sees the whole chapter. A chapter that
     * fits the GPU raster limit renders in the single [wv] at full height (no internal scroll). A
     * taller chapter is split into stacked sub-WebViews — [wv] becomes slice 0, siblings render the
     * rest — each at internal-scroll 0, so Chromium has no window scroll to drift.
     */
    private fun applyChapterHeight(wv: ChapterWebView, contentPx: Int) {
        if (slotOf(wv).layoutParams.height != contentPx) {
            wv.contentHeightChangedAtMs = android.os.SystemClock.uptimeMillis()
        }
        slotOf(wv).layoutParams = slotOf(wv).layoutParams.also { it.height = contentPx }
        if (contentPx <= maxRenderableHeightPx) {
            // Fits the GPU limit: render the whole chapter at full height, no slicing, no window.
            clearSlices(wv)
            wv.layoutParams = wv.layoutParams.also { it.height = contentPx }
            wv.translationY = 0f
        } else if (slicedAtHeight[wv] != contentPx) {
            // Too tall for one WebView and not yet sliced at this height: keep it ≤ limit until the
            // async slice build lands, then rebuild. Already-sliced-at-this-height re-applies (e.g.
            // the maxRenderableHeightPx setter re-running every chapter) must NOT reset the primary
            // back to the cap — that would strand its blank tail over sibling slice 1.
            wv.layoutParams = wv.layoutParams.also { it.height = contentPx.coerceAtMost(maxRenderableHeightPx) }
            rebuildSlices(wv, contentPx)
        }
    }

    /** Remove and recycle any sibling slice WebViews of [primary]. */
    private fun clearSlices(primary: ChapterWebView) {
        slicedAtHeight.remove(primary)
        sliceDefs.remove(primary)
        slicePaths.remove(primary)
        savedHeightHandlers.remove(primary)?.let { primary.onHeightMeasured = it }
        // No longer sliced: one ordinary WebView again, so pre-raster normally.
        primary.restoreDefaultOffscreenPreRaster()
        // syncChapterWindows may have left slice-0 INVISIBLE; an in-place un-slice never recycles it, so restore visibility or the chapter renders blank.
        primary.visibility = android.view.View.VISIBLE
        val siblings = sliceSiblings.remove(primary) ?: return
        for (sib in siblings.values) {
            // Detach via the sibling's OWN parent, not primary.parent — removeTop() may already have detached the primary, stranding the siblings.
            (sib.parent as? android.view.ViewGroup)?.removeView(sib)
            recycle(sib)
        }
    }

    /**
     * Split [primary]'s chapter (full height [contentPx]) into GPU-fit slices: [primary] keeps slice
     * 0 (its other blocks hidden). Sibling WebViews for the further slices are NOT created here —
     * [syncChapterWindows] materialises only the slices near the viewport (see [sliceSiblings]) so a
     * tall chapter never holds dozens of full-chapter documents live at once. Measures block offsets
     * first (async).
     */
    private fun rebuildSlices(primary: ChapterWebView, contentPx: Int) {
        slicedAtHeight[primary] = contentPx
        val apply: (List<Int>, List<String>) -> Unit = apply@{ offsets, paths ->
            if (webViews.indexOf(primary) < 0 || slicedAtHeight[primary] != contentPx) return@apply
            computedSliceOffsets[primary.chapterHref.substringBefore('#')] = Triple(offsets, paths, primary.width)
            val slices = ContinuousPositionTracker.computeChapterSlices(offsets, contentPx, maxRenderableHeightPx)
            clearSlices(primary)
            slicedAtHeight[primary] = contentPx
            if (slices.size <= 1) {
                primary.layoutParams = primary.layoutParams.also { it.height = contentPx.coerceAtMost(maxRenderableHeightPx) }
                return@apply
            }
            // Slice 0 → the primary: stop it reporting height (it measures only its slice, but the slot stays full-height); save the handler so un-slicing can restore full-height measurement.
            if (!savedHeightHandlers.containsKey(primary)) {
                primary.onHeightMeasured?.let { savedHeightHandlers[primary] = it }
            }
            primary.onHeightMeasured = null
            // Start pre-raster OFF; syncChapterWindows below re-enables it for the on-screen slice only, so off-screen live slices never pile up tiles and blow the shared budget.
            primary.applyOffscreenPreRaster(false)
            injectSliceCss(primary, slices[0])
            primary.translationY = 0f
            primary.layoutParams = primary.layoutParams.also { it.height = slices[0].heightPx }
            sliceSiblings[primary] = mutableMapOf()
            sliceDefs[primary] = slices
            slicePaths[primary] = paths
            // Materialise only slices inside the viewport raster window; the rest stay empty slot space — keeping all slices live blew Chromium's shared tile budget (white gaps).
            syncChapterWindows()
        }
        // Cold-open fast path: cached offsets at the SAME render width tile immediately, avoiding re-measure's image-decode wait (the ~0.6 s open reflow); replay the data-rfl-blk stamps from cached paths first.
        val primed = coldOpenOffsets.takeIf {
            it.isNotEmpty() &&
                coldOpenHref == primary.chapterHref.substringBefore('#') &&
                coldOpenWidthPx == primary.width &&
                primary.width > 0
        }
        if (primed != null) {
            val offsets = coldOpenOffsets
            val paths = coldOpenPaths
            coldOpenOffsets = emptyList()
            coldOpenPaths = emptyList()
            coldOpenWidthPx = 0
            primary.evaluateJavascript(ContinuousStyleInjector.stampFlatBlocksJs(paths), null as ((String?) -> Unit)?)
            apply(offsets, paths)
        } else {
            primary.measureBlockOffsets(maxRenderableHeightPx) { offsets, paths -> apply(offsets, paths) }
        }
    }

    /** Create, bind, position and load a sibling slice WebView for [primary]'s chapter. */
    private fun makeSliceSibling(
        primary: ChapterWebView,
        slot: android.view.ViewGroup,
        topPx: Int,
        slice: ContinuousPositionTracker.ChapterSlice,
    ): ChapterWebView {
        val sib = obtainWebView()
        publication?.let { sib.setPublication(it) }
        binder.bind(sib, annotationsAvailable = annotationsAvailable, readaloudAvailable = readaloudAvailable)
        // Start pre-raster OFF; syncChapterWindows re-enables it for the on-screen slice only, so only ~1-2 live slices ever raster their full height at once (off-screen slices off keeps the shared tile budget bounded).
        sib.applyOffscreenPreRaster(false)
        sib.onPlayFromHere = { text, evalJs -> onPlayFromHereSelection?.invoke(sib.chapterHref, text, evalJs) }
        // Replay the primary's block stamps on this document so sliceHideJs can address the same blocks
        // the slicer measured — without it this sibling has no data-rfl-blk stamps and renders blank.
        fun stampThenHide() {
            slicePaths[primary]?.let { paths ->
                sib.evaluateJavascript(ContinuousStyleInjector.stampFlatBlocksJs(paths), null as ((String?) -> Unit)?)
            }
            injectSliceCss(sib, slice)
        }
        var styledAtDomReady = false
        sib.onDomReady = {
            if (!styledAtDomReady) {
                styledAtDomReady = true
                sib.injectStylesAndMeasure(
                    ContinuousStyleInjector.buildStyleSetJs(formattingPrefs),
                    domReadyMeasure = true,
                )
                stampThenHide()
            }
        }
        sib.onPageFinished = {
            val styleJs = ContinuousStyleInjector.buildStyleSetJs(formattingPrefs)
            if (styledAtDomReady) sib.remeasure() else sib.injectStylesAndMeasure(styleJs)
            stampThenHide()
            sib.evaluateJavascript(SELECTION_SPAN_TRACKER_JS, null as ((String?) -> Unit)?)
            decorations.onChapterLoaded(sib, onAnnotationsApplied = { onAnnotationHighlightsApplied(sib) })
        }
        slot.addView(sib, android.widget.FrameLayout.LayoutParams(MATCH_PARENT, slice.heightPx))
        sib.translationY = topPx.toFloat()
        sib.loadChapter(primary.chapterHref, primary.chapterUrl ?: return sib, formattingPrefs)
        return sib
    }

    /** Hide the blocks outside [slice]'s range (and, for a banded slice, clip + shift to its band). */
    private fun injectSliceCss(wv: ChapterWebView, slice: ContinuousPositionTracker.ChapterSlice) {
        wv.evaluateJavascript(
            ContinuousStyleInjector.sliceHideJs(
                slice.firstChildIndex,
                slice.lastChildIndex,
                pixelTopPx = slice.pixelTopPx,
                bandHeightPx = if (slice.banded) slice.heightPx else 0,
            ),
            null as ((String?) -> Unit)?,
        )
    }

    /**
     * Bound the number of simultaneously-live slice sub-WebViews to those near the viewport.
     *
     * A chapter taller than the GPU raster cap is split into stacked slices ([rebuildSlices]). Each
     * slice is a WebView that loads the FULL chapter document and CSS-hides all but its band, so a very
     * tall chapter (ch04 in the field repro: ~105 000 px → 26 slices) with the 3-chapter window put ~50
     * full-chapter documents live in a single renderer process at once. That exceeds Chromium's shared
     * tile budget (`tile_manager.cc "tile memory limits exceeded"`) and the over-budget tiles paint
     * WHITE mid-chapter — and no view-visibility or laid-out-height trick frees them, because the
     * documents stay loaded (verified: 50 live targets, blank persisting, with both INVISIBLE and 1-px
     * collapse). So this materialises on demand: a slice inside [viewport ± margin]
     * ([ContinuousPositionTracker.materializedSliceIndices]) gets a live WebView loaded for it; a slice
     * that leaves the window is detached and recycled (its document released). The full-height slot
     * carries the chapter geometry whether or not its slices are live, so the outer scroll is
     * untouched. The primary (slice 0) is always live — it anchors the chapter's identity and the slot
     * height, and chapter opens land on it.
     *
     * Driven by the scroll, initial-land and post-measure paths.
     */
    private fun syncChapterWindows() {
        syncChapterPreRaster()
        if (sliceSiblings.isEmpty()) return
        val vh = port.viewportHeightPx
        if (vh <= 0) return
        val scrollY = port.currentScrollY
        var slotTop = 0
        for (i in webViews.indices) {
            val primary = webViews[i]
            val slices = sliceDefs[primary]
            val live = sliceSiblings[primary]
            if (slices != null && live != null && slices.size > 1) {
                val inWindow = ContinuousPositionTracker.materializedSliceIndices(slices, slotTop, scrollY, vh)
                val slot = primary.parent as? android.view.ViewGroup
                for (k in 1 until slices.size) {
                    val want = k in inWindow
                    val have = live.containsKey(k)
                    if (want && !have && slot != null) {
                        val top = slices.take(k).sumOf { it.heightPx }
                        live[k] = makeSliceSibling(primary, slot, top, slices[k])
                    } else if (!want && have) {
                        val sib = live.remove(k) ?: continue
                        (sib.parent as? android.view.ViewGroup)?.removeView(sib)
                        recycle(sib)
                    }
                }
                // Each slice rasters its whole height (internal-scroll 0 = full viewport to Chromium), so
                // off-screen live slices must be INVISIBLE or together they exhaust the shared tile budget
                // and the on-screen slice's rows drop to blank.
                var sTop = slotTop
                for (k in slices.indices) {
                    val wv = if (k == 0) primary else live[k]
                    if (wv != null) {
                        // Paint-window margin, not bare viewport: slices have pre-raster off, so a bare-viewport flip blanks the band until it re-rasters (chapter-boundary blank-flash).
                        val onScreen = ContinuousPositionTracker.sliceVisibleForPaint(sTop, slices[k].heightPx, scrollY, vh)
                        val target = if (onScreen) android.view.View.VISIBLE else android.view.View.INVISIBLE
                        if (wv.visibility != target) wv.visibility = target
                        // Pre-raster the on-screen slice only: windowing already bounds the visible set to ~1-2, so this restores the blank-flash cure (rows ready as they reach the viewport top) without the many-slice tile-budget blow-up that keeps off-screen slices off.
                        wv.applyOffscreenPreRaster(onScreen)
                    }
                    sTop += slices[k].heightPx
                }
            }
            slotTop += measuredHeights.getOrElse(i) { 0 }
        }
    }

    /**
     * Device's stable offscreen-pre-raster decision, computed once. On a high-memory device every
     * chapter keeps pre-raster on (the original blank-flash fix); on a constrained/e-ink device it is
     * off globally and [syncChapterPreRaster] re-enables it only for short boundary chapters.
     */
    private val globalPreRasterEnabled: Boolean by lazy {
        ContinuousMemoryPolicy.shouldEnableOffscreenPreRaster(
            totalMemoryBytes = deviceTotalMemoryBytes(context),
            isLowRamDevice = deviceIsLowRam(context),
            isEmulator = deviceIsEmulator(),
        )
    }

    /**
     * On a constrained device (pre-raster globally off) keep offscreen pre-raster on for a SHORT
     * non-sliced chapter that intersects the viewport, so its trailing text stays rastered as it
     * scrolls out instead of de-rastering to a blank band (the chapter-boundary blank-flash the
     * original unconditional pre-raster cured, which #1444's memory gate turned off). Tall or
     * off-screen chapters stay off so the resident tile pyramid stays bounded. No-op when pre-raster
     * is globally on (every chapter already has it) and for sliced chapters (they force it off).
     */
    private fun syncChapterPreRaster() {
        if (globalPreRasterEnabled) return
        val vh = port.viewportHeightPx
        if (vh <= 0) return
        val scrollY = port.currentScrollY
        var slotTop = 0
        for (i in webViews.indices) {
            val wv = webViews[i]
            val h = measuredHeights.getOrElse(i) { 0 }
            if (!sliceDefs.containsKey(wv)) {
                val intersects = slotTop < scrollY + vh && slotTop + h > scrollY
                wv.applyOffscreenPreRaster(
                    ContinuousMemoryPolicy.shouldPreRasterChapter(
                        globalPreRasterEnabled = false,
                        intersectsViewport = intersects,
                        chapterHeightPx = h,
                        viewportHeightPx = vh,
                    ),
                )
            }
            slotTop += h
        }
    }

    /**
     * Chromium moved a chapter WebView's own scroll offset. Applies
     * [ContinuousPositionTracker.internalScrollCorrection]: adopt sub-CSS-px rounding, fold an
     * unmanaged scroll into the outer scroll, or leave a mid-reflow clamp alone.
     */
    /**
     * No-op since slicing replaced internal-scroll windowing. Slice WebViews render their content at
     * full height (internal-scroll 0), so Chromium never moves their scroll — there is nothing to
     * fold or clamp, and the drift this used to fight cannot occur.
     */
    @Suppress("UNUSED_PARAMETER")
    private fun onWebViewInternalScroll(wv: ChapterWebView, scrollY: Int) = Unit

    private fun clearLandingHold() {
        landingHoldTargetY = -1
        landingHoldUntilUptimeMs = 0L
    }

    /**
     * Placeholder height used before real measurement arrives. See
     * [ContinuousReaderView.placeholderHeight].
     */
    private val placeholderHeight: Int get() = context.resources.displayMetrics.heightPixels

    /** Pool of detached [ChapterWebView]s kept for reuse across window shifts. */
    private val recycledViews = ArrayDeque<ChapterWebView>()

    private fun obtainWebView(): ChapterWebView {
        val recycled = recycledViews.removeFirstOrNull()
        // Defensive: a pooled view must never still be attached, or addView() throws
        // "already has a parent". Guards against any detach the recycle path missed.
        (recycled?.parent as? android.view.ViewGroup)?.removeView(recycled)
        return (recycled ?: ChapterWebView(context)).also { wv ->
            // Route JS console errors/warnings to the ReaderDecoration log channel so the in-app
            // debug screen surfaces DOM-side throws (e.g. #428's createTreeWalker-on-null-body)
            // alongside the Kotlin-side decoration events. Wired here so recycled views also
            // pick up the current logger.
            wv.jsConsoleLogger = logger
        }
    }

    /**
     * Detach [wv] from active use and pool it for reuse (or destroy it if the pool is full).
     */
    private fun recycle(wv: ChapterWebView) {
        // A recycled primary takes its sibling slice WebViews with it (no-op for a sibling, which
        // has none of its own).
        clearSlices(wv)
        wv.onHeightMeasured = null
        wv.onPageFinished = null
        wv.onDomReady = null
        wv.onTap = null
        wv.onRenderGone = null
        wv.onInternalLink = null
        wv.onExternalLink = null
        wv.onHighlight = null
        wv.onAnnotationTap = null
        wv.onAnnotationNoteTap = null
        wv.onPlayFromHere = null
        wv.onFootnoteContent = null
        wv.onCrossReferenceTap = null
        wv.onSelectionActiveChanged = null
        wv.onInternalScroll = null
        wv.windowOffsetPx = 0
        wv.translationY = 0f
        wv.visibility = android.view.View.VISIBLE
        wv.restoreDefaultOffscreenPreRaster()
        wv.scrollTo(0, 0)
        // Release the WebView's DOM + rasterized tiles before pooling. Without this, a pooled view
        // keeps its previous chapter's full-height tile pyramid resident (setOffscreenPreRaster is
        // true) until obtainWebView() eventually replaces it — hundreds of MB across the whole pool
        // on a long book. loadChapter() will replace about:blank on the next reuse.
        wv.stopLoading()
        wv.loadUrl("about:blank")
        if (recycledViews.size < recyclePoolMax) recycledViews.addLast(wv) else wv.destroy()
    }

    /**
     * Wire the coordinator's sinks. Must be called once, from [ContinuousReaderCoordinator.attach],
     * before any chapter is appended/prepended.
     */
    fun install(binder: ChapterWebViewBinder) {
        this.binder = binder
    }

    /**
     * Initialize the window at [initialHref] + [initialProgression].
     */
    fun initialize(
        chapters: List<ContinuousReaderView.ChapterEntry>,
        prefs: FormattingPreferences,
        initialHref: String,
        initialProgression: Float,
        publication: Publication,
        alignToTop: Boolean,
        focusAnnotationId: String?,
    ) {
        allChapters = chapters
        formattingPrefs = prefs
        this.publication = publication
        val anchorFragment = initialHref.substringAfter('#', "")
        openWindowAt(
            initialHref = initialHref.substringBefore('#'),
            initialProgression = initialProgression,
            anchorFragment = anchorFragment,
            alignToTop = alignToTop,
            focusAnnotationId = focusAnnotationId,
        )
    }

    /**
     * Builds the sliding window with [initialHref] at the top and scrolls to [initialProgression]
     * once the target has measured. See [ContinuousReaderView] doc — extracted verbatim.
     */
    private fun openWindowAt(
        initialHref: String,
        initialProgression: Float,
        anchorFragment: String = "",
        alignToTop: Boolean = false,
        focusAnnotationId: String? = null,
        /** Non-null for TYPE_IMAGE annotations — see [AnnotationNavigationEvent.imageSrc]. */
        imageSrc: String? = null,
        /**
         * When true the first initial land pre-scrolls half a viewport short of the target under
         * the still-showing nav-cover, then reveals the container and animates the remaining
         * half-viewport with [ContinuousScrollPort.smoothScrollTo]. Used only by [navigateTo]'s
         * cross-window branch so the "back link" (and any cross-chapter jump that rebuilds the
         * window) arrives with visible motion instead of a hard snap on cover-reveal. Other
         * callers (book open, resume, annotation focus, renderer-gone recovery) keep the hard
         * land — a smooth tail on a cold open would just delay first content by ~300ms with no
         * gesture to justify it.
         */
        smoothTail: Boolean = false,
    ) {
        pendingFallbackRunnable?.let { port.removeCallbacks(it) }
        pendingFallbackRunnable = null
        windowGeneration++
        windowManager.reset()
        backwardNavigationIntent = false
        backwardShiftConsumedForTouchGesture = false
        prependAwaitingMeasure = false
        prependLayoutGeneration = 0
        prependAwaitingLayout = false
        boundaryDetentArmed = false
        backwardFlingFloorY = 0
        releasePaintGate()
        smoothTailInProgress = smoothTail
        reapplyLandingSuperseded = false
        landedOverPlaceholderAbove = false
        // Cross-window user navigation (smoothTail=true): reset firstLoadComplete so the
        // isFirstLoadComplete state cycles false→true while the new window loads. EpubReaderScreen
        // observes this to keep the nav cover up until the content is visible, preventing the
        // blank-flash + abrupt-jump the user sees when a chapter-map tap fires after the initial
        // landing has already placed the reader at the saved reading position.
        if (smoothTail && firstLoadComplete) {
            firstLoadComplete = false
            onFirstLoadRestart()
        }
        container.visibility = android.view.View.INVISIBLE

        val targetIndex = ContinuousPositionTracker
            .chapterIndexForHref(allChapters.map { it.link.href.toString() }, initialHref)
            .coerceAtLeast(0)

        val initial = ContinuousPositionTracker.initialWindow(
            targetIndex = targetIndex,
            allChaptersSize = allChapters.size,
            chaptersBehind = chaptersBehind,
            windowSize = windowSize,
        )
        topIndex = initial.topIndex
        val targetWindowIndex = initial.targetWindowIndex
        pendingTargetHref = initialHref
        reapplyLandingAfterFallback = null
        reapplyTargetLastHeight = -1
        landedOverPlaceholderAbove = false
        pendingFocusAnnotationId = focusAnnotationId
        pendingFocusImageSrc = imageSrc
        // Suppress the revealSmooth anchor-fallback scroll immediately when an annotation
        // navigation is in flight. pendingInitialScroll fires at DOM-ready (before decorations
        // are applied), falls back to the CFI anchor, and schedules smoothScrollTo via
        // revealSmooth. By the time scrollToFocusAnnotation's JS callback returns, revealSmooth
        // may already have fired — so the flag must be armed here, not inside the callback.
        // For non-annotation navigations (focusAnnotationId == null) the flag stays false so
        // revealSmooth runs normally and smooth-tails to the CFI anchor position.
        smoothTailRevealSuppressed = focusAnnotationId != null
        val totalChapters = initial.totalChapters
        pendingInitialMeasureIndices.clear()
        clearDeferredLoads()
        pendingInWindowNav = null
        windowBuiltAtMs = nowMs()
        val targetHref = initialHref
        // Only the FIRST invocation of the pending-initial-scroll closure runs the smooth-tail
        // dance. Subsequent invocations from [reapplyLandingAfterFallback] on target-chapter
        // remeasure are corrective micro-adjustments while the user is already looking at the
        // destination — a smooth animation there would look like the page moved on its own.
        var landCount = 0
        pendingInitialScroll = {
            fun postLandAt(offsetWithinTargetPx: Int?) {
                port.post {
                    val i = webViewIndexFor(targetHref)
                    val slot = i?.let { buildWindow().getOrNull(it) }
                    if (i == null || slot == null) {
                        container.visibility = android.view.View.VISIBLE
                        notifyFirstLoadCompleteOnce()
                        return@post
                    }
                    val y = when {
                        offsetWithinTargetPx != null ->
                            (slot.top + offsetWithinTargetPx).coerceAtLeast(0)
                        alignToTop -> (slot.top + (initialProgression * slot.height).toInt()).coerceAtLeast(0)
                        else -> ContinuousPositionTracker.scrollYForProgression(
                            slot.top, slot.height, initialProgression, port.viewportHeightPx,
                        )
                    }
                    val isFirstLand = landCount == 0
                    if (isFirstLand) landedOverPlaceholderAbove = hasPlaceholderAboveTarget()
                    landCount++
                    // A re-apply triggered by a late chapter remeasure (e.g. cover image load)
                    // can have this `port.post` queued BEFORE onTouchDown runs. onTouchDown nulls
                    // reapplyLandingAfterFallback for future calls but cannot cancel this message.
                    // Without this guard the queued postLandAt re-arms landingHoldTargetY, pinning
                    // the reader to the open position for 600 ms while the user scrolls — the
                    // "stuck title page" symptom.
                    if (!isFirstLand && reapplyLandingSuperseded) {
                        return@post
                    }
                    port.abortFling()
                    if (smoothTail && isFirstLand) {
                        val pre = ContinuousPositionTracker.preLandY(y, port.viewportHeightPx)
                        port.scrollTo(pre)
                        // Don't arm the landing hold: it would fight the tail animation by
                        // reverting each frame back to `pre` until LANDING_HOLD_MS elapses.
                        landingHoldTargetY = -1
                        landingHoldUntilUptimeMs = 0L
                        // Re-resolve after scrollTo: a synchronous forward shift in
                        // handleScrollChange may have changed the index of the target WebView.
                        val wvSmooth = webViewIndexFor(targetHref)?.let { webViews.getOrNull(it) }
                        if (wvSmooth != null) {
                            // The pre-scroll above slid the target's rendering window under the
                            // viewport, so Chromium is rasterising exactly the rows about to be
                            // shown. Make the container visible now; reveal (lift the nav cover)
                            // once Chromium has drawn those rows — never before, or the tween
                            // starts on white tiles.
                            syncChapterWindows()
                            container.visibility = android.view.View.VISIBLE
                            val smoothGen = windowGeneration
                            var smoothRevealed = false
                            fun revealSmooth() {
                                if (!smoothRevealed && smoothGen == windowGeneration) {
                                    smoothRevealed = true
                                    notifyFirstLoadCompleteOnce()
                                    // Skip the stale anchor-fallback scroll if scrollToFocusAnnotation
                                    // has already landed on the pixel-accurate annotation offset.
                                    if (!smoothTailRevealSuppressed) {
                                        port.smoothScrollTo(y)
                                    }
                                }
                            }
                            port.postOnAnimation {
                                wvSmooth.onCurrentContentPainted { revealSmooth() }
                            }
                            container.postDelayed({ revealSmooth() }, PAINTED_FALLBACK_MS)
                        } else {
                            // wvSmooth == null (WebView not yet attached): reveal and start the
                            // tween on the SAME animation frame. Previously the reveal used
                            // `postOnAnimation` (next vsync) and smoothScrollTo used `port.post`
                            // (next Handler drain — typically fires FIRST); the tween began ~1 frame
                            // before the container became VISIBLE, so the user saw a partial
                            // animation from wherever the scroll had advanced.
                            port.postOnAnimation {
                                container.visibility = android.view.View.VISIBLE
                                notifyFirstLoadCompleteOnce()
                                if (!smoothTailRevealSuppressed) {
                                    port.smoothScrollTo(y)
                                }
                            }
                        }
                    } else {
                        port.scrollTo(y)
                        // Re-assert after layout: the port.post scrollTo above clamps against the
                        // stale pre-layout scroll range when an above-chapter grew its slot this pass,
                        // landing short in the previous chapter (same clamp family as #1109).
                        val landGeneration = windowGeneration
                        port.postAfterLayout {
                            if (landGeneration == windowGeneration &&
                                landingHoldTargetY == y && port.currentScrollY != y
                            ) {
                                port.scrollTo(y)
                            }
                        }
                        // Re-resolve after scrollTo: a synchronous forward shift in
                        // handleScrollChange may have changed the index of the target WebView.
                        val wv = webViewIndexFor(targetHref)?.let { webViews.getOrNull(it) }
                        landingHoldTargetY = y
                        landingHoldUntilUptimeMs = android.os.SystemClock.uptimeMillis() + LANDING_HOLD_MS
                        if (isFirstLand) {
                            if (wv != null) {
                                firstRevealGatedOnPaint = true
                                val spinnerGen = windowGeneration
                                var spinnerDismissed = false
                                fun dismissSpinner() {
                                    if (!spinnerDismissed && spinnerGen == windowGeneration) {
                                        spinnerDismissed = true
                                        notifyFirstLoadCompleteOnce()
                                    }
                                }
                                // port.scrollTo(y) above already slid every chapter's rendering
                                // window under the viewport (handleScrollChange →
                                // syncChapterWindows), so Chromium is rasterising exactly the
                                // rows about to be shown. Reveal, then lift the spinner once the
                                // target chapter reports its first paint of that content.
                                syncChapterWindows()
                                container.visibility = android.view.View.VISIBLE
                                port.postOnAnimation {
                                    wv.onCurrentContentPainted { dismissSpinner() }
                                }
                                container.postDelayed({ dismissSpinner() }, PAINTED_FALLBACK_MS)
                            } else {
                                container.visibility = android.view.View.VISIBLE
                                notifyFirstLoadCompleteOnce()
                            }
                        } else {
                            port.postOnAnimation {
                                container.visibility = android.view.View.VISIBLE
                                notifyFirstLoadCompleteOnce()
                            }
                        }
                    }
                }
            }
            val targetWv = webViewIndexFor(targetHref)?.let { webViews.getOrNull(it) }
            fun ChapterWebView.offsetIfStillTarget(offset: Int?): Int? =
                if (offset != null && chapterHref == targetHref) offset else null
            fun resolveAnchorThenLand() {
                if (anchorFragment.isNotEmpty() && targetWv != null) {
                    targetWv.anchorOffsetTopDevicePx(anchorFragment) { anchorOffset ->
                        postLandAt(targetWv.offsetIfStillTarget(anchorOffset))
                    }
                } else {
                    postLandAt(null)
                }
            }
            if (focusAnnotationId != null && targetWv != null) {
                targetWv.annotationOffsetTopDevicePx(focusAnnotationId, imageSrc = imageSrc) { annOffset ->
                    val validated = targetWv.offsetIfStillTarget(annOffset)
                    smoothTailRevealSuppressed = smoothTailRevealSuppressedAfterInitialLanding(validated != null)
                    if (validated != null) postLandAt(validated)
                    else resolveAnchorThenLand()
                }
            } else {
                resolveAnchorThenLand()
            }
        }

        // Only the target chapter loads now; its neighbours are appended as placeholder slots
        // (so the scroll geometry is complete from the first frame) and load one at a time once
        // the target has been revealed — see notifyFirstLoadCompleteOnce / startNextDeferredLoad.
        //
        // Capture webViews.size before appending so window-relative indices from InitialWindow
        // can be translated to absolute webViews positions. When openWindowAt is called on an
        // existing instance (cross-chapter navigateTo, openWindowAtNonSmoothForTest) the old
        // chapters still occupy positions 0..priorCount-1; without the offset the deferred load
        // and pending-measure references would point at stale WebViews from the previous window.
        val priorWebViewsCount = webViews.size
        repeat(totalChapters) { i -> appendChapter(topIndex + i, deferLoad = i != targetWindowIndex) }
        pendingInitialMeasureIndices.addAll(initial.pendingMeasureIndices().map { it + priorWebViewsCount })
        initial.deferredLoadOrder().forEach { i -> deferredInitialLoads.addLast(webViews[priorWebViewsCount + i]) }
        initialTopAwaitingMeasure = targetWindowIndex > 0
        for (i in 0 until targetWindowIndex) deferredAboveUnmeasured.add(webViews[priorWebViewsCount + i])

        val fallback = Runnable {
            pendingFallbackRunnable = null
            if (pendingInitialScroll != null) {
                logger.w(LogChannel.Reader) {
                    "continuous open: target chapter $initialHref did not measure within " +
                        "${INITIAL_SCROLL_FALLBACK_MS}ms — landing on placeholder height"
                }
                val scroll = pendingInitialScroll
                pendingInitialScroll = null
                pendingInitialMeasureIndices.clear()
                reapplyLandingAfterFallback = scroll
                scroll?.invoke()
            }
        }
        pendingFallbackRunnable = fallback
        port.postDelayed(fallback, INITIAL_SCROLL_FALLBACK_MS)
    }

    /**
     * Recover after the shared WebView renderer process is gone. See
     * [ContinuousReaderView.recoverFromRendererGone].
     */
    private fun recoverFromRendererGone() {
        if (rendererRecovering) return
        rendererRecovering = true
        val window = buildWindow()
        val (href, progression) = if (window.isNotEmpty()) {
            ContinuousPositionTracker.locatorAt(port.currentScrollY, port.viewportHeightPx, window)
        } else {
            (allChapters.getOrNull(topIndex)?.link?.href?.toString() ?: "") to 0f
        }
        destroyAllSliceSiblings()
        webViews.forEach { it.destroy() }
        webViews.clear()
        measuredHeights.clear()
        container.removeAllViews()
        recycledViews.forEach { it.destroy() }
        recycledViews.clear()
        // Re-arm the first-load spinner: recovery re-hides the container via openWindowAt and
        // won't reveal until every chapter has measured (up to INITIAL_SCROLL_FALLBACK_MS ms).
        // Without this reset the user sees a blank reader for that gap on a mid-session renderer
        // kill (common on low-memory Android 7.1 tablets — exactly the device the fallback was
        // widened for).
        firstLoadComplete = false
        onFirstLoadRestart()
        if (href.isNotEmpty()) openWindowAt(href, progression)
        port.post { rendererRecovering = false }
    }

    /** Update preferences and re-inject styles + remeasure all loaded chapters. */
    override fun updatePreferences(prefs: FormattingPreferences) {
        if (prefs == formattingPrefs) return
        // Pace-only changes skip re-slicing, which is what flickered text on each speed nudge.
        if (prefs.isPaceOnlyChangeFrom(formattingPrefs)) {
            formattingPrefs = prefs
            return
        }
        val styleJs = ContinuousStyleInjector.buildLiveUpdateJs(formattingPrefs, prefs)
        formattingPrefs = prefs
        // Collapse any sliced (tall) chapter back to a single full-height WebView first: clearSlices
        // removes the siblings and restores the primary's height-measured handler, and showing all
        // blocks undoes the slice CSS. The remeasure below then sees the new full-height layout and
        // re-slices from scratch at the new font size.
        webViews.toList().forEach { primary ->
            if (slicedAtHeight.containsKey(primary)) {
                clearSlices(primary)
                primary.evaluateJavascript(ContinuousStyleInjector.sliceShowAllJs(), null as ((String?) -> Unit)?)
                primary.layoutParams = primary.layoutParams.also { it.height = maxRenderableHeightPx }
            }
        }
        webViews.forEach { wv -> wv.reinjectAndRemeasure(styleJs) }
    }

    override fun navigateTo(href: String, progression: Float, alignToTop: Boolean, skipIfUserAlreadyInteracted: Boolean) {
        navigateTo(href, progression, alignToTop, skipIfUserAlreadyInteracted = skipIfUserAlreadyInteracted, focusAnnotationId = null)
    }

    override fun isTargetInWindow(href: String): Boolean =
        ContinuousPositionTracker.isTargetInWindow(
            hrefs = allChapters.map { it.link.href.toString() },
            targetHref = href,
            topIndex = topIndex,
            loadedChapterCount = webViews.size,
        )

    /**
     * Continuous-mode annotation navigation with mark-precise landing. When [focusAnnotationId] is
     * non-null and the chapter is in the sliding window, the landing anchors on the actual
     * `<mark data-riffle-ann="…">` element's device-Y (via [ChapterWebView.annotationOffsetTopDevicePx])
     * rather than the enclosing paragraph's top. That fixes the "mostly miss" behaviour reported for
     * highlights that live mid- or end-paragraph, where landing the paragraph's TOP at the viewport
     * midpoint pushed the actual highlighted text well below the visible band.
     *
     * When [focusAnnotationId] is set but the mark can't be resolved yet (chapter not measured,
     * decorations not applied), we fall back to the paragraph-based landing — same shape as the
     * open-time `focusAnnotationId` path in [openWindowAt].
     */
    override fun navigateTo(href: String, progression: Float, alignToTop: Boolean, focusAnnotationId: String?, imageSrc: String?) {
        navigateTo(href, progression, alignToTop, skipIfUserAlreadyInteracted = false, focusAnnotationId = focusAnnotationId, imageSrc = imageSrc)
    }

    private fun navigateTo(href: String, progression: Float, alignToTop: Boolean, skipIfUserAlreadyInteracted: Boolean, focusAnnotationId: String?, imageSrc: String? = null) {
        val target = href.substringBefore('#')
        val fragment = href.substringAfter('#', "")
        val targetIndex = ContinuousPositionTracker.chapterIndexForHref(
            allChapters.map { it.link.href.toString() }, href,
        )
        if (targetIndex < 0) return
        val inWindow = targetIndex in topIndex until (topIndex + webViews.size)
        // Server-resume refires (skipIfUserAlreadyInteracted=true): if the user already touched
        // before this navigateTo was called, skip entirely — before any state mutation — so no
        // gesture floor, boundary detent, or inWindowNavSupersededByTouch flag is disturbed.
        // Applies to both in-window (snap-back) and cross-window (full WebView teardown) paths.
        if (skipIfUserAlreadyInteracted && inWindowNavSupersededByTouch) return
        backwardNavigationIntent = false
        backwardShiftConsumedForTouchGesture = false
        // Programmatic navigation overrides any gesture-scoped scroll floor: a leftover
        // backward-fling floor from the previous gesture must not clamp the landing scroll.
        // The boundary detent is likewise gesture-scoped ("hold until the next ACTION_DOWN") —
        // but a TOC/bookmark/annotation jump never sends one, and with the detent still armed
        // backwardPrependScrollFloorY treats the measured top slot as a placeholder and clamps
        // the landing to the chapter boundary (in-window nav after a backward fling landed at
        // the boundary instead of the requested progression). The prependAwaiting* gates stay
        // untouched — they, not the detent, guard genuinely unmeasured placeholders.
        backwardFlingFloorY = 0
        gestureStartFlingFloorY = 0
        boundaryDetentArmed = false
        if (inWindow) {
            val targetWv = webViews.getOrNull(targetIndex - topIndex)
            val targetUnmeasured = targetWv != null &&
                (targetWv in deferredInitialLoads || deferredLoadInFlight === targetWv)
            flushDeferredLoads()
            // The posted landing can execute SECONDS later when the main thread is busy with
            // WebView measure storms (observed 1.8 s on an emulator). If the user has touched
            // the reader in the meantime, they've superseded the navigation — landing anyway
            // yanks the viewport back to a stale target from under their scroll.
            inWindowNavSupersededByTouch = false
            val land = {
                if (!inWindowNavSupersededByTouch) {
                    // An intentional user navigation (annotation tap, TOC entry, bookmark) has
                    // landed. Mark as superseded so any serverLocatorEvents (skipIfUserAlreadyInteracted
                    // = true) whose land() was already posted — before a touch could set this flag
                    // via onTouchDown — cannot jump the reader back to the stale server position.
                    // Annotation panel taps arrive via Compose bottom sheet and never trigger
                    // onTouchDown on ContinuousReaderView, so the flag may still be false even after
                    // a deliberate cross-chapter navigation.
                    if (!skipIfUserAlreadyInteracted) inWindowNavSupersededByTouch = true
                    scrollToLoadedChapter(
                        target, progression, fragment,
                        smooth = true, alignToTop = alignToTop,
                        focusAnnotationId = focusAnnotationId,
                        imageSrc = imageSrc,
                    )
                }
            }
            if (targetUnmeasured && targetWv != null) {
                // Deferred slot still at placeholder height: land once it has measured (and,
                // for an above-target slot, once the measure compensation has run), otherwise
                // the landing resolves against placeholder geometry.
                pendingInWindowNav = targetWv to land
            } else {
                port.post { land() }
            }
        } else {
            destroyAllSliceSiblings()
            webViews.forEach { it.destroy() }
            webViews.clear()
            measuredHeights.clear()
            container.removeAllViews()
            recycledViews.forEach { it.destroy() }
            recycledViews.clear()
            // Mark as user-initiated so any serverLocatorEvents (skipIfUserAlreadyInteracted=true)
            // pending after this cross-chapter navigation cannot rebuild the window back to the
            // stale server position. Annotation panel taps arrive via Compose bottom sheet and
            // never call onTouchDown on ContinuousReaderView, leaving this flag false on a fresh
            // open — the cross-window branch must set it explicitly.
            inWindowNavSupersededByTouch = true
            openWindowAt(
                initialHref = target,
                initialProgression = progression,
                anchorFragment = fragment,
                alignToTop = alignToTop,
                focusAnnotationId = focusAnnotationId,
                imageSrc = imageSrc,
                smoothTail = true,
            )
        }
    }

    /**
     * Resolve Cadence's start-span id inside [chapterHref] against the reader's current viewport.
     *
     * In continuous mode the ChapterWebView holds the full chapter body without ever scrolling
     * itself — the parent [ContinuousReaderView] scrolls, and each WebView has `window.scrollY = 0`.
     * So `window.innerHeight` inside the WebView is the chapter height (potentially thousands of
     * px), not the reader viewport, and a naive `[1..ih)` sweep would return the first `.riffle-cd`
     * anywhere in the chapter. We project the reader viewport into this chapter's DOM
     * coordinates (`viewportTopInChapter = port.currentScrollY - slot.top`) and pass that range
     * into [CadenceDomScript.cadenceStartSpanIdJs] so isVisible/isPreceding operate on the
     * region actually under the user's eyes.
     *
     * Returns the parsed id via [callback], or null when the chapter isn't in the window, the
     * WebView isn't measured yet, or the resolver came back empty.
     */
    fun cadenceStartSpanId(chapterHref: String, callback: (String?) -> Unit) {
        val target = chapterHref.substringBefore('#')
        val slot = buildWindow().firstOrNull { it.href.substringBefore('#') == target }
        val wv = webViews.firstOrNull { it.chapterHref.substringBefore('#') == target }
        if (slot == null || wv == null) {
            callback(null)
            return
        }
        val viewportTop = port.currentScrollY - slot.top
        val viewportHeight = port.viewportHeightPx
        val js = com.riffle.feature.reader.cadence.CadenceDomScript.cadenceStartSpanIdJs(
            viewportTopDocPx = viewportTop,
            viewportHeightPx = viewportHeight,
            viewportLeftDocPx = 0,
            viewportWidthPx = null,
        )
        wv.evaluateJavascript(js) { raw ->
            callback(com.riffle.feature.reader.cadence.CadenceDomScript.parseCadenceStartId(raw))
        }
    }

    /**
     * Resolve the absolute (parent-viewport) Y of the anchor [fragmentId] within [chapterHref].
     * Returns null via [callback] when the chapter isn't in the current window, the WebView for
     * it isn't measured yet, or the element id can't be found. Used by the cross-reference tap
     * handler to detect in-viewport taps and skip both the scroll and the return-to-position card.
     */
    fun anchorAbsoluteY(chapterHref: String, fragmentId: String, callback: (Int?) -> Unit) {
        val target = chapterHref.substringBefore('#')
        val slot = buildWindow().firstOrNull { it.href.substringBefore('#') == target }
        val wv = webViews.firstOrNull { it.chapterHref.substringBefore('#') == target }
        if (slot == null || wv == null) {
            callback(null)
            return
        }
        wv.anchorOffsetTopDevicePx(fragmentId) { offset ->
            callback(if (offset == null) null else slot.top + offset)
        }
    }

    /**
     * Resolve a fragment anchor's full-chapter device-Y, trying [primary] then its sibling slices.
     * A block in a later slice is display:none in the primary (resolves to null), so fall through to
     * the sibling that renders it and shift its own offset by that sibling's translationY into
     * full-chapter coordinates.
     */
    private fun resolveAnchorAcrossSlices(primary: ChapterWebView, fragment: String, callback: (Int?) -> Unit) {
        primary.anchorOffsetTopDevicePx(fragment) { primaryOffset ->
            if (primaryOffset != null) callback(primaryOffset)
            else resolveAcrossSiblings(primary, { wv, cb -> wv.anchorOffsetTopDevicePx(fragment, cb) }, callback)
        }
    }

    /** Like [resolveAnchorAcrossSlices] for an annotation mark's device-Y. */
    private fun resolveAnnotationAcrossSlices(
        primary: ChapterWebView,
        id: String,
        imageSrc: String?,
        callback: (Int?) -> Unit,
    ) {
        primary.annotationOffsetTopDevicePx(id, imageSrc) { primaryOffset ->
            if (primaryOffset != null) callback(primaryOffset)
            else resolveAcrossSiblings(primary, { wv, cb -> wv.annotationOffsetTopDevicePx(id, imageSrc, cb) }, callback)
        }
    }

    private fun resolveAcrossSiblings(
        primary: ChapterWebView,
        query: (ChapterWebView, (Int?) -> Unit) -> Unit,
        callback: (Int?) -> Unit,
    ) {
        // Only the currently-materialised slices can resolve a DOM offset; a slice whose WebView isn't
        // live (far from the viewport) has no DOM to query, and the primary CSS-hides out-of-band blocks
        // (display:none → no layout box), so they can't be resolved there either. Callers fall back to
        // progression/anchor geometry when this returns null, which lands close enough that the target
        // slice then materialises for any follow-up interaction.
        val siblings = sliceSiblings[primary]?.values?.toList().orEmpty()
        fun tryAt(i: Int) {
            if (i >= siblings.size) {
                callback(null)
                return
            }
            val sib = siblings[i]
            query(sib) { off ->
                if (off != null) callback(off + sib.translationY.toInt()) else tryAt(i + 1)
            }
        }
        tryAt(0)
    }

    private fun scrollToLoadedChapter(
        target: String,
        progression: Float,
        fragment: String,
        smooth: Boolean,
        alignToTop: Boolean = false,
        focusAnnotationId: String? = null,
        imageSrc: String? = null,
    ) {
        val window = buildWindow()
        val slot = window.firstOrNull { it.href.substringBefore('#') == target } ?: return
        clearLandingHold()
        val wvIndex = webViews.indexOfFirst { it.chapterHref.substringBefore('#') == target }
        if (wvIndex < 0) return
        val wv = webViews[wvIndex]
        fun go(y: Int) {
            val clamped = y.coerceAtLeast(0)
            if (smooth) {
                port.smoothScrollTo(clamped)
            } else {
                port.scrollTo(clamped)
            }
        }

        fun landOnAnchorOrProgression() {
            if (fragment.isNotEmpty()) {
                resolveAnchorAcrossSlices(wv, fragment) { anchorOffset ->
                    val offset = anchorOffset ?: (progression * slot.height).toInt()
                    go(ContinuousPositionTracker.anchorLandingScrollY(slot.top, offset, port.viewportHeightPx, alignToTop))
                }
            } else {
                go(
                    if (alignToTop) slot.top + (progression * slot.height).toInt()
                    else ContinuousPositionTracker.scrollYForProgression(slot.top, slot.height, progression, port.viewportHeightPx)
                )
            }
        }

        // Prefer the actual annotation mark's device-Y over the enclosing paragraph's top: for a
        // highlight in the middle of a long paragraph, landing the paragraph at midpoint puts the
        // highlighted text well below the viewport centre and often off-screen. Reading the mark's
        // rect directly makes the landing pixel-accurate to what the user tapped in the panel.
        // For TYPE_IMAGE annotations imageSrc provides an img[src$="filename"] fallback because no
        // <mark> is injected for figures.
        if (focusAnnotationId != null) {
            resolveAnnotationAcrossSlices(wv, focusAnnotationId, imageSrc) { annOffset ->
                if (annOffset != null) {
                    go(ContinuousPositionTracker.anchorLandingScrollY(slot.top, annOffset, port.viewportHeightPx, alignToTop))
                } else {
                    // Mark not in DOM yet (chapter measured but decorations still applying) — fall
                    // back to the paragraph anchor for now. openWindowAt's re-land loop handles
                    // this precisely on cold-open; mid-session the fallback is close enough that
                    // the user still lands in the right paragraph.
                    landOnAnchorOrProgression()
                }
            }
        } else {
            landOnAnchorOrProgression()
        }
    }

    /** Scroll one viewport-page forward/backward (wired to the volume keys). Rapid presses coalesce
     *  through [pageScrollCoalescer] so each new press extends the in-flight animation's target
     *  rather than restarting from the current (still-animating) position. */
    override fun scrollByPage(forward: Boolean) {
        val delta = ContinuousPositionTracker.pageScrollDelta(port.viewportHeightPx)
        if (delta == 0) return
        // A volume-key page is a fresh navigation just like a new touch gesture: release the
        // boundary detent once the revealed chapter is ready, or volume-only readers would stay
        // pinned at the boundary forever (touch releases it via onTouchDown instead).
        if (!prependAwaitingMeasure && !prependAwaitingLayout && !prependAwaitingPaint) boundaryDetentArmed = false
        backwardShiftConsumedForTouchGesture = false
        backwardNavigationIntent = !forward
        clearLandingHold()
        val signedDelta = if (forward) delta else -delta
        val current = port.currentScrollY
        val target = pageScrollCoalescer.computeTarget(
            currentScrollY = current,
            dy = signedDelta,
            nowMs = nowMs(),
            minScrollY = 0,
            maxScrollY = port.maxScrollY,
        )
        val animation = ContinuousPositionTracker.pageScrollAnimation(
            currentScrollY = current,
            targetScrollY = target,
            density = context.resources.displayMetrics.density,
        ) ?: run {
            if (!forward && target == current) scheduleShiftCheck()
            return
        }
        port.smoothScrollBy(animation.scrollBy, animation.durationMs)
    }

    /** Window = the duration cap rather than the per-press duration: once an animation has
     *  finished, the pending target equals the settled scroll position, so an over-long window
     *  cannot mis-base the next press. */
    private val pageScrollCoalescer =
        PageScrollCoalescer(ContinuousPositionTracker.PAGE_SCROLL_MAX_DURATION_MS.toLong())

    override fun highlightInChapter(href: String, fragmentId: String?, text: String, cssColor: String) {
        decorations.highlightInChapter(href, fragmentId, text, cssColor)
    }

    override fun clearHighlightInChapter(href: String) {
        decorations.clearHighlightInChapter(href)
    }

    override fun applySearchHighlights(state: SearchHighlightsState?) {
        decorations.applySearchHighlights(state)
    }

    override fun applyAnnotationHighlights(annotationsByHref: Map<String, List<AnnotationHighlight>>) {
        decorations.applyAnnotationHighlights(annotationsByHref, onEachApplied = ::onAnnotationHighlightsApplied)
    }

    fun applyFigureBorders(
        cssRules: List<String>,
        svgMatches: List<com.riffle.feature.reader.decorations.FigureBorderDecoration.SvgMatch>,
        rasterMarks: List<com.riffle.feature.reader.decorations.FigureBorderDecoration.RasterMark> = emptyList(),
    ) {
        decorations.applyFigureBorders(cssRules, svgMatches, rasterMarks)
    }

    /** Hook fired once a chapter's `applyAnnotationHighlightsJs` JS finishes. */
    private fun onAnnotationHighlightsApplied(wv: ChapterWebViewLike) {
        val matches = wv.chapterHref == pendingTargetHref
        logger.d(LogChannel.ReaderDecoration) {
            "onAnnotationHighlightsApplied href='${wv.chapterHref}' matchesPendingTarget=$matches pendingTargetHref='$pendingTargetHref'"
        }
        if (!matches) return
        val annotationReland = annotationFocusRelandClosure(
            pendingFocusAnnotationId = pendingFocusAnnotationId,
            pendingFocusImageSrc = pendingFocusImageSrc,
            chapterHref = wv.chapterHref,
            landOnAnnotation = ::scrollToFocusAnnotation,
        )
        if (annotationReland != null) {
            // Promote the annotation-focus landing to be the re-land closure so subsequent
            // target-height remeasures (typography settle, late image decodes, style re-injection)
            // re-land on the annotation's current offset rather than on the paragraph anchor.
            // Without this, the anchor-based `reapplyLandingAfterFallback` invoked from
            // appendChapter's onHeightMeasured loop yanks the scroll off the annotation whenever
            // the target chapter reflows.
            reapplyLandingAfterFallback = annotationReland
            annotationReland()
            // pendingFocusAnnotationId is consumed inside scrollToFocusAnnotation only when the
            // annotation offset is actually found. If the chapter's DOM is not ready yet
            // (chapterHref is set by loadChapter before onPageFinished, so forEachLoadedWebView
            // can return chapters that are still loading), annotationOffsetTopDevicePx returns
            // null and we leave pendingFocusAnnotationId set so the next onAnnotationHighlightsApplied
            // from the actual onChapterLoaded can retry with the ID intact.
        } else {
            reapplyLandingAfterFallback?.invoke()
        }
    }

    private fun scrollToFocusAnnotation(href: String, id: String, imageSrc: String?) {
        val wv = webViewIndexFor(href)?.let { webViews.getOrNull(it) } ?: return
        wv.annotationOffsetTopDevicePx(id, imageSrc = imageSrc) { annOffset ->
            if (annOffset == null) return@annotationOffsetTopDevicePx
            // Consume the pending id now that the annotation is actually positioned in the DOM.
            // Deferring consumption here (rather than in onAnnotationHighlightsApplied) means a
            // premature call arriving while the chapter is still loading (chapterHref is set by
            // loadChapter before onPageFinished) will leave the id intact for the real call that
            // arrives from onChapterLoaded once the page has finished.
            pendingFocusAnnotationId = null
            pendingFocusImageSrc = null
            // Suppress the smooth-tail revealSmooth closure: when pendingInitialScroll fired at
            // DOM-ready (before decorations were applied) it fell back to the CFI anchor and
            // pre-programmed smoothScrollTo(section_top) via revealSmooth. Now that we have the
            // pixel-accurate annotation offset, that stale smooth scroll must not override this
            // landing. Setting the flag here and aborting any in-flight animation ensures that
            // revealSmooth (when it fires) only lifts the nav cover without scrolling away.
            smoothTailRevealSuppressed = true
            port.abortFling()
            clearLandingHold()
            landOnAnnotationOffset(href, annOffset)
        }
    }

    /**
     * Land [annOffset] device px into [href]'s chapter. The slot top is read when the scroll
     * actually executes, never when the landing was requested, and the whole thing waits behind
     * [aboveCompensation]: a deferred behind-neighbour that measured in between shifts every slot
     * below it by its height delta, and a target Y computed against the pre-shift slot tops but
     * executed after the shift lands exactly that far short of the annotation (#1109).
     */
    private fun landOnAnnotationOffset(href: String, annOffset: Int) {
        aboveCompensation.runWhenSettled {
            // postAfterLayout (not post) so the scroll fires after the NestedScrollView has
            // processed the slot height set by applyChapterHeight in the same onHeightMeasured
            // callback. A bare post runs before the layout pass, leaving maxScrollY based on
            // the old (undersized) height; scrollTo then clamps and the annotated phrase stays
            // below the viewport (#1109).
            port.postAfterLayout {
                // A compensation may have started between the request and this post — re-queue
                // behind it rather than scroll against stale slot tops.
                if (aboveCompensation.pending > 0) {
                    landOnAnnotationOffset(href, annOffset)
                    return@postAfterLayout
                }
                val i = webViewIndexFor(href) ?: return@postAfterLayout
                val slot = buildWindow().getOrNull(i) ?: return@postAfterLayout
                port.scrollTo((slot.top + annOffset).coerceAtLeast(0))
            }
        }
    }

    private fun appendChapter(index: Int, deferLoad: Boolean = false) {
        val entry = allChapters[index]
        val wv = obtainWebView()
        publication?.let { wv.setPublication(it) }
        binder.bind(wv, annotationsAvailable = annotationsAvailable, readaloudAvailable = readaloudAvailable)
        wv.onPlayFromHere = { text, evalJs -> onPlayFromHereSelection?.invoke(wv.chapterHref, text, evalJs) }
        val placeholder = placeholderHeight
        wv.onHeightMeasured = { measuredPx ->
            val i = webViews.indexOf(wv)
            if (i >= 0) run measured@{
                val wasPlaceholder = measuredHeights[i] == placeholder
                val oldHeight = measuredHeights[i]
                val delta = measuredPx - oldHeight

                // Slot [i]'s bottom edge in scroll coordinates, at its still-placeholder height.
                val slotBottomBefore = measuredHeights.take(i + 1).sum()
                if (wasPlaceholder && i == 0) initialTopAwaitingMeasure = false
                if (wasPlaceholder && pendingInitialScroll == null && delta > 0 && webViews.size > 1 &&
                    wv.chapterHref != pendingTargetHref &&
                    ContinuousPositionTracker.aboveGrowthNeedsCompensation(
                        slotBottomBefore = slotBottomBefore,
                        scrollY = port.currentScrollY,
                        landedOverPlaceholderAbove = landedOverPlaceholderAbove &&
                            i < (pendingTargetHref?.let { webViewIndexFor(it) } ?: -1),
                    )
                ) {
                    // First real measurement of a placeholder slot ENTIRELY ABOVE already-revealed
                    // content: a deferred behind-neighbour (slot 0, or slots 0..2 in the elided
                    // reader) or a top chapter that the initial-scroll fallback gave up waiting
                    // for. Same shape as prependChapter: apply the height, then compensate the
                    // scroll on the NEXT layout — NestedScrollView clips scrollBy to the max-scroll
                    // of the still-placeholder-sized child, so an immediate scrollBy of a
                    // 150 000 px delta lands the reader mid-chapter.
                    publishViewportFraction(wv, measuredPx)
                    applyChapterHeight(wv, measuredPx)
                    aboveCompensation.begin(wv)
                    wv.doOnNextLayout {
                        val j = webViews.indexOf(wv)
                        if (j < 0) {
                            aboveCompensation.end(wv)
                            return@doOnNextLayout
                        }
                        val d = measuredPx - measuredHeights[j]
                        measuredHeights[j] = measuredPx
                        if (!hasPlaceholderAboveTarget()) landedOverPlaceholderAbove = false
                        deferredAboveUnmeasured.remove(wv)
                        if (d != 0) {
                            port.scrollBy(d)
                            // Keep the landing hold pinned to the same content, not the same
                            // scrollY, or tickLandingHold reverts the compensation.
                            if (landingHoldTargetY >= 0) landingHoldTargetY += d
                        }
                        syncChapterWindows()
                        // Slot tops are consistent again: release any landing that was waiting.
                        aboveCompensation.end(wv)
                        runPendingInWindowNavFor(wv)
                        // Same post-measure shift check as the generic placeholder path below:
                        // the window may now fit differently (AppendOnly front-matter case).
                        if (!shiftPending) {
                            shiftPending = true
                            port.post {
                                shiftPending = false
                                maybeShift()
                            }
                        }
                    }
                    if (deferredLoadInFlight === wv) {
                        // Late measure with no page-finished (shouldn't happen, but never wedge
                        // the chain on it).
                        onDeferredLoadSettled(wv)
                    }
                    return@measured
                }
                if (wasPlaceholder) {
                    deferredAboveUnmeasured.remove(wv)
                    runPendingInWindowNavFor(wv)
                }
                if (wasPlaceholder && i != 0 && delta < 0) {
                    measuredHeights[i] = measuredPx
                    val newMaxScroll = (measuredHeights.sum() - port.viewportHeightPx).coerceAtLeast(0)
                    if (port.currentScrollY > newMaxScroll) {
                        port.abortFling()
                        port.scrollTo(newMaxScroll)
                    }
                } else {
                    measuredHeights[i] = measuredPx
                }
                publishViewportFraction(wv, measuredPx)
                applyChapterHeight(wv, measuredPx)
                if (pendingInitialScroll == null && i == 0 && delta != 0 && (delta < 0 || port.currentScrollY >= oldHeight)) {
                    // Update the hold target before scrolling so tickLandingHold doesn't revert
                    // the compensation while the landing hold is still active. Without this, the
                    // hold restores the old scroll Y while slot.top for the target chapter has
                    // already shifted, causing a forward progression jump of delta/targetHeight.
                    if (landingHoldTargetY >= 0) landingHoldTargetY += delta
                    port.scrollBy(delta)
                }
                // Compensate scroll when a non-target, non-top chapter re-measures (grows) after
                // its initial measurement and its entire slot lies above the current scroll
                // position. This happens when images within the chapter load late — the slot grows,
                // pushing the target chapter (and any focused annotation within it) downward while
                // the scroll position stays put. The viewer then shows content ABOVE the focused
                // figure. Mirrors the i==0 path and the wasPlaceholder aboveCompensation path;
                // uses direct scrollBy (no doOnNextLayout needed) because late-image deltas are
                // small relative to the existing maxScrollY, so no NestedScrollView clipping occurs.
                if (pendingInitialScroll == null && !wasPlaceholder && i != 0 && delta != 0 &&
                    wv.chapterHref != pendingTargetHref && slotBottomBefore <= port.currentScrollY
                ) {
                    if (landingHoldTargetY >= 0) landingHoldTargetY += delta
                    if (delta > 0) {
                        // Growth: the NestedScrollView clamps against the still-old child height
                        // until layout runs, so scroll on the next layout like the placeholder path.
                        wv.doOnNextLayout { port.scrollBy(delta) }
                    } else {
                        port.scrollBy(delta)
                    }
                }

                if (wasPlaceholder && pendingInitialMeasureIndices.remove(i) &&
                    pendingInitialMeasureIndices.isEmpty()
                ) {
                    val scroll = pendingInitialScroll
                    pendingInitialScroll = null
                    scroll?.invoke()
                    // Post a shift check: if the whole initial window measured shorter than one
                    // viewport (short front-matter — e.g. praise / "selected works from…" / title),
                    // scrollY stays pinned at 0 and no onScrollChangeListener will fire to trigger
                    // handleScrollChange, so decide() would never see the wall-off. Post-drain is
                    // the earliest safe moment: all initial heights are known and the initial-
                    // scroll gate has cleared.
                    if (!shiftPending) {
                        shiftPending = true
                        port.post {
                            shiftPending = false
                            maybeShift()
                        }
                    }
                    // In smoothTail mode the closure launched a NestedScrollView smoothScrollTo;
                    // arming a PROGRESSION-based reapply here would let a late remeasure fire
                    // port.scrollTo during the 250 ms tween and chop the animation. We leave the
                    // slot null for the progression closure (so no reapply fires during the tween)
                    // but preserve an annotation reland that onAnnotationHighlightsApplied may
                    // have already promoted: typography reflow is async and typically arrives after
                    // the animation completes, so the annotation reland does not chop it in
                    // practice, and silently discarding it loses the annotation focus entirely.
                    reapplyLandingAfterFallback = relandClosureAfterInitialMeasure(
                        existing = reapplyLandingAfterFallback,
                        annotationReland = annotationFocusRelandClosure(
                            pendingFocusAnnotationId = pendingFocusAnnotationId,
                            pendingFocusImageSrc = pendingFocusImageSrc,
                            chapterHref = pendingTargetHref ?: wv.chapterHref,
                            landOnAnnotation = ::scrollToFocusAnnotation,
                        ),
                        smoothTail = smoothTailInProgress,
                        progressionReland = scroll,
                    )
                    val targetIdx = pendingTargetHref?.let { webViewIndexFor(it) } ?: -1
                    reapplyTargetLastHeight = measuredHeights.getOrElse(targetIdx) { measuredPx }
                } else if (webViews.getOrNull(i)?.chapterHref == pendingTargetHref &&
                    reapplyLandingAfterFallback != null &&
                    measuredPx != reapplyTargetLastHeight
                ) {
                    reapplyTargetLastHeight = measuredPx
                    reapplyLandingAfterFallback?.invoke()
                }

                // AppendOnly-chain: an AppendOnly-appended chapter enters at placeholder height
                // (viewport-sized), which temporarily makes fitsInViewport=false and halts further
                // AppendOnly decisions. When it measures back to its actual (short) height the
                // window may fit in the viewport again and need another append — but no
                // onScrollChangeListener fires (scrollY stays at 0), so without this post the
                // chain stalls. Only trigger when wasPlaceholder (first real measurement from
                // placeholder) and the initial-scroll gate has already cleared (so we don't race
                // with the initial-land post above).
                if (wasPlaceholder && pendingInitialScroll == null && pendingInitialMeasureIndices.isEmpty()) {
                    if (!shiftPending) {
                        shiftPending = true
                        port.post {
                            shiftPending = false
                            maybeShift()
                        }
                    }
                }
            }
        }
        wv.onBookBodyFont = { ff -> onBookBodyFont?.invoke(ff) }
        // DOM-ready path: when the chapter's images all declare their size (see
        // ContinuousStyleInjector.domReadyScript) the layout height is final at DOMContentLoaded,
        // so style + measure there and let the images decode behind the revealed text. The load
        // event then only asks for a re-measure — the installer (tap / anchor listeners) must not
        // run twice on one page.
        var styledAtDomReady = false
        wv.onDomReady = {
            if (!styledAtDomReady) {
                styledAtDomReady = true
                wv.injectStylesAndMeasure(
                    ContinuousStyleInjector.buildStyleSetJs(formattingPrefs),
                    domReadyMeasure = true,
                )
            }
        }
        wv.onPageFinished = {
            // buildStyleSetJs: no visibility toggle at load time — see the doc on that function.
            val styleJs = ContinuousStyleInjector.buildStyleSetJs(formattingPrefs)
            if (styledAtDomReady) wv.remeasure() else wv.injectStylesAndMeasure(styleJs)
            wv.evaluateJavascript(SELECTION_SPAN_TRACKER_JS, null as ((String?) -> Unit)?)
            decorations.onChapterLoaded(wv, onAnnotationsApplied = { onAnnotationHighlightsApplied(wv) })
            onDeferredLoadSettled(wv)
        }
        wv.onInternalScroll = { y -> onWebViewInternalScroll(wv, y) }
        webViews.add(wv)
        measuredHeights.add(placeholder)
        container.addView(newSlot(wv, placeholder), LinearLayout.LayoutParams(MATCH_PARENT, placeholder))
        if (deferLoad) {
            // Slot exists (geometry), page does not: loaded later by startNextDeferredLoad.
            // chapterHref is stamped now so href lookups (webViewIndexFor, isTargetInWindow,
            // decoration routing) see the slot before its page arrives.
            wv.chapterHref = entry.link.href.toString()
            return
        }
        // Set cachedChapterBytes BEFORE loadChapter so shouldInterceptRequest on the WebCore
        // thread can serve bytes from cache without a race.
        // Height pre-seeding (to fire scroll before ResizeObserver) is intentionally omitted
        // here: invoking pendingInitialScroll before the paint-callback gate is armed causes
        // the spinner to be removed before tiles are rasterised at the reading position.
        // The ResizeObserver still fires after the cached bytes render and handles scroll/reveal.
        if (entry.link.href.toString().substringBefore('#') == coldOpenHref) {
            wv.cachedChapterBytes = coldOpenBytes
            coldOpenHref = null
            coldOpenBytes = null
        }
        wv.loadChapter(entry.link.href.toString(), entry.url, formattingPrefs)
    }

    // ── Deferred initial-window loads ───────────────────────────────────────

    private fun clearDeferredLoads() {
        deferredInitialLoads.clear()
        deferredLoadInFlight = null
        deferredLoadTimeout?.let { port.removeCallbacks(it) }
        deferredLoadTimeout = null
        initialTopAwaitingMeasure = false
        deferredAboveUnmeasured.clear()
        aboveCompensation.reset()
    }

    /** Run a landing that was waiting on [wv]'s first measurement, if any. */
    private fun runPendingInWindowNavFor(wv: ChapterWebView) {
        val (target, land) = pendingInWindowNav ?: return
        if (target !== wv) return
        pendingInWindowNav = null
        port.post { land() }
    }

    /**
     * Start the next deferred neighbour load, if any and none is in flight. Slots evicted by a
     * window shift in the meantime (no longer in [webViews]) are skipped.
     */
    private fun startNextDeferredLoad() {
        if (deferredLoadInFlight != null) return
        while (true) {
            val wv = deferredInitialLoads.removeFirstOrNull() ?: return
            val i = webViews.indexOf(wv)
            if (i < 0) continue
            val entry = allChapters.getOrNull(topIndex + i) ?: continue
            deferredLoadInFlight = wv
            val timeout = Runnable { onDeferredLoadSettled(wv) }
            deferredLoadTimeout = timeout
            port.postDelayed(timeout, DEFERRED_LOAD_TIMEOUT_MS)
            wv.loadChapter(entry.link.href.toString(), entry.url, formattingPrefs)
            return
        }
    }

    /** [wv] finished loading (or timed out / was evicted): advance the chain. */
    private fun onDeferredLoadSettled(wv: ChapterWebView) {
        if (deferredLoadInFlight !== wv) return
        deferredLoadInFlight = null
        deferredLoadTimeout?.let { port.removeCallbacks(it) }
        deferredLoadTimeout = null
        startNextDeferredLoad()
    }

    /**
     * Load every still-deferred neighbour right away. Used by in-window [navigateTo]: the user
     * asked for a chapter that may be one of the deferred slots, so waiting on the one-at-a-time
     * chain would only delay the landing.
     */
    private fun flushDeferredLoads() {
        while (deferredInitialLoads.isNotEmpty()) {
            val wv = deferredInitialLoads.removeFirst()
            val i = webViews.indexOf(wv)
            if (i < 0) continue
            val entry = allChapters.getOrNull(topIndex + i) ?: continue
            wv.loadChapter(entry.link.href.toString(), entry.url, formattingPrefs)
        }
    }

    /**
     * True from a backward prepend until its chapter reports a real measured height. Passed to
     * [ChapterWindowManager.decide] to hold further ShiftBackwards: each prepend enters at a
     * screen-sized blank placeholder, and on a slow device a large chapter takes seconds to load —
     * without this gate a few quick backward pulls stack unmeasured placeholders until every
     * rendered chapter has been evicted and the screen is solid white (field repro 2026-08-04).
     */
    private var prependAwaitingMeasure = false

    /**
     * True from a backward prepend's first real measurement until the LinearLayout completes its
     * layout pass with the new chapter height. The compensating scroll is deferred until then
     * because NestedScrollView's max-scroll boundary is still based on the placeholder height
     * until layout runs — applying port.scrollBy(delta) earlier clips the scroll to the old
     * max-scroll, landing the user deep mid-chapter instead of at the boundary (field repro
     * 2026-08-06: index.html measured to 42 704 px but scrollBy(40 367) only reached scrollY=2793
     * because content height was still 2337 px in the layout). Included in [topSlotStillPlaceholder]
     * so another ShiftBackward cannot fire while the first is still pending layout.
     */
    private var prependAwaitingLayout = false

    /**
     * Monotonically increasing token incremented by each [prependChapter] call (when it registers
     * a [doOnNextLayout]) and by [removeTop] (when it evicts the pending prepend). Each
     * [doOnNextLayout] closure captures the generation at registration time; on firing it compares
     * against the current value and aborts if they differ. This guards against a recycled WebView
     * carrying a stale [doOnNextLayout] listener from a previous prepend: when that wv is
     * re-added to the container for a new prepend, the layout pass fires BOTH the old listener and
     * the new one. The old listener would see `j >= 0` (the wv is now the new prepend's slot) and
     * incorrectly apply the previous chapter's delta and clear [prependAwaitingLayout] for the new
     * prepend — causing an early scroll correction and unblocking [ShiftBackward] before the new
     * compensating scroll fires.
     */
    private var prependLayoutGeneration = 0

    /**
     * True from a backward prepend's first real measurement until Chromium reports the chapter
     * actually PAINTED (visual-state callback), or [PREPEND_PAINT_TIMEOUT_MS] elapses. Layout
     * height lands within ~300 ms even for a 33k-px chapter, but rasterization takes seconds on
     * slow GPUs — lifting the scroll floor at measure time let the very next flick travel deep
     * into a measured-but-unpainted region: a solid white screen that fills in much later
     * (field repro 2026-08-05, reproduced on emulator: landed mid-ch06 at 56% with 10+s of
     * white). The floor therefore holds the reader at the boundary — on painted content —
     * until the revealed chapter is genuinely drawn.
     */
    private var prependAwaitingPaint = false

    /**
     * Boundary detent: armed by every backward prepend, released by the first ACTION_DOWN that
     * arrives once the chapter is measured AND painted. Keeps the scroll floor active through
     * the END of the gesture that crossed the boundary — however fast the chapter measures and
     * paints — so the crossing pull always lands exactly AT the boundary. Without this, on a
     * fast GPU the measure (+~300 ms) and paint could complete mid-gesture, the floor lifted,
     * and the rest of the same pull (or its release fling on older builds) carried the reader
     * several viewports past the boundary — the "abrupt jump" field-reported through 2026-08-05.
     * The next deliberate gesture starts from the boundary and scrolls normally.
     */
    private var boundaryDetentArmed = false

    /** See the in-window branch of [navigateTo]: set by any touch-down so a still-queued
     *  posted landing knows the user has taken over and must not fire. */
    private var inWindowNavSupersededByTouch = false

    /**
     * Floor for the CURRENTLY animating backward fling, armed by [armBackwardFlingFloor] at
     * fling start and cleared on the next touch-down. Caps a ballistic backward fling at one
     * page past the chapter boundary above its starting chapter (see
     * [ContinuousPositionTracker.backwardFlingFloor]) — covering the behind-buffer path where
     * no prepend (and therefore no prepend floor/detent) exists.
     */
    private var backwardFlingFloorY = 0

    /**
     * Floor candidate captured at ACTION_DOWN. The fling only starts at ACTION_UP, by which
     * time the drag portion of the gesture may already have carried the viewport across the
     * boundary into the previous chapter's slot — computing the floor there finds the window's
     * first slot and returns no constraint. The boundary the user perceives is the one above
     * where the GESTURE began.
     */
    private var gestureStartFlingFloorY = 0

    /**
     * Called by [ContinuousReaderView.fling] before starting a backward fling. Latches the
     * gesture-start floor candidate as the active fling floor enforced by the scroll clamp.
     */
    fun armBackwardFlingFloor(): Int {
        backwardFlingFloorY = gestureStartFlingFloorY
        return backwardFlingFloorY
    }

    /** Safety valve: release the paint gate even if the visual-state callback never fires. */
    private var paintGateTimeout: Runnable? = null

    private fun releasePaintGate() {
        prependAwaitingPaint = false
        paintGateTimeout?.let { port.removeCallbacks(it) }
        paintGateTimeout = null
    }

    /**
     * Lowest scrollY the user may reach while a backward prepend is still an unmeasured
     * placeholder — the placeholder's bottom edge, i.e. the chapter boundary. Scrolling INTO the
     * blank placeholder maps those pixels to arbitrary positions once the real height lands (the
     * scroll compensation preserves distance-from-boundary, so blank-dragged pixels resolve to
     * content the user never saw scrolling by — perceived as an abrupt teleport, field repro
     * 2026-08-05 ch07→ch06). [ContinuousReaderView.onOverScrolled] clamps to this floor, holding
     * the reader at the boundary until the chapter renders; the measure's compensating scrollBy
     * then lands them exactly at the boundary and scrolling continues through real content.
     */
    val backwardPrependScrollFloorY: Int
        get() = maxOf(
            ContinuousPositionTracker.backwardPrependScrollFloor(
                topSlotStillPlaceholder =
                    prependAwaitingMeasure || prependAwaitingLayout || prependAwaitingPaint || boundaryDetentArmed ||
                        initialTopAwaitingMeasure,
                topSlotHeightPx = measuredHeights.firstOrNull() ?: 0,
            ),
            deferredAboveFloorY,
            backwardFlingFloorY,
        )

    private fun prependChapter(index: Int) {
        val entry = allChapters[index]
        val wv = obtainWebView()
        publication?.let { wv.setPublication(it) }
        binder.bind(wv, annotationsAvailable = annotationsAvailable, readaloudAvailable = readaloudAvailable)
        wv.onPlayFromHere = { text, evalJs -> onPlayFromHereSelection?.invoke(wv.chapterHref, text, evalJs) }
        val placeholder = placeholderHeight
        prependAwaitingMeasure = true
        boundaryDetentArmed = true
        wv.onHeightMeasured = { measuredPx ->
            val i = webViews.indexOf(wv)
            prependAwaitingMeasure = false
            if (i >= 0) {
                publishViewportFraction(wv, measuredPx)
                // Update the layout params to the real height, triggering a layout pass.
                // Do NOT update measuredHeights or compensate scroll yet: NestedScrollView's
                // max-scroll boundary is still based on the placeholder height until layout runs.
                // Calling port.scrollBy(delta) before layout clips the scroll to the old
                // max-scroll — for a large chapter (e.g. a 42 704 px index) this lands the user
                // deep mid-chapter instead of at the boundary (field repro 2026-08-06: expected
                // scrollY=42 704, got 2793 because content height was still 2337 px in layout).
                prependAwaitingLayout = true
                val myGeneration = ++prependLayoutGeneration
                applyChapterHeight(wv, measuredPx)
                wv.doOnNextLayout {
                    // Stale-callback guard: if removeTop() evicted this wv and a new prependChapter
                    // reused it, the generation will have advanced past myGeneration. Abort so the
                    // previous chapter's delta is not applied to the new prepend's slot.
                    if (prependLayoutGeneration != myGeneration) return@doOnNextLayout
                    val j = webViews.indexOf(wv)
                    if (j < 0) {
                        prependAwaitingLayout = false
                        return@doOnNextLayout
                    }
                    val delta = measuredPx - measuredHeights[j]
                    measuredHeights[j] = measuredPx
                    prependAwaitingLayout = false
                    if (delta != 0) port.scrollBy(delta)
                }
            }
        }
        wv.onBookBodyFont = { ff -> onBookBodyFont?.invoke(ff) }
        // DOM-ready path: when the chapter's images all declare their size (see
        // ContinuousStyleInjector.domReadyScript) the layout height is final at DOMContentLoaded,
        // so style + measure there and let the images decode behind the revealed text. The load
        // event then only asks for a re-measure — the installer (tap / anchor listeners) must not
        // run twice on one page.
        var styledAtDomReady = false
        wv.onDomReady = {
            if (!styledAtDomReady) {
                styledAtDomReady = true
                wv.injectStylesAndMeasure(
                    ContinuousStyleInjector.buildStyleSetJs(formattingPrefs),
                    domReadyMeasure = true,
                )
            }
        }
        wv.onPageFinished = {
            // buildStyleSetJs: no visibility toggle at load time — see the doc on that function.
            val styleJs = ContinuousStyleInjector.buildStyleSetJs(formattingPrefs)
            if (styledAtDomReady) wv.remeasure() else wv.injectStylesAndMeasure(styleJs)
            wv.evaluateJavascript(SELECTION_SPAN_TRACKER_JS, null as ((String?) -> Unit)?)
            decorations.onChapterLoaded(wv, onAnnotationsApplied = { onAnnotationHighlightsApplied(wv) })
        }
        wv.onInternalScroll = { y -> onWebViewInternalScroll(wv, y) }
        webViews.add(0, wv)
        measuredHeights.add(0, placeholder)
        container.addView(newSlot(wv, placeholder), 0, LinearLayout.LayoutParams(MATCH_PARENT, placeholder))
        port.scrollBy(placeholder)
        wv.loadChapter(entry.link.href.toString(), entry.url, formattingPrefs)
    }

    private fun removeTop() {
        if (webViews.isEmpty()) return
        // The top chapter is the only slot a prepend occupies; evicting it cancels any pending
        // placeholder measurement (recycle() detaches its onHeightMeasured), so the gates must
        // not stay latched or backward navigation stays blocked until the next window rebuild.
        prependAwaitingMeasure = false
        prependLayoutGeneration++ // invalidate any still-registered doOnNextLayout for the evicted wv
        prependAwaitingLayout = false
        boundaryDetentArmed = false
        initialTopAwaitingMeasure = false
        releasePaintGate()
        val h = measuredHeights.removeAt(0)
        val wv = webViews.removeAt(0)
        deferredInitialLoads.remove(wv)
        deferredAboveUnmeasured.remove(wv)
        // A detached view may never lay out again, so its doOnNextLayout cannot be relied on
        // to release the gate.
        aboveCompensation.end(wv)
        if (pendingInWindowNav?.first === wv) pendingInWindowNav = null
        if (deferredLoadInFlight === wv) onDeferredLoadSettled(wv)
        detachFromSlot(wv)
        recycle(wv)
        port.scrollBy(-h)
        topIndex++
    }

    /** Remove [wv]'s slot from [container] and free [wv] from the slot so it can be pooled. */
    private fun detachFromSlot(wv: ChapterWebView) {
        val slot = slotOf(wv)
        container.removeView(slot)
        slot.removeView(wv)
    }

    private fun removeBottom() {
        if (webViews.isEmpty()) return
        measuredHeights.removeAt(measuredHeights.lastIndex)
        val wv = webViews.removeAt(webViews.lastIndex)
        deferredInitialLoads.remove(wv)
        deferredAboveUnmeasured.remove(wv)
        // A detached view may never lay out again, so its doOnNextLayout cannot be relied on
        // to release the gate.
        aboveCompensation.end(wv)
        if (pendingInWindowNav?.first === wv) pendingInWindowNav = null
        if (deferredLoadInFlight === wv) onDeferredLoadSettled(wv)
        detachFromSlot(wv)
        recycle(wv)
    }

    /**
     * Called by [ContinuousReaderView]'s onScrollChangeListener. Notifies the raw-position sink and
     * schedules a window-shift check on a posted runnable so a compensating scrollBy() doesn't run
     * re-entrantly inside [android.widget.OverScroller]'s computeScroll.
     */
    fun handleScrollChange(scrollY: Int) {
        syncChapterWindows()
        if (shiftInProgress) return
        val window = buildWindow()
        if (window.isEmpty()) return
        val (href, rawProgression) = ContinuousPositionTracker.locatorAt(scrollY, port.viewportHeightPx, window)
        val isLastChapter = allChapters.isNotEmpty() && allChapters.last().link.href.toString() == href
        val progression = ContinuousPositionTracker.adjustProgressionAtForwardBoundary(
            rawProgression = rawProgression,
            isLastChapter = isLastChapter,
            scrollY = scrollY,
            maxScrollY = port.maxScrollY,
        )
        onRawPosition(href, progression)

        if (!shiftPending) {
            shiftPending = true
            port.post {
                shiftPending = false
                maybeShift()
            }
        }
    }

    private fun maybeShift() {
        if (shiftInProgress || pendingInitialScroll != null) return
        val window = buildWindow()
        if (window.isEmpty()) return
        val sY = port.currentScrollY
        val vh = port.viewportHeightPx
        val (href, _) = ContinuousPositionTracker.locatorAt(sY, vh, window)
        val viewportMidIndex = allChapters.indexOfFirst { it.link.href.toString() == href }
        val decision = windowManager.decide(
            sY, viewportMidIndex, window, topIndex, allChapters.size, vh,
            appendOnlyMaxWindow = APPEND_ONLY_MAX_WINDOW,
            backwardNavigationIntent = backwardNavigationIntent,
            topChapterStillPlaceholder = prependAwaitingMeasure || prependAwaitingLayout || prependAwaitingPaint ||
                initialTopAwaitingMeasure,
        )
        when (decision) {
            ChapterWindowManager.Decision.ShiftBackward -> {
                // Consume the navigation before scroll compensation posts another shift check.
                // Keep the gesture guard armed until the next ACTION_DOWN so later MOVE events
                // from this same pull cannot prepend every earlier resource in succession.
                backwardNavigationIntent = false
                backwardShiftConsumedForTouchGesture = true
                shiftInProgress = true
                // The top clamp consumed this gesture — kill its residual momentum. NestedScrollView
                // flings apply scroller DELTAS in computeScroll, so an in-flight fling composes
                // with the prepend's scrollBy compensations and keeps subtracting after the
                // prepended chapter measures, dragging the reader thousands of px past the
                // boundary into the revealed chapter (field repro 2026-08-03: ch07→ch06 landed
                // ~4 viewports too far back). Backward navigation across a boundary must land AT
                // the boundary. abortFling() covers a fling already running; the view swallows
                // this same gesture's not-yet-started fling via [suppressGestureFling] (the fling
                // often starts only at ACTION_UP, after this branch has already run). The abort
                // also covers the smooth-tail annotation-nav case it was previously limited to.
                port.abortFling()
                removeBottom()
                topIndex--
                prependChapter(topIndex)
                shiftInProgress = false
            }
            ChapterWindowManager.Decision.ShiftForward -> {
                shiftInProgress = true
                removeTop()
                // removeTop calls scrollBy(-h) to keep visible content in place. During smooth-tail
                // annotation nav the OverScroller keeps chasing the original target in the
                // now-shifted layout, landing past the annotation into placeholder chapters →
                // blank screen. Guard on smoothTailInProgress so normal user flings are not
                // interrupted at chapter boundaries.
                if (smoothTailInProgress) port.abortFling()
                val nextIndex = topIndex + webViews.size
                if (nextIndex < allChapters.size) appendChapter(nextIndex)
                shiftInProgress = false
            }
            ChapterWindowManager.Decision.AppendOnly -> {
                // Grow the window without dropping the top: the fits-in-viewport wall-off case
                // (short front-matter chapters totalling less than one viewport) needs more content
                // loaded so the user can scroll off the initial page, but must NOT lose the
                // chapters they opened at. See ChapterWindowManager.Decision.AppendOnly.
                shiftInProgress = true
                val nextIndex = topIndex + webViews.size
                if (nextIndex < allChapters.size) appendChapter(nextIndex)
                shiftInProgress = false
                // Re-post: the newly-appended chapter enters at placeholder height (~viewport),
                // which lifts loadedContentBottom above the viewport and stops further AppendOnly
                // firings. But when it measures back down to its true (short) height, the window
                // may fit in the viewport again and need another append. This re-post catches that
                // via handleScrollChange-style coalescing.
                if (!shiftPending) {
                    shiftPending = true
                    port.post {
                        shiftPending = false
                        maybeShift()
                    }
                }
            }
            ChapterWindowManager.Decision.Hold -> {}
        }
    }

    /**
     * Called from [ContinuousReaderView.computeScroll] every animation frame. Reverts off-target
     * scroll movement while the landing hold is armed — see [ContinuousReaderView.computeScroll]
     * for the full rationale.
     */
    fun tickLandingHold() {
        if (landingHoldTargetY >= 0) {
            if (android.os.SystemClock.uptimeMillis() > landingHoldUntilUptimeMs) {
                landingHoldTargetY = -1
            } else if (port.currentScrollY != landingHoldTargetY) {
                port.abortFling()
                port.scrollTo(landingHoldTargetY)
            }
        }
    }

    /**
     * Called from [ContinuousReaderView.onInterceptTouchEvent] on `ACTION_DOWN`. The user took over:
     * stop auto-re-landing on reflow so we never yank the page out from under a manual scroll.
     */
    fun onTouchDown() {
        inWindowNavSupersededByTouch = true
        pendingInWindowNav = null
        // A user gesture supersedes any pending programmatic landing: without this, navigating
        // (TOC/chapter map) and scrolling away within the fallback window (2.5 s) let the
        // fallback fire later and yank the reader back to the stale navigation target —
        // surfaced by the harness once its forward leg raced the in-window nav path, and a
        // long-standing papercut on device. The fallback's second duty — clearing the pending
        // initial-scroll state so the shift machinery unblocks — must still happen, just
        // WITHOUT invoking the stale landing scroll.
        pendingFallbackRunnable?.let { port.removeCallbacks(it) }
        pendingFallbackRunnable = null
        pendingInitialScroll = null
        pendingInitialMeasureIndices.clear()
        backwardFlingFloorY = 0
        gestureStartFlingFloorY = ContinuousPositionTracker.backwardFlingFloor(
            scrollYStart = port.currentScrollY,
            window = buildWindow(),
            viewportHeightPx = port.viewportHeightPx,
        )
        // Release the boundary detent only when the revealed chapter is genuinely ready — a new
        // gesture that starts while it is still loading/painting must stay pinned at the
        // boundary rather than pull into blank content.
        if (!prependAwaitingMeasure && !prependAwaitingLayout && !prependAwaitingPaint) boundaryDetentArmed = false
        reapplyLandingAfterFallback = null
        reapplyLandingSuperseded = true
        landedOverPlaceholderAbove = false
        pendingFocusAnnotationId = null
        aboveCompensation.cancelDeferred()
        landingHoldTargetY = -1
        landingHoldUntilUptimeMs = 0L
        smoothTailInProgress = false
        backwardNavigationIntent = false
        backwardShiftConsumedForTouchGesture = false
        retireIntentRunnable?.let { port.removeCallbacks(it) }
        retireIntentRunnable = null
        // A manual scroll may leave [port.currentScrollY] far from the coalescer's pending target;
        // reset so the next volume press bases its animation on the user's new position.
        pageScrollCoalescer.reset()
    }

    /**
     * Record finger direction before NestedScrollView changes scrollY. A downward-moving finger
     * means backward reading. At the top clamp Android emits no scroll callback, so explicitly
     * schedule a decision to let the window prepend the previous chapter.
     */
    fun onTouchMove(fingerDeltaY: Float) {
        if (fingerDeltaY == 0f) return
        backwardNavigationIntent = fingerDeltaY > 0f && !backwardShiftConsumedForTouchGesture
        if (backwardNavigationIntent) scheduleShiftCheck()
    }

    /** Self-cancelling idle watch armed by [onTouchUp]; see [BACKWARD_INTENT_IDLE_POLL_MS]. */
    private var retireIntentRunnable: Runnable? = null

    /**
     * Called on ACTION_UP / ACTION_CANCEL. A backward intent must survive the finger lift — a
     * backward fling reaches the scrollY=0 clamp (where the prepend is consumed) well after UP.
     * But an intent that outlives the entire settle without being consumed is stale: leaving it
     * latched lets any later posted decision (e.g. a reflow remeasure) fire a phantom prepend
     * the user never asked for. Watch the scroller and retire the intent once it comes to rest.
     */
    fun onTouchUp() {
        if (!backwardNavigationIntent) return
        retireIntentRunnable?.let { port.removeCallbacks(it) }
        var lastY = port.currentScrollY
        val watch = object : Runnable {
            override fun run() {
                if (retireIntentRunnable !== this || !backwardNavigationIntent) return
                val y = port.currentScrollY
                if (y == lastY) {
                    // Final decision before retiring. Under main-thread contention the posted
                    // shift check from the last scroll change (the one that reached the clamp)
                    // can run AFTER this watch — dropping the intent first would silently
                    // swallow a legitimate boundary prepend (observed as harness flakes on a
                    // contended emulator: pull at the clamp, nothing happens). maybeShift
                    // consumes the intent itself when a prepend fires; clearing afterwards is
                    // then a no-op.
                    maybeShift()
                    backwardNavigationIntent = false
                    retireIntentRunnable = null
                } else {
                    lastY = y
                    port.postDelayed(this, BACKWARD_INTENT_IDLE_POLL_MS)
                }
            }
        }
        retireIntentRunnable = watch
        port.postDelayed(watch, BACKWARD_INTENT_IDLE_POLL_MS)
    }

    private fun scheduleShiftCheck() {
        if (shiftPending) return
        shiftPending = true
        port.post {
            shiftPending = false
            maybeShift()
        }
    }

    /**
     * Called from [ContinuousReaderView.onDetachedFromWindow] — destroy every WebView we hold so
     * they don't leak when the reader screen goes away.
     */
    fun onDetach() {
        for (wv in webViews) {
            val bytes = wv.lastServedHtmlBytes ?: continue
            val href = wv.chapterHref.substringBefore('#')
            if (href.isNotEmpty()) savedChapterHtmlBytes[href] = bytes
        }
        destroyAllSliceSiblings()
        webViews.forEach { it.destroy() }
        webViews.clear()
        recycledViews.forEach { it.destroy() }
        recycledViews.clear()
    }

    /**
     * Framework memory-pressure signal (forwarded from [ContinuousReaderView.onTrimMemory]).
     * Dumps the recycled-WebView pool at [android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN]
     * or worse — those are idle and their memory is the cheapest to release. Live chapter WebViews
     * are NOT touched here: blanking them with loadUrl would race the wired onPageFinished ->
     * injectStylesAndMeasure pipeline (measures about:blank to ~0 px, collapses the chapter's slot
     * height in the container, breaks scroll math). Live-chapter shrink under pressure needs a
     * proper "detach + reload-on-return" pathway, not a bare loadUrl.
     */
    fun onTrimMemory(level: Int) {
        logger.d(LogChannel.Oom) {
            "[DEBUG-OOM] continuous.onTrimMemory level=$level webViews=${webViews.size} pool=${recycledViews.size}"
        }
        if (ContinuousMemoryPolicy.shouldShrinkOnTrim(level, webViews.size)) {
            shrinkToViewportChapter()
        }
        // Lowered from UI_HIDDEN so foreground critical pressure also dumps the pooled shells.
        if (level >= ContinuousMemoryPolicy.TRIM_RUNNING_CRITICAL) {
            recycledViews.forEach { it.destroy() }
            recycledViews.clear()
        }
    }

    // Reactive memory relief: evict every chapter except the one under the viewport (untouched, so no blank); the window re-grows lazily via maybeShift on the next scroll toward a boundary.
    private fun shrinkToViewportChapter() {
        if (shiftInProgress || pendingInitialScroll != null || webViews.size <= 1) return
        val window = buildWindow()
        if (window.isEmpty()) return
        val (href, _) = ContinuousPositionTracker.locatorAt(port.currentScrollY, port.viewportHeightPx, window)
        val viewportWindowIndex = allChapters.indexOfFirst { it.link.href.toString() == href } - topIndex
        val eviction = ContinuousMemoryPolicy.eviction(webViews.size, viewportWindowIndex)
        if (eviction.top == 0 && eviction.bottom == 0) return
        shiftInProgress = true
        port.abortFling()
        repeat(eviction.bottom) { if (webViews.size > 1) removeBottom() }
        repeat(eviction.top) { if (webViews.size > 1) removeTop() }
        shiftInProgress = false
        logger.d(LogChannel.Oom) {
            "[DEBUG-OOM] continuous.shrinkToViewportChapter -> webViews=${webViews.size}"
        }
    }

    /**
     * Callback for [ChapterWebViewBinder.onRenderGone]. Public so the [ContinuousReaderView] can
     * pass it into the binder during [install].
     */
    fun onRendererGone() = recoverFromRendererGone()

    fun measuredHeightForHref(href: String): Int? {
        val target = href.substringBefore('#')
        val allIndex = allChapters.indexOfFirst { it.link.href.toString().substringBefore('#') == target }
            .takeIf { it >= 0 } ?: return null
        val windowIndex = allIndex - topIndex
        return measuredHeights.getOrNull(windowIndex)?.takeIf { it > 0 }
    }

    /**
     * Prime the target chapter with its cached XHTML bytes and height from a previous session so
     * the initial scroll can fire without waiting for the ResizeObserver.
     *
     * - Sets [ChapterWebView.cachedChapterBytes] so [shouldInterceptRequest] serves the bytes
     *   directly (skipping EPUB zip read + CSS injection).
     * - Pre-seeds [measuredHeights] with [heightPx] and applies the layout params.
     * - Removes the window index from [pendingInitialMeasureIndices]; if the set becomes empty,
     *   fires [pendingInitialScroll] immediately — the spinner lifts as soon as the first paint
     *   completes rather than waiting for the ResizeObserver.
     *
     * Must be called on the main thread after [openWindowAt] has built the window (i.e. after
     * the [ContinuousReaderView] initialisation block runs).
     */
    fun getServedHtmlBytesForHref(href: String): ByteArray? {
        val target = href.substringBefore('#')
        // Primary: live WebView (reader is still open)
        val windowIndex = webViews.indexOfFirst { it.chapterHref.substringBefore('#') == target }
        if (windowIndex >= 0) return webViews[windowIndex].lastServedHtmlBytes
        // Fallback: bytes captured in onDetach() (fires before onRelease, so webViews is empty)
        return savedChapterHtmlBytes[target]
    }


    private fun buildWindow(): List<ContinuousPositionTracker.ChapterSlot> {
        var top = 0
        return webViews.mapIndexed { i, wv ->
            val h = measuredHeights[i]
            ContinuousPositionTracker.ChapterSlot(wv.chapterHref, top, h).also { top += h }
        }
    }

    // Continuous navigator seam (#1507): thin exposure of the controller's current view operations
    // so AndroidContinuousNavigator can present them behind feature:reader's ContinuousNavigatorSeam.
    // No new behaviour — each routes to the same append/prepend/evict/measure/scroll/paint-gate ops.

    internal val loadedChapterIndices: Set<Int>
        get() = (topIndex until topIndex + webViews.size).toSet()

    internal fun seamAppendSlot(chapterIndex: Int) {
        if (chapterIndex in topIndex until topIndex + webViews.size) return
        when {
            webViews.isEmpty() -> appendChapter(chapterIndex)
            chapterIndex == topIndex + webViews.size -> appendChapter(chapterIndex)
            chapterIndex == topIndex - 1 -> prependChapter(chapterIndex)
        }
    }

    internal fun seamEvictSlot(chapterIndex: Int) {
        if (webViews.isEmpty()) return
        when (chapterIndex) {
            topIndex -> removeTop()
            topIndex + webViews.size - 1 -> removeBottom()
        }
    }

    internal fun seamInjectSliceCss(chapterIndex: Int, css: String) {
        val wv = webViews.getOrNull(chapterIndex - topIndex) ?: return
        wv.evaluateJavascript(continuousSliceCssInjectionJs(css), null as ((String?) -> Unit)?)
    }

    internal fun seamMeasuredHeightPx(chapterIndex: Int): Int? =
        measuredHeights.getOrNull(chapterIndex - topIndex)?.takeIf { it > 0 }

    internal fun seamSlotGeometry(chapterIndex: Int): ContinuousSlotGeometry? {
        val slot = buildWindow().getOrNull(chapterIndex - topIndex) ?: return null
        return ContinuousSlotGeometry(topPx = slot.top, heightPx = slot.height)
    }

    internal fun seamReleasePaintGate() = releasePaintGate()

    private fun webViewIndexFor(href: String): Int? {
        val i = webViews.indexOfFirst { it.chapterHref == href }
        return if (i >= 0) i else null
    }

    /**
     * Publish `port.viewportHeightPx / measuredPx` for [wv]'s chapter, dropping any case where
     * either side is non-positive (viewport not yet laid out, or the chapter measured to zero).
     * Downstream (VM `putViewportFraction`) applies the per-entry distinct-until-changed guard
     * so repeat calls with the same value do not churn the bookmark combine (issue #399).
     */
    private fun publishViewportFraction(wv: ChapterWebView, measuredPx: Int) {
        val vh = port.viewportHeightPx
        if (vh <= 0 || measuredPx <= 0) return
        val href = wv.chapterHref
        if (href.isEmpty()) return
        onViewportFractionMeasured(href, vh.toDouble() / measuredPx)
    }
}

/**
 * Given the state at `onAnnotationHighlightsApplied`, produce the closure that
 * [ContinuousWindowController] should install as `reapplyLandingAfterFallback` so subsequent
 * target-height remeasures re-land on the annotation's current offset (typography settle, late
 * image decodes, style re-injection can all shift the annotation after the initial land).
 *
 * Returns:
 *  - a closure that invokes [landOnAnnotation] when a focus id is pending — the caller installs
 *    it AND invokes it once immediately; the height-change loop in `appendChapter.onHeightMeasured`
 *    then re-invokes it on every subsequent remeasure of the target chapter until height stabilises.
 *  - `null` when no focus id is pending — the caller keeps the existing paragraph-anchor closure.
 *
 * Extracted as a top-level `internal` function so the decision is JVM-testable:
 * [ContinuousWindowController] requires an Android `Context` to construct.
 */
/**
 * Which closure re-lands the reader when the target chapter remeasures after the initial landing.
 * An annotation focus always wins: its closure re-queries the annotation's offset in the reflowed
 * DOM, so a chapter that shrinks at load (DOM-ready measure → load measure) cannot leave the
 * reader on a stale pixel offset. It is installed here — not only from
 * `onAnnotationHighlightsApplied` — because a chapter whose only annotation is a figure border
 * never fires that hook. Without an annotation, smooth-tail navigations keep the slot empty (a
 * progression re-land would chop the tween) and hard landings fall back to the progression closure.
 */
/**
 * Whether the smooth-tail reveal must skip its pre-computed `smoothScrollTo(y)` after the initial
 * landing. `openWindowAt` arms the suppression for every annotation navigation because the first
 * pass usually cannot resolve the annotation yet and falls back to the CFI anchor — a tail to that
 * anchor would later yank the reader off the precise landing. When the first pass DID resolve the
 * annotation, `y` is the annotation itself and the tail must run, or the reader rests half a
 * viewport short of it (the pre-land position) whenever no later remeasure re-lands.
 */
internal fun smoothTailRevealSuppressedAfterInitialLanding(annotationOffsetResolved: Boolean): Boolean =
    !annotationOffsetResolved

internal fun relandClosureAfterInitialMeasure(
    existing: (() -> Unit)?,
    annotationReland: (() -> Unit)?,
    smoothTail: Boolean,
    progressionReland: (() -> Unit)?,
): (() -> Unit)? = existing ?: annotationReland ?: if (smoothTail) null else progressionReland

internal fun annotationFocusRelandClosure(
    pendingFocusAnnotationId: String?,
    pendingFocusImageSrc: String?,
    chapterHref: String,
    landOnAnnotation: (href: String, id: String, imageSrc: String?) -> Unit,
): (() -> Unit)? {
    val id = pendingFocusAnnotationId ?: return null
    // Capture imageSrc at closure-creation time so that re-fires from reapplyLandingAfterFallback
    // (triggered by later height remeasures within the target chapter) can re-query the
    // annotation's *current* pixel position — even after pendingFocusImageSrc has been cleared
    // by the first successful scrollToFocusAnnotation call. Without capturing it here, re-fires
    // for TYPE_IMAGE annotations pass imageSrc=null to annotationOffsetTopDevicePx, which returns
    // null and leaves the scroll at the old position while content above the figure (other images
    // in the same chapter) shifts Figure 1-2 downward, causing the reader to show content above
    // the figure (e.g. "Who This Book Is For") instead of the figure itself.
    val capturedImageSrc = pendingFocusImageSrc
    return { landOnAnnotation(chapterHref, id, capturedImageSrc) }
}

/**
 * NestedScrollView-flavour scroll primitives the [ContinuousWindowController] uses without knowing
 * it's talking to a real View. Implemented by [ContinuousReaderView].
 */
internal interface ContinuousScrollPort {
    val viewportHeightPx: Int
    val currentScrollY: Int
    /** Maximum scrollable Y (content height minus viewport, floor 0). Used to clamp coalesced
     *  page-scroll targets so a run of volume presses at end-of-content doesn't leave a phantom
     *  target far past the actual max, which would silently absorb the first reversal press. */
    val maxScrollY: Int
    fun scrollTo(y: Int)
    fun scrollBy(dy: Int)
    fun smoothScrollTo(y: Int)
    fun smoothScrollBy(dy: Int)
    /** Fixed-duration variant used by the volume-key page-scroll path so consecutive presses share a
     *  predictable animation length instead of NestedScrollView's velocity-derived default (which
     *  makes rapid presses stutter as each new animation restarts from the current position). */
    fun smoothScrollBy(dy: Int, durationMs: Int)
    fun abortFling()
    fun post(block: () -> Unit)
    /** Defers [block] until after the next layout pass. Use when [scrollTo] is called after an
     *  [applyChapterHeight] in the same message: the NestedScrollView updates [maxScrollY] only on
     *  the next layout, so a bare [post] fires the scroll against the stale [maxScrollY] and clamps
     *  it short — the annotated phrase ends up below the viewport (#1109). */
    fun postAfterLayout(block: () -> Unit)
    fun postOnAnimation(block: () -> Unit)
    fun postDelayed(r: Runnable, delayMs: Long)
    fun removeCallbacks(r: Runnable)
}
