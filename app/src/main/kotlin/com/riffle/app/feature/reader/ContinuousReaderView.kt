package com.riffle.app.feature.reader

import android.animation.ObjectAnimator
import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.OverScroller
import androidx.compose.runtime.mutableStateOf
import androidx.core.view.doOnNextLayout
import androidx.core.widget.NestedScrollView
import com.riffle.core.domain.FormattingPreferences
import com.riffle.feature.reader.AnnotationHighlight
import com.riffle.feature.reader.ContinuousPositionTracker
import com.riffle.feature.reader.FigureLongPressPayload
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.Publication
import kotlin.math.abs

/**
 * Renders the entire book as a single vertical scroll by stacking a sliding window of chapter
 * WebViews. Scroll owned entirely by this [NestedScrollView].
 *
 * As of issue #390, the sliding-window state machine (topIndex, webViews, measuredHeights,
 * pendingInitialScroll, landing-hold, window shifts, renderer recovery) lives in
 * [ContinuousWindowController]. This View retains the NestedScrollView-specific responsibilities:
 * touch/fling arbitration, requestChildFocus / scrollBy overrides (the selection-jump fix), the
 * fling cap, [computeScroll] (tickling the controller's landing-hold), and hosting the container.
 */
internal class ContinuousReaderView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : NestedScrollView(context, attrs), ContinuousHighlightTarget, ContinuousNavigationView {

    /** Wired from the reader ViewModel; forwards to [ContinuousWindowController.logger] so the
     *  decoration path logs to [com.riffle.core.logging.LogChannel.ReaderDecoration]. */
    internal var logger: com.riffle.core.logging.Logger = com.riffle.core.logging.NoopLogger
        set(value) {
            field = value
            controller.logger = value
        }

    data class ChapterEntry(val link: Link, val url: String)

    private val port = object : ContinuousScrollPort {
        override val viewportHeightPx: Int get() = height
        override val currentScrollY: Int get() = scrollY
        // computeVerticalScrollRange/Extent are @RestrictedApi on NestedScrollView; the equivalent
        // for a NestedScrollView with a single vertical LinearLayout child is (child.height - viewport).
        override val maxScrollY: Int get() =
            ((getChildAt(0)?.height ?: 0) - height).coerceAtLeast(0)
        override fun scrollTo(y: Int) = this@ContinuousReaderView.scrollTo(0, y)
        // Not scrollBy(0, dy): that override is silenced during onLayout/requestChildFocus to block
        // NestedScrollView's own scrollToChild, and the controller's height compensations run from a
        // child's doOnNextLayout — inside this view's layout pass — so they would be swallowed too.
        override fun scrollBy(dy: Int) = this@ContinuousReaderView.scrollTo(0, scrollY + dy)
        override fun smoothScrollTo(y: Int) = this@ContinuousReaderView.smoothScrollTo(0, y)
        override fun smoothScrollBy(dy: Int) = this@ContinuousReaderView.smoothScrollBy(0, dy)
        override fun smoothScrollBy(dy: Int, durationMs: Int) =
            this@ContinuousReaderView.smoothScrollByDirect(dy, durationMs)
        override fun abortFling() = this@ContinuousReaderView.abortFling()
        override fun post(block: () -> Unit) { this@ContinuousReaderView.post(block) }
        override fun postAfterLayout(block: () -> Unit) { this@ContinuousReaderView.doOnNextLayout { block() } }
        override fun postOnAnimation(block: () -> Unit) { this@ContinuousReaderView.postOnAnimation(block) }
        override fun postDelayed(r: Runnable, delayMs: Long) { this@ContinuousReaderView.postDelayed(r, delayMs) }
        override fun removeCallbacks(r: Runnable) { this@ContinuousReaderView.removeCallbacks(r) }
    }

    private val controller = ContinuousWindowController(
        port = port,
        context = context,
        onRawPosition = { href, progression -> onRawPosition?.invoke(href, progression) },
        onViewportFractionMeasured = { href, fraction -> onViewportFractionMeasured?.invoke(href, fraction) },
    )

