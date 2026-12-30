package com.riffle.core.domain.comic.panel

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Regression for issue #1476 (a 999x1500 action page). Two distinct detector defects had to be
 * fixed for the page to detect correctly, and this class pins both:
 *
 * 1. Whole-page Fallback from an interlocking bottom pair. The bottom section's tall panels overlap
 *    in a thin diagonal strip whose overlap fraction (~0.27) exceeds
 *    [PanelDetectionConfig.overlapRejectFraction] (0.25), so the old sanity check discarded EVERY
 *    panel and fell back to whole-page. `resolveInterlockingOverlaps` clips that thin strip at its
 *    midline so the pair tiles side-by-side instead of collapsing — pinned by the three
 *    `resolveInterlockingOverlaps` boundary tests below.
 *
 * 2. A false top-row merge. The page is a 3+2+3 layout. Projection correctly finds the three top
 *    panels, but `mergeSharedBorderFalseGaps` then merged the first two across their narrow gutter —
 *    it treats a gap that rows below span as a binarization artifact, which is wrong when the top
 *    row is simply a finer subdivision than the rows beneath it. The real gutter between those two
 *    panels is border-reachable (a genuine flood-fill channel), so the merge is now vetoed — pinned
 *    by [issue1476DetectsEightPanelsWithTopRowSplit].
 *
 * The fixture is a geometry-faithful synthetic grid (no copyrighted art) built from the measured
 * page geometry: a three-panel top row, a two-panel middle row, and a bottom section with GERONIMO
 * (upper-left), CRASH (lower-left) and a tall big-crash panel on the right. Clean straight gutters
 * put the page on the projection path (the device path for this page). The committed PNG
 * `issue-1476-interlocking-fallback.png` (loaded by the jvmTest counterpart) is rendered from this
 * same geometry and must detect the same eight panels.
 */
class Issue1476RegressionTest {

    private val detector = PanelDetector()

    // resolveInterlockingOverlaps is an internal primary-strategy helper; the full-page detection
    // path still goes through PanelDetector above.
    private val primaryStrategy = PrimaryPanelStrategy()

    private val light: Byte = 240.toByte()
    private val dark: Byte = 20.toByte()

    private val pageW = 999
    private val pageH = 1500

    /** Fill the rectangle [x0, x1) x [y0, y1) with [color] (content = dark, gutter = light). */
    private fun fill(luma: ByteArray, x0: Int, y0: Int, x1: Int, y1: Int, color: Byte) {
        for (y in y0.coerceAtLeast(0) until y1.coerceAtMost(pageH)) {
            for (x in x0.coerceAtLeast(0) until x1.coerceAtMost(pageW)) {
                luma[y * pageW + x] = color
            }
        }
    }

    private fun page(): PixelGrid {
        val luma = ByteArray(pageW * pageH)
        luma.fill(light)

        // Row 1 (y85-407): THREE panels split by narrow (~13px) vertical gutters. The first two
        // share the gutter that the detector used to merge away; it is a real border-reachable
        // channel, so the fix keeps all three distinct.
        fill(luma, 30, 85, 278, 408, dark) // panel 1 (x30-277)
        fill(luma, 291, 85, 500, 408, dark) // panel 2 (x291-499)
        fill(luma, 512, 85, 946, 408, dark) // panel 3 (x512-945)

        // Row 2 (y418-742): two panels.
        fill(luma, 31, 418, 445, 743, dark) // x31-444
        fill(luma, 457, 418, 946, 743, dark) // x457-945

        // Bottom (y750-1409): GERONIMO over CRASH on the left, tall big-crash on the right.
        fill(luma, 491, 750, 948, 1410, dark) // big-crash (tall right, full bottom height)
        fill(luma, 31, 750, 491, 1077, dark) // GERONIMO (upper-left)
        fill(luma, 31, 1088, 485, 1410, dark) // CRASH (lower-left)

        return PixelGrid(pageW, pageH, luma)
    }

    private fun List<PanelRegion>.hasPanel(x: Int, y: Int, w: Int, h: Int, tol: Int = 20): Boolean =
        any { abs(it.x - x) <= tol && abs(it.y - y) <= tol && abs(it.width - w) <= tol && abs(it.height - h) <= tol }

