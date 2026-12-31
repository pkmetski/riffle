package com.riffle.core.domain.comic.panel

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Regression for issue #1530 (merged panels — page 25). On the real page a full-width banner sits over a
 * two-row body whose vertical gutters are staggered (the middle row splits at one x, the lower row at a
 * different x — interlocking). The inter-panel seams carry no border-connected white gutter and artwork
 * bridges them, so the primary pipeline merges the whole body into one panel (the reported bug: 2
 * detected panels — the banner and the merged body).
 *
 * The fix ([MergedPanelRecoveryStrategy]) runs the shared [energyGuillotine] horizontal-first over the
 * merged block: the banner/body boundary and the row boundary are cut first, then each row splits at its
 * own staggered vertical seam. The recovery is adopted only when strictly better than the merged primary
 * result.
 *
 * The fixture reproduces the measured geometry synthetically (no copyrighted art) as a light page whose
 * body is one enclosed block with art-bridged sealed seams — primary-only merges it exactly as the real
 * page does, the full detector recovers the five panels. The same deterministic formula renders the
 * committed PNG `issue-1530-fullbleed-staggered-grid.png` (loaded by the jvmTest counterpart
 * [Issue1530ImageTest]), so both must detect the same five panels.
 */
class Issue1530RegressionTest {

    private val detector = PanelDetector()

    @Test
    fun issue1530RecoversStaggeredGridFromMergedBlock() {
        val grid = buildIssue1530Page()
        val result = detector.detect(grid, pageIndex = 24, originalWidth = grid.width, originalHeight = grid.height)
        val panels = result.panels

        assertEquals(PanelSource.Auto, result.source, "panels=$panels")
        assertEquals(5, panels.size, "expected 1 banner + 4 staggered-grid panels, got $panels")

        assertTrue(panels.hasPanel1530(4, 4, 552, 243), "top banner missing: $panels")
        assertTrue(panels.hasPanel1530(4, 247, 206, 268), "mid-left missing (still merged?): $panels")
        assertTrue(panels.hasPanel1530(210, 247, 346, 268), "mid-right missing: $panels")
        assertTrue(panels.hasPanel1530(4, 515, 278, 258), "lower-left missing: $panels")
        assertTrue(panels.hasPanel1530(282, 515, 274, 258), "lower-right missing: $panels")
    }
}

private fun List<PanelRegion>.hasPanel1530(x: Int, y: Int, w: Int, h: Int, tol: Int = 20): Boolean =
    any { abs(it.x - x) <= tol && abs(it.y - y) <= tol && abs(it.width - w) <= tol && abs(it.height - h) <= tol }

internal fun buildIssue1530Page(): PixelGrid {
    val w = 560
    val h = 777
    val bg = 235
    val cream = 228
    val ink = 22
    fun art(x: Int, y: Int, base: Int) = (base + ((x * 5 + y * 3) % 30) + ((x * 13 + y * 7) % 18) - 9).coerceIn(45, 200)
    val luma = ByteArray(w * h) { bg.toByte() }
    fun rect(x0: Int, y0: Int, x1: Int, y1: Int, fn: (Int, Int) -> Int) {
        for (y in y0.coerceAtLeast(0) until y1.coerceAtMost(h)) {
            for (x in x0.coerceAtLeast(0) until x1.coerceAtMost(w)) luma[y * w + x] = fn(x, y).toByte()
        }
    }
    fun frame(x0: Int, y0: Int, x1: Int, y1: Int) {
        rect(x0, y0, x1, y0 + 3) { _, _ -> ink }; rect(x0, y1 - 3, x1, y1) { _, _ -> ink }
        rect(x0, y0, x0 + 3, y1) { _, _ -> ink }; rect(x1 - 3, y0, x1, y1) { _, _ -> ink }
    }
    rect(6, 6, 554, 246) { x, y -> art(x, y, 120) }
    frame(6, 6, 554, 246)
    rect(0, 246, 560, 258) { _, _ -> bg }
    rect(6, 258, 554, 771) { x, y -> art(x, y, 110) }
    frame(6, 258, 554, 771)
    rect(10, 512, 550, 521) { _, _ -> cream }
    rect(150, 512, 205, 521) { x, y -> art(x, y, 95) }
    rect(380, 512, 430, 521) { x, y -> art(x, y, 95) }
    rect(204, 262, 213, 511) { _, _ -> cream }
    rect(204, 330, 213, 372) { x, y -> art(x, y, 95) }
    rect(276, 522, 285, 767) { _, _ -> cream }
    rect(276, 600, 285, 648) { x, y -> art(x, y, 95) }
    return PixelGrid(w, h, luma)
}
