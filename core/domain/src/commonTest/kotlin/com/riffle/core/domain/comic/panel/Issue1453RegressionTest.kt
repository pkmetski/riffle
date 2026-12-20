package com.riffle.core.domain.comic.panel

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Regression for issue #1453: a narrow SOLID-silhouette panel next to a wide OPEN (sparse) panel.
 *
 * The open right panel has no closing frame, so its border-reachable white background is itself
 * counted as flood-fill gutter. The vertical gutter run therefore starts at the true boundary (the
 * silhouette's right edge) but swallows the whole open panel, exceeding
 * [PanelDetectionConfig.internalGutterMaxFraction] and being rejected as a false gutter — so the two
 * panels merge into one full-width band. The fix splits a too-thick run at the edge adjacent to the
 * solid block (see `tryOneSidedSolidBlockSplit`).
 *
 * The fixture is a geometry-faithful synthetic grid (no copyrighted art): a 2-column top row, a
 * middle row with a solid-dark left block and an open right panel (white sky over a solid foreground
 * mass) separated by a thin channel bridged by art, and two more 2-column rows below. The
 * middle-row geometry (panel boxes, channel, bridges) mirrors the measured geometry of the reported
 * page: a left block ≈ x=53..226 and a right panel ≈ x=233..968 within a y=413..737 band.
 */
class Issue1453RegressionTest {

    private val detector = PanelDetector()

    private val light: Byte = 240.toByte()
    private val dark: Byte = 20.toByte()

    private val pageW = 1000
    private val pageH = 1500

    private fun rect(luma: ByteArray, x: Int, y: Int, w: Int, h: Int, color: Byte) {
        for (yy in y until (y + h).coerceAtMost(pageH)) {
            for (xx in x until (x + w).coerceAtMost(pageW)) {
                luma[yy * pageW + xx] = color
            }
        }
    }

    /**
     * Build the reported page. [leftBlockHolePitch] (when > 0) punches a grid of fully-enclosed white
     * holes into the solid left block, lowering its mean content below 1.0 without opening it to the
     * page border — so the left block's columns never join the flood-fill gutter run. Used by the
     * boundary tests to move the solid-block side across [Config.oneSidedGutterSolidBlockFraction].
     */
    private fun page(leftBlockHolePitch: Int = 0, leftBlockHoleSize: Int = 0): PixelGrid {
        val luma = ByteArray(pageW * pageH)
        luma.fill(light)

        // Row 1: two solid panels, clean centre gutter → non-suspicious.
        rect(luma, 54, 81, 450, 322, dark)
        rect(luma, 516, 81, 453, 322, dark)

        // Row 2 — solid-silhouette left block, right edge at x≈225.
        rect(luma, 54, 413, 172, 324, dark)
        if (leftBlockHolePitch > 0 && leftBlockHoleSize > 0) {
            var hy = 413 + 6
            while (hy + leftBlockHoleSize <= 413 + 324 - 6) {
                var hx = 54 + 6
                while (hx + leftBlockHoleSize <= 54 + 172 - 6) {
                    rect(luma, hx, hy, leftBlockHoleSize, leftBlockHoleSize, light)
                    hx += leftBlockHolePitch
                }
                hy += leftBlockHolePitch
            }
        }

        // Right panel — an OPEN scene with no closing frame, so its background is flood-fill
        // reachable (the trigger). An open upper band (white sky, y=415..571, reachable from the top
        // row gutter and right margin) over a dense foreground mass keeps EVERY column ≥ 30%
        // reachable white while the solid foreground prevents any internal vertical gutter.
        rect(luma, 233, 573, 733, 139, dark) // dense foreground mass (y=573..711)

        // Channel bridges: a few strokes cross the thin channel (x≈226..232), raising its column
        // content above the projection gutter cutoff so the band reads as a single suspicious
        // full-width cell (as on the reported page). Kept thin so the channel stays mostly open.
        rect(luma, 226, 470, 60, 22, dark)
        rect(luma, 226, 520, 70, 24, dark)
        rect(luma, 226, 573, 70, 40, dark)

        // Row 3: two solid panels.
        rect(luma, 50, 749, 442, 324, dark)
        rect(luma, 503, 749, 462, 324, dark)

        // Row 4: two solid panels.
        rect(luma, 48, 1085, 462, 322, dark)
        rect(luma, 522, 1085, 442, 322, dark)

        return PixelGrid(pageW, pageH, luma)
    }

    private fun row2Panels(grid: PixelGrid): List<PanelRegion> {
        val result = detector.detect(grid, pageIndex = 13, originalWidth = pageW, originalHeight = pageH)
        assertEquals(PanelSource.Auto, result.source, "layout must be detected, not Fallback")
        return result.panels.filter { it.y + it.height / 2 in 413..737 }.sortedBy { it.x }
    }

    /**
     * Same solid-block + open-panel middle row, but stretched to span ≥ 95% of the page width (a
     * short full-width band). Used to pin the banner guard: this splash/banner-ambiguous geometry
     * must NOT be rescued-split.
     */
    private fun fullWidthBandPage(): PixelGrid {
        val luma = ByteArray(pageW * pageH)
        luma.fill(light)
        rect(luma, 54, 81, 450, 322, dark)
        rect(luma, 516, 81, 453, 322, dark)
        // Full-width middle band: left solid block at the far-left margin, open panel to the far-right.
        rect(luma, 15, 413, 172, 324, dark)
        rect(luma, 195, 573, 790, 139, dark) // open foreground mass over white sky, reaching x≈985
        rect(luma, 188, 470, 60, 22, dark)
        rect(luma, 188, 520, 70, 24, dark)
        rect(luma, 188, 573, 70, 40, dark)
        rect(luma, 50, 749, 442, 324, dark)
        rect(luma, 503, 749, 462, 324, dark)
        rect(luma, 48, 1085, 462, 322, dark)
        rect(luma, 522, 1085, 442, 322, dark)
        return PixelGrid(pageW, pageH, luma)
    }

    @Test
    fun solidLeftPanelDoesNotMergeWithOpenRightPanel() {
        val row2 = row2Panels(page())
        assertEquals(2, row2.size, "row 2 must split into a narrow left + wide right panel; got $row2")

        val leftPanel = row2[0]
        val rightPanel = row2[1]
        assertTrue(leftPanel.width < rightPanel.width, "left silhouette panel is the narrow one; got $row2")
        assertTrue(leftPanel.x <= 60, "left panel starts near the page's left margin; got $leftPanel")
        assertTrue(
            leftPanel.x + leftPanel.width in 200..260,
            "left panel's right edge is the silhouette boundary; got $leftPanel",
        )
        assertTrue(rightPanel.x in 205..265, "right panel starts just past the boundary; got $rightPanel")
    }

    @Test
    fun denseSilhouetteSideAboveThresholdStillSplits() {
        // Boundary (upper side of oneSidedGutterSolidBlockFraction = 0.75): a left block with sparse
        // enclosed holes stays well above 0.75 mean content, so the rescue still fires.
        // Holes: 8px on a 24px pitch → hole area ≈ (8/24)^2 ≈ 11% → mean content ≈ 0.89.
        val row2 = row2Panels(page(leftBlockHolePitch = 24, leftBlockHoleSize = 8))
        assertEquals(2, row2.size, "dense silhouette (≈0.89 > 0.75) must still split; got $row2")
        assertTrue(row2[0].width < row2[1].width, "left panel is the narrow one; got $row2")
    }

    @Test
    fun sparseLeftBlockBelowThresholdDoesNotSplit() {
        // Boundary (lower side of oneSidedGutterSolidBlockFraction = 0.75): perforating the left
        // block below 0.75 mean content makes it no longer a solid block, so the conservative rescue
        // declines and the band stays merged (the acceptable limitation — a non-silhouette block is
        // never force-split). Holes: 16px on a 24px pitch → hole area ≈ (16/24)^2 ≈ 44% → mean
        // content ≈ 0.56 (< 0.75). The holes are fully enclosed, so the left block's columns never
        // join the flood-fill gutter run and the split point is unchanged.
        val row2 = row2Panels(page(leftBlockHolePitch = 24, leftBlockHoleSize = 16))
        assertEquals(1, row2.size, "a perforated (non-silhouette) left block must NOT be split off; got $row2")
    }

    @Test
    fun fullWidthShortBandIsNotRescueSplit() {
        // Banner guard: the same solid-block + open-panel geometry, but as a short band spanning
        // ≥ 95% of the page width, is splash/banner-ambiguous (a title banner with a solid logo and
        // an open caption area). The rescue must decline so the banner is not force-split; such a
        // band is only ever split by the stricter genuine-full-height-gutter path. Pins the 0.95
        // width / 0.25 height banner guard in tryOneSidedSolidBlockSplit.
        val row2 = row2Panels(fullWidthBandPage())
        assertEquals(1, row2.size, "a full-width short band must NOT be rescue-split (banner guard); got $row2")
    }
}
