package com.riffle.core.domain.comic.panel

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Regression for issue #1487 (a 992x1488 western-comic page, pageIndex 22). The top half is a
 * 2-column row 1 (left + right panel) sitting above a single FULL-WIDTH row 2 scene. Row 2 is a
 * DARK panel whose top carries a band of white speech balloons that straddle the row-1/row-2
 * gutter — their dark rims/lettering fill the boundary band so the row projection can no longer
 * see a clean gutter row there and merges row 1 with row 2.
 *
 * `splitSinglePanelRecursively` recovers the correct split (row 1 over the full-width row 2), but
 * `mergeDiagonalSpanningPanels` then wrongly treated row-1-left as a column over an unsplit band
 * and fused it DOWN into row 2 (keeping only the column's right edge), emitting the right portion
 * of row 2 as a separate panel. The result the device produced was a tall merged left panel
 * (x33,y78 w471 h655) plus a false mid-right panel — exactly what the reporter drew over.
 *
 * The fix: `mergeDiagonalSpanningPanels` must not merge a column down into a band when the column
 * already has a CLEAN (non-overlapping) right-neighbour in its own row that spans above the band's
 * right portion — that proves row 1 is a genuine two-column row and row 2 is a separate full-width
 * panel. (The #784 band is unsplit precisely because ITS row-1 right panel overlaps the column.)
 *
 * The committed PNG `issue-1487-merged-row1-row2-p22.png` (loaded by the jvmTest counterpart) is
 * rendered from this same geometry and must detect the same panels. No copyrighted art is used.
 */
class Issue1487RegressionTest {

    private val detector = PanelDetector()

    private val light: Byte = 240.toByte()
    private val dark: Byte = 20.toByte()

    private val pageW = 992
    private val pageH = 1488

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

        // Row 1: two dark columns split by a clean ~14px vertical gutter (bright in row 1 only) —
        // thick enough that, once row 1 is split off from row 2, it separates into left + right.
        fill(luma, 33, 78, 504, 400, dark) // row1-left  (x33-503)
        fill(luma, 518, 78, 948, 400, dark) // row1-right (x518-947), gutter x504-517

        // Row 2: one FULL-WIDTH dark scene.
        fill(luma, 33, 420, 948, 733, dark) // row2 (x33-947)

        // The row-1/row-2 gutter is CLEAN on the right (x504-947 stays light at y400-419, so the
        // row-1 right panel separates from row 2) but OBSCURED on the left: row 2's dark artwork
        // reaches up through the gutter under the row-1 left column (x33-503). That one-sided bridge
        // is what fuses the row projection and makes `boundaryContinuesThroughColumn` read the
        // boundary under the left column as continuous artwork — the merge trigger. The clean
        // horizontal channel on the right (20 rows) is wider than the vertical gutter, so the
        // detector splits the horizontal row separator first, then row 1 into two columns — the
        // real page's device path (horizontal split → `mergeDiagonalSpanningPanels`).
        fill(luma, 33, 400, 504, 420, dark) // left-side bridge across the gutter band (x33-503)

        // Row 3: three dark panels (clean ~22-row gutter above, ~20 below — separate row bands).
        fill(luma, 32, 755, 327, 1070, dark) // KRASH  (x32-326)
        fill(luma, 338, 755, 637, 1070, dark) // BASH   (x338-636)
        fill(luma, 647, 755, 946, 1070, dark) // GONG   (x647-945)

        // Row 4: two dark panels.
        fill(luma, 32, 1090, 327, 1403, dark) // CRUNCH (x32-326)
        fill(luma, 338, 1090, 945, 1403, dark) // wide   (x338-944)

        return PixelGrid(pageW, pageH, luma)
    }

    private fun List<PanelRegion>.hasPanel(x: Int, y: Int, w: Int, h: Int, tol: Int = 20): Boolean =
        any { abs(it.x - x) <= tol && abs(it.y - y) <= tol && abs(it.width - w) <= tol && abs(it.height - h) <= tol }

    @Test
    fun issue1487SplitsRow1FromFullWidthRow2() {
        val result = detector.detect(page(), pageIndex = 22, originalWidth = pageW, originalHeight = pageH)
        val panels = result.panels

        assertEquals(
            PanelSource.Auto,
            result.source,
            "a clear multi-panel page must be detected, not collapsed to Fallback; panels=$panels",
        )

        // No panel may span rows 1 AND 2: the bug produced a tall merged left panel (h≈655).
        assertTrue(
            panels.none { it.y < 410 && it.y + it.height > 500 && it.width < pageW / 2 },
            "no narrow panel may span the row-1/row-2 boundary (the merged-left bug); panels=$panels",
        )

        // The three top-half panels at their measured positions.
        assertTrue(panels.hasPanel(33, 78, 471, 322), "row1-left panel missing; panels=$panels")
        assertTrue(panels.hasPanel(517, 78, 431, 322), "row1-right panel missing; panels=$panels")
        assertTrue(panels.hasPanel(33, 411, 915, 322), "full-width row2 panel missing; panels=$panels")

        // The bottom rows must remain intact (unchanged by the fix).
        assertTrue(panels.hasPanel(32, 745, 295, 325), "row3-left (KRASH) missing; panels=$panels")
        assertTrue(panels.hasPanel(338, 746, 299, 324), "row3-middle (BASH) missing; panels=$panels")
        assertTrue(panels.hasPanel(647, 745, 299, 325), "row3-right (GONG) missing; panels=$panels")
        assertTrue(panels.hasPanel(32, 1080, 295, 323), "row4-left (CRUNCH) missing; panels=$panels")
        assertTrue(panels.hasPanel(338, 1081, 607, 322), "row4-right (wide) missing; panels=$panels")

        assertEquals(8, panels.size, "expected the eight-panel layout (3 top + 3 + 2); got ${panels.size}: $panels")
    }
}
