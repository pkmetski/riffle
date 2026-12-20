package com.riffle.core.domain.comic.panel

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BalloonRegressionTest {

    private data class Band(val top: Int, val bottom: Int, val columns: List<IntRange>)

    private fun komga0ENEAY7X3R4E3Page18Geometry(): PixelGrid {
        val luma = ByteArray(PAGE_W * PAGE_H) { BACKGROUND.toByte() }
        for (band in BANDS) for (y in band.top until band.bottom) for (col in band.columns) for (x in col) {
            luma[y * PAGE_W + x] = PANEL.toByte()
        }
        drawBalloon(luma)
        return PixelGrid(PAGE_W, PAGE_H, luma)
    }

    private fun drawBalloon(luma: ByteArray) {
        for (y in BALLOON_TOP..BALLOON_BOTTOM) for (x in BALLOON_LEFT..BALLOON_RIGHT) {
            val dx = (x - BALLOON_CX).toDouble() / BALLOON_RX
            val dy = (y - BALLOON_CY).toDouble() / BALLOON_RY
            val e = dx * dx + dy * dy
            if (e > 1.0) continue
            val letter = e < TEXT_AREA && (x - BALLOON_CX + 1000) % STRIDE < BLOB && (y - BALLOON_CY + 1000) % STRIDE < BLOB
            luma[y * PAGE_W + x] = (if (e > RIM_INNER || letter) RIM else FILL).toByte()
        }
    }

    @Test
    fun `issue 1455 overflowing balloon extends the middle panel crop left`() {
        val grid = komga0ENEAY7X3R4E3Page18Geometry()
        val result = PanelDetector().detect(grid, 0, grid.width, grid.height)
        assertEquals(PanelSource.Auto, result.source)

        val rowThree = result.panels.filter { it.y >= ROW_THREE_TOP - TOLERANCE }.sortedBy { it.x }
        assertEquals(3, rowThree.size, "row-3 panels: ${result.panels}")
        val (left, middle, right) = rowThree

        assertTrue(abs(middle.x - MIDDLE_ARTWORK_X) <= TOLERANCE, "middle artwork x ${middle.x}")
        assertTrue(middle.cropBox.x <= BALLOON_REACH_BOUND, "middle cropBox.x ${middle.cropBox.x}")
        assertTrue(middle.cropBox.x < left.right, "middle cropBox.x ${middle.cropBox.x} must reach into left panel ending at ${left.right}")
        assertTrue(middle.cropBox.right >= middle.right, "crop must still contain the artwork")
        assertNull(left.crop, "left panel must not own the balloon: $left")
        assertNull(right.crop, "right panel must not own the balloon: $right")
        assertNotNull(middle.crop)
    }

    private companion object {
        const val PAGE_W = 992
        const val PAGE_H = 1488
        const val ROW_THREE_TOP = 745
        const val MIDDLE_ARTWORK_X = 397
        const val BALLOON_REACH_BOUND = 360
        const val TOLERANCE = 15

        val BANDS = listOf(
            Band(30, 360, listOf(25 until 940)),
            Band(380, 725, listOf(25 until 500, 510 until 940)),
            Band(ROW_THREE_TOP, 1450, listOf(25 until 385, 397 until 700, 710 until 940)),
        )

        const val BALLOON_LEFT = 334
        const val BALLOON_RIGHT = 700
        const val BALLOON_TOP = 755
        const val BALLOON_BOTTOM = 865
        const val BALLOON_CX = (BALLOON_LEFT + BALLOON_RIGHT) / 2
        const val BALLOON_CY = (BALLOON_TOP + BALLOON_BOTTOM) / 2
        const val BALLOON_RX = (BALLOON_RIGHT - BALLOON_LEFT) / 2
        const val BALLOON_RY = (BALLOON_BOTTOM - BALLOON_TOP) / 2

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