    /**
     * Continuous reader seam (#1507). Routes the controller's current view operations and this
     * view's scroll primitives through [com.riffle.feature.reader.ContinuousNavigatorSeam] so the
     * orchestration decisions lifted to `commonMain` in #1508–#1510 have a platform-neutral surface
     * to drive. Behaviour-neutral: the controller keeps owning the window; this only exposes it.
     */
    internal val continuousNavigator: com.riffle.feature.reader.ContinuousNavigatorSeam =
        com.riffle.app.feature.reader.navigator.AndroidContinuousNavigator(
            loadedIndices = { controller.loadedChapterIndices },
            viewportHeight = { port.viewportHeightPx },
            scrollY = { port.currentScrollY },
            appendSlotOp = { index -> controller.seamAppendSlot(index) },
            evictSlotOp = { index -> controller.seamEvictSlot(index) },
            injectSliceCssOp = { index, css -> controller.seamInjectSliceCss(index, css) },
            measureChapterHeightOp = { index -> controller.seamMeasuredHeightPx(index) },
            scrollToYOp = { y, smooth -> if (smooth) port.smoothScrollTo(y) else port.scrollTo(y) },
            releasePaintGateOp = { controller.seamReleasePaintGate() },
            slotGeometryOp = { index -> controller.seamSlotGeometry(index) },
        )

    /**
     * Chapters kept behind the viewport before the sliding window shifts forward. Full-book
     * continuous mode uses the controller's memory-capped default (1); the elided (Highlights-
     * mode) reader raises it to 3 so tiny synthetic chapters — often just one highlight tall —
     * don't oscillate between backward and forward shifts (short middle chapter overshoots the
     * midpoint into a chapter 2+ slots away, which under `chaptersBehind=1` immediately re-fires
     * forward after any backward shift). MUST be set before `initialize()` — later changes
     * don't reshape the already-built window.
     */
    var chaptersBehind: Int
        get() = controller.chaptersBehind
        set(value) { controller.chaptersBehind = value }

    /** Whether the text-selection menu should offer "Highlight" (books with annotations UI). */
    var annotationsAvailable: Boolean
        get() = controller.annotationsAvailable
        set(value) { controller.annotationsAvailable = value }

    /** Whether the text-selection menu should offer "Play" (readaloud books only). */
    var readaloudAvailable: Boolean
        get() = controller.readaloudAvailable
        set(value) { controller.readaloudAvailable = value }

    /**
     * Fires on ACTION_DOWN for every touch on the continuous reader surface. Mirrors
     * [ScrollBoundaryNavigationContainer.onUserTouch] for Readium-backed modes so the
     * post-resume restore watcher is disarmed before a manual scroll emits a backward locator.
     */
    var onUserTouch: (() -> Unit)? = null

    /**
     * Called on the main thread with (chapter href, selected text, evalJs) when the user taps
     * "Play". [evalJs] is the WebView's evaluateJavascript so the host can run geometry-based
     * sentence resolution before falling back to text matching.
     */
    var onPlayFromHereSelection: ((href: String, selectedText: String, evalJs: (String, (String?) -> Unit) -> Unit) -> Unit)?
        get() = controller.onPlayFromHereSelection
        set(value) { controller.onPlayFromHereSelection = value }

    /**
     * Set with the VM callback that consumes the source book's computed body font on chapter
     * load (issue #484). Forwarded onto every chapter WebView the controller manages.
     */
    var onBookBodyFont: ((String) -> Unit)?
        get() = controller.onBookBodyFont
        set(value) { controller.onBookBodyFont = value }

    /**
     * Called on the main thread with the raw JSON payload emitted by figure-tap.js when the user
     * taps a figure. The host parses it via [FigureTapMessageParser] and pushes the result into
     * the ViewModel's figureZoom state, causing [FigureZoomOverlay] to open above the reader.
     */
    var onFigureTap: ((payload: String) -> Unit)? = null

