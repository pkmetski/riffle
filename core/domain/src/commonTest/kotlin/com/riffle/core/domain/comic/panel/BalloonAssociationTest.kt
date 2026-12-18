package com.riffle.core.domain.comic.panel

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BalloonAssociationTest {

    private data class Balloon(val cx: Int, val cy: Int, val rx: Int, val ry: Int)

    private val detector = PanelDetector()

    private fun twoPanelPage(balloons: List<Balloon>, size: Int = PAGE_SIZE): PixelGrid {
        val luma = ByteArray(size * size)
        for (y in 0 until size) for (x in 0 until size) {
            val inPanel = y in MARGIN until size - MARGIN &&
                (x in MARGIN until LEFT_END || x in RIGHT_START until size - MARGIN)
            luma[y * size + x] = (if (inPanel) PANEL else BACKGROUND).toByte()
        }
        for (b in balloons) drawBalloon(luma, size, b)
        return PixelGrid(size, size, luma)
    }

    private fun drawBalloon(luma: ByteArray, size: Int, b: Balloon) {
        for (y in 0 until size) for (x in 0 until size) {
            val dx = (x - b.cx).toDouble() / b.rx
            val dy = (y - b.cy).toDouble() / b.ry
            val e = dx * dx + dy * dy
            if (e > 1.0) continue
            val letter = e < TEXT_AREA && (x - b.cx + 1000) % STRIDE < BLOB && (y - b.cy + 1000) % STRIDE < BLOB
            luma[y * size + x] = (if (e > RIM_INNER || letter) RIM else FILL).toByte()
        }
    }

    private fun detect(grid: PixelGrid) = detector.detect(grid, 0, grid.width, grid.height)

    private fun overflowingBalloon() = Balloon(560, 500, 90, 60)

    @Test
    fun `balloon overflowing into a neighbour grows the owner crop left`() {
        val result = detect(twoPanelPage(listOf(overflowingBalloon())))
        val (left, right) = result.panels
        assertNull(left.crop)
        val crop = assertNotNull(right.crop)
        assertTrue(crop.x < right.x, "crop.x ${crop.x} should reach left of ${right.x}")
        assertTrue(crop.x <= 480, "crop.x ${crop.x} should reach the balloon left edge")
        assertTrue(crop.right >= right.right, "crop must still contain the artwork")
    }

    @Test
    fun `artwork geometry is identical with and without the balloon`() {
        val plain = detect(twoPanelPage(emptyList())).panels.map { it.copy(crop = null) }
        val withBalloon = detect(twoPanelPage(listOf(overflowingBalloon()))).panels.map { it.copy(crop = null) }
        assertEquals(plain, withBalloon)
    }

    @Test
    fun `in panel balloon leaves crop null`() {
        val result = detect(twoPanelPage(listOf(Balloon(750, 500, 90, 60))))
        assertTrue(result.panels.all { it.crop == null }, "${result.panels}")
    }

    @Test
    fun `balloon overlapping two panels equally goes to the lower index`() {
        val result = detect(twoPanelPage(listOf(Balloon(499, 500, 91, 60))))
        val (left, right) = result.panels
        assertNotNull(left.crop)
        assertNull(right.crop)
    }

    @Test
    fun `page with no balloons has all crop null`() {
        val result = detect(twoPanelPage(emptyList()))
        assertEquals(2, result.panels.size)
        assertTrue(result.panels.all { it.crop == null })
    }

    @Test
    fun `grid null path leaves all crop null`() {
        val grid = twoPanelPage(listOf(overflowingBalloon()))
        val mask = PanelMaskBinarizer(PanelDetectionConfig()).binarize(grid)
        assertNotNull(mask)
        val result = detector.detect(mask, 0, grid.width, grid.height)
        assertEquals(PanelSource.Auto, result.source)
        assertTrue(result.panels.all { it.crop == null })
    }

    @Test
    fun `crop box stays within page bounds`() {
        val grid = twoPanelPage(listOf(Balloon(900, 500, 95, 60)))
        for (scale in listOf(1, 2)) {
            val w = grid.width * scale
            val h = grid.height * scale
            val result = detector.detect(grid, 0, w, h)
            val crop = assertNotNull(result.panels.last().crop)
            assertTrue(crop.x >= 0 && crop.y >= 0, "$crop")
            assertTrue(crop.right <= w && crop.bottom <= h, "$crop in ${w}x$h")
            assertTrue(crop.width > 0 && crop.height > 0)
            assertTrue(crop.right >= 985 * scale, "crop must reach the balloon right edge: $crop")
        }
    }

    private companion object {
        const val PAGE_SIZE = 1000
        const val MARGIN = 40
        const val LEFT_END = 460
        const val RIGHT_START = 539
        const val PANEL = 60
        const val BACKGROUND = 235
        const val FILL = 245
        const val RIM = 20
        const val RIM_INNER = 0.90
        const val TEXT_AREA = 0.6
        const val STRIDE = 9
        const val BLOB = 3
    }
}
