package com.riffle.core.domain.comic.panel

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BalloonDetectorTest {

    private data class Oval(
        val cx: Int,
        val cy: Int,
        val rx: Int,
        val ry: Int,
        val fill: Int = WHITE,
        val textStride: Int? = TEXT_STRIDE,
    )

    private fun grid(w: Int, h: Int, draw: (Int, Int) -> Int): PixelGrid {
        val luma = ByteArray(w * h)
        for (y in 0 until h) for (x in 0 until w) luma[y * w + x] = draw(x, y).toByte()
        return PixelGrid(w, h, luma)
    }

    private fun ellipseValue(o: Oval, x: Int, y: Int): Double {
        val dx = (x - o.cx).toDouble() / o.rx
        val dy = (y - o.cy).toDouble() / o.ry
        return dx * dx + dy * dy
    }

    private fun lumaAt(ovals: List<Oval>, x: Int, y: Int): Int {
        for (o in ovals) {
            val e = ellipseValue(o, x, y)
            if (e > 1.0) continue
            if (e > RIM_INNER) return RIM
            val s = o.textStride
            val insideTextArea = e < TEXT_AREA
            if (s != null && insideTextArea && (x - o.cx + 1000) % s < BLOB && (y - o.cy + 1000) % s < BLOB) return RIM
            return o.fill
        }
        return PAGE
    }

    private fun page(ovals: List<Oval>) = grid(PAGE_SIZE, PAGE_SIZE) { x, y -> lumaAt(ovals, x, y) }

    private fun detect(ovals: List<Oval>, config: PanelDetectionConfig = PanelDetectionConfig()) =
        BalloonDetector(config).detect(page(ovals))

    @Test
    fun `detects a rimmed bright oval with lettering as a balloon`() {
        val oval = Oval(500, 500, 90, 60)
        val boxes = detect(listOf(oval))
        assertEquals(1, boxes.size)
        val b = boxes.single()
        assertTrue(abs(b.minX - (oval.cx - oval.rx)) <= 6, "minX ${b.minX}")
        assertTrue(abs(b.maxX - (oval.cx + oval.rx)) <= 6, "maxX ${b.maxX}")
        assertTrue(abs(b.minY - (oval.cy - oval.ry)) <= 6, "minY ${b.minY}")
        assertTrue(abs(b.maxY - (oval.cy + oval.ry)) <= 6, "maxY ${b.maxY}")
    }

    @Test
    fun `ignores a bright region without lettering`() {
        assertEquals(0, detect(listOf(Oval(500, 500, 90, 60, textStride = null))).size)
    }

    @Test
    fun `ignores tiny letter-counter specks`() {
        val g = grid(PAGE_SIZE, PAGE_SIZE) { x, y ->
            val inGlyphCell = x in 100..800 && y in 100..400 && x % 12 < 6 && y % 12 < 6
            val counter = x % 12 in 2..3 && y % 12 in 2..3
            if (inGlyphCell && !counter) RIM else WHITE
        }
        assertEquals(0, BalloonDetector().detect(g).size)
    }

    @Test
    fun `detects two separate balloons`() {
        assertEquals(2, detect(listOf(Oval(300, 300, 90, 60), Oval(700, 700, 80, 55))).size)
    }

    @Test
    fun `brightThreshold boundary accepts luma 201 and rejects luma 200`() {
        assertEquals(1, detect(listOf(Oval(500, 500, 90, 60, fill = 201))).size)
        assertEquals(0, detect(listOf(Oval(500, 500, 90, 60, fill = 200))).size)
    }

    @Test
    fun `minAreaFraction boundary accepts just above and rejects just below`() {
        assertEquals(1, detect(listOf(Oval(500, 500, 40, 30))).size)
        assertEquals(0, detect(listOf(Oval(500, 500, 30, 24))).size)
    }

    @Test
    fun `textMinDensity boundary accepts sparse enough lettering and rejects sparser`() {
        assertEquals(1, detect(listOf(Oval(500, 500, 90, 60, textStride = 9))).size)
        assertEquals(0, detect(listOf(Oval(500, 500, 90, 60, textStride = 40))).size)
    }

    @Test
    fun `rejects a page-sized bright region as too large`() {
        assertEquals(0, detect(listOf(Oval(500, 500, 480, 480))).size)
    }

    @Test
    fun `rejects a near-solid dark interior as too dense`() {
        assertEquals(0, detect(listOf(Oval(500, 500, 90, 60, textStride = 1))).size)
    }

    @Test
    fun `rejects a thin L-shaped region as insufficiently filled`() {
        val g = grid(PAGE_SIZE, PAGE_SIZE) { x, y ->
            when {
                inL(x, y, 0) -> if (x % 9 < BLOB && y % 9 < BLOB) RIM else WHITE
                inL(x, y, 3) -> RIM
                else -> PAGE
            }
        }
        assertEquals(0, BalloonDetector().detect(g).size)
    }

    private fun inL(x: Int, y: Int, pad: Int): Boolean {
        val inBox = x in (400 - pad)..(599 + pad) && y in (400 - pad)..(599 + pad)
        val inArms = x < 450 + pad || y >= 550 - pad
        return inBox && inArms
    }

    private companion object {
        const val PAGE_SIZE = 1000
        const val PAGE = 128
        const val WHITE = 245
        const val RIM = 20
        const val RIM_INNER = 0.90
        const val TEXT_AREA = 0.6
        const val BLOB = 3
        const val TEXT_STRIDE = 9
    }
}