    /**
     * Called on the main thread with the already-parsed long-press payload emitted by
     * figure-tap.js's `touchstart` listener, plus the figure's on-screen anchor rect (translated
     * from the payload's CSS-px rect by [ChapterWebViewBinder]). Set by the reader screen to
     * [EpubReaderViewModel.onFigureLongPress].
     */
    var onFigureLongPress: ((payload: FigureLongPressPayload, anchorRect: androidx.compose.ui.unit.IntRect) -> Unit)? = null

    /**
     * Called on the main thread when the last active text-selection action mode ends (either
     * via a menu-item finish() or a tap-outside dismissal). Used by the reader to force-re-apply
     * immersive mode: after ActionMode dismissal the OS leaves the system bars in a "transparent
     * overlay" state — layout stays fullscreen so the [ImmersiveModeState] topInset watcher never
     * fires (inset stays at 0), but the bars are drawn semi-visibly on top of the reader. A forced
     * re-hide restores true immersive.
     */
    var onSelectionEnded: (() -> Unit)? = null

    /** Set by [install]; invoked by the controller with the raw `(href, progression)` on
     *  every scroll-position update. */
    private var onRawPosition: ((href: String, progression: Float) -> Unit)? = null

    /**
     * Set by [install]; invoked by the controller with `(href, viewportFraction)` whenever a
     * chapter's measured height first lands or changes. Feeds `ContinuousPresenter.feedViewportFraction`
     * for the bookmark eps window (issue #399). Emitted from measurement callbacks only —
     * never from scroll.
     */
    private var onViewportFractionMeasured: ((href: String, fraction: Double) -> Unit)? = null

    /** True once [initialize] has been called. Observed by the navigation LaunchedEffect in
     *  EpubReaderScreen to avoid calling [navigateTo] before the window is populated. */
    val isInitialized = mutableStateOf(false)

    /**
     * False from [initialize] until the container is first revealed with content landed at the
     * initial position — i.e. every chapter in the initial window has measured (or the safety-net
     * fallback fired). Observed by [EpubReaderScreen] to overlay a loading spinner during the
     * still-INVISIBLE gap so the user doesn't see a blank reader while WebViews spin up on cold
     * open. Not re-armed on cross-chapter jumps.
     */
    val isFirstLoadComplete = mutableStateOf(false)

    init {
        controller.onFirstLoadComplete = { isFirstLoadComplete.value = true }
        controller.onFirstLoadRestart = { isFirstLoadComplete.value = false }
    }

    /**
     * Wire this view to the coordinator's sinks. Must be called once, from
     * [ContinuousReaderCoordinator.attach], before any chapter is appended/prepended.
     */
    internal fun install(
        navigation: ContinuousNavigationSink,
        links: ContinuousLinkSink,
        annotations: ContinuousAnnotationSink,
        onInternalLink: (href: String) -> Unit,
        onCrossReference: (chapterHref: String, fragmentId: String) -> Unit,
        onRawPosition: (href: String, progression: Float) -> Unit,
        onViewportFractionMeasured: (href: String, fraction: Double) -> Unit = { _, _ -> },
    ) {
        this.onRawPosition = onRawPosition
        this.onViewportFractionMeasured = onViewportFractionMeasured
        val binder = ChapterWebViewBinder(
            navigation = navigation,
            links = links,
            annotations = annotations,
            screenRectOf = ::screenRectFor,
            onRenderGone = { controller.onRendererGone() },
            onInternalLink = onInternalLink,
            onCrossReference = onCrossReference,
            onSelectionActiveChanged = ::onChildSelectionActiveChanged,
            onFigureTap = { payload -> onFigureTap?.invoke(payload) },
            onFigureLongPress = { payload, anchorRect -> onFigureLongPress?.invoke(payload, anchorRect) },
        )
        controller.install(binder)
    }

    /** Screen-space rect of [r] (in [wv]-local device pixels), used by [ChapterWebViewBinder] to
     *  position annotation/highlight popups and mark taps against the actual on-screen location. */
    private fun screenRectFor(wv: ChapterWebViewLike, r: android.graphics.Rect): android.graphics.Rect {
        val loc = IntArray(2)
        (wv as android.view.View).getLocationOnScreen(loc)
        return android.graphics.Rect(loc[0] + r.left, loc[1] + r.top, loc[0] + r.right, loc[1] + r.bottom)
    }

