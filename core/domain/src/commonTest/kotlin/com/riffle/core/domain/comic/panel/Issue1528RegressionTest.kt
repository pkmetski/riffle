package com.riffle.core.domain.comic.panel

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Regression for issue #1528 (a 999x1500 western-comic page, pageIndex 25). The top row is a clean
 * two-column layout: a dark left panel and a right panel separated by a straight vertical gutter.
 * The right panel holds a bright region (a handbill/balloon) whose top edge slopes down-right, so
 * the diagonal-gutter profile scan traced a FALSE slanted gutter through that enclosed bright area
 * and `repairDiagonalAdjacentColumnPairs` widened the LEFT panel's right edge ~130px across the
 * straight gutter (x459 → x587), making it overlap the right panel and cut content off in Panel
 * View.
 *
 * The fix: `repairDiagonalAdjacentColumnPairs` must not diagonally widen a pair when a STRAIGHT
 * vertical flood-fill gutter column already separates them through nearly the whole shared height —
 * the panels are already cleanly split and any reported diagonal is a false slope through an
 * enclosed bright region, not a real slanted boundary. Genuine diagonals (#783/#834) have no such
 * full-height straight column, so they are untouched.
 *
 * The committed PNG `issue-1528-panel-cut-off-p25.png` (loaded by the jvmTest counterpart) is
 * rendered from this same geometry and must detect the same panels. No copyrighted art is used.
 */
class Issue1528RegressionTest {

    private val detector = PanelDetector()

    private val light: Byte = 240.toByte()
    private val dark: Byte = 30.toByte()

    private val pageW = 999
    private val pageH = 1500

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

        // Row 1: two dark panels separated by a clean straight vertical gutter (x457-486).
        fill(luma, 42, 83, 457, 413, dark) // left panel  (x42-456)
        fill(luma, 487, 81, 915, 413, dark) // right panel (x487-914)

        // The right panel holds a bright region whose top edge slopes steeply down-right. Its
        // topmost-background profile therefore slides across the panel instead of jumping from the
        // clean gutter, which makes the diagonal scan report a false slanted gutter and (pre-fix)
        // widen the LEFT panel across the straight gutter — the #1528 trigger.
        for (x in 490 until 905) {
            val top = 100 + ((x - 490) * 2.0).toInt()
            fill(luma, x, top, x + 1, (top + 210).coerceAtMost(405), light)
        }
        // Generic dark lettering blobs on the bright region (hue-agnostic, no real text).
        for (bx in 0 until 7) {
            for (by in 0 until 4) {
                val lx = 540 + bx * 45
                val ly = 150 + by * 45
                fill(luma, lx, ly, lx + 24, ly + 10, dark)
            }
        }

        // Row 2: three dark panels (clean ~15px gutters).
        fill(luma, 36, 424, 288, 747, dark)
        fill(luma, 305, 424, 690, 747, dark)
        fill(luma, 708, 423, 958, 747, dark)
        // Row 3: three dark panels.
        fill(luma, 43, 755, 450, 1082, dark)
        fill(luma, 488, 755, 700, 1082, dark)
        fill(luma, 715, 755, 943, 1082, dark)
        // Row 4: one wide dark panel.
        fill(luma, 43, 1091, 960, 1414, dark)

        return PixelGrid(pageW, pageH, luma)
    }

    private fun List<PanelRegion>.hasPanel(x: Int, y: Int, w: Int, h: Int, tol: Int = 20): Boolean =
        any { abs(it.x - x) <= tol && abs(it.y - y) <= tol && abs(it.width - w) <= tol && abs(it.height - h) <= tol }

    @Test
    fun issue1528DoesNotWidenLeftPanelAcrossStraightGutter() {
        val result = detector.detect(page(), pageIndex = 25, originalWidth = pageW, originalHeight = pageH)
        val panels = result.panels

        assertEquals(PanelSource.Auto, result.source, "panels=$panels")
        assertEquals(9, panels.size, "expected the nine-panel layout; got ${panels.size}: $panels")

        // The top-left panel keeps its measured width and does NOT overrun the straight gutter.
        assertTrue(panels.hasPanel(40, 79, 419, 336), "top-left panel missing or widened; panels=$panels")
        assertTrue(panels.hasPanel(485, 79, 432, 336), "top-right panel missing; panels=$panels")

        val topLeft = panels.single { it.y < 200 && it.x < 200 }
        val topRight = panels.single { it.y < 200 && it.x in 300..600 }
        // The core regression: the left panel's right edge stays left of the right panel's left
        // edge (pre-fix it widened to x≈587 and overlapped it).
        assertTrue(
            topLeft.x + topLeft.width <= topRight.x,
            "top-left overran the straight gutter into the top-right panel: topLeft=$topLeft topRight=$topRight",
        )
    }
}
