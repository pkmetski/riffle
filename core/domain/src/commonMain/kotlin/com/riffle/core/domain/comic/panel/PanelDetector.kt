package com.riffle.core.domain.comic.panel

/**
 * Orchestrates panel detection. It preprocesses the page once (binarize → trim margin → flood-fill
 * gutter), runs its ordered [PanelDetectionStrategy] list — the first is the base ([PrimaryPanelStrategy],
 * projection grid + connected components) and provides the baseline, each later strategy is consulted
 * only when its own [PanelDetectionStrategy.appliesTo] gate fires and adopted only when strictly better
 * than the current best — then normalises the winner (balloon association, whole-page fallback).
 *
 * The detection logic and each strategy's trigger predicate live in the per-strategy files; this class
 * owns only the cross-strategy concerns (preprocessing, selection, balloons, fallback) so a new
 * mechanism (epic #1545) is a new peer strategy that abstains by default, unable to regress the corpus.
 */
class PanelDetector internal constructor(
    private val config: PanelDetectionConfig,
    private val strategies: List<PanelDetectionStrategy>,
) {

    constructor(config: PanelDetectionConfig = PanelDetectionConfig()) : this(
        config = config,
        strategies = listOf(PrimaryPanelStrategy(config), MergedPanelRecoveryStrategy(config)),
    )

    init {
        require(strategies.isNotEmpty()) { "PanelDetector needs at least a base strategy" }
    }

    private val preprocessing = PanelPreprocessing(config)

    fun detect(
        grid: PixelGrid,
        pageIndex: Int,
        originalWidth: Int,
        originalHeight: Int,
    ): PagePanels {
        require(originalWidth > 0 && originalHeight > 0) { "original dimensions must be positive" }
        val fallback = fitWhole(pageIndex, originalWidth, originalHeight)
        val mask = preprocessing.binarize(grid) ?: return fallback
        return orchestrate(mask, grid.width, grid.height, grid, pageIndex, originalWidth, originalHeight, fallback)
    }

    /**
     * Detect panels from a [PanelBinaryMask] produced by [PanelMaskBinarizer.binarize], bypassing
     * binarization. Use this when the mask is already authoritative (e.g. verifying that a stored
     * mask produces the same layout as the original page — re-binarizing would introduce
     * texture-border drift). No grid is available, so balloon association and recovery are skipped.
     */
    fun detect(
        mask: PanelBinaryMask,
        pageIndex: Int,
        originalWidth: Int,
        originalHeight: Int,
    ): PagePanels {
        require(originalWidth > 0 && originalHeight > 0) { "original dimensions must be positive" }
        val fallback = fitWhole(pageIndex, originalWidth, originalHeight)
        val binaryMask = preprocessing.fromMask(mask)
        return orchestrate(binaryMask, mask.width, mask.height, null, pageIndex, originalWidth, originalHeight, fallback)
    }

    private fun orchestrate(
        mask: BinaryMask,
        downscaledWidth: Int,
        downscaledHeight: Int,
        grid: PixelGrid?,
        pageIndex: Int,
        originalWidth: Int,
        originalHeight: Int,
        fallback: PagePanels,
    ): PagePanels {
        val cropped = preprocessing.trimMargin(mask) ?: return fallback
        val gutter = preprocessing.floodFillGutter(cropped)
        val input = PanelStrategyInput(
            cropped = cropped,
            gutter = gutter,
            grid = grid,
            pageIndex = pageIndex,
            originalWidth = originalWidth,
            originalHeight = originalHeight,
            downscaledWidth = downscaledWidth,
            downscaledHeight = downscaledHeight,
            config = config,
        )

        // The first strategy is the base and always runs; each later strategy is consulted only when
        // its own appliesTo gate fires and adopted only when strictly better than the current best, so
        // healthy baseline results pass through untouched.
        var chosen = strategies.first().segment(input)
        for (strategy in strategies.drop(1)) {
            if (!strategy.appliesTo(input, chosen)) continue
            val candidate = strategy.segment(input) ?: continue
            if (isStrictlyBetter(candidate, chosen)) chosen = candidate
        }

        return associateBalloons(chosen ?: fallback, grid, originalWidth, originalHeight)
    }

    private fun isStrictlyBetter(candidate: PagePanels, current: PagePanels?): Boolean {
        if (candidate.source != PanelSource.Auto) return false
        val baseCount = if (current?.source == PanelSource.Auto) current.panels.size else 1
        return candidate.panels.size > baseCount
    }

    private fun associateBalloons(
        result: PagePanels,
        grid: PixelGrid?,
        originalWidth: Int,
        originalHeight: Int,
    ): PagePanels {
        if (grid == null || result.source == PanelSource.Fallback) return result
        val balloons = BalloonDetector(config).detect(grid)
        if (balloons.isEmpty()) return result
        val scaleX = originalWidth.toDouble() / grid.width
        val scaleY = originalHeight.toDouble() / grid.height
        val crops = arrayOfNulls<PanelRegion>(result.panels.size)
        for (box in balloons) {
            val bx0 = (box.minX * scaleX).toInt().coerceIn(0, originalWidth - 1)
            val by0 = (box.minY * scaleY).toInt().coerceIn(0, originalHeight - 1)
            val bx1 = ((box.maxX + 1) * scaleX).toInt().coerceIn(1, originalWidth)
            val by1 = ((box.maxY + 1) * scaleY).toInt().coerceIn(1, originalHeight)
            val balloon = PanelRegion(bx0, by0, (bx1 - bx0).coerceAtLeast(1), (by1 - by0).coerceAtLeast(1))
            val owner = result.panels.withIndex().maxByOrNull { it.value.overlapFraction(balloon) } ?: continue
            if (owner.value.overlapFraction(balloon) <= 0.0) continue
            val panel = owner.value
            val insideArtwork = balloon.x >= panel.x && balloon.y >= panel.y &&
                balloon.right <= panel.right && balloon.bottom <= panel.bottom
            if (insideArtwork) continue
            val current = crops[owner.index] ?: panel
            val minX = minOf(current.x, balloon.x).coerceAtLeast(0)
            val minY = minOf(current.y, balloon.y).coerceAtLeast(0)
            val maxRight = maxOf(current.right, balloon.right).coerceAtMost(originalWidth)
            val maxBottom = maxOf(current.bottom, balloon.bottom).coerceAtMost(originalHeight)
            crops[owner.index] = PanelRegion(minX, minY, maxRight - minX, maxBottom - minY)
        }
        if (crops.all { it == null }) return result
        return result.copy(panels = result.panels.mapIndexed { i, p -> crops[i]?.let { p.copy(crop = it) } ?: p })
    }

    private fun fitWhole(pageIndex: Int, w: Int, h: Int): PagePanels = PagePanels(
        pageIndex = pageIndex,
        imageWidth = w,
        imageHeight = h,
        panels = listOf(PanelRegion(0, 0, w, h)),
        source = PanelSource.Fallback,
    )
}
