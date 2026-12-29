package com.riffle.core.domain.comic

import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Bakes a [ComicLook] into a page bitmap's pixels in place (ADR 0066). Operates on packed-ARGB
 * ints (`0xAARRGGBB`) — the same layout the panel pipeline's `ColorPageImage` uses — so both
 * platforms feed it the pixels they already know how to extract and write back.
 *
 * The dot pitch is derived from the page's own long edge ([DOTS_ACROSS_LONG_EDGE]) rather than an
 * absolute pixel count, so the halftone coarseness reads consistently across scans of differing
 * resolution. Fully deterministic so a single `commonTest` pins both platforms.
 */
object ComicLookRenderer {

    private const val DOTS_ACROSS_LONG_EDGE = 240
    private const val MIN_CELL = 3
    private const val DOT_RADIUS_SCALE = 0.72

    /** How strongly the stylization replaces the original art; the rest is the untouched page. */
    const val DEFAULT_OVERLAY_STRENGTH = 0.05

    private const val PAPER_WHITE_LUMA = 240.0
    private const val INK_KNEE_LUMA = 205.0

    private val PAPER_HALFTONE = argb(0xF4, 0xEF, 0xE2)
    private val INK_HALFTONE = argb(0x14, 0x14, 0x14)

    fun render(
        argb: IntArray,
        width: Int,
        height: Int,
        look: ComicLook,
        strength: Double = DEFAULT_OVERLAY_STRENGTH,
    ) {
        if (look == ComicLook.OFF || strength <= 0.0) return
        if (width <= 0 || height <= 0 || argb.size < width * height) return
        val original = if (strength < 1.0) argb.copyOf() else null
        monochromeHalftone(argb, width, height)
        if (original != null) {
            for (i in 0 until width * height) {
                val localStrength = strength * inkWeight(lumaOf(original[i]))
                argb[i] = lerpColor(argb[i], original[i], 1.0 - localStrength)
            }
        }
    }

    private fun inkWeight(luma: Double): Double =
        ((PAPER_WHITE_LUMA - luma) / (PAPER_WHITE_LUMA - INK_KNEE_LUMA)).coerceIn(0.0, 1.0)

    private fun cellFor(width: Int, height: Int): Int =
        max(MIN_CELL, round(max(width, height).toDouble() / DOTS_ACROSS_LONG_EDGE).toInt())

    private fun monochromeHalftone(argb: IntArray, width: Int, height: Int) {
        val cell = cellFor(width, height)
        val luma = DoubleArray(width * height) { lumaOf(argb[it]) }
        for (i in 0 until width * height) argb[i] = PAPER_HALFTONE
        stampScreen(argb, width, height, cell, angleDeg = 15.0) { cx, cy ->
            val coverage = 1.0 - averageLuma(luma, width, height, cx, cy, cell) / 255.0
            Dot(radius = sqrt(max(0.0, coverage)) * cell * DOT_RADIUS_SCALE, ink = INK_HALFTONE)
        }
    }

    private inline fun stampScreen(
        argb: IntArray,
        width: Int,
        height: Int,
        cell: Int,
        angleDeg: Double,
        dotAt: (cx: Double, cy: Double) -> Dot,
    ) {
        val a = angleDeg * PI_OVER_180
        val ca = cos(a)
        val sa = sin(a)
        val halfW = width / 2.0
        val halfH = height / 2.0
        val diag = (hypot(width.toDouble(), height.toDouble()) / cell).toInt() + 2
        for (j in -diag..diag) {
            for (i in -diag..diag) {
                val lx = i * cell.toDouble()
                val ly = j * cell.toDouble()
                val cx = lx * ca - ly * sa + halfW
                val cy = lx * sa + ly * ca + halfH
                if (cx < -cell || cy < -cell || cx > width + cell || cy > height + cell) continue
                val dot = dotAt(cx, cy)
                if (dot.radius <= 0.01) continue
                stampDot(argb, width, height, cx, cy, dot.radius, dot.ink)
            }
        }
    }

    private fun stampDot(argb: IntArray, width: Int, height: Int, cx: Double, cy: Double, radius: Double, ink: Int) {
        val minX = max(0, (cx - radius - 1).toInt())
        val maxX = min(width - 1, (cx + radius + 1).toInt())
        val minY = max(0, (cy - radius - 1).toInt())
        val maxY = min(height - 1, (cy + radius + 1).toInt())
        for (y in minY..maxY) {
            for (x in minX..maxX) {
                val dist = hypot(x - cx, y - cy)
                val coverage = ((radius + 0.5) - dist).coerceIn(0.0, 1.0)
                if (coverage <= 0.0) continue
                val idx = y * width + x
                argb[idx] = lerpColor(argb[idx], ink, coverage)
            }
        }
    }

    private fun averageLuma(luma: DoubleArray, width: Int, height: Int, cx: Double, cy: Double, cell: Int): Double {
        val x0 = max(0, (cx - cell / 2.0).toInt())
        val y0 = max(0, (cy - cell / 2.0).toInt())
        val x1 = min(width - 1, (cx + cell / 2.0).toInt())
        val y1 = min(height - 1, (cy + cell / 2.0).toInt())
        if (x1 < x0 || y1 < y0) return 255.0
        var sum = 0.0
        var n = 0
        for (y in y0..y1) {
            val row = y * width
            for (x in x0..x1) {
                sum += luma[row + x]
                n++
            }
        }
        return if (n == 0) 255.0 else sum / n
    }

    private fun lumaOf(c: Int): Double = 0.299 * red(c) + 0.587 * green(c) + 0.114 * blue(c)

    private fun lerpColor(from: Int, to: Int, t: Double): Int = argb(
        lerp(red(from), red(to), t),
        lerp(green(from), green(to), t),
        lerp(blue(from), blue(to), t),
    )

    private fun lerp(from: Int, to: Int, t: Double): Int = (from + (to - from) * t).toInt().coerceIn(0, 255)

    private fun red(c: Int) = (c shr 16) and 0xFF
    private fun green(c: Int) = (c shr 8) and 0xFF
    private fun blue(c: Int) = c and 0xFF
    private fun argb(r: Int, g: Int, b: Int): Int = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    private fun hypot(dx: Double, dy: Double): Double = sqrt(dx * dx + dy * dy)

    private const val PI_OVER_180 = 3.141592653589793 / 180.0

    private data class Dot(val radius: Double, val ink: Int)
}
