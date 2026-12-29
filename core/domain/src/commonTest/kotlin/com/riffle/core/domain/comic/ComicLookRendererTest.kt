package com.riffle.core.domain.comic

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ComicLookRendererTest {

    private val black = 0xFF000000.toInt()
    private val white = 0xFFFFFFFF.toInt()
    private val grey = 0xFF808080.toInt()

    private fun solid(w: Int, h: Int, color: Int) = IntArray(w * h) { color }

    private fun luma(c: Int): Double {
        val r = (c shr 16) and 0xFF
        val g = (c shr 8) and 0xFF
        val b = c and 0xFF
        return 0.299 * r + 0.587 * g + 0.114 * b
    }

    private fun inkRatio(a: IntArray): Double = a.count { luma(it) < 128 }.toDouble() / a.size

    @Test
    fun offLeavesPixelsUntouched() {
        val a = solid(16, 16, grey)
        val before = a.copyOf()
        ComicLookRenderer.render(a, 16, 16, ComicLook.OFF)
        assertContentEquals(before, a)
    }

    @Test
    fun degenerateDimensionsAreIgnored() {
        val a = solid(4, 4, black)
        val before = a.copyOf()
        ComicLookRenderer.render(a, 0, 4, ComicLook.HALFTONE)
        ComicLookRenderer.render(a, 4, 0, ComicLook.HALFTONE)
        assertContentEquals(before, a)
    }

    @Test
    fun halftoneProducesPaperAndInk() {
        // A mid-grey page screens to ~half-coverage dots, so both ink and paper remain visible.
        // Asserted at full strength; the shipped Low intensity blends only faintly toward the look.
        val a = solid(48, 48, grey)
        ComicLookRenderer.render(a, 48, 48, ComicLook.HALFTONE, strength = 1.0)
        assertTrue(a.any { luma(it) < 60 }, "expected ink dots")
        assertTrue(a.any { luma(it) > 180 }, "expected cream paper")
    }

    @Test
    fun darkerInputYieldsMoreInkCoverage() {
        val dark = solid(64, 64, 0xFF404040.toInt())
        val light = solid(64, 64, 0xFFC0C0C0.toInt())
        ComicLookRenderer.render(dark, 64, 64, ComicLook.HALFTONE, strength = 1.0)
        ComicLookRenderer.render(light, 64, 64, ComicLook.HALFTONE, strength = 1.0)
        assertTrue(inkRatio(dark) > inkRatio(light), "darker page should have larger dots")
    }

    @Test
    fun defaultStrengthBlendsTowardOriginal() {
        val original = grey
        val full = solid(48, 48, original)
        val half = solid(48, 48, original)
        ComicLookRenderer.render(full, 48, 48, ComicLook.HALFTONE, strength = 1.0)
        ComicLookRenderer.render(half, 48, 48, ComicLook.HALFTONE) // default 0.05
        var sawBlend = false
        for (i in half.indices) {
            val o = ((original shr 16) and 0xFF).toDouble()
            val f = ((full[i] shr 16) and 0xFF).toDouble()
            val expected = (o + (f - o) * ComicLookRenderer.DEFAULT_OVERLAY_STRENGTH)
            val actual = ((half[i] shr 16) and 0xFF).toDouble()
            assertTrue(abs(actual - expected) <= 1.5, "each channel blends original and full-strength by DEFAULT_OVERLAY_STRENGTH")
            if (f != o) sawBlend = true
        }
        assertTrue(sawBlend, "the effect must actually change some pixels to make the blend meaningful")
    }

    @Test
    fun halftoneCoarsenessIsResolutionInvariant() {
        val small = solid(200, 200, grey)
        val large = solid(800, 800, grey)
        ComicLookRenderer.render(small, 200, 200, ComicLook.HALFTONE)
        ComicLookRenderer.render(large, 800, 800, ComicLook.HALFTONE)
        assertTrue(
            abs(inkRatio(small) - inkRatio(large)) < 0.12,
            "dot pitch scales with page size, so coverage should be similar across resolutions",
        )
    }

    @Test
    fun halftoneIsDeterministic() {
        val a = IntArray(50 * 40) { (0xFF shl 24) or (it * 37 and 0xFFFFFF) }
        val b = a.copyOf()
        ComicLookRenderer.render(a, 50, 40, ComicLook.HALFTONE, strength = 1.0)
        ComicLookRenderer.render(b, 50, 40, ComicLook.HALFTONE, strength = 1.0)
        assertContentEquals(a, b)
    }

    @Test
    fun halftonePaperIsWarmerThanPureWhite() {
        val styled = solid(48, 48, grey)
        ComicLookRenderer.render(styled, 48, 48, ComicLook.HALFTONE, strength = 1.0)
        fun avgWarmth(a: IntArray): Int {
            val r = a.sumOf { (it shr 16) and 0xFF }
            val b = a.sumOf { it and 0xFF }
            return (r - b) / a.size
        }
        assertTrue(avgWarmth(styled) > 0, "cream halftone paper is a warmer tone than neutral grey")
    }

    @Test
    fun preservesPixelCount() {
        val a = solid(33, 21, grey)
        ComicLookRenderer.render(a, 33, 21, ComicLook.HALFTONE)
        assertEquals(33 * 21, a.size)
    }

    @Test
    fun outputStaysOpaque() {
        val a = solid(40, 40, grey)
        ComicLookRenderer.render(a, 40, 40, ComicLook.HALFTONE)
        assertTrue(a.all { ((it ushr 24) and 0xFF) == 0xFF }, "alpha must remain fully opaque")
    }

    @Test
    fun effectIntensityMapsLowMediumHighToRisingStrength() {
        assertEquals(0.0, ComicEffectIntensity.OFF.overlayStrength, 1e-9)
        assertEquals(ComicLookRenderer.DEFAULT_OVERLAY_STRENGTH, ComicEffectIntensity.LOW.overlayStrength, 1e-9)
        assertEquals(ComicLookRenderer.DEFAULT_OVERLAY_STRENGTH + 0.07, ComicEffectIntensity.MEDIUM.overlayStrength, 1e-9)
        assertEquals(ComicLookRenderer.DEFAULT_OVERLAY_STRENGTH + 0.15, ComicEffectIntensity.HIGH.overlayStrength, 1e-9)
        assertTrue(ComicEffectIntensity.OFF.overlayStrength < ComicEffectIntensity.LOW.overlayStrength)
        assertTrue(ComicEffectIntensity.LOW.overlayStrength < ComicEffectIntensity.MEDIUM.overlayStrength)
        assertTrue(ComicEffectIntensity.MEDIUM.overlayStrength < ComicEffectIntensity.HIGH.overlayStrength)
    }

    @Test
    fun offIntensityMapsToOffLookOthersToHalftone() {
        assertEquals(ComicLook.OFF, ComicEffectIntensity.OFF.asComicLook())
        assertEquals(ComicLook.HALFTONE, ComicEffectIntensity.LOW.asComicLook())
        assertEquals(ComicLook.HALFTONE, ComicEffectIntensity.MEDIUM.asComicLook())
        assertEquals(ComicLook.HALFTONE, ComicEffectIntensity.HIGH.asComicLook())
    }

    @Test
    fun selectionTreatsOffLookAsOffRegardlessOfStoredIntensity() {
        assertEquals(ComicEffectIntensity.OFF, comicEffectSelection(ComicLook.OFF, ComicEffectIntensity.HIGH))
        assertEquals(ComicEffectIntensity.MEDIUM, comicEffectSelection(ComicLook.HALFTONE, ComicEffectIntensity.MEDIUM))
    }

    @Test
    fun higherIntensityDeviatesFurtherFromOriginal() {
        fun deviation(intensity: ComicEffectIntensity): Long {
            val a = solid(64, 64, grey)
            ComicLookRenderer.render(a, 64, 64, ComicLook.HALFTONE, intensity.overlayStrength)
            return a.sumOf { kotlin.math.abs(((it shr 16) and 0xFF) - 0x80).toLong() }
        }
        val low = deviation(ComicEffectIntensity.LOW)
        val medium = deviation(ComicEffectIntensity.MEDIUM)
        val high = deviation(ComicEffectIntensity.HIGH)
        assertTrue(low < medium, "Medium must push further from the original than Low")
        assertTrue(medium < high, "High must push further from the original than Medium")
    }

    @Test
    fun paperWhiteGuttersStayUntouchedEvenAtHighestIntensity() {
        val a = solid(64, 64, white)
        ComicLookRenderer.render(a, 64, 64, ComicLook.HALFTONE, ComicEffectIntensity.HIGH.overlayStrength)
        assertTrue(a.all { it == white }, "pure-white gutters must not be tinted or dotted by the overlay")
    }

    @Test
    fun inkedArtIsStillStylizedWhileWhiteIsProtected() {
        val a = solid(64, 64, grey)
        ComicLookRenderer.render(a, 64, 64, ComicLook.HALFTONE, ComicEffectIntensity.HIGH.overlayStrength)
        assertTrue(a.any { it != grey }, "inked/mid-tone art must still receive the stylization")
    }
}
