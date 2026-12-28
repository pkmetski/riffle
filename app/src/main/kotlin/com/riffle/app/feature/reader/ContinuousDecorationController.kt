package com.riffle.app.feature.reader

import com.riffle.core.logging.LogChannel
import com.riffle.core.logging.Logger
import com.riffle.core.logging.NoopLogger
import com.riffle.core.models.EmphasisStyle
import com.riffle.feature.reader.AnnotationHighlight
import com.riffle.feature.reader.ContinuousAnnotationInput
import com.riffle.feature.reader.ContinuousDecorationDispatcher
import com.riffle.feature.reader.ContinuousDecorationTarget
import com.riffle.feature.reader.ContinuousPositionTracker
import com.riffle.feature.reader.SearchHighlightsState
import com.riffle.feature.reader.decorations.FigureBorderDecoration

/**
 * Android host adapter for the shared [ContinuousDecorationDispatcher] (epic #1506 / #1510).
 *
 * The dispatch logic — which decoration applies to which slice, the per-WebView dedup (#1497), the
 * readaloud safe-band scroll — now lives in `feature:reader` commonMain so iOS runs the identical
 * code. This adapter only bridges the Android types to the shared seam: it maps [Port] to
 * [ContinuousDecorationDispatcher.Seam], routes the per-WebView decoration memo through
 * [ChapterWebViewLike] (which implements [ContinuousDecorationTarget]), and converts the VM's
 * [AnnotationHighlight]s to the primitive-only [ContinuousAnnotationInput] the dispatcher consumes.
 *
 * Sentence highlight orchestration (Readaloud, Cadence) remains in [ContinuousHighlightRenderer];
 * this adapter exposes [highlightInChapter] / [clearHighlightInChapter] because they are part of the
 * [ContinuousHighlightTarget] contract.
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

    private val seam = object : ContinuousDecorationDispatcher.Seam {
        override fun forEachLoadedTarget(block: (ContinuousDecorationTarget) -> Unit) =
            port.forEachLoadedWebView { block(it) }
        override fun findLoadedTarget(href: String): ContinuousDecorationTarget? = port.findLoadedWebView(href)
        override fun smoothScrollTo(y: Int) = port.smoothScrollTo(y)
        override fun clearLandingHold() = port.clearLandingHold()
        override fun buildWindow(): List<ContinuousPositionTracker.ChapterSlot> = port.buildWindow()
        override val viewportHeightPx: Int get() = port.viewportHeightPx
        override val currentScrollY: Int get() = port.currentScrollY
    }

    private val dispatcher = ContinuousDecorationDispatcher(
        seam = seam,
        logDebug = { block -> logger.d(LogChannel.ReaderDecoration, msg = block) },
        logWarn = { block -> logger.w(LogChannel.ReaderDecoration, msg = block) },
    )

    fun setCadenceOnChapterLoaded(hook: ((wv: ChapterWebViewLike) -> Unit)?) {
        dispatcher.setCadenceOnChapterLoaded(
            if (hook == null) null else { target -> hook(target as ChapterWebViewLike) },
        )
    }

    fun onChapterLoaded(wv: ChapterWebViewLike, onAnnotationsApplied: () -> Unit = {}) =
        dispatcher.onChapterLoaded(wv, onAnnotationsApplied)

    fun applyFigureBorders(
        cssRules: List<String>,
        svgMatches: List<FigureBorderDecoration.SvgMatch>,
        rasterMarks: List<FigureBorderDecoration.RasterMark> = emptyList(),
    ) = dispatcher.applyFigureBorders(cssRules, svgMatches, rasterMarks)

    override fun applyAnnotationHighlights(annotationsByHref: Map<String, List<AnnotationHighlight>>) =
        applyAnnotationHighlights(annotationsByHref, onEachApplied = {})

    fun applyAnnotationHighlights(
        annotationsByHref: Map<String, List<AnnotationHighlight>>,
        onEachApplied: (ChapterWebViewLike) -> Unit,
    ) = dispatcher.applyAnnotationHighlights(
        annotationsByHref.mapValues { (_, marks) -> marks.map { it.toInput() } },
        onEachApplied = { target -> onEachApplied(target as ChapterWebViewLike) },
    )

    override fun applySearchHighlights(state: SearchHighlightsState?) = dispatcher.applySearchHighlights(state)

    override fun highlightInChapter(href: String, fragmentId: String?, text: String, cssColor: String) =
        dispatcher.highlightInChapter(href, fragmentId, text, cssColor)

    override fun clearHighlightInChapter(href: String) = dispatcher.clearHighlightInChapter(href)
}

private fun AnnotationHighlight.toInput(): ContinuousAnnotationInput = ContinuousAnnotationInput(
    id = id,
    text = text,
    cssColor = cssColor,
    hasNote = hasNote,
    before = before,
    after = after,
    suppressMarkClick = suppressMarkClick,
    emphasisTokens = EmphasisStyle.encode(emphasisStyles) ?: "",
)
