package com.riffle.core.domain.comic.panel

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Image counterpart to [Issue1534RegressionTest]: it runs the detector against the committed,
 * versioned synthetic PNG `issue-1534-merged-columns-p4.png` (rendered from the same geometry as the
 * procedural `page()` in the commonTest) decoded exactly as the device decodes a page (full-res
 * BT.601 luma). The real page is a 3-column top row, a full-width middle panel set off only by a dark
 * frame line (no white gutter), and a 2-panel bottom row. Because the top column gutters are bridged
 * by art and the top/middle boundary has no white gutter, the primary strategy merges the first two
 * top columns into one wide 2-D block and runs the columns down through the middle, emitting a wrong
 * 5-panel layout; [MergedPanelRecoveryStrategy] recovers the six real panels. The real copyrighted
 * page never enters the repo — only this render.
 */
class Issue1534ImageTest {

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

    private fun List<PanelRegion>.hasPanel(x: Int, y: Int, w: Int, h: Int, tol: Int = 24): Boolean =
        any { abs(it.x - x) <= tol && abs(it.y - y) <= tol && abs(it.width - w) <= tol && abs(it.height - h) <= tol }

    @Test
    fun syntheticMergedColumnsPageRecoversSixPanels() {
        val grid = loadRawFixture("panel-detection-fixtures/issue-1534-merged-columns-p4.png")
        val result = detector.detect(grid, pageIndex = 4, originalWidth = grid.width, originalHeight = grid.height)
        val panels = result.panels

        assertEquals(PanelSource.Auto, result.source, "panels=$panels")
        assertEquals(6, panels.size, "expected the six-panel layout; got ${panels.size}: $panels")

        assertTrue(panels.hasPanel(28, 38, 221, 403), "top-left column missing: $panels")
        assertTrue(panels.hasPanel(251, 38, 176, 403), "top-middle column missing: $panels")
        assertTrue(panels.hasPanel(448, 38, 224, 403), "top-right column missing: $panels")
        assertTrue(panels.hasPanel(28, 441, 644, 182), "full-width middle panel missing: $panels")
        assertTrue(panels.hasPanel(28, 623, 436, 259), "bottom-left panel missing: $panels")
        assertTrue(panels.hasPanel(468, 623, 204, 259), "bottom-right panel missing: $panels")
    }
}
