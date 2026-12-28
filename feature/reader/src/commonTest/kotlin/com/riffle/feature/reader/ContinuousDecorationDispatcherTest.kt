package com.riffle.feature.reader

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Pins the shared continuous-mode decoration dispatch ([ContinuousDecorationDispatcher]) lifted out
 * of the Android-only `ContinuousDecorationController` (epic #1506 / #1510). Runs on both the JVM
 * and `iosSimulatorArm64Test`, so the per-slice dispatch and the #1497 sibling-slice fix are
 * verified on the iOS code path.
 *
 * The Android counterpart (the same behaviour through the host adapter + the ReaderDecoration log
 * channel) is `app/src/test/.../ContinuousDecorationControllerTest.kt`.
 */
class ContinuousDecorationDispatcherTest {

    private class FakeTarget(override val chapterHref: String) : ContinuousDecorationTarget {
        val evaluatedJs = mutableListOf<Pair<String, ((String?) -> Unit)?>>()
        val evaluatedJsCount: Int get() = evaluatedJs.size
        override fun evaluateJavascript(js: String, callback: ((String?) -> Unit)?) {
            evaluatedJs += js to callback
        }
        fun completeLast(result: String? = null) {
            evaluatedJs.lastOrNull()?.second?.invoke(result)
        }
        override var lastAppliedAnnotations: List<ContinuousAnnotationInput>? = null
        override var figureBordersEverApplied: Boolean = false
    }

    private class FakeSeam : ContinuousDecorationDispatcher.Seam {
        val loaded = mutableListOf<FakeTarget>()
        override fun forEachLoadedTarget(block: (ContinuousDecorationTarget) -> Unit) = loaded.forEach(block)
        override fun findLoadedTarget(href: String): ContinuousDecorationTarget? =
            loaded.firstOrNull { it.chapterHref == href }
        override fun smoothScrollTo(y: Int) { lastSmoothScrollY = y }
        override fun clearLandingHold() { landingHoldCleared = true }
        override fun buildWindow(): List<ContinuousPositionTracker.ChapterSlot> = window
        override val viewportHeightPx: Int = 1000
        override val currentScrollY: Int get() = scrollY

        var lastSmoothScrollY: Int? = null
        var landingHoldCleared: Boolean = false
        var window: List<ContinuousPositionTracker.ChapterSlot> = emptyList()
        var scrollY: Int = 0
    }

    private fun mark(id: String, text: String = "text", color: String = "rgba(0,0,0,1)") =
        ContinuousAnnotationInput(id = id, text = text, cssColor = color)

    @Test
    fun applyAnnotationHighlightsPersistsStateAndAppliesViaOnChapterLoaded() {
        val seam = FakeSeam()
        val d = ContinuousDecorationDispatcher(seam)
        d.applyAnnotationHighlights(mapOf("ch-1.xhtml" to listOf(mark("id1"))))
        assertEquals(0, seam.loaded.sumOf { it.evaluatedJsCount })

        val wv = FakeTarget("ch-1.xhtml").also { seam.loaded += it }
        d.onChapterLoaded(wv)
        assertEquals(1, wv.evaluatedJsCount)
    }

    @Test
    fun onChapterLoadedReappliesEvenWhenMemoAlreadyMatches() {
        // Load-race regression (#1510 review). applyAnnotationHighlights iterates every registered
        // target — including a sibling chapter WebView still loading, whose DOM is empty so the apply
        // JS renders nothing — and seeds its per-WebView memo. The per-chapter load hook must then
        // re-apply unconditionally (ignoring the memo) so that sibling actually renders its marks when
        // its own load completes, instead of being dedup-skipped. iOS routes didFinish through this
        // hook for exactly this reason; Android always has.
        val seam = FakeSeam()
        val d = ContinuousDecorationDispatcher(seam)
        val href = "ch-2.xhtml"
        val marks = listOf(mark("id1"))
        val sibling = FakeTarget(href).also { seam.loaded += it }

        d.applyAnnotationHighlights(mapOf(href to marks))
        assertEquals(marks, sibling.lastAppliedAnnotations)
        val afterIterateAll = sibling.evaluatedJsCount

        d.onChapterLoaded(sibling)
        assertTrue(sibling.evaluatedJsCount > afterIterateAll)
    }

    @Test
    fun clearingStateIssuesNoApplyJsOnNextChapterLoad() {
        val seam = FakeSeam()
        val d = ContinuousDecorationDispatcher(seam)
        val href = "ch-1.xhtml"
        d.applyAnnotationHighlights(mapOf(href to listOf(mark("id1"))))
        d.applyAnnotationHighlights(emptyMap())

        val wv = FakeTarget(href).also { seam.loaded += it }
        d.onChapterLoaded(wv)
        assertEquals(0, wv.evaluatedJsCount)
    }

    @Test
    fun onChapterLoadedFiresCallbackOnceAnnotationJsCompletes() {
        val seam = FakeSeam()
        val d = ContinuousDecorationDispatcher(seam)
        val href = "ch-1.xhtml"
        d.applyAnnotationHighlights(mapOf(href to listOf(mark("id1"))))
        val wv = FakeTarget(href)

        var applied = false
        d.onChapterLoaded(wv, onAnnotationsApplied = { applied = true })
        assertFalse(applied)
        wv.completeLast()
        assertTrue(applied)
    }

    private fun searchState() = SearchHighlightsState(
        resultsByHref = mapOf("ch-1.xhtml" to listOf("foo")),
        activeHref = "ch-1.xhtml",
        activeText = "foo",
        activeProgression = 0.5f,
        activeCssColor = "rgba(1,1,1,1)",
        inactiveCssColor = "rgba(2,2,2,1)",
    )

    @Test
    fun applySearchHighlightsNullClearsEveryLoadedChapter() {
        val seam = FakeSeam()
        val d = ContinuousDecorationDispatcher(seam)
        seam.loaded += FakeTarget("ch-1.xhtml")
        seam.loaded += FakeTarget("ch-2.xhtml")

        d.applySearchHighlights(searchState())
        val before = seam.loaded.sumOf { it.evaluatedJsCount }
        d.applySearchHighlights(null)
        val after = seam.loaded.sumOf { it.evaluatedJsCount }
        assertEquals(2, after - before)
    }

    @Test
    fun searchStatePersistsAcrossChapterLoads() {
        val seam = FakeSeam()
        val d = ContinuousDecorationDispatcher(seam)
        d.applySearchHighlights(searchState())
        val wv = FakeTarget("ch-1.xhtml")
        d.onChapterLoaded(wv)
        assertTrue(wv.evaluatedJsCount > 0)
    }

    @Test
    fun highlightInChapterDoesNotScrollWhenTargetWithinSafeBand() {
        val seam = FakeSeam()
        seam.window = listOf(ContinuousPositionTracker.ChapterSlot(href = "ch-1.xhtml", top = 0, height = 2000))
        seam.scrollY = 67
        val d = ContinuousDecorationDispatcher(seam)
        val wv = FakeTarget("ch-1.xhtml").also { seam.loaded += it }

        d.highlightInChapter("ch-1.xhtml", fragmentId = null, "some text", "rgba(0,0,0,1)")
        wv.completeLast()
        wv.completeLast("400")

        assertNull(seam.lastSmoothScrollY)
        assertFalse(seam.landingHoldCleared)
    }

    @Test
    fun highlightInChapterScrollsWhenTargetDeltaExceedsEighthViewport() {
        val seam = FakeSeam()
        seam.window = listOf(ContinuousPositionTracker.ChapterSlot(href = "ch-1.xhtml", top = 0, height = 2000))
        seam.scrollY = 1000
        val d = ContinuousDecorationDispatcher(seam)
        val wv = FakeTarget("ch-1.xhtml").also { seam.loaded += it }

        d.highlightInChapter("ch-1.xhtml", fragmentId = null, "some text", "rgba(0,0,0,1)")
        wv.completeLast()
        wv.completeLast("400")

        assertEquals(67, seam.lastSmoothScrollY)
        assertTrue(seam.landingHoldCleared)
    }

    @Test
    fun applyAnnotationHighlightsSkipsClearJsOnNeverAppliedHref() {
        val seam = FakeSeam()
        val d = ContinuousDecorationDispatcher(seam)
        val wv = FakeTarget("ch-a.xhtml").also { seam.loaded += it }
        d.applyAnnotationHighlights(emptyMap())
        assertEquals(0, wv.evaluatedJsCount)
    }

    @Test
    fun applyAnnotationHighlightsSkipsRedundantApplyWhenContentEqual() {
        val seam = FakeSeam()
        val d = ContinuousDecorationDispatcher(seam)
        val href = "ch-a.xhtml"
        val wv = FakeTarget(href).also { seam.loaded += it }
        val marks = listOf(mark("id1", "text-1", "rgba(255,0,0,0.4)"), mark("id2", "text-2", "rgba(0,255,0,0.4)"))

        d.applyAnnotationHighlights(mapOf(href to marks))
        assertEquals(1, wv.evaluatedJsCount)
        d.applyAnnotationHighlights(mapOf(href to marks.toList()))
        assertEquals(1, wv.evaluatedJsCount)
        d.applyAnnotationHighlights(mapOf(href to marks.toList()))
        assertEquals(1, wv.evaluatedJsCount)
    }

    @Test
    fun applyAnnotationHighlightsReAppliesWhenMarksChange() {
        val seam = FakeSeam()
        val d = ContinuousDecorationDispatcher(seam)
        val href = "ch-a.xhtml"
        val wv = FakeTarget(href).also { seam.loaded += it }
        val initial = listOf(mark("id1", "text-1", "rgba(255,0,0,0.4)"))
        val added = initial + mark("id2", "text-2", "rgba(0,255,0,0.4)")

        d.applyAnnotationHighlights(mapOf(href to initial))
        d.applyAnnotationHighlights(mapOf(href to added))
        assertEquals(2, wv.evaluatedJsCount)
    }

    @Test
    fun applyAnnotationHighlightsAppliesToEverySiblingSliceSharingOneHref() {
        val seam = FakeSeam()
        val d = ContinuousDecorationDispatcher(seam)
        val href = "OEBPS/ch04.html"
        val primary = FakeTarget(href).also { seam.loaded += it }
        val slice1 = FakeTarget(href).also { seam.loaded += it }
        val slice2 = FakeTarget(href).also { seam.loaded += it }

        d.applyAnnotationHighlights(mapOf(href to listOf(mark("id1", "Limitations", "rgba(0,255,0,0.4)"))))

        assertEquals(1, primary.evaluatedJsCount)
        assertEquals(1, slice1.evaluatedJsCount)
        assertEquals(1, slice2.evaluatedJsCount)
    }

    @Test
    fun applyAnnotationHighlightsDedupsPerSiblingSliceOnContentEqualReApply() {
        val seam = FakeSeam()
        val d = ContinuousDecorationDispatcher(seam)
        val href = "OEBPS/ch04.html"
        val primary = FakeTarget(href).also { seam.loaded += it }
        val slice1 = FakeTarget(href).also { seam.loaded += it }
        val marks = listOf(mark("id1", "Limitations", "rgba(0,255,0,0.4)"))

        d.applyAnnotationHighlights(mapOf(href to marks))
        d.applyAnnotationHighlights(mapOf(href to marks.toList()))

        assertEquals(1, primary.evaluatedJsCount)
        assertEquals(1, slice1.evaluatedJsCount)
    }

    @Test
    fun onChapterLoadedSeedsDedupSoSubsequentIdenticalApplyShortCircuits() {
        val seam = FakeSeam()
        val d = ContinuousDecorationDispatcher(seam)
        val href = "ch-a.xhtml"
        val marks = listOf(mark("id1", "text-1", "rgba(255,0,0,0.4)"))

        d.applyAnnotationHighlights(mapOf(href to marks))
        val wv = FakeTarget(href).also { seam.loaded += it }
        d.onChapterLoaded(wv)
        val afterLoad = wv.evaluatedJsCount
        assertTrue(afterLoad >= 1)

        d.applyAnnotationHighlights(mapOf(href to marks))
        assertEquals(afterLoad, wv.evaluatedJsCount)
    }

    @Test
    fun figureBordersSkippedUntilEverAppliedThenAlwaysPushed() {
        val seam = FakeSeam()
        val d = ContinuousDecorationDispatcher(seam)
        val wv = FakeTarget("ch-1.xhtml").also { seam.loaded += it }

        // Never applied + nothing to apply → no JS.
        d.applyFigureBorders(cssRules = emptyList(), svgMatches = emptyList())
        assertEquals(0, wv.evaluatedJsCount)

        // Real rules → inject + apply (2 evals), memo armed.
        d.applyFigureBorders(cssRules = listOf("figure{outline:1px}"), svgMatches = emptyList())
        assertEquals(2, wv.evaluatedJsCount)
        assertTrue(wv.figureBordersEverApplied)

        // Back to nothing → must still push the empty CSS to clear the stale outline.
        d.applyFigureBorders(cssRules = emptyList(), svgMatches = emptyList())
        assertEquals(4, wv.evaluatedJsCount)
    }
}
