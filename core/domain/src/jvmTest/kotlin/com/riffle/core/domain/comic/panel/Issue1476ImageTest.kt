package com.riffle.core.domain.comic.panel

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Image counterpart to [Issue1476RegressionTest]: it runs the detector against the committed,
 * versioned synthetic PNG `issue-1476-interlocking-fallback.png` (rendered from the same measured
 * geometry as the procedural `page()` in the commonTest) decoded exactly as the device decodes a
 * page (full-res BT.601 luma). It asserts the same eight panels are detected — proving the
 * regression holds on a real decoded raster, not only on an in-memory grid, while the real
 * copyrighted page never enters the repo.
 */
class Issue1476ImageTest {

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
    fun syntheticPageImageDetectsEightPanelsNotFallback() {
        val grid = loadRawFixture("panel-detection-fixtures/issue-1476-interlocking-fallback.png")
        val result = detector.detect(grid, pageIndex = 21, originalWidth = grid.width, originalHeight = grid.height)
        val panels = result.panels

        assertEquals(
            PanelSource.Auto,
            result.source,
            "the synthetic page image must be detected, not collapsed to a whole-page Fallback; panels=$panels",
        )
        assertEquals(8, panels.size, "the synthetic image must detect eight panels; got ${panels.size}: $panels")

        val pageArea = grid.width.toLong() * grid.height.toLong()
        assertTrue(
            panels.none { it.area().toDouble() / pageArea >= 0.9 },
            "no panel may cover the whole page; panels=$panels",
        )

        // The top row must be three separate panels — the two leftmost were previously merged.
        val topRow = panels.filter { it.y in 70..100 }.sortedBy { it.x }
        assertEquals(3, topRow.size, "the top row must be three panels (the first two were falsely merged); got $topRow")
        assertTrue(topRow[0].x + topRow[0].width <= topRow[1].x + 4, "top panels 1 and 2 must stay separate; got $topRow")

        // The same eight expected panels the procedural fixture pins.
        assertTrue(panels.hasPanel(28, 83, 252, 327), "top panel 1 (Donald) missing; panels=$panels")
        assertTrue(panels.hasPanel(289, 83, 213, 327), "top panel 2 (gunman) missing; panels=$panels")
        assertTrue(panels.hasPanel(510, 83, 438, 327), "top panel 3 (hogtied) missing; panels=$panels")
        assertTrue(panels.hasPanel(29, 416, 418, 329), "row2 left panel missing; panels=$panels")
        assertTrue(panels.hasPanel(455, 416, 493, 329), "row2 right panel missing; panels=$panels")
        assertTrue(panels.hasPanel(29, 748, 506, 331), "bottom GERONIMO panel missing; panels=$panels")
        assertTrue(panels.hasPanel(535, 748, 415, 664), "bottom tall big-crash panel missing; panels=$panels")
        assertTrue(panels.hasPanel(29, 1086, 506, 326), "bottom CRASH panel missing; panels=$panels")
    }
}