    init {
        addView(controller.container, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        setOnScrollChangeListener { _, _, scrollY, _, _ ->
            controller.handleScrollChange(scrollY)
        }
    }

    /**
     * Framework memory-pressure listener. Registered on attach and forwarded to
     * [ContinuousWindowController.onTrimMemory] so the controller can drop its recycled-WebView
     * pool and blank off-screen chapters before the system kills the app. Registering here (not
     * app-wide) keeps the listener scoped to the reader's lifetime — no leak if the reader is
     * destroyed. Package-private so the RiffleApplication can log a matching app-wide event.
     */
    private val trimCallback = object : android.content.ComponentCallbacks2 {
        override fun onTrimMemory(level: Int) = controller.onTrimMemory(level)
        override fun onConfigurationChanged(newConfig: android.content.res.Configuration) = Unit
        // `onLowMemory` is deprecated at the interface level (Android 15+ never invokes it — it
        // routes through `onTrimMemory` instead). We keep the override so older platforms still
        // get the memory-pressure signal into our controller, mapped to the strongest level the
        // interface exposes. Both the override and the constant reference are legacy-only.
        @Deprecated("ComponentCallbacks.onLowMemory is deprecated; kept for pre-Android-15 delivery.")
        @Suppress("DEPRECATION")
        override fun onLowMemory() =
            controller.onTrimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        context.applicationContext.registerComponentCallbacks(trimCallback)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        context.applicationContext.unregisterComponentCallbacks(trimCallback)
        controller.onDetach()
    }

    /**
     * Number of child [ChapterWebView]s currently showing a text-selection action mode. The reader
     * suppresses both its early intercept and its disallow-intercept override while this is > 0.
     * Counter (not a flag) so two simultaneous selections — possible during a window-shift recycle
     * race — can't underflow the state.
     */
    private var selectionActiveCount = 0

    /**
     * Called on the main thread with the current selection-active state whenever it transitions
     * (i.e. on every 0↔1 boundary of [selectionActiveCount]). Distinct from [onSelectionEnded],
     * which only fires on the falling edge — the reader uses this to also pause Auto-Scroll /
     * Cadence the moment a selection begins.
     */
    var onSelectionActiveChanged: ((Boolean) -> Unit)? = null

    private fun onChildSelectionActiveChanged(active: Boolean) {
        val wasActive = selectionActiveCount > 0
        if (active) {
            selectionActiveCount++
        } else if (selectionActiveCount > 0) {
            selectionActiveCount--
            if (selectionActiveCount == 0) onSelectionEnded?.invoke()
        }
        val nowActive = selectionActiveCount > 0
        if (nowActive != wasActive) onSelectionActiveChanged?.invoke(nowActive)
    }

    /** Test seam: drives the same counter the production [ChapterWebView] callback does, without
     *  needing to spin up a real WebView selection. */
    @androidx.annotation.VisibleForTesting
    internal fun onSelectionActiveForTest(active: Boolean) = onChildSelectionActiveChanged(active)

    /** The controller-facing scroll port, so tests can issue a compensation scroll mid-layout. */
    @androidx.annotation.VisibleForTesting
    internal val scrollPortForTest: ContinuousScrollPort get() = port

    /** Test seam for the one-shot backward gesture consumed by a window prepend. */
    @androidx.annotation.VisibleForTesting
    internal val hasPendingBackwardNavigationIntent: Boolean
        get() = controller.hasPendingBackwardNavigationIntent

    /** Test seam for the "stuck title page" regression guard. See
     *  [ContinuousWindowController.isReapplyLandingSuperseded]. */
    @androidx.annotation.VisibleForTesting
    internal val isReapplyLandingSuperseded: Boolean
        get() = controller.isReapplyLandingSuperseded

    /** Test seam — see [ContinuousWindowController.isBoundaryDetentArmed]. */
    @androidx.annotation.VisibleForTesting
    internal val isBoundaryDetentArmed: Boolean
        get() = controller.isBoundaryDetentArmed

    /**
     * Test seam — see [ContinuousWindowController.firstRevealGatedOnPaint].
     * The assertion that would fail if the fix is reverted: `firstRevealGatedOnPaint` stays false
     * because the reveal uses `postOnAnimation` (immediate) instead of a deliberate delay.
     */
    @androidx.annotation.VisibleForTesting
    internal val firstRevealGatedOnPaint: Boolean
        get() = controller.firstRevealGatedOnPaint

    /**
     * Test entry point — see [ContinuousWindowController.openWindowAtNonSmoothForTest].
     */
    @androidx.annotation.VisibleForTesting
    internal fun openWindowAtNonSmoothForTest(href: String, progression: Float) =
        controller.openWindowAtNonSmoothForTest(href, progression)

    /**
     * Decline to be a nested-scrolling parent for child [ChapterWebView]s. See historical comment
     * in git — Chromium WebView's dispatchNestedPreScroll would otherwise scroll our viewport to
     * keep the active selection visible, jumping the page mid-highlight.
     */
    override fun onStartNestedScroll(child: android.view.View, target: android.view.View, axes: Int): Boolean = false

    /** Type-aware nested-scroll override; refuse the non-touch path too. */
    override fun onStartNestedScroll(child: android.view.View, target: android.view.View, axes: Int, type: Int): Boolean = false

    /**
     * Suppress NestedScrollView's "scroll the focused child into view" triggered by a long-press
     * selection. Two paths lead to the scroll:
     *
     * (a) Synchronous: when [NestedScrollView]'s mIsLayoutDirty is false, requestChildFocus calls
     *     scrollToChild → scrollBy immediately. We block this by short-circuiting [scrollBy] while
     *     [suppressScrollByDepth] > 0.
     *
     * (b) Deferred: when mIsLayoutDirty is true (old Chromium / Chrome 55 on the API-25 emulator
     *     calls requestFocus during a layout invalidation), NestedScrollView queues the scroll in
     *     mChildToScrollTo and fires it from its onLayout. We cover that path in [onLayout] by
     *     holding [suppressScrollByDepth] > 0 across the entire super.onLayout call.
     *
     * A depth counter (not a boolean) is required for correctness: if Chrome 55 calls
     * requestFocus from inside a WebView.onLayout that fires during our super.onLayout, the nested
     * requestChildFocus call must not decrement the counter below the onLayout guard's level.
     */
    private var suppressScrollByDepth = 0

    override fun requestChildFocus(child: android.view.View?, focused: android.view.View?) {
        suppressScrollByDepth++
        try {
            super.requestChildFocus(child, focused)
        } finally {
            suppressScrollByDepth--
        }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        suppressScrollByDepth++
        try {
            super.onLayout(changed, l, t, r, b)
        } finally {
            suppressScrollByDepth--
        }
    }

    override fun scrollBy(x: Int, y: Int) {
        if (suppressScrollByDepth > 0) return
        super.scrollBy(x, y)
    }

    override fun computeScroll() {
        super.computeScroll()
        controller.tickLandingHold()
    }

    /**
     * Learn the GPU's maximum renderable height from the first hardware draw. A WebView taller
     * than this renders only its first rows (see [ContinuousPositionTracker.chapterWebViewHeight]);
     * the controller caps every chapter WebView below it.
     */
    override fun dispatchDraw(canvas: android.graphics.Canvas) {
        if (canvas.isHardwareAccelerated) {
            // A WebView at exactly maximumBitmapHeight draws solid white — keep a margin below the GPU max (ContinuousPositionTracker.safeSliceCapPx).
            controller.maxRenderableHeightPx =
                ContinuousPositionTracker.safeSliceCapPx(canvas.maximumBitmapHeight)
        }
        super.dispatchDraw(canvas)
    }

    /** The GPU raster cap every chapter WebView (slice) is kept at or below. For harness assertions. */
    internal val maxRenderableHeightPxForTest: Int get() = controller.maxRenderableHeightPx

    /**
     * Block all scroll-into-view requests bubbling up from a child [ChapterWebView]. WebView passes
     * its whole-chapter-tall content rect when tracking a selection; NestedScrollView's default
     * would fling us there. Continuous mode owns scroll positioning entirely.
     */
    override fun requestChildRectangleOnScreen(
        child: android.view.View,
        rectangle: android.graphics.Rect,
        immediate: Boolean,
    ): Boolean = false

    // ChapterWebViews detect vertical motion and call requestDisallowInterceptTouchEvent(true).
    // We are the scroll owner during normal reading — never yield the right to intercept, EXCEPT
    // while a child WebView is in text-selection action mode, when the WebView's own selection-
    // handle drag logic must keep ownership of vertical movement.
    override fun requestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
        if (disallowIntercept && selectionActiveCount == 0) return
        super.requestDisallowInterceptTouchEvent(disallowIntercept)
    }

