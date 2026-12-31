package com.riffle.core.domain.comic.panel

import kotlin.math.abs

/**
 * Recursive luma-energy X–Y cut over a rectangle of a page, in [CroppedMask] coordinates. Shared by
 * [PrimaryPanelStrategy] (projection path, tall suspicious bands) and [MergedPanelRecoveryStrategy]
 * (connected-component path, large merged blocks) so the two detection paths recover a sealed or
 * painted inter-panel gutter — one invisible to flood-fill and projection — with identical math.
 *
 * Horizontal cuts are tried before vertical so a vertical gutter that staggers across a horizontal
 * boundary (a tall column beside a split one) is handled by cutting the horizontal boundary first,
 * then each half at its own vertical gutter. Returns the leaf rectangles, or a single rectangle (the
 * input) when no energy valley qualifies — so a genuine full-bleed splash passes through unchanged.
 */
internal fun energyGuillotine(
    grid: PixelGrid,
    cropped: CroppedMask,
    x0: Int,
    y0: Int,
    x1: Int,
    y1: Int,
    downscaledWidth: Int,
    downscaledHeight: Int,
    config: PanelDetectionConfig,
    depthRatio: Double = config.energyGuillotineDepthRatio,
    fullSpanSeamCoverage: Double = 0.0,
): List<Bbox> {
    val leaves = ArrayList<IntArray>()
    energyCut(grid, cropped, x0, y0, x1, y1, downscaledWidth, downscaledHeight, depthRatio, fullSpanSeamCoverage, config, 0, leaves)
    val minDimX = (downscaledWidth * config.minPanelDimensionFraction).toInt().coerceAtLeast(1)
    val minDimY = (downscaledHeight * config.minPanelDimensionFraction).toInt().coerceAtLeast(1)
    return leaves
        .filter { it[2] - it[0] + 1 >= minDimX && it[3] - it[1] + 1 >= minDimY }
        .map { Bbox(it[0], it[1], it[2], it[3]) }
}

private fun energyCut(
    grid: PixelGrid,
    cropped: CroppedMask,
    x0: Int,
    y0: Int,
    x1: Int,
    y1: Int,
    downscaledWidth: Int,
    downscaledHeight: Int,
    depthRatio: Double,
    fullSpanSeamCoverage: Double,
    config: PanelDetectionConfig,
    depth: Int,
    out: ArrayList<IntArray>,
) {
    val minDimX = (downscaledWidth * config.minPanelDimensionFraction).toInt().coerceAtLeast(1)
    val minDimY = (downscaledHeight * config.minPanelDimensionFraction).toInt().coerceAtLeast(1)
    // Stop only when NEITHER axis can be split — a vertical cut keeps the full height (and vice
    // versa), so a short-but-wide band must still be eligible for a vertical gutter cut.
    if (depth >= 6 || ((x1 - x0 + 1) < minDimX * 2 && (y1 - y0 + 1) < minDimY * 2)) {
        out.add(intArrayOf(x0, y0, x1, y1))
        return
    }
    val hy = energyValleyCut(grid, cropped, x0, y0, x1, y1, minDimY, horizontal = true, depthRatio = depthRatio, fullSpanSeamCoverage = fullSpanSeamCoverage, config = config)
    val vx = energyValleyCut(grid, cropped, x0, y0, x1, y1, minDimX, horizontal = false, depthRatio = depthRatio, fullSpanSeamCoverage = fullSpanSeamCoverage, config = config)
    // Horizontal cuts take priority so a full-bleed row is peeled before its neighbours are divided
    // into columns (the staggered-vertical-gutter case, #1529). On the recovery path, where seam
    // coverage is measured, prefer the axis whose seam spans more of its line: an interlocking layout
    // (a full-height vertical gutter beside a column split only on one side) must be cut at the
    // full-height gutter first, else the horizontal split carves the neighbouring tall panel.
    val horizontalFirst = fullSpanSeamCoverage <= 0.0 || hy == null || vx == null || hy.coverage + 1e-6 >= vx.coverage
    if (hy != null && (horizontalFirst || vx == null)) {
        energyCut(grid, cropped, x0, y0, x1, hy.pos, downscaledWidth, downscaledHeight, depthRatio, fullSpanSeamCoverage, config, depth + 1, out)
        energyCut(grid, cropped, x0, hy.pos + 1, x1, y1, downscaledWidth, downscaledHeight, depthRatio, fullSpanSeamCoverage, config, depth + 1, out)
        return
    }
    if (vx != null) {
        energyCut(grid, cropped, x0, y0, vx.pos, y1, downscaledWidth, downscaledHeight, depthRatio, fullSpanSeamCoverage, config, depth + 1, out)
        energyCut(grid, cropped, vx.pos + 1, y0, x1, y1, downscaledWidth, downscaledHeight, depthRatio, fullSpanSeamCoverage, config, depth + 1, out)
        return
    }
    out.add(intArrayOf(x0, y0, x1, y1))
}

/**
 * True when [grid] carries real photographic/painted luma (many mid-tones), false when it is a
 * binarized mask or synthetic two-level image. The energy guillotine keys on luma gradients at
 * sealed/painted gutters; a binary input has thrown that information away (every edge is a full
 * 0↔255 step and a bright gutter is indistinguishable from bright content), so recovery must not run
 * on it. Production always feeds a decoded luma grid; only mask-fixture tests feed a two-level image.
 */
