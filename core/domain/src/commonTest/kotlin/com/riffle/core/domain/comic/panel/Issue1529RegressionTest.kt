package com.riffle.core.domain.comic.panel

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Regression for issue #1529 (merged panels on an interlocking European-comic page). Below a clean
 * three-panel top montage, the story is a tall interlocking layout: a full-height left column beside a
 * stacked right column in the upper half, and a left/right pair in the lower half split at a DIFFERENT
 * x (a staggered vertical gutter). Every inter-panel gutter is a thin painted seam sealed at a
 * T-junction — not reachable from the page border — so flood-fill never enters it and the column
 * projection sees one full-width band. The primary strategy therefore emits the whole story as a single
 * merged panel.
 *
 * The fix (in [PrimaryPanelStrategy.gridByProjection]): a SUSPICIOUS full-width band that spans most of
 * the page height and has NO border-connected vertical gutter is re-segmented by a recursive luma-energy
 * X–Y cut ([PrimaryPanelStrategy.energyGuillotineBand]). Cutting horizontally first survives the
 * staggered vertical gutter — the upper/lower boundary is cut, then each half splits at its own vertical
 * seam. Shorter suspicious bands (genuine splash/banner rows) and bands whose gutter IS border-connected
 * (already recoverable by the existing flood-fill splitter) are left untouched, so no other layout
 * regresses.
 *
 * This fixture reproduces the measured geometry synthetically (no copyrighted art) with the same
 * deterministic formula as the committed PNG `issue-1529-interlocking-sealed-gutter.png` (loaded by the
 * jvmTest counterpart [Issue1529ImageTest]), so both must detect the same eight panels.
 */
class Issue1529RegressionTest {

    private val detector = PanelDetector()

    private val pageW = 680
    private val pageH = 920

    private fun ByteArray.rect(x0: Int, y0: Int, x1: Int, y1: Int, fn: (Int, Int) -> Int) {
        for (y in y0.coerceAtLeast(0) until y1.coerceAtMost(pageH)) {
            for (x in x0.coerceAtLeast(0) until x1.coerceAtMost(pageW)) {
                this[y * pageW + x] = fn(x, y).toByte()
            }
        }
    }

    private fun dark(x: Int, y: Int) = 30 + ((x * 7 + y * 13) % 24)
    private fun artA(x: Int, y: Int) = 60 + ((x * 5 + y * 3) % 40)
    private fun artB(x: Int, y: Int) = 90 + ((x * 3 + y * 7) % 50)

    private fun page(): PixelGrid {
        val luma = ByteArray(pageW * pageH) { 240.toByte() }
        val gut: (Int, Int) -> Int = { _, _ -> 236 }

        // Top montage: three panels with clean white gutters (recovered by the normal projection path).
        luma.rect(30, 20, 225, 240, ::dark)
        luma.rect(240, 20, 445, 240, ::artA)
        luma.rect(455, 20, 650, 240, ::artB)

        // Story block: fills edge-to-edge with dark art; interlocking panels are separated only by thin
        // bright seams that never reach the page margins — sealed, so flood-fill cannot enter and the
        // projection sees one full-width band.
        luma.rect(24, 250, 656, 896, ::dark)
        luma.rect(24, 250, 322, 648, ::artA)
        luma.rect(330, 250, 656, 648, ::artB)
        luma.rect(24, 654, 372, 896, ::artB)
        luma.rect(380, 654, 656, 896, ::artA)

        luma.rect(323, 262, 329, 644, gut) // upper vertical seam: tall-left | right stack
        luma.rect(336, 446, 650, 452, gut) // right-stack horizontal seam: top-right | mid-right
        luma.rect(373, 666, 379, 892, gut) // lower vertical seam: bottom-left | bottom-right (staggered)
        luma.rect(30, 649, 650, 653, gut)  // upper/lower horizontal boundary (sealed at the margins)

        return PixelGrid(pageW, pageH, luma)
    }

    private fun List<PanelRegion>.hasPanel(x: Int, y: Int, w: Int, h: Int, tol: Int = 24): Boolean =
        any { abs(it.x - x) <= tol && abs(it.y - y) <= tol && abs(it.width - w) <= tol && abs(it.height - h) <= tol }

    @Test
    fun issue1529RecoversInterlockingStoryPanelsFromSealedStaggeredGutter() {
        val result = detector.detect(page(), pageIndex = 23, originalWidth = pageW, originalHeight = pageH)
        val panels = result.panels

        assertEquals(PanelSource.Auto, result.source)
        assertEquals(8, panels.size, "expected 3 montage + 5 interlocking story panels, got $panels")

        // Montage.
        assertTrue(panels.hasPanel(28, 18, 199, 224), "top-left montage panel missing: $panels")
        assertTrue(panels.hasPanel(238, 18, 209, 224), "top-middle montage panel missing: $panels")
        assertTrue(panels.hasPanel(453, 18, 199, 224), "top-right montage panel missing: $panels")

        // Story: the merged band must split into the tall-left column, the stacked right pair, and the
        // lower pair whose gutter is staggered to a different x.
        assertTrue(panels.hasPanel(22, 248, 303, 405), "tall-left column missing (story still merged?): $panels")
        assertTrue(panels.hasPanel(325, 248, 333, 199), "top-right story panel missing: $panels")
        assertTrue(panels.hasPanel(325, 447, 333, 206), "mid-right story panel missing: $panels")
        assertTrue(panels.hasPanel(22, 653, 355, 245), "bottom-left story panel missing: $panels")
        assertTrue(panels.hasPanel(377, 653, 281, 245), "bottom-right story panel missing: $panels")
    }
}