    @Test
    fun issue1476DetectsEightPanelsWithTopRowSplit() {
        val result = detector.detect(page(), pageIndex = 21, originalWidth = pageW, originalHeight = pageH)
        val panels = result.panels

        assertEquals(
            PanelSource.Auto,
            result.source,
            "a clear multi-panel page must be detected, not collapsed to a whole-page Fallback; panels=$panels",
        )
        assertEquals(
            8,
            panels.size,
            "the eight-panel layout must survive (row1=3, row2=2, bottom=3); got ${panels.size}: $panels",
        )
        // No whole-page panel may remain.
        val pageArea = pageW.toLong() * pageH.toLong()
        assertTrue(
            panels.none { it.area().toDouble() / pageArea >= 0.9 },
            "no panel may cover the whole page; panels=$panels",
        )
        // After resolution no pair may overlap by more than the reject fraction.
        for (i in panels.indices) {
            for (j in i + 1 until panels.size) {
                val a = panels[i]
                val b = panels[j]
                val smaller = if (a.area() <= b.area()) a else b
                val larger = if (a.area() <= b.area()) b else a
                assertTrue(
                    larger.overlapFraction(smaller) <= 0.25,
                    "panels must not overlap past the reject fraction; a=$a b=$b overlap=${larger.overlapFraction(smaller)}",
                )
            }
        }
        // The top row must be THREE separate panels — the two leftmost were previously merged.
        val topRow = panels.filter { it.y in 70..100 }.sortedBy { it.x }
        assertEquals(
            3,
            topRow.size,
            "the top row must be three panels (the first two were falsely merged); got $topRow",
        )
        assertTrue(topRow[0].x + topRow[0].width <= topRow[1].x + 4, "top panels 1 and 2 must stay separate; got $topRow")

        // Each of the eight expected panels is present.
        assertTrue(panels.hasPanel(28, 83, 252, 327), "top panel 1 (Donald) missing; panels=$panels")
        assertTrue(panels.hasPanel(289, 83, 213, 327), "top panel 2 (gunman) missing; panels=$panels")
        assertTrue(panels.hasPanel(510, 83, 438, 327), "top panel 3 (hogtied) missing; panels=$panels")
        assertTrue(panels.hasPanel(29, 416, 418, 329), "row2 left panel missing; panels=$panels")
        assertTrue(panels.hasPanel(455, 416, 493, 329), "row2 right panel missing; panels=$panels")
        assertTrue(panels.hasPanel(29, 748, 506, 331), "bottom GERONIMO panel missing; panels=$panels")
        assertTrue(panels.hasPanel(535, 748, 415, 664), "bottom tall big-crash panel missing; panels=$panels")
        assertTrue(panels.hasPanel(29, 1086, 506, 326), "bottom CRASH panel missing; panels=$panels")
    }

    @Test
    fun sideBySideThinOverlapIsClippedVertically() {
        // Horizontal separation (the reported case): a thin vertical overlap strip is cut at its
        // x-midline so the pair tiles left/right.
        val left = PanelRegion(30, 750, 560, 330) // right edge 590
        val right = PanelRegion(430, 750, 518, 660) // left edge 430 → overlap x430..590
        val out = primaryStrategy.resolveInterlockingOverlaps(listOf(left, right), pageW, pageH)
        assertEquals(2, out.size, "both panels must survive the clip; got $out")
        val a = out.minByOrNull { it.x }!!
        val b = out.maxByOrNull { it.x }!!
        assertTrue(a.x + a.width <= b.x + 1, "panels must no longer overlap in x; got $a / $b")
        assertTrue(a.x + a.width in 500..520, "cut near the overlap midline x≈510; got $a")
    }

    @Test
    fun stackedThinOverlapIsClippedHorizontally() {
        // Vertical separation (the other branch): two mostly-stacked panels sharing a thin
        // horizontal overlap strip must be cut at their y-midline, not left for Fallback.
        val top = PanelRegion(40, 80, 900, 560) // bottom edge 640
        val bottom = PanelRegion(40, 400, 900, 560) // top edge 400 → overlap y400..640 (≈0.43 > reject)
        val out = primaryStrategy.resolveInterlockingOverlaps(listOf(top, bottom), pageW, pageH)
        assertEquals(2, out.size, "both panels must survive the clip; got $out")
        val t = out.minByOrNull { it.y }!!
        val btm = out.maxByOrNull { it.y }!!
        assertTrue(t.y + t.height <= btm.y + 1, "panels must no longer overlap in y; got $t / $btm")
        assertTrue(t.y + t.height in 510..530, "cut near the overlap midline y≈520; got $t")
    }

    @Test
    fun fatOnDominantAxisThinOnOtherIsClippedViaFallbackAxis() {
        // Centers are separated mostly in x (so the dominant axis is horizontal), but the overlap
        // is FAT in x and a thin sliver in y. The horizontal cut is too fat, so resolution must
        // fall through to the vertical axis instead of giving up and collapsing to Fallback.
        val a = PanelRegion(30, 60, 900, 340) // x30..930, y60..400
        val b = PanelRegion(560, 320, 360, 300) // x560..920, y320..620 → overlap x560..930 (fat), y320..400 (thin)
        val cxA = a.x + a.width / 2.0
        val cxB = b.x + b.width / 2.0
        val cyA = a.y + a.height / 2.0
        val cyB = b.y + b.height / 2.0
        assertTrue(abs(cxA - cxB) >= abs(cyA - cyB), "sanity: the dominant separation axis is horizontal")
        assertTrue(a.overlapFraction(b) > 0.25, "sanity: the pair overlaps past the reject fraction before resolution")
        val out = primaryStrategy.resolveInterlockingOverlaps(listOf(a, b), pageW, pageH)
        assertEquals(2, out.size, "both panels must survive via the perpendicular-axis cut; got $out")
        val top = out.minByOrNull { it.y }!!
        val btm = out.maxByOrNull { it.y }!!
        assertTrue(top.y + top.height <= btm.y + 1, "the fallback vertical cut must remove the y overlap; got $top / $btm")
    }

    @Test
    fun fatBothAxisOverlapIsLeftForFallback() {
        // A fat overlap in BOTH axes (CC content merged across a real boundary into stacked blobs)
        // is not a thin strip on either axis, so it must be left untouched — the reject gate then
        // still collapses the page to Fallback rather than presenting overlapping zoom windows.
        val a = PanelRegion(40, 80, 700, 700)
        val b = PanelRegion(300, 300, 700, 700) // overlaps a by ~0.33 in both axes
        val out = primaryStrategy.resolveInterlockingOverlaps(listOf(a, b), pageW, pageH)
        assertEquals(listOf(a, b), out, "a fat both-axis overlap must be left unchanged; got $out")
        assertTrue(
            a.overlapFraction(b) > 0.25,
            "sanity: the fat pair still overlaps past the reject fraction so Fallback still fires",
        )
    }
}
