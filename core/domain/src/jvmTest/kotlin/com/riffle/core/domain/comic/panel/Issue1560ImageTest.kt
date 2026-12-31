package com.riffle.core.domain.comic.panel

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Image counterpart to [Issue1560RegressionTest]: runs the detector against the committed, versioned
 * synthetic PNG `issue-1560-fullbleed-interlocking.png` (rendered from the same geometry as the
 * procedural `buildIssue1560Page()` in the commonTest), decoded exactly as the device decodes a page
 * (full-res BT.601 luma). The primary strategy merges the full-bleed splash and the interlocking lower
 * region into one panel; [MergedPanelRecoveryStrategy]'s energy guillotine recovers the five real panels.
 * The real copyrighted page never enters the repo — only this render.
 */
class Issue1560ImageTest {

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
    fun syntheticFullBleedInterlockingPageRecoversFivePanels() {
        val grid = loadRawFixture("panel-detection-fixtures/issue-1560-fullbleed-interlocking.png")
        val result = detector.detect(grid, pageIndex = 49, originalWidth = grid.width, originalHeight = grid.height)
        val panels = result.panels

        assertEquals(PanelSource.Auto, result.source, "panels=$panels")
        assertEquals(5, panels.size, "expected 1 banner + splash + 3 interlocking lower panels; got ${panels.size}: $panels")

        assertTrue(panels.hasPanel(4, 4, 632, 237), "top banner missing: $panels")
        assertTrue(panels.hasPanel(4, 241, 632, 273), "full-bleed middle splash missing (still merged?): $panels")
        assertTrue(panels.hasPanel(4, 514, 353, 195), "lower-left top missing: $panels")
        assertTrue(panels.hasPanel(357, 514, 279, 466), "tall-right column missing (split in two?): $panels")
        assertTrue(panels.hasPanel(4, 709, 353, 271), "lower-left bottom missing: $panels")
    }
}
