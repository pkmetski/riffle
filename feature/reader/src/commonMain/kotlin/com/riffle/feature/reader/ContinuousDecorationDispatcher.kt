package com.riffle.feature.reader

import com.riffle.feature.reader.decorations.FigureBorderDecoration
import com.riffle.feature.reader.decorations.figureBorderApplyJs
import com.riffle.feature.reader.decorations.figureBorderInjectionJs
import kotlin.math.abs

/**
 * Full snapshot of the current search-highlight state for continuous mode.
 *
 * [resultsByHref] maps chapter hrefs to the unique highlighted-text snippets (up to 40 chars each)
 * for all search results in that chapter. All results are displayed with [inactiveCssColor]; the
 * single active result ([activeHref] / [activeText] / [activeProgression]) is additionally
 * distinguished with [activeCssColor].
 */
data class SearchHighlightsState(
    val resultsByHref: Map<String, List<String>>,
    val activeHref: String?,
    val activeText: String?,
    val activeProgression: Float,
    val activeCssColor: String,
    val inactiveCssColor: String,
)

/**
 * One continuous-mode chapter WebView, from the dispatcher's point of view. The host implements it
 * over its real view (Android `ChapterWebViewLike` / a `WKWebView` wrapper on iOS); the dispatcher
 * only ever reads [chapterHref] and issues JS through [evaluateJavascript].
 *
 * [lastAppliedAnnotations] and [figureBordersEverApplied] are the per-WebView decoration memo — the
 * #1497 sibling-slice fix. A tall chapter slices into a primary + sibling slice WebViews that all
 * share one [chapterHref]; keying the dedup on the *target* (not the href) is what makes a mark whose
 * text lives in a sibling slice's band actually render. The memo lives on the target so it is
 * released with the target's WebView — the semantics of the old Android `WeakHashMap`, without a
 * JVM-only type, so iOS (one WebView per chapter) gets the identical per-target dedup.
 */
interface ContinuousDecorationTarget {
    val chapterHref: String
    fun evaluateJavascript(js: String, callback: ((String?) -> Unit)?)
    var lastAppliedAnnotations: List<ContinuousAnnotationInput>?
    var figureBordersEverApplied: Boolean
}

/**
 * Owns annotation + search + figure-border + readaloud/cadence decoration state for continuous mode
 * and dispatches it to the current sliding window of loaded chapter WebViews. Lifted out of the
 * Android-only `ContinuousDecorationController` (epic #1506, slice E4 / #1510) so the dispatch logic
 * — which decoration applies to which slice, the per-WebView dedup (#1497), the readaloud safe-band
 * scroll — is shared; the host [Seam] performs the actual `evaluateJavaScript`.
 *
 * Android drives this from `ContinuousDecorationController`; iOS from `IosContinuousScrollView`.
 * The dispatcher works on [ContinuousAnnotationInput] (primitive-only, Swift-constructible); the
 * Android host converts its `AnnotationHighlight` to it losslessly.
 */
