package com.riffle.core.domain.comic.panel

/**
 * Recovers panels the [PrimaryPanelStrategy] merges when the inter-panel boundary carries no
 * border-connected white gutter spanning the whole page and no thin dense-ink seam — the "merged
 * panels" failure family (epic #1545). The primary pipeline collapses such a page into one
 * connected component and its greedy recursive split picks the wrong axis.
 *
 * This strategy runs a recursive X-Y cut over the trimmed content mask, horizontal cuts taking
 * priority so a full-bleed row (e.g. a splash) is peeled off before its neighbours are divided into
 * columns. Boundaries come from three signals:
 *
 *  1. **Gutter-line termination.** A border-connected vertical gutter that is a gutter above a row
 *     but stays content for a large window below it has terminated — it is capped by a panel. Where
 *     several column gutters terminate at the same row (the inter-column gutters of a panel row all
 *     stopping where the full-bleed panel below begins) there is a horizontal boundary that carries
 *     no white gutter and no density change of its own. Brief interruptions where artwork crosses a
 *     gutter are ignored because the gutter resumes below them.
 *  2. **Density steps.** A row where content density changes abruptly between a near-solid band and
 *     a sparser neighbour (a painted full-bleed panel abutting a gutter-laid-out row).
 *  3. **Full-span band gutters.** Within a band, a border-connected gutter column (or row) that
 *     spans the whole band is an ordinary panel separator.
 *
 * It runs ONLY when its [appliesTo] gate fires (the primary left a large 2-D merged block) and is
 * adopted ONLY when strictly better than the current best, so it never perturbs pages the primary
 * segments well.
 */
