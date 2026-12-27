package com.riffle.core.domain.comic.panel

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Issue1517RegressionTest {

    private data class Band(val top: Int, val bottom: Int, val columns: List<IntRange>)

    private fun page(): PixelGrid {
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
            luma[y * PAGE_W + x] = when {
                letter -> LETTER
                e > RIM_INNER -> OUTLINE_GREY
                else -> FILL
            }.toByte()
        }
    }

    private fun List<PanelRegion>.hasPanel(x: Int, y: Int, w: Int, h: Int, tol: Int = TOLERANCE): Boolean =
        any { abs(it.x - x) <= tol && abs(it.y - y) <= tol && abs(it.width - w) <= tol && abs(it.height - h) <= tol }

    @Test
    fun overflowingGreyOutlineBalloonExtendsTopRightPanelCrop() {
        val grid = page()
        val result = PanelDetector().detect(grid, 25, grid.width, grid.height)
        assertEquals(PanelSource.Auto, result.source, "panels=${result.panels}")
        assertEquals(9, result.panels.size, "panels=${result.panels}")

        assertTrue(result.panels.hasPanel(42, 81, 413, 332), "top-left panel missing; panels=${result.panels}")
        assertTrue(result.panels.hasPanel(487, 81, 428, 332), "top-right panel missing; panels=${result.panels}")

        val topRight = result.panels.single { it.y < 200 && it.x > 300 }

        // Detection geometry is untouched: the overflowing balloon must not widen the artwork box
        // (that would risk a Fallback). It may only grow the display crop.
        assertTrue(abs(topRight.x - OWNER_ARTWORK_X) <= TOLERANCE, "owner artwork x ${topRight.x}")
        assertTrue(abs(topRight.right - OWNER_ARTWORK_RIGHT) <= TOLERANCE, "owner artwork right ${topRight.right}")

        assertNotNull(topRight.crop, "the grey-outlined balloon must be detected and own the top-right panel")
        assertTrue(
            topRight.cropBox.x <= BALLOON_LEFT_BOUND,
            "crop must grow left to the balloon: cropBox.x=${topRight.cropBox.x}",
        )
        assertTrue(
            topRight.cropBox.right >= BALLOON_RIGHT_BOUND,
            "crop must grow right to the balloon: cropBox.right=${topRight.cropBox.right}",
        )
        assertTrue(topRight.cropBox.x < topRight.x, "crop must reach left of the artwork")
        assertTrue(topRight.cropBox.right > topRight.right, "crop must reach right of the artwork")

        result.panels.filter { it !== topRight }.forEach {
            assertNull(it.crop, "no other panel may own the balloon: $it")
        }
    }

    private companion object {
        const val PAGE_W = 999
        const val PAGE_H = 1500
        const val TOLERANCE = 18

        const val OWNER_ARTWORK_X = 487
        const val OWNER_ARTWORK_RIGHT = 915
        const val BALLOON_LEFT_BOUND = 478
        const val BALLOON_RIGHT_BOUND = 935

        val BANDS = listOf(
            Band(81, 413, listOf(42..452, 487..915)),
            Band(431, 743, listOf(36..294, 300..700, 710..958)),
            Band(761, 1072, listOf(43..457, 490..704, 727..958)),
            Band(1091, 1414, listOf(43..960)),
        )

        const val BALLOON_LEFT = 452
        const val BALLOON_RIGHT = 962
        const val BALLOON_TOP = 87
        const val BALLOON_BOTTOM = 160
        const val BALLOON_CX = (BALLOON_LEFT + BALLOON_RIGHT) / 2
        const val BALLOON_CY = (BALLOON_TOP + BALLOON_BOTTOM) / 2
        const val BALLOON_RX = (BALLOON_RIGHT - BALLOON_LEFT) / 2
        const val BALLOON_RY = (BALLOON_BOTTOM - BALLOON_TOP) / 2

        const val PANEL = 60
        const val BACKGROUND = 235
        const val FILL = 245
        const val OUTLINE_GREY = 130
        const val LETTER = 30
        const val RIM_INNER = 0.90
        const val TEXT_AREA = 0.6
        const val STRIDE = 9
        const val BLOB = 3
    }
}
