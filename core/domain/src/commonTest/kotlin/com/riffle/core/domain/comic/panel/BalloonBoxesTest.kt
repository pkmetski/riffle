package com.riffle.core.domain.comic.panel

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BalloonBoxesTest {

    private fun colorImage(w: Int, h: Int, luma: (Int, Int) -> Int): ColorPageImage {
        val argb = IntArray(w * h) { i ->
            val v = luma(i % w, i / w) and 0xFF
            (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
        return ColorPageImage(w, h, argb)
    }

    private fun balloonLuma(cx: Int, cy: Int, rx: Int, ry: Int): (Int, Int) -> Int = { x, y ->
        val dx = (x - cx).toDouble() / rx
        val dy = (y - cy).toDouble() / ry
        val e = dx * dx + dy * dy
        when {
            e > 1.0 -> WHITE
            e > RIM_INNER -> RIM
            e < TEXT_AREA && (x - cx + 1000) % TEXT_STRIDE < BLOB && (y - cy + 1000) % TEXT_STRIDE < BLOB -> RIM
            else -> WHITE
        }
    }

    @Test
    fun detectsDrawnBalloonAndScalesToOriginalCoords() {
        // Decode space is 1000x1000; the original page is twice as large, so the returned rect
        // must be the detected oval bounds scaled by 2.
        val image = colorImage(1000, 1000, balloonLuma(cx = 500, cy = 500, rx = 90, ry = 60))
        val boxes = detectBalloonBoxes(image, imageWidth = 2000, imageHeight = 2000)
        assertEquals(1, boxes.size, "expected exactly one balloon, got $boxes")
        val b = boxes.single()
        // Oval spans decode-x [410, 590], decode-y [440, 560] → ×2 in original coords.
        assertTrue(kotlin.math.abs(b.x - 820) <= 24, "x=${b.x}")
        assertTrue(kotlin.math.abs(b.right - 1180) <= 24, "right=${b.right}")
        assertTrue(kotlin.math.abs(b.y - 880) <= 24, "y=${b.y}")
        assertTrue(kotlin.math.abs(b.bottom - 1120) <= 24, "bottom=${b.bottom}")
        assertTrue(b.width >= 1 && b.height >= 1)
    }

    @Test
    fun returnsEmptyForBlankImage() {
        val image = colorImage(400, 300) { _, _ -> WHITE }
        assertEquals(emptyList(), detectBalloonBoxes(image, imageWidth = 400, imageHeight = 300))
    }

    private companion object {
        const val WHITE = 245
        const val RIM = 20
        const val RIM_INNER = 0.90
        const val TEXT_AREA = 0.6
        const val BLOB = 3
        const val TEXT_STRIDE = 9
    }
}
