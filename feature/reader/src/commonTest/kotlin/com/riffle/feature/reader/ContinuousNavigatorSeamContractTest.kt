package com.riffle.feature.reader

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Pins the [ContinuousNavigatorSeam] contract against a fake actual. Runs on `jvmTest` and
 * `iosSimulatorArm64Test`, so the same assertions cover both platforms' seam consumers before the
 * orchestration decisions move to `commonMain` in #1508–#1510.
 */
class ContinuousNavigatorSeamContractTest {

    private class FakeContinuousNavigator(
        override val viewportHeightPx: Int = 800,
        private val measuredHeights: Map<Int, Int> = emptyMap(),
    ) : ContinuousNavigatorSeam {
        private val loaded = linkedSetOf<Int>()
        val injectedCss = mutableMapOf<Int, String>()
        var scrollTarget: Pair<Int, Boolean>? = null
        var paintGateReleases = 0
        override var currentScrollY: Int = 0

        override val loadedSlotIndices: Set<Int> get() = loaded

        override fun appendSlot(chapterIndex: Int) { loaded.add(chapterIndex) }

        override fun evictSlot(chapterIndex: Int) { loaded.remove(chapterIndex) }

        override fun injectSliceCss(chapterIndex: Int, css: String) {
            if (chapterIndex in loaded) injectedCss[chapterIndex] = css
        }

        override fun measureChapterHeightPx(chapterIndex: Int): Int? =
            if (chapterIndex in loaded) measuredHeights[chapterIndex] else null

        override fun scrollToY(y: Int, smooth: Boolean) {
            scrollTarget = y to smooth
            currentScrollY = y
        }

        override fun releasePaintGate() { paintGateReleases++ }

        override fun slotGeometry(chapterIndex: Int): ContinuousSlotGeometry? {
            if (chapterIndex !in loaded) return null
            val ordered = loaded.sorted()
            var top = 0
            for (idx in ordered) {
                val h = measuredHeights[idx] ?: viewportHeightPx
                if (idx == chapterIndex) return ContinuousSlotGeometry(topPx = top, heightPx = h)
                top += h
            }
            return null
        }
    }

    @Test
    fun appendAndEvictDriveTheLoadedSet() {
        val nav = FakeContinuousNavigator()
        assertTrue(nav.loadedSlotIndices.isEmpty())

        nav.appendSlot(3)
        nav.appendSlot(4)
        assertEquals(setOf(3, 4), nav.loadedSlotIndices)

        nav.appendSlot(3)
        assertEquals(setOf(3, 4), nav.loadedSlotIndices, "append is idempotent for a present slot")

        nav.evictSlot(3)
        assertEquals(setOf(4), nav.loadedSlotIndices)

        nav.evictSlot(99)
        assertEquals(setOf(4), nav.loadedSlotIndices, "evict of an absent slot is a no-op")
    }

    @Test
    fun injectSliceCssOnlyReachesMaterialisedSlots() {
        val nav = FakeContinuousNavigator()
        nav.appendSlot(2)

        nav.injectSliceCss(2, "body{color:red}")
        nav.injectSliceCss(7, "body{color:blue}")

        assertEquals("body{color:red}", nav.injectedCss[2])
        assertNull(nav.injectedCss[7], "css for an unmaterialised slot is dropped")
    }

    @Test
    fun measureChapterHeightReflectsMeasuredState() {
        val nav = FakeContinuousNavigator(measuredHeights = mapOf(1 to 1200))
        assertNull(nav.measureChapterHeightPx(1), "unmaterialised chapter has no measured height")

        nav.appendSlot(1)
        assertEquals(1200, nav.measureChapterHeightPx(1))

        nav.appendSlot(2)
        assertNull(nav.measureChapterHeightPx(2), "materialised but unmeasured chapter returns null")
    }

    @Test
    fun scrollToYRecordsTargetAndUpdatesCurrent() {
        val nav = FakeContinuousNavigator()
        assertEquals(0, nav.currentScrollY)

        nav.scrollToY(640, smooth = true)
        assertEquals(640 to true, nav.scrollTarget)
        assertEquals(640, nav.currentScrollY)

        nav.scrollToY(100, smooth = false)
        assertEquals(100 to false, nav.scrollTarget)
    }

    @Test
    fun releasePaintGateIsIdempotentlyInvokable() {
        val nav = FakeContinuousNavigator()
        nav.releasePaintGate()
        nav.releasePaintGate()
        assertEquals(2, nav.paintGateReleases)
    }

    @Test
    fun sliceCssInjectionJsIsIdempotentAndEscapesContent() {
        val js = continuousSliceCssInjectionJs("body::after{content:\"x\"}\nbody{color:red}")
        assertTrue(js.contains("id='$CONTINUOUS_SLICE_CSS_STYLE_ID'"), "targets the shared style id")
        assertTrue(js.contains("getElementById(id)"), "reuses the existing element when present")
        assertTrue(js.contains("createElement('style')"), "creates the style element when absent")
        assertTrue(js.contains("el.textContent="), "replaces content so repeat calls do not stack styles")
        assertTrue(js.contains("\\\"x\\\""), "double quotes in the css are escaped for the JS string literal")
        assertTrue(js.contains("\\n"), "newlines in the css are escaped")

        val withLineSep = continuousSliceCssInjectionJs("a{}\u2028b{}")
        assertTrue(withLineSep.contains("\\u2028"), "U+2028 is escaped so it cannot break the JS string literal")
        assertFalse(withLineSep.contains("\u2028"), "no raw line separator survives into the script")
    }

    @Test
    fun slotGeometryStacksMaterialisedSlotsAndNullsAbsentOnes() {
        val nav = FakeContinuousNavigator(measuredHeights = mapOf(0 to 500, 1 to 300, 2 to 400))
        assertNull(nav.slotGeometry(0), "no geometry before the slot is materialised")

        nav.appendSlot(0)
        nav.appendSlot(1)
        nav.appendSlot(2)

        assertEquals(ContinuousSlotGeometry(topPx = 0, heightPx = 500), nav.slotGeometry(0))
        assertEquals(ContinuousSlotGeometry(topPx = 500, heightPx = 300), nav.slotGeometry(1))
        assertEquals(ContinuousSlotGeometry(topPx = 800, heightPx = 400), nav.slotGeometry(2))

        nav.evictSlot(1)
        assertNull(nav.slotGeometry(1))
        assertEquals(
            ContinuousSlotGeometry(topPx = 500, heightPx = 400),
            nav.slotGeometry(2),
            "evicting slot 1 restacks slot 2 above it",
        )
        assertFalse(1 in nav.loadedSlotIndices)
    }
}
