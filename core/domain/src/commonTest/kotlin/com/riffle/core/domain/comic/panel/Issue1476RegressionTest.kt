package com.riffle.core.domain.comic.panel

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Regression for issue #1476 (a 999x1500 action page that was reported as a false Fallback — the
 * detector returned one whole-page region although the page is a clear multi-panel layout).
 *
 * Root cause: the bottom row has two panels separated by a DIAGONAL gutter — a left panel whose
 * drawn corner juts down-right and a tall right panel whose artwork juts up-left. They are distinct
 * connected components (the slanted gutter walls them off), but their axis-aligned bounding boxes
 * overlap in a thin diagonal strip. That strip's overlap fraction (≈0.27) exceeds
 * [PanelDetectionConfig.overlapRejectFraction] (0.25), so the old sanity check discarded EVERY panel
 * on the page and fell back to whole-page — strictly worse than the slight bbox overlap.
 *
 * Fix: `resolveInterlockingOverlaps` clips a thin-strip overlap between diagonally-adjacent panels
 * at its midline so the pair becomes side-by-side, instead of collapsing the whole page to Fallback.
 *
 * The fixture is a geometry-faithful synthetic grid (no copyrighted art) built from the measured
 * page geometry: three top-row panels, a two-panel middle row, and a bottom section with a
 * left panel (A), a tall right panel (B) that interlocks with A across a slanted gutter, and a
 * bottom-left panel (C). A's bbox right edge ≈575 and B's bbox left edge ≈430 overlap across the
 * y=750..1077 band, reproducing the reported ≈0.27 overlap that triggered the Fallback.
 */
class Issue1476RegressionTest {

    private val detector = PanelDetector()

    private val light: Byte = 240.toByte()
    private val dark: Byte = 20.toByte()

    private val pageW = 999
    private val pageH = 1500

    private fun rect(luma: ByteArray, x0: Int, y0: Int, w: Int, h: Int, color: Byte) {
        for (yy in y0 until (y0 + h).coerceAtMost(pageH)) {
            for (xx in x0 until (x0 + w).coerceAtMost(pageW)) {
                if (xx >= 0 && yy >= 0) luma[yy * pageW + xx] = color
            }
        }
    }

    /**
     * Draw a few thin horizontal dark strokes across the 10px gutter centred at [gx], spanning
     * [yTop, yBottom], leaving white gaps between them so flood fill still passes but the column's
     * summed content rises above the projection gutter cutoff.
     */
    private fun bridgeColumn(luma: ByteArray, gx: Int, yTop: Int, yBottom: Int) {
        var y = yTop + 20
        while (y < yBottom - 20) {
            rect(luma, gx - 10, y, 30, 6, dark)
            y += 70
        }
    }

    /** Fill the horizontal span [xStart, xEnd) on a single row with [color]. */
    private fun span(luma: ByteArray, xStart: Int, xEnd: Int, y: Int, color: Byte) {
        if (y < 0 || y >= pageH) return
        for (xx in xStart.coerceAtLeast(0) until xEnd.coerceAtMost(pageW)) {
            luma[y * pageW + xx] = color
        }
    }

