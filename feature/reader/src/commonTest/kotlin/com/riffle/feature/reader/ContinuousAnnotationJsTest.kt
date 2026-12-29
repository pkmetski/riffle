package com.riffle.feature.reader

import com.riffle.core.models.EmphasisStyle
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ContinuousAnnotationJsTest {

    @Test
    fun clearAnnotationHighlightsJsRemovesAnnotationMarks() {
        val js = ContinuousAnnotationJs.CLEAR_ANNOTATION_HIGHLIGHTS_JS
        assertContains(js, "data-riffle-ann")
        assertContains(js, "data-riffle-note-glyph")
    }

    @Test
    fun clearSearchHighlightsJsRemovesSearchMarks() {
        val js = ContinuousAnnotationJs.CLEAR_SEARCH_HIGHLIGHTS_JS
        assertContains(js, "data-riffle-si")
        assertContains(js, "data-riffle-sa")
    }

    @Test
    fun clearHighlightJsTargetsReadaloudMark() {
        val js = ContinuousAnnotationJs.CLEAR_HIGHLIGHT_JS
        assertContains(js, "_riffle_hl")
    }

    @Test
    fun applyAnnotationHighlightsJsEmptyListProducesClearJs() {
        // Android is the source of truth (epic #1506 / #1510): an empty list builds the apply JS
        // with an empty `([])` anns array. The diff-cleanup pass still strips every stale
        // [data-riffle-ann] mark and note glyph, so an empty apply clears exactly like
        // CLEAR_ANNOTATION_HIGHLIGHTS_JS — functionally equivalent to the old short-circuit.
        val js = ContinuousAnnotationJs.applyAnnotationHighlightsJs(emptyList())
        assertContains(js, "([])")
        assertContains(js, "data-riffle-ann")
    }

    @Test
    fun applyAnnotationHighlightsJsSingleAnnotation() {
        val ann = AnnotationHighlight(
            id = "ann-1",
            text = "quick brown fox",
            cssColor = "rgba(255,235,59,0.45)",
            hasNote = false,
            before = "The ",
            after = " jumps",
        )
        val js = ContinuousAnnotationJs.applyAnnotationHighlightsJs(listOf(ann))
        assertContains(js, "ann-1")
        assertContains(js, "quick brown fox")
        assertContains(js, "rgba(255,235,59,0.45)")
        assertContains(js, "data-riffle-ann")
    }

    @Test
    fun applyAnnotationHighlightsJsWithNote() {
        val ann = AnnotationHighlight(
            id = "ann-note",
            text = "lazy dog",
            cssColor = "rgba(33,150,243,0.45)",
            hasNote = true,
        )
        val js = ContinuousAnnotationJs.applyAnnotationHighlightsJs(listOf(ann))
        assertContains(js, "data-riffle-note-glyph")
    }

    @Test
    fun applyAnnotationHighlightsJsWithEmphasis() {
        val ann = AnnotationHighlight(
            id = "ann-em",
            text = "bold italic",
            cssColor = "rgba(255,0,0,0.4)",
            emphasisStyles = setOf(EmphasisStyle.BOLD, EmphasisStyle.ITALIC),
        )
        val js = ContinuousAnnotationJs.applyAnnotationHighlightsJs(listOf(ann))
        assertContains(js, "bold")
        assertContains(js, "italic")
    }

    @Test
    fun applyAnnotationHighlightsJsSuppressMarkClickEmitsSuppressFlag() {
        val ann = AnnotationHighlight(
            id = "ann-sup",
            text = "some text",
            cssColor = "rgba(100,100,100,0.4)",
            suppressMarkClick = true,
        )
        val js = ContinuousAnnotationJs.applyAnnotationHighlightsJs(listOf(ann))
        assertContains(js, "s:1")
        assertFalse(js.contains("s:0"))
    }

    @Test
    fun applyAnnotationHighlightsJsForcesRasterNudgeOnInsertedMarks() {
        // #1537: on a freshly-materialized continuous slice WebView, a newly-injected <mark> can
        // fail to paint until a later scroll re-rasters the slice. The apply JS must force a
        // raster/layer invalidation on the marks it inserts (rAF-gated will-change toggle) so the
        // highlight appears without waiting for a scroll-recycle. Reverting the nudge drops both
        // `insertedMarks` and the `willChange` toggle — this assertion flips red.
        val ann = AnnotationHighlight(
            id = "ann-raster",
            text = "deep in a tall chapter",
            cssColor = "rgba(255,235,59,0.45)",
        )
        val js = ContinuousAnnotationJs.applyAnnotationHighlightsJs(listOf(ann))
        assertContains(js, "insertedMarks")
        assertContains(js, "willChange")
        assertContains(js, "requestAnimationFrame")
    }

    @Test
    fun applyAnnotationHighlightsJsGatesRasterNudgeOnInsertedMarkCount() {
        // The raster nudge must be gated on the number of marks actually inserted, so a clear/no-op
        // apply never schedules a layer toggle (which would churn the compositor for nothing). Pin
        // the guard literally: removing it to make the nudge unconditional flips this red.
        val js = ContinuousAnnotationJs.applyAnnotationHighlightsJs(emptyList())
        assertContains(js, "insertedMarks.length > 0")
    }

    @Test
    fun highlightIdJsReferencesFragment() {
        val js = ContinuousAnnotationJs.highlightIdJs("cd-42", "rgba(255,152,0,0.5)")
        assertContains(js, "cd-42")
        assertContains(js, "_riffle_hl")
    }

    @Test
    fun highlightIdJsBlankReturnsCleanClearJs() {
        val js = ContinuousAnnotationJs.highlightIdJs("", "rgba(255,152,0,0.5)")
        assertContains(js, "_riffle_hl")
        assertFalse(js.contains("getElementById('')"), "blank id must not produce an empty getElementById call")
    }

    @Test
    fun highlightTextJsReferencesText() {
        val js = ContinuousAnnotationJs.highlightTextJs("example sentence", "rgba(255,152,0,0.5)")
        assertContains(js, "example sentence")
        assertContains(js, "_riffle_hl")
    }

    @Test
    fun applyAnnotationsFromInputsEmptyListDelegates() {
        val js = ContinuousAnnotationJs.applyAnnotationsFromInputs(emptyList())
        assertContains(js, "data-riffle-ann")
    }

    @Test
    fun applyAnnotationsFromInputsDecodesBoldToken() {
        val input = ContinuousAnnotationInput(
            id = "ann-bold",
            text = "some text",
            cssColor = "rgba(0,0,0,0.4)",
            emphasisTokens = "bold",
        )
        val js = ContinuousAnnotationJs.applyAnnotationsFromInputs(listOf(input))
        assertContains(js, "bold")
    }

    @Test
    fun applyAnnotationsFromInputsProducesAnnotationJs() {
        val input = ContinuousAnnotationInput(
            id = "ann-swift",
            text = "fox",
            cssColor = "rgba(255,235,59,0.45)",
        )
        val js = ContinuousAnnotationJs.applyAnnotationsFromInputs(listOf(input))
        assertContains(js, "ann-swift")
        assertContains(js, "fox")
    }
}
