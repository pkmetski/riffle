package com.riffle.core.domain.comic.panel

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Image counterpart to [Issue1528RegressionTest]: it runs the detector against the committed,
 * versioned synthetic PNG `issue-1528-panel-cut-off-p25.png` (rendered from the same measured
 * geometry as the procedural `page()` in the commonTest) decoded exactly as the device decodes a
 * page (full-res BT.601 luma). The right panel's sloped bright region made the diagonal scan trace
 * a false slanted gutter and widen the top-left panel across the straight gutter; the fix keeps the
 * two top panels cleanly separated. The real copyrighted page never enters the repo — only this
 * render.
 */
class Issue1528ImageTest {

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
    fun syntheticPageImageKeepsTopPanelsSeparatedAtTheStraightGutter() {
        val grid = loadRawFixture("panel-detection-fixtures/issue-1528-panel-cut-off-p25.png")
        val result = detector.detect(grid, pageIndex = 25, originalWidth = grid.width, originalHeight = grid.height)
        val panels = result.panels

        assertEquals(PanelSource.Auto, result.source, "panels=$panels")
        assertEquals(9, panels.size, "expected the nine-panel layout; got ${panels.size}: $panels")

        assertTrue(panels.hasPanel(40, 79, 419, 336), "top-left panel missing or widened; panels=$panels")
        assertTrue(panels.hasPanel(485, 79, 432, 336), "top-right panel missing; panels=$panels")

        val topLeft = panels.single { it.y < 200 && it.x < 200 }
        val topRight = panels.single { it.y < 200 && it.x in 300..600 }
        assertTrue(
            topLeft.x + topLeft.width <= topRight.x,
            "top-left overran the straight gutter into the top-right panel: topLeft=$topLeft topRight=$topRight",
        )
    }
}