internal class MergedPanelRecoveryStrategy(
    private val config: PanelDetectionConfig = PanelDetectionConfig(),
) : PanelDetectionStrategy {

    override val name: String = "merged-panel-recovery"

    /**
     * Fire only when the primary produced a real [PanelSource.Auto] segmentation in which one panel
     * still swallows a large 2-D merged region (≥ area, width AND height trigger fractions). A
     * whole-page Fallback is left alone — it usually means a genuine splash/bleed page this strategy
     * must not carve up — and a grid is required (the recovery signals read the original luma).
     */
    override fun appliesTo(input: PanelStrategyInput, current: PagePanels?): Boolean {
        if (input.grid == null) return false
        if (current == null || current.source != PanelSource.Auto) return false
        val pageArea = input.originalWidth.toLong() * input.originalHeight.toLong()
        val minWidth = input.originalWidth * config.mergedRecoveryTriggerMinWidthFraction
        val minHeight = input.originalHeight * config.mergedRecoveryTriggerMinHeightFraction
        return current.panels.any { p ->
            p.area() >= (pageArea * config.mergedRecoveryTriggerAreaFraction).toLong() &&
                p.width >= minWidth &&
                p.height >= minHeight
        }
    }

    override fun segment(input: PanelStrategyInput): PagePanels? {
        val c = input.cropped
        val gutter = input.gutter
        val content = tighten(c, gutter, 0, 0, c.width - 1, c.height - 1)

        val leaves = ArrayList<IntArray>()
        split(c, gutter, content[0], content[1], content[2], content[3], 0, leaves)
        if (leaves.size !in 2..config.recoveryMaxPanels) return null

        val scaleX = input.originalWidth.toDouble() / input.downscaledWidth
        val scaleY = input.originalHeight.toDouble() / input.downscaledHeight
        val panels = leaves
            .sortedWith(compareBy({ it[1] / (c.height / 10 + 1) }, { it[0] }))
            .map { b ->
                val ox = ((c.offsetX + b[0]) * scaleX).toInt().coerceIn(0, input.originalWidth - 1)
                val oy = ((c.offsetY + b[1]) * scaleY).toInt().coerceIn(0, input.originalHeight - 1)
                val ox1 = ((c.offsetX + b[2] + 1) * scaleX).toInt().coerceIn(ox + 1, input.originalWidth)
                val oy1 = ((c.offsetY + b[3] + 1) * scaleY).toInt().coerceIn(oy + 1, input.originalHeight)
                PanelRegion(ox, oy, ox1 - ox, oy1 - oy)
            }
        // A genuine merged-panel split yields reasonably sized panels. If any leaf is a sliver, the
        // cuts were spurious (regular texture, thin banners) — abstain rather than carve the page up.
        val minW = input.originalWidth * config.recoveryMinPanelSideFraction
        val minH = input.originalHeight * config.recoveryMinPanelSideFraction
        if (panels.any { it.width < minW || it.height < minH }) return null
        return PagePanels(
            pageIndex = input.pageIndex,
            imageWidth = input.originalWidth,
            imageHeight = input.originalHeight,
            panels = panels,
            source = PanelSource.Auto,
        )
    }

    private fun split(c: CroppedMask, gutter: BooleanArray, x0: Int, y0: Int, x1: Int, y1: Int, depth: Int, out: ArrayList<IntArray>) {
        val minDim = minOf(c.width, c.height) * config.minPanelDimensionFraction
        if (depth >= config.recoveryMaxDepth || (x1 - x0 + 1) < minDim || (y1 - y0 + 1) < minDim) {
            out.add(tighten(c, gutter, x0, y0, x1, y1))
            return
        }

        val hCuts = horizontalCuts(c, gutter, x0, y0, x1, y1)
        if (hCuts.isNotEmpty()) {
            var prev = y0
            for (cut in hCuts + y1) {
                split(c, gutter, x0, prev, x1, minOf(cut, y1), depth + 1, out)
                prev = cut + 1
            }
            return
        }

        val vCuts = verticalCuts(c, gutter, x0, y0, x1, y1)
        if (vCuts.isNotEmpty()) {
            var prev = x0
            for (cut in vCuts + x1) {
                split(c, gutter, prev, y0, minOf(cut, x1), y1, depth + 1, out)
                prev = cut + 1
            }
            return
        }

        out.add(tighten(c, gutter, x0, y0, x1, y1))
    }

    private fun horizontalCuts(c: CroppedMask, gutter: BooleanArray, x0: Int, y0: Int, x1: Int, y1: Int): List<Int> {
        val cuts = mutableListOf<Int>()
        val bandW = x1 - x0 + 1
        val bandH = y1 - y0 + 1
        val edge = (minOf(c.width, c.height) * config.minPanelDimensionFraction).toInt()

        // (1) gutter-line termination (and start) boundaries.
        val cols = internalGutterColumns(c, gutter, x0, y0, x1, y1)
        val endRows = ArrayList<Int>()
        val startRows = ArrayList<Int>()
        for (gx in cols) {
            terminationRow(c, gutter, gx, y0, y1, fromTop = true)?.let { endRows.add(it) }
            terminationRow(c, gutter, gx, y0, y1, fromTop = false)?.let { startRows.add(it) }
        }
        clusterRows(endRows, (bandH * config.recoveryCapClusterFraction).toInt().coerceAtLeast(2), config.recoveryMinCapColumns)?.let { cuts.add(it) }
        clusterRows(startRows, (bandH * config.recoveryCapClusterFraction).toInt().coerceAtLeast(2), config.recoveryMinCapColumns)?.let { cuts.add(it) }

        // (2) density-step row.
        densityStepRow(c, x0, y0, x1, y1)?.let { cuts.add(it) }

        // (3) full-span horizontal gutter rows.
        for (y in (y0 + edge)..(y1 - edge)) {
            var g = 0
            for (x in x0..x1) if (gutter[y * c.width + x]) g++
            if (g.toDouble() / bandW >= config.recoveryGutterLineFraction) cuts.add(y)
        }
        return dedupe(cuts.filter { it in (y0 + edge)..(y1 - edge) }, edge)
    }

    private fun verticalCuts(c: CroppedMask, gutter: BooleanArray, x0: Int, y0: Int, x1: Int, y1: Int): List<Int> {
        val cuts = mutableListOf<Int>()
        val bandH = y1 - y0 + 1
        val edge = (minOf(c.width, c.height) * config.minPanelDimensionFraction).toInt()
        var x = x0 + edge
        while (x <= x1 - edge) {
            val frac = colGutterFrac(c, gutter, x, y0, y1)
            if (frac >= config.recoveryGutterLineFraction) {
                val start = x
                while (x <= x1 - edge && colGutterFrac(c, gutter, x, y0, y1) >= config.recoveryGutterLineFraction) x++
                cuts.add((start + x - 1) / 2)
            } else {
                x++
            }
        }
        return dedupe(cuts.toList(), edge)
    }

    /** Columns whose gutter fraction over the band is substantial but not a full page-edge column. */
    private fun internalGutterColumns(c: CroppedMask, gutter: BooleanArray, x0: Int, y0: Int, x1: Int, y1: Int): List<Int> {
        val edge = (minOf(c.width, c.height) * config.minPanelDimensionFraction).toInt()
        val out = ArrayList<Int>()
        for (x in (x0 + edge)..(x1 - edge)) {
            if (colGutterFrac(c, gutter, x, y0, y1) >= config.recoveryGutterColMinFraction) out.add(x)
        }
        return out
    }

    /**
     * Row where column [gx]'s gutter terminates permanently. fromTop: the gutter's last row, valid
     * only when the whole span above is mostly gutter and nothing below resumes it (a top panel row
     * capped by a full-bleed panel). Otherwise: the gutter's first row, with content above and
     * gutter below (a bottom panel row). The "never resumes" test spans the entire region below the
     * row, so artwork briefly crossing the gutter higher up cannot forge a termination.
     */
    private fun terminationRow(c: CroppedMask, gutter: BooleanArray, gx: Int, y0: Int, y1: Int, fromTop: Boolean): Int? {
        val edge = (minOf(c.width, c.height) * config.minPanelDimensionFraction).toInt()
        var first = -1
        var last = -1
        for (y in y0..y1) if (gutter[y * c.width + gx]) { if (first < 0) first = y; last = y }
        if (first < 0) return null
        val term = if (fromTop) last else first
        if (term < y0 + edge || term > y1 - edge) return null
        return if (fromTop) {
            if (colGutterFrac(c, gutter, gx, y0, term) >= config.recoveryTermAboveFraction &&
                colGutterFrac(c, gutter, gx, term + 1, y1) <= config.recoveryTermBelowFraction
            ) term else null
        } else {
            if (colGutterFrac(c, gutter, gx, term, y1) >= config.recoveryTermAboveFraction &&
                colGutterFrac(c, gutter, gx, y0, term - 1) <= config.recoveryTermBelowFraction
            ) term else null
        }
    }

    private fun colGutterFrac(c: CroppedMask, gutter: BooleanArray, x: Int, y0: Int, y1: Int): Double {
        var g = 0
        for (y in y0..y1) if (gutter[y * c.width + x]) g++
        return g.toDouble() / (y1 - y0 + 1)
    }

    /** Cluster rows; return the median of the largest cluster when it holds >= [minCount] rows. */
    private fun clusterRows(rows: List<Int>, tol: Int, minCount: Int): Int? {
        if (rows.size < minCount) return null
        val sorted = rows.sorted()
        var bestStart = 0
        var bestCount = 0
        var i = 0
        while (i < sorted.size) {
            var j = i
            while (j < sorted.size && sorted[j] - sorted[i] <= tol) j++
            if (j - i > bestCount) { bestCount = j - i; bestStart = i }
            i++
        }
        return if (bestCount >= minCount) sorted[bestStart + bestCount / 2] else null
    }

    private fun densityStepRow(c: CroppedMask, x0: Int, y0: Int, x1: Int, y1: Int): Int? {
        val bandW = x1 - x0 + 1
        val win = ((y1 - y0 + 1) * config.solidSplashBandMinHeightFraction).toInt().coerceAtLeast(4)
        if (y1 - y0 + 1 < win * 2) return null
        val cf = DoubleArray(y1 - y0 + 1) { c.rowContentCount(y0 + it, x0, x1).toDouble() / bandW }
        var best = -1
        var bestDrop = 0.0
        for (y in (y0 + win)..(y1 - win)) {
            var aboveSum = 0.0
            var belowSum = 0.0
            for (k in 1..win) { aboveSum += cf[y - k - y0]; belowSum += cf[y + k - 1 - y0] }
            val above = aboveSum / win
            val below = belowSum / win
            val drop = above - below
            if (drop >= config.solidSplashMinDrop && above >= config.solidSplashBandMinFraction &&
                below <= config.solidSplashBelowMaxFraction && drop > bestDrop
            ) { bestDrop = drop; best = y }
        }
        return if (best >= 0) best else null
    }

    private fun dedupe(sorted: List<Int>, minGap: Int): List<Int> {
        val out = ArrayList<Int>()
        for (v in sorted.sorted()) if (out.isEmpty() || v - out.last() >= minGap) out.add(v)
        return out
    }

    private fun tighten(c: CroppedMask, gutter: BooleanArray, x0: Int, y0: Int, x1: Int, y1: Int): IntArray {
        var minX = x1; var minY = y1; var maxX = x0; var maxY = y0
        var any = false
        for (y in y0..y1) {
            val base = y * c.width
            for (x in x0..x1) {
                if (c.data[base + x] == 1.toByte() && !gutter[base + x]) {
                    any = true
                    if (x < minX) minX = x; if (x > maxX) maxX = x
                    if (y < minY) minY = y; if (y > maxY) maxY = y
                }
            }
        }
        return if (any) intArrayOf(minX, minY, maxX, maxY) else intArrayOf(x0, y0, x1, y1)
    }
}
