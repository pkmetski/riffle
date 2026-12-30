package com.riffle.core.domain.comic.panel

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Regression for issue #1534 (a merged-panels failure on a Moebius-style page). The real page is a
 * 3-column top row, a full-width middle panel set off from the top row by a dark frame line only (NO
 * white gutter), and a 2-panel bottom row split off-centre. The art bridges the top column gutters in
 * their lower portion, so the primary projection/CC strategy cannot place a clean full-height gutter
 * between the first two columns, merges them into one wide 2-D block, and runs the columns down
 * through the middle — emitting a wrong 5-panel layout.
 *
 * The fix is [MergedPanelRecoveryStrategy], a gated recursive X-Y cut: it triggers on the wide 2-D
 * block, peels the bottom row off at the density step, peels the top row off where the column gutters
 * terminate against the full-width middle, then re-splits the top band at the clear upper part of the
 * bridged gutter — recovering all six panels.
 *
 * This fixture reproduces the measured geometry synthetically (no copyrighted art): the col0/col1
 * gutter is bridged below y380 (an art crossing) while the col1/col2 gutter stays clear, exactly the
 * asymmetry that makes the primary merge the first two columns on the real page. It is rendered by the
 * same deterministic formula as the committed PNG `issue-1534-merged-columns-p4.png` (loaded by the
 * jvmTest counterpart [Issue1534ImageTest]), so both must detect the same six panels.
 */
class Issue1534RegressionTest {

    private val detector = PanelDetector()

    private val pageW = 700
    private val pageH = 920

    private fun ByteArray.rect(x0: Int, y0: Int, x1: Int, y1: Int, fn: (Int, Int) -> Int) {
        for (y in y0.coerceAtLeast(0) until y1.coerceAtMost(pageH)) {
            for (x in x0.coerceAtLeast(0) until x1.coerceAtMost(pageW)) {
                this[y * pageW + x] = fn(x, y).toByte()
            }
        }
    }

    private fun dark(x: Int, y: Int) = 30 + ((x * 7 + y * 13) % 24)
    private fun plasma(x: Int, y: Int) = 200 + ((x * 3 + y * 5) % 12)
    private fun figures(x: Int, y: Int) = 148 + ((x * 3 + y * 5) % 10)

    private fun page(): PixelGrid {
        val luma = ByteArray(pageW * pageH) { 240.toByte() }
        val ink: (Int, Int) -> Int = { _, _ -> 30 }
        val frame: (Int, Int) -> Int = { _, _ -> 15 }

        // Top row: three dark columns with white gutters (x247..253 and x425..450).
        luma.rect(30, 40, 247, 443, ::dark)
        luma.rect(253, 40, 425, 443, ::dark)
        luma.rect(450, 40, 670, 443, ::dark)
        // Art bridges the col0/col1 gutter in its lower portion, so the primary cannot find a clean
        // full-height gutter there and merges the first two columns. The col1/col2 gutter stays clear.
        luma.rect(247, 380, 253, 443, ::dark)

        // The top-row -> middle boundary is a dark frame line, NOT a white gutter: the detector keys
        // on bright gutters and misses it, so the primary runs the columns down through it.
        luma.rect(30, 443, 670, 448, frame)

        // Full-width middle panel.
        luma.rect(30, 448, 670, 620, ::dark)

        // Bottom-left: a clean light "plasma" panel. Bottom-right: a clean mid-tone panel.
        luma.rect(38, 628, 454, 872, ::plasma)
        luma.rect(486, 628, 662, 872, ::figures)

        // Black panel frames around the two bottom panels, with a white gutter between them.
        luma.rect(30, 620, 462, 628, ink)
        luma.rect(470, 620, 670, 628, ink)
        luma.rect(30, 620, 38, 880, ink)
        luma.rect(454, 620, 462, 880, ink)
        luma.rect(470, 620, 478, 880, ink)
        luma.rect(662, 620, 670, 880, ink)
        luma.rect(30, 872, 462, 880, ink)
        luma.rect(470, 872, 670, 880, ink)

        return PixelGrid(pageW, pageH, luma)
    }

    private fun List<PanelRegion>.hasPanel(x: Int, y: Int, w: Int, h: Int, tol: Int = 24): Boolean =
        any { abs(it.x - x) <= tol && abs(it.y - y) <= tol && abs(it.width - w) <= tol && abs(it.height - h) <= tol }

    @Test
    fun issue1534RecoversThreeColumnsMiddleAndBottomPair() {
        val result = detector.detect(page(), pageIndex = 4, originalWidth = pageW, originalHeight = pageH)
        val panels = result.panels

        assertEquals(PanelSource.Auto, result.source)
        assertEquals(6, panels.size, "expected 6 recovered panels, got $panels")

        assertTrue(panels.hasPanel(28, 38, 221, 403), "top-left column missing: $panels")
        assertTrue(panels.hasPanel(251, 38, 176, 403), "top-middle column missing: $panels")
        assertTrue(panels.hasPanel(448, 38, 224, 403), "top-right column missing: $panels")
        assertTrue(panels.hasPanel(28, 441, 644, 182), "full-width middle panel missing: $panels")
        assertTrue(panels.hasPanel(28, 623, 436, 259), "bottom-left panel missing: $panels")
        assertTrue(panels.hasPanel(468, 623, 204, 259), "bottom-right panel missing: $panels")
    }
}