    private fun page(): PixelGrid {
        val luma = ByteArray(pageW * pageH)
        luma.fill(light)

        // All inter-panel gutters are ~10px — narrower than projectionMinBandThickness (15px) — so
        // the projection detector treats every row as "suspicious" and hands the page to the CC
        // (flood-fill) path, exactly as the reported page did. Flood fill still separates the
        // panels through the thin gutters.

        // Row 1: three panels, 10px column gutters.
        rect(luma, 30, 85, 213, 322, dark)
        rect(luma, 253, 85, 213, 322, dark)
        rect(luma, 476, 85, 470, 322, dark)

        // Row 2: two panels, 10px column gutter.
        rect(luma, 30, 418, 449, 324, dark)
        rect(luma, 489, 418, 457, 324, dark)

        // Thin art bridges cross each column gutter (a few strokes with white gaps between them),
        // as speech balloons / bleeding art do on a painted page: they lift the gutter's summed
        // column content above the projection cutoff, so EVERY row reads as a suspicious full-width
        // band and the page is handed to the CC (flood-fill) path — the device path for this page.
        // Flood fill still separates the panels through the white gaps left between the bridges.
        for (gx in intArrayOf(243, 466)) bridgeColumn(luma, gx, 85, 407)
        bridgeColumn(luma, 479, 418, 742)

        // Bottom section. A (left) and B (tall right) interlock across a slanted gutter that
        // descends from upper-right (x≈585 at y=750) to lower-left (x≈415 at y=1077). A keeps the
        // diagonal to its right; B keeps it to its left; a ~10px white channel separates them. The
        // slant makes A's bbox jut right (max at the top) and B's bbox jut left (min at the
        // bottom) so their axis-aligned boxes overlap by ≈0.27 — the reported trigger.
        val gutterHalf = 5
        val topY = 750
        val botY = 1077
        for (y in topY..botY) {
            val t = (y - topY).toDouble() / (botY - topY)
            val center = (585 - 170 * t).toInt()
            span(luma, 30, center - gutterHalf, y, dark)
            span(luma, center + gutterHalf, 946, y, dark)
        }

        // B continues as a tall panel below A, down to y=1411, with a ~10px vertical gutter to C.
        for (y in (botY + 1)..1411) {
            span(luma, 450, 946, y, dark)
        }

        // C: bottom-left panel, below A (horizontal gutter y=1077..1088) and left of B.
        rect(luma, 30, 1088, 410, 323, dark)

        return PixelGrid(pageW, pageH, luma)
    }

    @Test
    fun interlockingBottomPanelsDoNotCollapseToWholePageFallback() {
        val result = detector.detect(page(), pageIndex = 21, originalWidth = pageW, originalHeight = pageH)

        assertEquals(
            PanelSource.Auto,
            result.source,
            "a clear multi-panel page must be detected, not collapsed to a whole-page Fallback; " +
                "panels=${result.panels}",
        )
        assertTrue(
            result.panels.size >= 4,
            "the multi-panel layout must survive (≥4 panels); got ${result.panels.size}: ${result.panels}",
        )
        // No whole-page panel may remain.
        val pageArea = pageW.toLong() * pageH.toLong()
        assertTrue(
            result.panels.none { it.area().toDouble() / pageArea >= 0.9 },
            "no panel may cover the whole page; panels=${result.panels}",
        )
        // After resolution no pair may overlap by more than the reject fraction — the detector
        // would otherwise still have fallen back.
        for (i in result.panels.indices) {
            for (j in i + 1 until result.panels.size) {
                val a = result.panels[i]
                val b = result.panels[j]
                val smaller = if (a.area() <= b.area()) a else b
                val larger = if (a.area() <= b.area()) b else a
                assertTrue(
                    larger.overlapFraction(smaller) <= 0.25,
                    "panels must not overlap past the reject fraction after resolution; " +
                        "a=$a b=$b overlap=${larger.overlapFraction(smaller)}",
                )
            }
        }
        // The two interlocking panels (both start at the bottom-section top edge, y≈748) must be
        // clipped to a side-by-side pair: the left panel's right edge at or left of the tall right
        // panel's left edge, instead of the ≈0.27 bbox overlap that triggered the Fallback.
        val interlockRow = result.panels.filter { it.y in 735..760 }
        assertTrue(
            interlockRow.size >= 2,
            "the interlocking bottom row (top edge y≈748) must yield ≥2 side-by-side panels; " +
                "got $interlockRow; all=${result.panels}",
        )
        val leftBottom = interlockRow.minByOrNull { it.x }!!
        val rightBottom = interlockRow.maxByOrNull { it.x }!!
        assertTrue(
            leftBottom.x + leftBottom.width <= rightBottom.x + 4,
            "the interlocking pair must be clipped to side-by-side (no overlap); " +
                "left=$leftBottom right=$rightBottom",
        )
        // The tall right panel must survive as a real panel spanning both bottom rows (the big
        // crash panel), not be shrunk away by the clip.
        assertTrue(
            rightBottom.height >= pageH * 0.35 && rightBottom.width >= pageW * 0.3,
            "the tall right panel must remain large after the clip; got $rightBottom",
        )
    }
}
