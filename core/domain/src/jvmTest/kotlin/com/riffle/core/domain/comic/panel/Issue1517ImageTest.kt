package com.riffle.core.domain.comic.panel

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Image counterpart to [Issue1517RegressionTest]: it runs the detector against the committed,
 * versioned synthetic PNG `issue-1517-balloon-cut-off-p25.png` (rendered from the same measured
 * geometry as the procedural `page()` in the commonTest) decoded exactly as the device decodes a
 * page (full-res BT.601 luma). The top-row speech balloon has a mid-grey outline (luma ~130) that
 * the old luma-<115 wall could not seal, so the balloon was lost and the top-right panel crop cut
 * it off; the fixed wall threshold seals it and the owner's crop grows to include it while its
 * artwork box stays put. The real copyrighted page never enters the repo — only this render.
 */
class Issue1517ImageTest {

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

    private fun List<PanelRegion>.hasPanel(x: Int, y: Int, w: Int, h: Int, tol: Int = 18): Boolean =
        any { abs(it.x - x) <= tol && abs(it.y - y) <= tol && abs(it.width - w) <= tol && abs(it.height - h) <= tol }

    @Test
    fun syntheticPageImageGrowsTopRightCropToTheGreyOutlineBalloon() {
        val grid = loadRawFixture("panel-detection-fixtures/issue-1517-balloon-cut-off-p25.png")
        val result = detector.detect(grid, pageIndex = 25, originalWidth = grid.width, originalHeight = grid.height)
        val panels = result.panels

        assertEquals(PanelSource.Auto, result.source, "panels=$panels")
        assertEquals(9, panels.size, "panels=$panels")

        assertTrue(panels.hasPanel(42, 81, 413, 332), "top-left panel missing; panels=$panels")
        assertTrue(panels.hasPanel(487, 81, 428, 332), "top-right panel missing; panels=$panels")

        val topRight = panels.single { it.y < 200 && it.x > 300 }

        assertTrue(abs(topRight.x - 487) <= 18, "owner artwork x ${topRight.x}")
        assertTrue(abs(topRight.right - 915) <= 18, "owner artwork right ${topRight.right}")

        assertNotNull(topRight.crop, "the grey-outlined balloon must be detected and own the top-right panel")
        assertTrue(topRight.cropBox.x <= 478, "crop must grow left to the balloon: cropBox.x=${topRight.cropBox.x}")
        assertTrue(topRight.cropBox.right >= 935, "crop must grow right to the balloon: cropBox.right=${topRight.cropBox.right}")
        assertTrue(topRight.cropBox.x < topRight.x, "crop must reach left of the artwork")
        assertTrue(topRight.cropBox.right > topRight.right, "crop must reach right of the artwork")

        panels.filter { it !== topRight }.forEach {
            assertNull(it.crop, "no other panel may own the balloon: $it")
        }
    }
}
