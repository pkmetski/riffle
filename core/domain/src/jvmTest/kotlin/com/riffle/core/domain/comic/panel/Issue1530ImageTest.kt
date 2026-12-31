package com.riffle.core.domain.comic.panel

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Image counterpart to [Issue1530RegressionTest]: runs the detector against the committed, versioned
 * synthetic PNG `issue-1530-fullbleed-staggered-grid.png` (rendered from the same geometry as the
 * procedural `buildIssue1530Page()` in the commonTest), decoded exactly as the device decodes a page
 * (full-res BT.601 luma). The primary strategy merges the whole body into one panel;
 * [MergedPanelRecoveryStrategy]'s energy guillotine recovers the banner plus the four staggered-grid
 * panels. The real copyrighted page never enters the repo — only this render.
 */
class Issue1530ImageTest {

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
    fun syntheticFullBleedStaggeredGridPageRecoversFivePanels() {
        val grid = loadRawFixture("panel-detection-fixtures/issue-1530-fullbleed-staggered-grid.png")
        val result = detector.detect(grid, pageIndex = 24, originalWidth = grid.width, originalHeight = grid.height)
        val panels = result.panels

        assertEquals(PanelSource.Auto, result.source, "panels=$panels")
        assertEquals(5, panels.size, "expected 1 banner + 4 staggered-grid panels; got ${panels.size}: $panels")

        assertTrue(panels.hasPanel(4, 4, 552, 243), "top banner missing: $panels")
        assertTrue(panels.hasPanel(4, 247, 206, 268), "mid-left missing (still merged?): $panels")
        assertTrue(panels.hasPanel(210, 247, 346, 268), "mid-right missing: $panels")
        assertTrue(panels.hasPanel(4, 515, 278, 258), "lower-left missing: $panels")
        assertTrue(panels.hasPanel(282, 515, 274, 258), "lower-right missing: $panels")
    }
}
