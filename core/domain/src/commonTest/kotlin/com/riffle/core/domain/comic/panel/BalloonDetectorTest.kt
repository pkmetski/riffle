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
        val noisyFill: Boolean = false,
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
            if (o.noisyFill) return if ((x + y) % 2 == 0) NOISE_LOW else NOISE_HIGH
            return o.fill
        }
        return PAGE
    }

    private fun page(ovals: List<Oval>) = grid(PAGE_SIZE, PAGE_SIZE) { x, y -> lumaAt(ovals, x, y) }

    private fun detect(ovals: List<Oval>, config: PanelDetectionConfig = PanelDetectionConfig()) =
        BalloonDetector(config).detect(page(ovals))

    @Test
    fun `detects a dark-outlined white oval with lettering as a balloon`() {
        val oval = Oval(500, 500, 90, 60)
        val boxes = detect(listOf(oval))
        assertEquals(1, boxes.size)
        val b = boxes.single()
        assertTrue(abs(b.minX - (oval.cx - oval.rx)) <= 8, "minX ${b.minX}")
        assertTrue(abs(b.maxX - (oval.cx + oval.rx)) <= 8, "maxX ${b.maxX}")
        assertTrue(abs(b.minY - (oval.cy - oval.ry)) <= 8, "minY ${b.minY}")
        assertTrue(abs(b.maxY - (oval.cy + oval.ry)) <= 8, "maxY ${b.maxY}")
    }

    @Test
    fun `detects a coloured balloon not just a white one`() {
        // Hue-agnostic: a mid-luma coloured fill (still above the dark-ink threshold) sealed by a
        // dark outline is a balloon just like a white one. This is the regression for v45's
        // brightness-only detector that missed non-white balloons entirely.
        assertEquals(1, detect(listOf(Oval(500, 500, 90, 60, fill = COLOURED_FILL))).size)
    }

    @Test
    fun `ignores a sealed region without lettering`() {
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
    fun `fill uniformity boundary rejects a noisy interior`() {
        // A sealed region whose fill varies wildly (high luma std) is artwork, not a balloon,
        // even when it carries glyph-sized ink blobs.
        assertEquals(0, detect(listOf(Oval(500, 500, 90, 60, noisyFill = true))).size)
    }

    @Test
    fun `minAreaFraction boundary accepts just above and rejects just below`() {
        assertEquals(1, detect(listOf(Oval(500, 500, 44, 30))).size)
        assertEquals(0, detect(listOf(Oval(500, 500, 20, 15))).size)
    }

    @Test
    fun `glyphCount boundary accepts enough glyphs and rejects too few`() {
        assertEquals(1, detect(listOf(Oval(500, 500, 90, 60, textStride = 11))).size)
        assertEquals(0, detect(listOf(Oval(500, 500, 90, 60, textStride = 70))).size)
    }

    @Test
    fun `rejects a page-sized region as too large`() {
        assertEquals(0, detect(listOf(Oval(500, 500, 480, 480))).size)
    }

    @Test
    fun `rejects a near-solid dark interior as having no sealed fill`() {
        assertEquals(0, detect(listOf(Oval(500, 500, 90, 60, textStride = 1))).size)
    }

    private companion object {
        const val PAGE_SIZE = 1000
        const val PAGE = 128
        const val WHITE = 245
        const val COLOURED_FILL = 165
        const val RIM = 20
        const val RIM_INNER = 0.90
        const val TEXT_AREA = 0.6
        const val BLOB = 3
        const val TEXT_STRIDE = 9
        const val NOISE_LOW = 130
        const val NOISE_HIGH = 240
    }
}
