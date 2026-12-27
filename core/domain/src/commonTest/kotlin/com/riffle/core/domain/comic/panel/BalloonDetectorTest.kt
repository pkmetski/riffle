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
        val rimLuma: Int = RIM,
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
            if (e > RIM_INNER) return o.rimLuma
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
    fun `outline threshold seals a grey outline just below the cutoff`() {
        // #1517: an anti-aliased/faded grey outline (luma just under balloonOutlineThreshold=140)
        // must still form the sealing wall, so the balloon is recovered.
        assertEquals(1, detect(listOf(Oval(500, 500, 90, 60, rimLuma = 135))).size)
    }

    @Test
    fun `outline threshold leaves a too-light outline unsealed just above the cutoff`() {
        // A ring lighter than the cutoff is not wall, so the border flood-fill leaks into the
        // interior and the region is not a sealed balloon — the boundary must not fire here.
        assertEquals(0, detect(listOf(Oval(500, 500, 90, 60, rimLuma = 145))).size)
    }

    @Test
    fun `rejects a page-sized region as too large`() {
        assertEquals(0, detect(listOf(Oval(500, 500, 480, 480))).size)
    }

    @Test
    fun `detects a balloon on a high-resolution page where glyph blobs exceed the reference bounds`() {
        // Device pages decode far larger than the 1000px reference the glyph bounds are tuned at,
        // so a glyph's ink component covers more than balloonGlyphMaxArea absolute pixels. The
        // bounds (and dilation) must scale with the page long edge or the balloon is missed.
        val page = highResBalloonPage()
        assertEquals(1, BalloonDetector().detect(page).size)
        // Pin the scaling: with the reference pushed past the page long edge the scale collapses to
        // 1.0, the glyph blobs blow past the fixed max, and the balloon is lost — exactly the bug.
        val unscaled = PanelDetectionConfig(balloonReferenceLongEdge = 100_000)
        assertEquals(0, BalloonDetector(unscaled).detect(page).size)
    }

    private fun highResBalloonPage(): PixelGrid {
        val w = 600
        val h = 2000
        val cx = 300
        val cy = 1000
        val rx = 110
        val ry = 80
        val block = 24
        val stride = 48
        return grid(w, h) { x, y ->
            val dx = (x - cx).toDouble() / rx
            val dy = (y - cy).toDouble() / ry
            val e = dx * dx + dy * dy
            if (e > 1.0) return@grid WHITE
            if (e > RIM_INNER) return@grid RIM
            val inTextArea = x in (cx - 80)..(cx + 80) && y in (cy - 50)..(cy + 50)
            val inBlob = (x - (cx - 80)) % stride < block && (y - (cy - 50)) % stride < block
            if (inTextArea && inBlob) RIM else WHITE
        }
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