    // Intercept vertical movement past half the system touch slop (default is full slop — leaves
    // the WebView owning touch long enough to read as scroll resistance). Suppressed entirely
    // while a text-selection action mode is active.
    private var interceptDownY = 0f
    private var interceptLastY = 0f
    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (selectionActiveCount > 0) return false
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                interceptDownY = ev.y
                interceptLastY = ev.y
                controller.onTouchDown()
            }
            MotionEvent.ACTION_MOVE -> {
                controller.onTouchMove(ev.y - interceptLastY)
                interceptLastY = ev.y
                if (abs(ev.y - interceptDownY) > touchSlop / 2f) return true
            }
        }
        return super.onInterceptTouchEvent(ev)
    }

    // UP/CANCEL are routed through dispatchTouchEvent, not onInterceptTouchEvent: once this view
    // intercepts a drag, subsequent events bypass interception entirely, so the gesture's end
    // would never reach the controller and a latched backward intent would outlive the gesture.
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> onUserTouch?.invoke()
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> controller.onTouchUp()
        }
        return super.dispatchTouchEvent(ev)
    }

    private val touchSlop = android.view.ViewConfiguration.get(context).scaledTouchSlop

    /**
     * Cap fling velocity. A very fast fling demands new raster tiles faster than the WebView
     * renderer's shared tile-memory budget can satisfy across the stacked chapter WebViews.
     */
    private val maxFlingVelocity =
        (android.view.ViewConfiguration.get(context).scaledMaximumFlingVelocity * 0.60f).toInt()

    // Every gesture/fling scroll funnels through overScrollByCompat → onOverScrolled. While a
    // backward prepend is still an unmeasured blank placeholder, clamp the scroll to the
    // placeholder's bottom edge (the chapter boundary): pixels dragged through the blank resolve
    // to never-seen content once the real height lands — an abrupt teleport deep into the
    // previous chapter. The controller's compensating scrollBys only ever move BELOW the floor,
    // so they pass unclamped, and the floor lifts the moment the chapter measures.
    override fun onOverScrolled(scrollX: Int, scrollY: Int, clampedX: Boolean, clampedY: Boolean) {
        val floor = controller.backwardPrependScrollFloorY
        if (floor > 0 && scrollY < floor) {
            super.onOverScrolled(scrollX, floor, clampedX, true)
        } else {
            super.onOverScrolled(scrollX, scrollY, clampedX, clampedY)
        }
    }

    override fun fling(velocityY: Int) {
        // Swallow the release-velocity fling of a gesture that already triggered a backward
        // prepend. The gesture spent itself against the scrollY=0 clamp; NestedScrollView would
        // still start a fling from the release velocity at ACTION_UP, and because computeScroll
        // applies scroller deltas it composes with the prepend's scroll compensation — carrying
        // the reader thousands of px past the boundary into the freshly revealed chapter. See
        // the ShiftBackward branch in [ContinuousWindowController.maybeShift].
        if (controller.suppressGestureFling) return
        // A backward fling is capped at one page past the chapter boundary above its starting
        // chapter (behind-buffer chapters included — the prepend floor never sees those). The
        // floor is enforced by onOverScrolled while this fling animates.
        if (velocityY < 0) controller.armBackwardFlingFloor()
        super.fling(velocityY.coerceIn(-maxFlingVelocity, maxFlingVelocity))
    }

    /**
     * Initialize the view at [initialHref] + [initialProgression]. Call once after attaching to
     * the window.
     */
    fun initialize(
        chapters: List<ChapterEntry>,
        prefs: FormattingPreferences,
        initialHref: String,
        initialProgression: Float,
        publication: Publication,
        alignToTop: Boolean = true,
        focusAnnotationId: String? = null,
    ) {
        controller.initialize(
            chapters = chapters,
            prefs = prefs,
            initialHref = initialHref,
            initialProgression = initialProgression,
            publication = publication,
            alignToTop = alignToTop,
            focusAnnotationId = focusAnnotationId,
        )
        isInitialized.value = true
    }

    override fun updatePreferences(prefs: FormattingPreferences) = controller.updatePreferences(prefs)

    override fun navigateTo(href: String, progression: Float, alignToTop: Boolean, skipIfUserAlreadyInteracted: Boolean) =
        controller.navigateTo(href, progression, alignToTop, skipIfUserAlreadyInteracted)

    override fun navigateTo(href: String, progression: Float, alignToTop: Boolean, focusAnnotationId: String?, imageSrc: String?) =
        controller.navigateTo(href, progression, alignToTop, focusAnnotationId, imageSrc)

    override fun isTargetInWindow(href: String): Boolean = controller.isTargetInWindow(href)

    fun measuredHeightForHref(href: String): Int? = controller.measuredHeightForHref(href)
    fun getServedHtmlBytesForHref(href: String): ByteArray? = controller.getServedHtmlBytesForHref(href)
    fun setColdOpenEntry(href: String, bytes: ByteArray) = controller.setColdOpenEntry(href, bytes)
    fun setColdOpenSliceOffsets(offsetsPx: List<Int>, paths: List<String>, widthPx: Int) =
        controller.setColdOpenSliceOffsets(offsetsPx, paths, widthPx)
    fun sliceOffsetsForHref(href: String): Triple<List<Int>, List<String>, Int>? =
        controller.sliceOffsetsForHref(href)

    /**
     * Resolve the parent-viewport Y (in scrollY-space) of anchor [fragmentId] within [chapterHref].
     * See [ContinuousWindowController.anchorAbsoluteY]. Used to make an in-view same-document
     * cross-reference tap a no-op.
     */
    internal fun anchorAbsoluteY(chapterHref: String, fragmentId: String, callback: (Int?) -> Unit) =
        controller.anchorAbsoluteY(chapterHref, fragmentId, callback)

    /**
     * Resolve Cadence's start-span id inside [chapterHref] using the reader's current viewport
     * projected into that chapter's DOM. See [ContinuousWindowController.cadenceStartSpanId] for
     * the section-heading logic; the reader screen calls this instead of
     * [com.riffle.app.feature.reader.renderer.RendererBridge.cadenceStartSpanId] when running in
     * continuous mode, because the Readium fragment is parked at height=0 and holds no DOM.
     */
    internal fun cadenceStartSpanId(chapterHref: String, callback: (String?) -> Unit) =
        controller.cadenceStartSpanId(chapterHref, callback)

    /**
     * Install a per-chapter Cadence hook — delegates to
     * [ContinuousWindowController.setCadenceOnChapterLoaded]. The reader screen calls this once
     * the Cadence session is bound so every loaded chapter triggers a DOM tokenisation via
     * [com.riffle.app.feature.reader.cadence.CadenceDomScript.tokeniseChapterJs]. Null clears.
     */
    fun setCadenceOnChapterLoaded(hook: ((wv: ChapterWebViewLike) -> Unit)?) {
        controller.setCadenceOnChapterLoaded(hook)
    }


    override fun scrollByPage(forward: Boolean) = controller.scrollByPage(forward)

    override fun applyHighlightDomPatch(
        patch: com.riffle.feature.reader.highlights.HighlightsDomPatch,
    ) = controller.applyHighlightDomPatch(patch)

    override fun highlightInChapter(href: String, fragmentId: String?, text: String, cssColor: String) =
        controller.highlightInChapter(href, fragmentId, text, cssColor)

    override fun clearHighlightInChapter(href: String) = controller.clearHighlightInChapter(href)

    override fun applySearchHighlights(state: SearchHighlightsState?) =
        controller.applySearchHighlights(state)

    override fun applyAnnotationHighlights(annotationsByHref: Map<String, List<AnnotationHighlight>>) =
        controller.applyAnnotationHighlights(annotationsByHref)

    /**
     * Push the current figure-border rules to every loaded chapter WebView. Mirrors the
     * paginated path in [com.riffle.app.feature.reader.renderer.DefaultRendererBridge.applyFigureBorders]
     * — same CSS + SVG-matching JS, applied per chapter. State is remembered so chapters entering
     * the sliding window later (via [ContinuousDecorationController.onChapterLoaded]) re-apply.
     */
    fun applyFigureBorders(
        cssRules: List<String>,
        svgMatches: List<com.riffle.feature.reader.decorations.FigureBorderDecoration.SvgMatch>,
        rasterMarks: List<com.riffle.feature.reader.decorations.FigureBorderDecoration.RasterMark> = emptyList(),
    ) = controller.applyFigureBorders(cssRules, svgMatches, rasterMarks)

    /**
     * Abort any in-progress fling animation so that the OverScroller stops updating scrollY.
     *
     * [NestedScrollView] does not expose a public abort-fling API, so we reach the mScroller field
     * via reflection. The field name is stable across all AOSP/AndroidX versions.
     */
    private fun abortFling() {
        try {
            val f = NestedScrollView::class.java.getDeclaredField("mScroller")
            f.isAccessible = true
            (f.get(this) as? OverScroller)?.abortAnimation()
        } catch (_: Exception) {}
    }

    /**
     * Animated scroll by [dy] physical pixels over [durationMs] milliseconds, bypassing
     * [NestedScrollView]'s 250 ms ANIMATED_SCROLL_GAP check. That check coalesces rapid
     * programmatic scroll calls into an instant [scrollBy], but volume-key presses repeat every
     * ~50 ms — well inside the gap — so every press after the first would teleport instead of
     * animating, making the duration constant irrelevant.
     *
     * Driving [mScroller] directly looks simpler but breaks: [NestedScrollView.computeScroll]
     * computes each frame's delta as `mScroller.getCurrY() - mLastScrollerY`, and
     * `mLastScrollerY` is only initialized by the private `runAnimatedScroll()` that we'd also
     * have to replicate via reflection. Skipping it leaves a stale `mLastScrollerY` so the first
     * frame jumps the full distance at once, causing the flicker.
     *
     * [ObjectAnimator] on `scrollY` sidesteps all of this: it drives [View.setScrollY] each
     * frame, which goes through [NestedScrollView.scrollTo] (clamping, `onScrollChanged`) without
     * touching the scroller state at all. The ongoing OverScroller fling (if any) is aborted first
     * so the two don't compete.
     */
    private var pageScrollAnimator: ObjectAnimator? = null

    private fun smoothScrollByDirect(dy: Int, durationMs: Int) {
        abortFling()
        val maxScroll = ((getChildAt(0)?.height ?: 0) - height).coerceAtLeast(0)
        val targetY = (scrollY + dy).coerceIn(0, maxScroll)
        if (targetY == scrollY) { pageScrollAnimator?.cancel(); return }
        pageScrollAnimator?.cancel()
        pageScrollAnimator = ObjectAnimator.ofInt(this, "scrollY", scrollY, targetY).apply {
            duration = durationMs.toLong()
            interpolator = AccelerateDecelerateInterpolator()
            start()
        }
    }
}
