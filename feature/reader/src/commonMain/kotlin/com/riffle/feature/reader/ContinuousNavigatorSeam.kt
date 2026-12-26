package com.riffle.feature.reader

/** Top offset and height, in device pixels, of one materialised chapter slot in the continuous window. */
data class ContinuousSlotGeometry(val topPx: Int, val heightPx: Int)

/** DOM id of the `<style>` element [continuousSliceCssInjectionJs] owns in each chapter document. */
const val CONTINUOUS_SLICE_CSS_STYLE_ID: String = "riffle-slice-css"

/**
 * JS that injects (or replaces the contents of) a single `<style id="riffle-slice-css">` element
 * carrying [css]. Shared so both hosts inject slice CSS identically.
 */
fun continuousSliceCssInjectionJs(css: String): String =
    "(function(){var id='$CONTINUOUS_SLICE_CSS_STYLE_ID';" +
        "var el=document.getElementById(id);" +
        "if(!el){el=document.createElement('style');el.id=id;" +
        "(document.head||document.documentElement).appendChild(el);}" +
        "el.textContent=\"${css.jsEscaped()}\";})();"

// U+2028/U+2029 are valid JSON but break a JS string literal before ES2019; jsonEscaped leaves them.
private fun String.jsEscaped(): String =
    jsonEscaped().replace("\u2028", "\\u2028").replace("\u2029", "\\u2029")

/**
 * Platform-agnostic seam over the continuous reader's per-chapter WebView/stack operations, so the
 * orchestration decisions lifted to `commonMain` in #1508–#1510 drive both hosts through one
 * contract. Android actual: [com.riffle.app.feature.reader.navigator.AndroidContinuousNavigator];
 * iOS actual: [com.riffle.shared.reader.IosContinuousNavigator]. Chapters are addressed by spine
 * index. This slice is behaviour-neutral — it only defines the seam and routes it onto each host's
 * existing view operations.
 */
interface ContinuousNavigatorSeam {

    val loadedSlotIndices: Set<Int>

    val viewportHeightPx: Int

    val currentScrollY: Int

    /**
     * Extend the contiguous loaded window by materialising chapter [chapterIndex]. Honoured only at
     * a window edge (`min-1`, `max+1`) or into an empty window; any other index is a no-op — the
     * continuous window is always a contiguous range, on both platforms.
     */
    fun appendSlot(chapterIndex: Int)

    /** Shrink the window by recycling chapter [chapterIndex]. Honoured only at a window edge. */
    fun evictSlot(chapterIndex: Int)

    /** Inject slice/layout CSS [css] into chapter [chapterIndex]'s live WebView; no-op when absent. */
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
