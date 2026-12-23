package com.riffle.app.feature.reader

import com.riffle.core.logging.LogChannel
import com.riffle.core.logging.Logger
import com.riffle.core.logging.NoopLogger
import kotlin.math.abs
import com.riffle.feature.reader.ContinuousPositionTracker
import com.riffle.feature.reader.AnnotationHighlight

/**
 * Owns annotation + search decoration state for continuous mode and applies it to the current
 * sliding-window of loaded chapters.
 *
 * Moved out of [ContinuousReaderView] so:
 *  - state persistence (currentAnnotationsByHref, currentSearchHighlights) is JVM-testable,
 *  - the View no longer holds every decoration path alongside the sliding-window state machine,
 *  - a chapter entering the window (onPageFinished) has a single re-apply entry point:
 *    [onChapterLoaded].
 *
 * Sentence highlight orchestration (Readaloud today, Cadence in future) remains in the
 * pre-existing [ContinuousHighlightRenderer] which owns `prevSentenceHref`; the controller
 * only exposes [highlightInChapter] /
 * [clearHighlightInChapter] because they are part of the [ContinuousHighlightTarget] contract.
 */
internal class ContinuousDecorationController(
    private val port: Port,
) : ContinuousHighlightTarget {

    interface Port {
        fun forEachLoadedWebView(block: (ChapterWebViewLike) -> Unit)
        fun findLoadedWebView(href: String): ChapterWebViewLike?
        fun scrollTo(y: Int)
        fun smoothScrollTo(y: Int)
        fun clearLandingHold()
        fun buildWindow(): List<ContinuousPositionTracker.ChapterSlot>
        val viewportHeightPx: Int
        val currentScrollY: Int
    }

    /** Set by the host ([ContinuousWindowController.logger]) once the reader is wired up.
     *  Emissions land on [LogChannel.ReaderDecoration] (tag `RIFFLE_DECO`) and mirror to
     *  the in-app debug log screen — see docs/agents/domain.md. */
    internal var logger: Logger = NoopLogger

    private var currentAnnotationsByHref: Map<String, List<AnnotationHighlight>> = emptyMap()
    // Per-WebView last-applied mark list. Serves two purposes:
    //   1. `containsKey(wv)` = "this WebView has ever had marks applied" — used to skip a wasted
    //      CLEAR_ANNOTATION_HIGHLIGHTS_JS eval on the cold-open path (chapters load and the
    //      reader's LaunchedEffect fires applyAnnotationHighlights with an empty map before the
    //      annotation Flow has loaded, so there's nothing in the DOM to scrub yet).
    //   2. Content-equality dedup — the reader's LaunchedEffect keys on pageLoadGeneration /
    //      reflowGeneration and re-fires per chapter-load bump; on cold-open with 3 initial-window
    //      chapters that's 3+ identical apply calls per WebView, each a full DOM-rebuilding JS eval.
    //      Skip when the mark list is content-equal to the last one applied to that WebView.
    // Keyed by WebView, NOT href: a tall chapter slices into a primary + sibling slice WebViews that
    // all share one chapterHref (ContinuousWindowController.allLoadedWebViews), each loading the full
    // chapter DOM. A per-href key let the first (primary) slice's apply satisfy the dedup for every
    // sibling, so a highlight whose text lives in a sibling slice's band never got its mark — created
    // in continuous mode it stayed saved-but-invisible (#1428 chapter slicing exposed the pre-existing
    // per-href dedup). A WeakHashMap drops entries when a slice WebView is recycled/destroyed.
    // A transition to "no marks" AFTER an apply MUST still push the clear JS (so the DOM is
    // scrubbed) and remove the entry so the never-applied guard can re-arm.
    private val lastAppliedByWebView = java.util.WeakHashMap<ChapterWebViewLike, List<AnnotationHighlight>>()
    private var currentSearchHighlights: SearchHighlightsState? = null
    private var currentFigureCssRules: List<String> = emptyList()
    private var currentSvgMatches: List<com.riffle.feature.reader.decorations.FigureBorderDecoration.SvgMatch> = emptyList()
    private var currentRasterMarks: List<com.riffle.feature.reader.decorations.FigureBorderDecoration.RasterMark> = emptyList()

    /**
     * Cadence chapter-load hook (issue #403). The reader screen sets this on session bind so
     * every chapter entering the sliding window triggers a fresh DOM tokenisation for Cadence.
     * Null-safe — Cadence is opt-in per book + WebView-gated.
     */
    private var cadenceOnChapterLoaded: ((wv: ChapterWebViewLike) -> Unit)? = null

    /** Called by [EpubReaderScreen] once the Cadence controller is bound to the current book. */
    fun setCadenceOnChapterLoaded(hook: ((wv: ChapterWebViewLike) -> Unit)?) {
        cadenceOnChapterLoaded = hook
    }

    // Once a chapter WebView has received figure-border JS at least once, it may be carrying an
    // applied outline; every subsequent transition to "no rules" must still push the empty CSS to
    // clear it. `applyFigureBordersTo` uses this to distinguish "never applied, safe to skip" from
    // "was applied, need to un-apply".
    private val figureBordersEverAppliedTo = java.util.WeakHashMap<ChapterWebViewLike, Boolean>()

    /** Called by [ContinuousReaderView.onPageFinished] once a chapter's page has loaded so it
     *  re-applies whatever decorations belong to it. */
    fun onChapterLoaded(wv: ChapterWebViewLike, onAnnotationsApplied: () -> Unit = {}) {
        val href = wv.chapterHref
        val annotations = currentAnnotationsByHref[href]
        val count = annotations?.size ?: 0
        logger.d(LogChannel.ReaderDecoration) {
            "onChapterLoaded href='$href' annotationsForHref=$count knownHrefs=${currentAnnotationsByHref.size}"
        }
        if (!annotations.isNullOrEmpty()) {
            wv.evaluateJavascript(ContinuousStyleInjector.applyAnnotationHighlightsJs(annotations)) { _ ->
                logger.d(LogChannel.ReaderDecoration) {
                    "onChapterLoaded apply-complete href='$href' count=$count"
                }
                onAnnotationsApplied()
            }
            // Record so a follow-up applyAnnotationHighlights with the identical mark list from a
            // pageLoadGeneration bump can short-circuit (see the dedup guard in
            // applyAnnotationHighlights). The key's presence also arms the empty-clear skip.
            lastAppliedByWebView[wv] = annotations
        }
        val search = currentSearchHighlights
        if (search != null && search.resultsByHref.containsKey(href)) {
            applySearchTo(wv, search)
        }
        // Cadence tokenises the chapter DOM once per chapter enter — the reader screen's hook
        // runs CadenceDomScript.tokeniseChapterJs and hands the parsed maps back to the VM.
        cadenceOnChapterLoaded?.invoke(wv)
        // Figure borders: a freshly loaded chapter needs the current rule set injected too so
        // annotated figures show their outline the moment they scroll into view.
        applyFigureBordersTo(wv)
    }

    /**
     * Push the given figure-border rules (raster CSS + inline-SVG JS matches, from
     * [com.riffle.feature.reader.decorations.FigureBorderDecoration]) to every loaded chapter
     * WebView, and remember them so chapters entering the sliding window later
     * (via [onChapterLoaded]) automatically pick them up.
     */
    fun applyFigureBorders(
        cssRules: List<String>,
        svgMatches: List<com.riffle.feature.reader.decorations.FigureBorderDecoration.SvgMatch>,
        rasterMarks: List<com.riffle.feature.reader.decorations.FigureBorderDecoration.RasterMark> = emptyList(),
    ) {
        currentFigureCssRules = cssRules
        currentSvgMatches = svgMatches
        currentRasterMarks = rasterMarks
        port.forEachLoadedWebView { applyFigureBordersTo(it) }
    }

    private fun applyFigureBordersTo(wv: ChapterWebViewLike) {
        val nothingToApply =
            currentFigureCssRules.isEmpty() && currentSvgMatches.isEmpty() && currentRasterMarks.isEmpty()
        // First-load fast path: a chapter that has never received figure-border JS AND has no
        // rules to push carries no outline that could go stale, so skipping the eval saves work.
        // But once we've pushed anything to this WebView, every subsequent "no rules" transition
        // MUST still push the empty CSS — otherwise deleting the last figure-enclosing highlight
        // leaves the previously-applied outline on the image forever (the CSS style block from
        // the earlier eval keeps matching).
        if (nothingToApply && figureBordersEverAppliedTo[wv] != true) return
        wv.evaluateJavascript(com.riffle.feature.reader.decorations.figureBorderInjectionJs(), null)
        wv.evaluateJavascript(
            com.riffle.feature.reader.decorations.figureBorderApplyJs(currentFigureCssRules, currentSvgMatches, currentRasterMarks),
            null,
        )
        figureBordersEverAppliedTo[wv] = true
    }

    override fun applyAnnotationHighlights(annotationsByHref: Map<String, List<AnnotationHighlight>>) {
        applyAnnotationHighlights(annotationsByHref, onEachApplied = {})
    }

    /**
     * Bulk-apply persisted annotation highlights to all currently loaded chapters and remember the
     * state so that chapters entering the sliding window later (via [onChapterLoaded]) automatically
     * receive their marks.
     *
     * [onEachApplied] fires once per WebView that received annotation-apply JS (not clear JS), once
     * that JS completes — mirrors the completion callback the View wires to re-fire its pending
     * landing/focus logic ([ContinuousReaderView.onAnnotationHighlightsApplied]).
     */
    fun applyAnnotationHighlights(
        annotationsByHref: Map<String, List<AnnotationHighlight>>,
        onEachApplied: (ChapterWebViewLike) -> Unit,
    ) {
        currentAnnotationsByHref = annotationsByHref
        val loadedHrefs = mutableListOf<String>()
        port.forEachLoadedWebView { loadedHrefs += it.chapterHref }
        logger.d(LogChannel.ReaderDecoration) {
            val perHref = annotationsByHref.entries.joinToString(",") { "${it.key}=${it.value.size}" }
            "applyAnnotationHighlights hrefsWithMarks=${annotationsByHref.size} loadedHrefs=$loadedHrefs perHref=[$perHref]"
        }
        port.forEachLoadedWebView { wv ->
            val href = wv.chapterHref
            if (href.isEmpty()) {
                logger.w(LogChannel.ReaderDecoration) { "applyAnnotationHighlights skip: empty chapterHref on WebView" }
                return@forEachLoadedWebView
            }
            val annotations = annotationsByHref[href]
            if (annotations.isNullOrEmpty()) {
                // Skip the clear-JS eval on the hot cold-open path where this WebView never got any
                // marks applied yet — nothing in the DOM to scrub. `lastAppliedByWebView` key
                // presence tracks "has ever received marks"; any later "all removed" transition
                // still runs the clear and removes the key so this guard re-arms.
                if (wv !in lastAppliedByWebView) {
                    logger.d(LogChannel.ReaderDecoration) { "apply→clear-skipped href='$href' (never applied)" }
                    return@forEachLoadedWebView
                }
                logger.d(LogChannel.ReaderDecoration) { "apply→clear href='$href'" }
                wv.evaluateJavascript(ContinuousStyleInjector.CLEAR_ANNOTATION_HIGHLIGHTS_JS, null)
                lastAppliedByWebView.remove(wv)
            } else {
                // Dedup: LaunchedEffect fires this on every pageLoadGeneration / reflowGeneration
                // bump (3 chapters loading = 3 calls, each with identical marks). Content-equality
                // check on the mark list skips the redundant full-DOM rebuild JS eval — the
                // dominant remaining Main-thread stall on cold-open with a heavily-annotated book.
                if (lastAppliedByWebView[wv] == annotations) {
                    logger.d(LogChannel.ReaderDecoration) { "apply→highlights-skipped href='$href' (identical to last apply, count=${annotations.size})" }
                    return@forEachLoadedWebView
                }
                logger.d(LogChannel.ReaderDecoration) { "apply→highlights href='$href' count=${annotations.size}" }
                wv.evaluateJavascript(ContinuousStyleInjector.applyAnnotationHighlightsJs(annotations)) { _ ->
                    logger.d(LogChannel.ReaderDecoration) { "apply-complete href='$href' count=${annotations.size}" }
                    onEachApplied(wv)
                }
                lastAppliedByWebView[wv] = annotations
            }
        }
    }

    override fun applySearchHighlights(state: SearchHighlightsState?) {
        currentSearchHighlights = state
        if (state == null) {
            port.forEachLoadedWebView { wv ->
                wv.evaluateJavascript(ContinuousStyleInjector.CLEAR_SEARCH_HIGHLIGHTS_JS, null)
            }
            return
        }
        port.forEachLoadedWebView { applySearchTo(it, state) }
    }

    private fun applySearchTo(wv: ChapterWebViewLike, state: SearchHighlightsState) {
        val href = wv.chapterHref
        if (href.isEmpty()) return
        val texts = state.resultsByHref[href] ?: return
        val isActive = href == state.activeHref
        val js = ContinuousStyleInjector.applySearchHighlightsJs(
            inactiveTexts = texts,
            inactiveCssColor = state.inactiveCssColor,
            activeText = if (isActive) state.activeText else null,
            activeProgression = if (isActive) state.activeProgression else -1f,
            activeCssColor = state.activeCssColor,
        )
        // Clear first, then re-apply in callback: Chrome won't reliably find text in a DOM
        // that was just mutated synchronously (see ContinuousStyleInjector.applyAnnotationHighlightsJs).
        wv.evaluateJavascript(ContinuousStyleInjector.CLEAR_SEARCH_HIGHLIGHTS_JS) { _ ->
            wv.evaluateJavascript(js, null)
        }
    }

    override fun highlightInChapter(href: String, fragmentId: String?, text: String, cssColor: String) {
        val wv = port.findLoadedWebView(href) ?: return
        // Prefer id-based paint when the caller supplies a Cadence-style fragment id
        // (`cd-N` — these ARE in the tokenised DOM, chapter-unique). Readaloud's `sN` sidecar
        // ids are NOT in the DOM (Readium strips media-overlay spans — see
        // reference_readaloud_highlight_text_anchored.md), so text-anchored find is the correct
        // path for them. window.find on Cadence texts would land on the FIRST occurrence in
        // the doc — for repeated phrases or heading text that also appears in body, that's a
        // different span from what the resolver picked ("highlight lands mid-screen not at
        // section start" regression).
        val js = if (fragmentId != null && fragmentId.startsWith("cd-")) {
            ContinuousStyleInjector.highlightIdJs(fragmentId, cssColor)
        } else {
            ContinuousStyleInjector.highlightTextJs(text, cssColor)
        }
        wv.evaluateJavascript(js) { _ ->
            // Re-lookup by href rather than reusing wv directly: the window may have shifted
            // between the evaluateJavascript call and this callback.
            scrollToReadaloudHighlight(href)
        }
    }

    override fun clearHighlightInChapter(href: String) {
        val wv = port.findLoadedWebView(href) ?: return
        wv.evaluateJavascript(ContinuousStyleInjector.CLEAR_HIGHLIGHT_JS, null)
    }

    /**
     * Query `_riffle_hl`'s device-px Y, add slot.top, and scroll to place it at `vh/3` — but
     * ONLY when the highlight is outside a safe band around the current viewport.
     *
     * The prior "always recenter to vh/3" behaviour worked for Readaloud (audio is driving; the
     * user expects the highlight to track) but broke Cadence: tapping the toggle mid-page
     * repositioned the reader by ~`vh/3` even though the picked cd-span was already at the top
     * of what the user was looking at (see the "sent to a different location" repro). The safe
     * band keeps auto-follow behaviour when the ticker/narrator advances off-screen while
     * leaving the reader alone when the newly-highlighted span is already comfortably visible.
     */
    private fun scrollToReadaloudHighlight(href: String) {
        val wv = port.findLoadedWebView(href) ?: return
        wv.evaluateJavascript(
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
            // Re-lookup window state fresh — a shift between the two evaluateJavascript calls
            // would have changed slot positions.
            val slot = port.buildWindow().firstOrNull { it.href == href } ?: return@evaluateJavascript
            val vh = port.viewportHeightPx
            val absoluteY = slot.top + elementTop
            val viewportTop = port.currentScrollY
            val viewportBottom = viewportTop + vh
            // Safe band: the highlight is "comfortably visible" when its top sits between vh/6
            // and vh - vh/6 of the viewport. Inside this band we don't touch the scroll so a
            // fresh Cadence Start doesn't jerk the user around; outside it we snap to the
            // vh/3 mark so auto-follow keeps the highlight readable as playback advances.
            val safeTop = viewportTop + vh / 6
            val safeBottom = viewportBottom - vh / 6
            if (absoluteY in safeTop..safeBottom) return@evaluateJavascript
            val targetScrollY = (absoluteY - vh / 3).coerceAtLeast(0)
            if (abs(targetScrollY - port.currentScrollY) > vh / 8) {
                port.clearLandingHold()
                port.smoothScrollTo(targetScrollY)
            }
        }
    }
}
