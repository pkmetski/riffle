package com.riffle.core.domain.comic.panel

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Image counterpart to [Issue1487RegressionTest]: it runs the detector against the committed,
 * versioned synthetic PNG `issue-1487-merged-row1-row2-p22.png` (rendered from the same measured
 * geometry as the procedural `page()` in the commonTest) decoded exactly as the device decodes a
 * page (full-res BT.601 luma). It asserts the same eight panels are detected — the two-column row 1
 * stays split from the single full-width row 2, proving the regression holds on a real decoded
 * raster, not only on an in-memory grid, while the real copyrighted page never enters the repo.
 */
class Issue1487ImageTest {

    private val detector = PanelDetector()

    private fun loadRawFixture(resourcePath: String): PixelGrid {
        val stream = javaClass.classLoader.getResourceAsStream(resourcePath)
            ?: error("Fixture not found on classpath: $resourcePath — ensure the file exists under core/domain/src/jvmTest/resources/")
        val img = stream.use { javax.imageio.ImageIO.read(it) }
            ?: error("Could not decode image at $resourcePath")
        val w = img.width
        val h = img.height
        val luma = ByteArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val rgb = img.getRGB(x, y)
                val r = (rgb shr 16) and 0xFF
                val g = (rgb shr 8) and 0xFF
                val b = rgb and 0xFF
                luma[y * w + x] = (0.299 * r + 0.587 * g + 0.114 * b).toInt().coerceIn(0, 255).toByte()
            }
        }
        return PixelGrid(w, h, luma)
    }

    private fun List<PanelRegion>.hasPanel(x: Int, y: Int, w: Int, h: Int, tol: Int = 20): Boolean =
        any { abs(it.x - x) <= tol && abs(it.y - y) <= tol && abs(it.width - w) <= tol && abs(it.height - h) <= tol }

    @Test
    fun syntheticPageImageSplitsRow1FromFullWidthRow2() {
        val grid = loadRawFixture("panel-detection-fixtures/issue-1487-merged-row1-row2-p22.png")
        val result = detector.detect(grid, pageIndex = 22, originalWidth = grid.width, originalHeight = grid.height)
        val panels = result.panels

        assertEquals(
            PanelSource.Auto,
            result.source,
            "the synthetic page image must be detected, not collapsed to a whole-page Fallback; panels=$panels",
        )

        // The bug produced a tall narrow left panel (h≈659) fusing row 1 with row 2.
        assertTrue(
            panels.none { it.y < 410 && it.y + it.height > 500 && it.width < grid.width / 2 },
            "no narrow panel may span the row-1/row-2 boundary (the merged-left bug); panels=$panels",
        )

        assertTrue(panels.hasPanel(33, 78, 471, 322), "row1-left panel missing; panels=$panels")
        assertTrue(panels.hasPanel(517, 78, 431, 322), "row1-right panel missing; panels=$panels")
        assertTrue(panels.hasPanel(33, 411, 915, 322), "full-width row2 panel missing; panels=$panels")
        assertTrue(panels.hasPanel(32, 745, 295, 325), "row3-left (KRASH) missing; panels=$panels")
        assertTrue(panels.hasPanel(338, 746, 299, 324), "row3-middle (BASH) missing; panels=$panels")
        assertTrue(panels.hasPanel(647, 745, 299, 325), "row3-right (GONG) missing; panels=$panels")
        assertTrue(panels.hasPanel(32, 1080, 295, 323), "row4-left (CRUNCH) missing; panels=$panels")
        assertTrue(panels.hasPanel(338, 1081, 607, 322), "row4-right (wide) missing; panels=$panels")

        assertEquals(8, panels.size, "expected the eight-panel layout (3 top + 3 + 2); got ${panels.size}: $panels")
    }
}