internal fun PixelGrid.hasContinuousTone(): Boolean {
    val stepX = (width / 64).coerceAtLeast(1)
    val stepY = (height / 64).coerceAtLeast(1)
    var sampled = 0
    var midTone = 0
    var y = 0
    while (y < height) {
        var x = 0
        while (x < width) {
            val v = get(x, y).toInt() and 0xFF
            sampled++
            if (v in 30..225) midTone++
            x += stepX
        }
        y += stepY
    }
    return sampled > 0 && midTone.toDouble() / sampled >= 0.02
}

private class ValleyCut(val pos: Int, val coverage: Double)

/**
 * Deepest luma-gradient valley along one axis of a rectangle, or null if none qualifies. A valley is
 * the index whose energy is below [depthRatio] × the median AND at most
 * [PanelDetectionConfig.energyGuillotineFlankRatio] × the smaller of its two flanks (so it is a sharp
 * inter-panel gutter, not a gradual tonal shift). The search excludes a margin of [minDim] at each
 * end so neither resulting panel is a sliver.
 */
private fun energyValleyCut(
    grid: PixelGrid,
    cropped: CroppedMask,
    x0: Int,
    y0: Int,
    x1: Int,
    y1: Int,
    minDim: Int,
    horizontal: Boolean,
    depthRatio: Double,
    fullSpanSeamCoverage: Double,
    config: PanelDetectionConfig,
): ValleyCut? {
    val span = if (horizontal) y1 - y0 + 1 else x1 - x0 + 1
    if (span < minDim * 2) return null
    // A gutter is an internally uniform strip: a gutter ROW has low horizontal (intra-row) texture,
    // a gutter COLUMN has low vertical (intra-column) texture. Measuring the gradient ALONG the cut
    // line (not across it) is what makes a thin painted seam register as a valley even when the
    // panels either side are busy.
    val profile = LongArray(span) { i ->
        var e = 0L
        if (horizontal) {
            val gy = y0 + i + cropped.offsetY
            for (x in x0 until x1) e += abs(grid.get(x + cropped.offsetX, gy) - grid.get(x + 1 + cropped.offsetX, gy)).toLong()
        } else {
            val gx = x0 + i + cropped.offsetX
            for (y in y0 until y1) e += abs(grid.get(gx, y + cropped.offsetY) - grid.get(gx, y + 1 + cropped.offsetY)).toLong()
        }
        e
    }
    val median = profile.sorted()[span / 2]
    if (median <= 0) return null
    val threshold = median * depthRatio
    val flank = (span * config.energyValleyFlankSpanFraction).toInt().coerceAtLeast(3)
    val lo = minDim
    val hi = span - 1 - minDim
    var bestI = -1
    var bestE = Long.MAX_VALUE
    var bestCoverage = 1.0
    for (i in lo..hi) {
        val e = profile[i]
        if (e >= threshold || e >= bestE) continue
        val lf = profile[(i - flank).coerceAtLeast(0)]
        val rf = profile[(i + flank).coerceAtMost(span - 1)]
        if (e.toDouble() > config.energyGuillotineFlankRatio * minOf(lf, rf).toDouble()) continue
        // A real inter-panel gutter is low-gradient across the WHOLE cut line, not merely low in
        // total. A partial seam — a gutter on only part of the line, e.g. a horizontal gutter above
        // one column of an interlocking layout while the neighbouring column runs on uncut, or a
        // smooth patch inside a splash — must not cut the whole span. The coverage gate rejects it so
        // the recursion falls through to the other axis (vertical-first where a column gutter is the
        // real separator). Disabled (0.0) on the projection path, which already gates by band shape.
        if (fullSpanSeamCoverage > 0.0) {
            val coverageAt = seamCoverage(grid, cropped, x0, y0, x1, y1, i, horizontal, median)
            if (coverageAt < fullSpanSeamCoverage) continue
            bestCoverage = coverageAt
        }
        bestE = e
        bestI = i
    }
    return if (bestI >= 0) ValleyCut((if (horizontal) y0 else x0) + bestI, bestCoverage) else null
}

/**
 * Fraction of the cut line [i] whose local gradient is gutter-low. Walks the line in short windows
 * and counts the windows whose mean along-line gradient is below half the per-pixel energy of a
 * median line ([lineMedian] divided by the line length). A full-width/height gutter scores ≈1; a
 * seam that covers only part of the line (interlocking stagger, splash-internal patch) scores low.
 */
private fun seamCoverage(
    grid: PixelGrid,
    cropped: CroppedMask,
    x0: Int,
    y0: Int,
    x1: Int,
    y1: Int,
    i: Int,
    horizontal: Boolean,
    lineMedian: Long,
): Double {
    val lineLen = if (horizontal) x1 - x0 else y1 - y0
    if (lineLen < 4) return 1.0
    val perPixelLow = (lineMedian.toDouble() / lineLen) * 0.5
    val win = (lineLen / 10).coerceIn(2, 16)
    var windows = 0
    var lowWindows = 0
    var p = 0
    while (p + win <= lineLen) {
        var sum = 0L
        if (horizontal) {
            val gy = y0 + i + cropped.offsetY
            for (k in 0 until win) {
                val gx = x0 + p + k + cropped.offsetX
                sum += abs(grid.get(gx, gy) - grid.get(gx + 1, gy)).toLong()
            }
        } else {
            val gx = x0 + i + cropped.offsetX
            for (k in 0 until win) {
                val gy = y0 + p + k + cropped.offsetY
                sum += abs(grid.get(gx, gy) - grid.get(gx, gy + 1)).toLong()
            }
        }
        windows++
        if (sum.toDouble() / win <= perPixelLow) lowWindows++
        p += win
    }
    return if (windows == 0) 1.0 else lowWindows.toDouble() / windows
}
