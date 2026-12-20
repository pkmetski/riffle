package com.riffle.core.domain.comic.panel

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BalloonAssociationTest {

    private data class Balloon(val cx: Int, val cy: Int, val rx: Int, val ry: Int, val rim: Int = RIM)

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

    private fun stackedPanelsPage(balloon: Balloon): PixelGrid {
        val size = PAGE_SIZE
        val luma = ByteArray(size * size) { BACKGROUND.toByte() }
        for ((top, bottom) in STACK_ROWS) for (y in top until bottom) for (x in MARGIN until size - MARGIN) luma[y * size + x] = PANEL.toByte()
        drawBalloon(luma, size, balloon)
        return PixelGrid(size, size, luma)
    }

    private fun drawBalloon(luma: ByteArray, size: Int, b: Balloon) {
        for (y in 0 until size) for (x in 0 until size) {
            val dx = (x - b.cx).toDouble() / b.rx
            val dy = (y - b.cy).toDouble() / b.ry
            val e = dx * dx + dy * dy
            if (e > 1.0) continue
            val letter = e < TEXT_AREA && (x - b.cx + 1000) % STRIDE < BLOB && (y - b.cy + 1000) % STRIDE < BLOB
            luma[y * size + x] = (if (e > RIM_INNER || letter) b.rim else FILL).toByte()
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
        val grid = twoPanelPage(listOf(Balloon(499, 500, 91, 60)))
        val box = BalloonDetector().detect(grid).single()
        val rect = PanelRegion(box.minX, box.minY, box.maxX + 1 - box.minX, box.maxY + 1 - box.minY)
        val result = detect(grid)
        val (left, right) = result.panels
        assertEquals(left.overlapFraction(rect), right.overlapFraction(rect), "overlaps must be an exact tie")
        assertNotNull(left.crop)
        assertNull(right.crop)
    }

    @Test
    fun `balloon straddling a gutter found by the connected component path grows the owner crop`() {
        val result = detect(stackedPanelsPage(Balloon(500, 340, 80, 55)))
        val upper = result.panels.single { it.y < 100 }
        val middle = result.panels.single { it.y in 300..400 }
        val lower = result.panels.single { it.y > 700 }
        assertNull(upper.crop)
        assertNull(lower.crop)
        val crop = assertNotNull(middle.crop)
        assertTrue(crop.y < middle.y, "crop.y ${crop.y} should reach above ${middle.y}")
        assertEquals(middle.bottom, crop.bottom)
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
    fun `crop box reaches the page edge without exceeding it`() {
        val rightEdge = twoPanelPage(listOf(Balloon(904, 500, 95, 60)))
        val leftEdge = twoPanelPage(listOf(Balloon(95, 500, 95, 60)))
        for (scale in listOf(1, 2)) {
            val w = rightEdge.width * scale
            val h = rightEdge.height * scale
            val rightCrop = assertNotNull(detector.detect(rightEdge, 0, w, h).panels.last().crop)
            val leftCrop = assertNotNull(detector.detect(leftEdge, 0, w, h).panels.first().crop)
            assertTrue(rightCrop.right >= w - EDGE_SLACK * scale, "right crop must reach the page edge: $rightCrop")
            assertTrue(leftCrop.x <= EDGE_SLACK * scale, "left crop must reach the page edge: $leftCrop")
            for (crop in listOf(rightCrop, leftCrop)) {
                assertTrue(crop.x >= 0 && crop.y >= 0 && crop.right <= w && crop.bottom <= h, "$crop in ${w}x$h")
                assertTrue(crop.width > 0 && crop.height > 0)
            }
        }
    }

    private companion object {
        const val PAGE_SIZE = 1000
        val STACK_ROWS = listOf(40 to 300, 380 to 640, 720 to 960)
        const val MARGIN = 40
        const val EDGE_SLACK = 8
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
