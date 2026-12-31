package com.riffle.core.domain.comic.panel

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Regression for issue #1560 (missed panel — page 50). On the real page a full-bleed middle splash sits
 * over an interlocking lower region: a tall right panel spanning the full lower height beside a left
 * column split into two stacked panels. Below a top row, every inter-panel seam is a painted gutter with
 * no border-connected white and no density step, so the primary pipeline collapses the splash + lower
 * region into one merged panel (the reported bug: 3 detected panels, the middle one a giant
 * splash-and-lower block swallowing the two panels the reporter drew).
 *
 * The fix ([MergedPanelRecoveryStrategy]) runs the shared [energyGuillotine] horizontal-first over the
 * merged block: the full-bleed splash is peeled off first, then the lower region splits at its painted
 * vertical seam into the tall-right column and the stacked left column. The recovery is adopted only when
 * strictly better than the merged primary result, so clean pages never regress.
 *
 * The fixture reproduces the measured geometry synthetically (no copyrighted art) as a light page whose
 * body is one enclosed block with art-bridged sealed seams — primary-only merges it exactly as the real
 * page does, the full detector recovers the five panels. The same deterministic formula renders the
 * committed PNG `issue-1560-fullbleed-interlocking.png` (loaded by the jvmTest counterpart
 * [Issue1560ImageTest]), so both must detect the same five panels.
 */
class Issue1560RegressionTest {

    private val detector = PanelDetector()

    @Test
    fun issue1560RecoversInterlockingPanelsFromMergedBlock() {
        val grid = buildIssue1560Page()
        val result = detector.detect(grid, pageIndex = 49, originalWidth = grid.width, originalHeight = grid.height)
        val panels = result.panels

        assertEquals(PanelSource.Auto, result.source, "panels=$panels")
        assertEquals(5, panels.size, "expected 1 banner + splash + 3 interlocking lower panels, got $panels")

        assertTrue(panels.hasPanel1560(4, 4, 632, 237), "top banner missing: $panels")
        assertTrue(panels.hasPanel1560(4, 241, 632, 273), "full-bleed middle splash missing (still merged?): $panels")
        assertTrue(panels.hasPanel1560(4, 514, 353, 195), "lower-left top missing: $panels")
        assertTrue(panels.hasPanel1560(357, 514, 279, 466), "tall-right column missing (split in two?): $panels")
        assertTrue(panels.hasPanel1560(4, 709, 353, 271), "lower-left bottom missing: $panels")
    }

    /**
     * Boundary guard for the lowered `mergedRecoveryTriggerMinHeightFraction` (0.55 → 0.45): a genuine
     * full-bleed splash that is tall enough to trip the recovery gate but carries NO sealed internal
     * seam must be left whole. The energy guillotine finds no valley and `hasSealedBoundary` rejects any
     * spurious cut, so the recovery abstains and the splash survives as one panel. Pins the "does NOT
     * fire" side of the threshold.
     */
    @Test
    fun genuineTallFullBleedSplashIsNotOverSplit() {
        val grid = buildGenuineSplashPage()
        val result = detector.detect(grid, pageIndex = 7, originalWidth = grid.width, originalHeight = grid.height)
        val panels = result.panels

        assertEquals(PanelSource.Auto, result.source, "panels=$panels")
        assertEquals(2, panels.size, "a seamless full-bleed splash must stay whole, got $panels")
        assertTrue(panels.hasPanel1560(4, 4, 632, 237), "top banner missing: $panels")
        assertTrue(panels.hasPanel1560(4, 241, 632, 737), "full-bleed splash was wrongly carved up: $panels")
    }
}

private fun buildGenuineSplashPage(): PixelGrid {
    val w = 640
    val h = 984
    val bg = 235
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
    rect(6, 6, 634, 240) { x, y -> art(x, y, 125) }
    frame(6, 6, 634, 240)
    rect(0, 240, 640, 252) { _, _ -> bg }
    // Seamless full-bleed splash: continuous-tone art, no internal sealed seams.
    rect(6, 252, 634, 978) { x, y -> art(x, y, 112) }
    frame(6, 252, 634, 978)
    return PixelGrid(w, h, luma)
}

private fun List<PanelRegion>.hasPanel1560(x: Int, y: Int, w: Int, h: Int, tol: Int = 20): Boolean =
    any { abs(it.x - x) <= tol && abs(it.y - y) <= tol && abs(it.width - w) <= tol && abs(it.height - h) <= tol }

internal fun buildIssue1560Page(): PixelGrid {
    val w = 640
    val h = 984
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
    rect(6, 6, 634, 240) { x, y -> art(x, y, 125) }
    frame(6, 6, 634, 240)
    rect(0, 240, 640, 252) { _, _ -> bg }
    rect(6, 252, 634, 978) { x, y -> art(x, y, 112) }
    frame(6, 252, 634, 978)
    rect(10, 512, 630, 521) { _, _ -> cream }
    rect(150, 512, 205, 521) { x, y -> art(x, y, 95) }
    rect(430, 512, 485, 521) { x, y -> art(x, y, 95) }
    rect(356, 524, 365, 974) { _, _ -> cream }
    rect(356, 640, 365, 686) { x, y -> art(x, y, 95) }
    rect(10, 706, 352, 715) { _, _ -> cream }
    rect(120, 706, 170, 715) { x, y -> art(x, y, 95) }
    return PixelGrid(w, h, luma)
}
