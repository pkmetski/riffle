package com.riffle.feature.reader

/** Top offset and height, in device pixels, of one materialised chapter slot in the continuous window. */
data class ContinuousSlotGeometry(val topPx: Int, val heightPx: Int)

/** DOM id of the `<style>` element [continuousSliceCssInjectionJs] owns in each chapter document. */
const val CONTINUOUS_SLICE_CSS_STYLE_ID: String = "riffle-slice-css"

/**
 * JS that injects (or replaces the contents of) a single `<style id="riffle-slice-css">` element
 * carrying [css] into the current chapter document. Shared so both hosts inject slice/layout CSS
 * identically — the Android ([com.riffle.app.feature.reader.navigator.AndroidContinuousNavigator])
 * and iOS ([com.riffle.shared.reader.IosContinuousNavigator]) actuals both evaluate this against
 * their chapter WebView.
 */
fun continuousSliceCssInjectionJs(css: String): String =
    "(function(){var id='$CONTINUOUS_SLICE_CSS_STYLE_ID';" +
        "var el=document.getElementById(id);" +
        "if(!el){el=document.createElement('style');el.id=id;" +
        "(document.head||document.documentElement).appendChild(el);}" +
        "el.textContent=\"${css.jsonEscaped()}\";})();"

/**
 * Platform-agnostic seam over the continuous reader's per-chapter WebView/stack operations.
 *
 * It extends the [EpubNavigatorInterface] (#1490) pattern to the continuous host so the
 * orchestration decisions lifted to `commonMain` in #1508–#1510 (window/eviction, anchor/boundary/
 * landing, decoration dispatch) can drive the host-owned view through one contract. The Android
 * actual ([com.riffle.app.feature.reader.navigator.AndroidContinuousNavigator]) delegates to
 * `ContinuousWindowController`; the iOS actual
 * ([com.riffle.shared.reader.IosContinuousNavigator]) delegates to `IosContinuousScrollView`.
 *
 * Chapters are addressed by their spine index — the currency both hosts already key their slot maps
 * by. This slice is behaviour-neutral: it defines the seam and routes it onto the existing view
 * operations; no decision logic lives here.
 */
interface ContinuousNavigatorSeam {

    /** Spine indices that currently have a materialised WebView slot. */
    val loadedSlotIndices: Set<Int>

    /** Height of the scroll viewport, in device pixels. */
    val viewportHeightPx: Int

    /** Current absolute scroll offset of the continuous container, in device pixels. */
    val currentScrollY: Int

    /** Materialise a loading WebView slot for chapter [chapterIndex]. No-op when already present. */
    fun appendSlot(chapterIndex: Int)

    /** Drop and recycle chapter [chapterIndex]'s WebView slot. No-op when absent. */
    fun evictSlot(chapterIndex: Int)

    /** Inject slice/layout CSS [css] into chapter [chapterIndex]'s live WebView. No-op when absent. */
    fun injectSliceCss(chapterIndex: Int, css: String)

    /** Measured content height (device px) of chapter [chapterIndex], or null before it has measured. */
    fun measureChapterHeightPx(chapterIndex: Int): Int?

    /** Scroll the container to absolute [y] (device px); [smooth] animates instead of jumping. */
    fun scrollToY(y: Int, smooth: Boolean)

    /** Release the first-reveal paint gate so the container becomes visible. Idempotent. */
    fun releasePaintGate()

    /** Geometry of chapter [chapterIndex]'s slot, or null when it is not materialised. */
    fun slotGeometry(chapterIndex: Int): ContinuousSlotGeometry?
}