class ContinuousDecorationDispatcher(
    private val seam: Seam,
    private val logDebug: (() -> String) -> Unit = {},
    private val logWarn: (() -> String) -> Unit = {},
) {

    interface Seam {
        fun forEachLoadedTarget(block: (ContinuousDecorationTarget) -> Unit)
        fun findLoadedTarget(href: String): ContinuousDecorationTarget?
        fun smoothScrollTo(y: Int)
        fun clearLandingHold()
        fun buildWindow(): List<ContinuousPositionTracker.ChapterSlot>
        val viewportHeightPx: Int
        val currentScrollY: Int
    }

    private var currentAnnotationsByHref: Map<String, List<ContinuousAnnotationInput>> = emptyMap()
    private var currentSearchHighlights: SearchHighlightsState? = null
    private var currentFigureCssRules: List<String> = emptyList()
    private var currentSvgMatches: List<FigureBorderDecoration.SvgMatch> = emptyList()
    private var currentRasterMarks: List<FigureBorderDecoration.RasterMark> = emptyList()

    private var cadenceOnChapterLoaded: ((target: ContinuousDecorationTarget) -> Unit)? = null

    fun setCadenceOnChapterLoaded(hook: ((target: ContinuousDecorationTarget) -> Unit)?) {
        cadenceOnChapterLoaded = hook
    }

    fun onChapterLoaded(target: ContinuousDecorationTarget, onAnnotationsApplied: () -> Unit = {}) {
        val href = target.chapterHref
        val annotations = currentAnnotationsByHref[href]
        val count = annotations?.size ?: 0
        logDebug { "onChapterLoaded href='$href' annotationsForHref=$count knownHrefs=${currentAnnotationsByHref.size}" }
        if (!annotations.isNullOrEmpty()) {
            target.evaluateJavascript(ContinuousAnnotationJs.applyAnnotationsFromInputs(annotations)) { _ ->
                logDebug { "onChapterLoaded apply-complete href='$href' count=$count" }
                onAnnotationsApplied()
            }
            target.lastAppliedAnnotations = annotations
        }
        val search = currentSearchHighlights
        if (search != null && search.resultsByHref.containsKey(href)) {
            applySearchTo(target, search)
        }
        cadenceOnChapterLoaded?.invoke(target)
        applyFigureBordersTo(target)
    }

    fun applyFigureBorders(
        cssRules: List<String>,
        svgMatches: List<FigureBorderDecoration.SvgMatch>,
        rasterMarks: List<FigureBorderDecoration.RasterMark> = emptyList(),
    ) {
        currentFigureCssRules = cssRules
        currentSvgMatches = svgMatches
        currentRasterMarks = rasterMarks
        seam.forEachLoadedTarget { applyFigureBordersTo(it) }
    }

    private fun applyFigureBordersTo(target: ContinuousDecorationTarget) {
        val nothingToApply =
            currentFigureCssRules.isEmpty() && currentSvgMatches.isEmpty() && currentRasterMarks.isEmpty()
        if (nothingToApply && !target.figureBordersEverApplied) return
        target.evaluateJavascript(figureBorderInjectionJs(), null)
        target.evaluateJavascript(
            figureBorderApplyJs(currentFigureCssRules, currentSvgMatches, currentRasterMarks),
            null,
        )
        target.figureBordersEverApplied = true
    }

    fun applyAnnotationHighlights(
        annotationsByHref: Map<String, List<ContinuousAnnotationInput>>,
        onEachApplied: (ContinuousDecorationTarget) -> Unit = {},
    ) {
        currentAnnotationsByHref = annotationsByHref
        logDebug {
            val loaded = mutableListOf<String>()
            seam.forEachLoadedTarget { loaded += it.chapterHref }
            val perHref = annotationsByHref.entries.joinToString(",") { "${it.key}=${it.value.size}" }
            "applyAnnotationHighlights hrefsWithMarks=${annotationsByHref.size} loadedHrefs=$loaded perHref=[$perHref]"
        }
        seam.forEachLoadedTarget { target ->
            val href = target.chapterHref
            if (href.isEmpty()) {
                logWarn { "applyAnnotationHighlights skip: empty chapterHref on WebView" }
                return@forEachLoadedTarget
            }
            val annotations = annotationsByHref[href]
            if (annotations.isNullOrEmpty()) {
                if (target.lastAppliedAnnotations == null) {
                    logDebug { "apply→clear-skipped href='$href' (never applied)" }
                    return@forEachLoadedTarget
                }
                logDebug { "apply→clear href='$href'" }
                target.evaluateJavascript(ContinuousAnnotationJs.CLEAR_ANNOTATION_HIGHLIGHTS_JS, null)
                target.lastAppliedAnnotations = null
            } else {
                if (target.lastAppliedAnnotations == annotations) {
                    logDebug { "apply→highlights-skipped href='$href' (identical to last apply, count=${annotations.size})" }
                    return@forEachLoadedTarget
                }
                logDebug { "apply→highlights href='$href' count=${annotations.size}" }
                target.evaluateJavascript(ContinuousAnnotationJs.applyAnnotationsFromInputs(annotations)) { _ ->
                    logDebug { "apply-complete href='$href' count=${annotations.size}" }
                    onEachApplied(target)
                }
                target.lastAppliedAnnotations = annotations
            }
        }
    }

    fun applySearchHighlights(state: SearchHighlightsState?) {
        currentSearchHighlights = state
        if (state == null) {
            seam.forEachLoadedTarget { target ->
                target.evaluateJavascript(ContinuousAnnotationJs.CLEAR_SEARCH_HIGHLIGHTS_JS, null)
            }
            return
        }
        seam.forEachLoadedTarget { applySearchTo(it, state) }
    }

    private fun applySearchTo(target: ContinuousDecorationTarget, state: SearchHighlightsState) {
        val href = target.chapterHref
        if (href.isEmpty()) return
        val texts = state.resultsByHref[href] ?: return
        val isActive = href == state.activeHref
        val js = ContinuousAnnotationJs.applySearchHighlightsJs(
            inactiveTexts = texts,
            inactiveCssColor = state.inactiveCssColor,
            activeText = if (isActive) state.activeText else null,
            activeProgression = if (isActive) state.activeProgression else -1f,
            activeCssColor = state.activeCssColor,
        )
        target.evaluateJavascript(ContinuousAnnotationJs.CLEAR_SEARCH_HIGHLIGHTS_JS) { _ ->
            target.evaluateJavascript(js, null)
        }
    }

    fun highlightInChapter(href: String, fragmentId: String?, text: String, cssColor: String) {
        val target = seam.findLoadedTarget(href) ?: return
        val js = if (fragmentId != null && fragmentId.startsWith("cd-")) {
            ContinuousAnnotationJs.highlightIdJs(fragmentId, cssColor)
        } else {
            ContinuousAnnotationJs.highlightTextJs(text, cssColor)
        }
        target.evaluateJavascript(js) { _ ->
            scrollToReadaloudHighlight(href)
        }
    }

    fun clearHighlightInChapter(href: String) {
        val target = seam.findLoadedTarget(href) ?: return
        target.evaluateJavascript(ContinuousAnnotationJs.CLEAR_HIGHLIGHT_JS, null)
    }

    private fun scrollToReadaloudHighlight(href: String) {
        val target = seam.findLoadedTarget(href) ?: return
        target.evaluateJavascript(
            """(function(){
                var el=document.getElementById('_riffle_hl');
                if(!el) return -1;
                var r=el.getBoundingClientRect();
                var y=r.top+(window.pageYOffset||document.documentElement.scrollTop||0);
                return Math.max(0,Math.round(y*(window.devicePixelRatio||1)));
            })()""",
        ) { result ->
            val elementTop = result?.toFloatOrNull()?.toInt() ?: return@evaluateJavascript
            if (elementTop < 0) return@evaluateJavascript
            val slot = seam.buildWindow().firstOrNull { it.href == href } ?: return@evaluateJavascript
            val vh = seam.viewportHeightPx
            val absoluteY = slot.top + elementTop
            val viewportTop = seam.currentScrollY
            val viewportBottom = viewportTop + vh
            val safeTop = viewportTop + vh / 6
            val safeBottom = viewportBottom - vh / 6
            if (absoluteY in safeTop..safeBottom) return@evaluateJavascript
            val targetScrollY = (absoluteY - vh / 3).coerceAtLeast(0)
            if (abs(targetScrollY - seam.currentScrollY) > vh / 8) {
                seam.clearLandingHold()
                seam.smoothScrollTo(targetScrollY)
            }
        }
    }
}
