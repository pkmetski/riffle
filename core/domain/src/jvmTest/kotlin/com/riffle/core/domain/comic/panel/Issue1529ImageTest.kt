package com.riffle.core.domain.comic.panel

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Image counterpart to [Issue1529RegressionTest]: runs the detector against the committed, versioned
 * synthetic PNG `issue-1529-interlocking-sealed-gutter.png` (rendered from the same geometry as the
 * procedural `page()` in the commonTest), decoded exactly as the device decodes a page (full-res BT.601
 * luma). Below a clean three-panel montage the story is an interlocking layout whose inter-panel seams
 * are sealed at T-junctions (not border-connected) and whose vertical gutter staggers across the
 * horizontal boundary; the primary strategy emits the story as one merged panel, and the tall-suspicious
 * energy guillotine recovers the five real story panels. The real copyrighted page never enters the
 * repo — only this render.
 */
class Issue1529ImageTest {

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
    fun syntheticInterlockingSealedGutterPageRecoversEightPanels() {
        val grid = loadRawFixture("panel-detection-fixtures/issue-1529-interlocking-sealed-gutter.png")
        val result = detector.detect(grid, pageIndex = 23, originalWidth = grid.width, originalHeight = grid.height)
        val panels = result.panels

        assertEquals(PanelSource.Auto, result.source, "panels=$panels")
        assertEquals(8, panels.size, "expected 3 montage + 5 interlocking story panels; got ${panels.size}: $panels")

        assertTrue(panels.hasPanel(28, 18, 199, 224), "top-left montage panel missing: $panels")
        assertTrue(panels.hasPanel(238, 18, 209, 224), "top-middle montage panel missing: $panels")
        assertTrue(panels.hasPanel(453, 18, 199, 224), "top-right montage panel missing: $panels")

        assertTrue(panels.hasPanel(22, 248, 303, 405), "tall-left column missing (story still merged?): $panels")
        assertTrue(panels.hasPanel(325, 248, 333, 199), "top-right story panel missing: $panels")
        assertTrue(panels.hasPanel(325, 447, 333, 206), "mid-right story panel missing: $panels")
        assertTrue(panels.hasPanel(22, 653, 355, 245), "bottom-left story panel missing: $panels")
        assertTrue(panels.hasPanel(377, 653, 281, 245), "bottom-right story panel missing: $panels")
    }
}
