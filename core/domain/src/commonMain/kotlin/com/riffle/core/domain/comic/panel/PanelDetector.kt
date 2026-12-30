package com.riffle.core.domain.comic.panel

/**
 * Orchestrates panel detection. It preprocesses the page once (binarize → trim margin → flood-fill
 * gutter), runs its [PanelDetectionStrategy]s — [PrimaryPanelStrategy] (projection grid + connected
 * components) first, then [MergedPanelRecoveryStrategy] as a fallback when the primary result
 * under-segments — and normalises the winner (balloon association, whole-page fallback).
 *
 * The detection logic itself lives in the per-strategy files; this class owns only the
 * cross-strategy concerns so the strategies stay small and independently testable.
 */
class PanelDetector(
    private val config: PanelDetectionConfig = PanelDetectionConfig(),
) {

    private val preprocessing = PanelPreprocessing(config)
    private val primary: PanelDetectionStrategy = PrimaryPanelStrategy(config)
    private val recovery: PanelDetectionStrategy = MergedPanelRecoveryStrategy(config)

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

        val primaryResult = primary.segment(input)
        var chosen = primaryResult

        // Recovery is consulted only on the under-segmentation anomaly and adopted only when it is
        // strictly better, so healthy primary results pass through untouched.
        if (grid != null && shouldTryRecovery(primaryResult, originalWidth, originalHeight)) {
            val recovered = recovery.segment(input)
            if (recovered != null && isStrictlyBetter(recovered, primaryResult)) chosen = recovered
        }

        return associateBalloons(chosen ?: fallback, grid, originalWidth, originalHeight)
    }

    /**
     * Try recovery only when the primary produced a real segmentation in which one panel still
     * swallows a large merged region. A whole-page fallback is left alone — it usually means a
     * genuine splash/bleed page the recovery must not carve up.
     */
    private fun shouldTryRecovery(primary: PagePanels?, originalWidth: Int, originalHeight: Int): Boolean {
        if (primary == null || primary.source != PanelSource.Auto) return false
        val pageArea = originalWidth.toLong() * originalHeight.toLong()
        val minWidth = originalWidth * config.mergedRecoveryTriggerMinWidthFraction
        val minHeight = originalHeight * config.mergedRecoveryTriggerMinHeightFraction
        return primary.panels.any { p ->
            p.area() >= (pageArea * config.mergedRecoveryTriggerAreaFraction).toLong() &&
                p.width >= minWidth &&
                p.height >= minHeight
        }
    }

    private fun isStrictlyBetter(recovered: PagePanels, primary: PagePanels?): Boolean {
        if (recovered.source != PanelSource.Auto) return false
        val baseCount = if (primary?.source == PanelSource.Auto) primary.panels.size else 1
        return recovered.panels.size > baseCount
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
