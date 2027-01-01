package com.riffle.core.domain.comic.panel

import com.riffle.core.domain.comic.PanelOverflowBehavior
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

object PanelOverflowTransform {

    /**
     * Minimum zoom gain a half-split must achieve for a panel to be split.
     * A true banner (wide+short in portrait) roughly doubles its zoom when halved (gain ≈ 2.0).
     * Splitting a panel along an axis that is not its binding constraint gains nothing (≈ 1.0):
     * the "slices" are the same fit view merely panned with black voids — the senseless pan
     * reported on single-panel pages. 1.5 sits between the two. Note the gain is viewport
     * dependent: a full-page splash panel splits left/right on a tall 20:9 phone (gain ≈ 1.57,
     * each half genuinely magnified) but stays whole on a 16:9 display (gain ≈ 1.25).
     */
    private const val MIN_SPLIT_ZOOM_GAIN = 1.5f

    /** A panel must span at least this fraction of the page along the viewport's long axis. */
    private const val SPAN_THRESHOLD = 0.85f

    /**
     * A detected region wider/taller than this fraction of the panel's split axis is not treated as
     * a speech balloon to route around: a real bubble is a modest fraction of a panel, so a region
     * this large is a false positive (often the panel itself) and forbidding it would needlessly
     * collapse the seam to dead-centre.
     */
    private const val BALLOON_MAX_SPAN_FRACTION = 0.6f

    /**
     * Decides whether [panel] should be split and along which axis. Returns `true` for a
     * horizontal (left/right) split, `false` for a vertical (top/bottom) split, or `null` when
     * the panel should stay whole.
     *
     * The direction is the axis whose half-split yields the larger zoom gain — i.e. the axis
     * that is the binding constraint of the whole-panel fit. Splitting is only worthwhile when
     * that gain clears [MIN_SPLIT_ZOOM_GAIN]; otherwise the slices render at (nearly) the same
     * zoom as the whole panel and the extra tap conveys nothing.
     */
    private fun splitHorizontallyOrNull(
        panel: PanelRegion,
        imageWidth: Int,
        imageHeight: Int,
        viewportWidth: Int,
        viewportHeight: Int,
    ): Boolean? {
        if (viewportWidth <= 0 || viewportHeight <= 0 || imageWidth <= 0 || imageHeight <= 0) return null
        val widthRatio = panel.width.toFloat() / imageWidth
        val heightRatio = panel.height.toFloat() / imageHeight
        val isPortrait = viewportHeight > viewportWidth
        val isLandscape = viewportWidth > viewportHeight
        val spansSplitAxis = (isPortrait && widthRatio >= SPAN_THRESHOLD) ||
            (isLandscape && heightRatio >= SPAN_THRESHOLD)
        if (!spansSplitAxis) return null
        // Measure the gain with the SAME function the renderer uses for the camera, so the
        // split decision can never drift from the zoom the split actually delivers.
        fun zoomFor(p: PanelRegion) =
            PanelFitTransform.compute(viewportWidth, viewportHeight, imageWidth, imageHeight, p).scale
        val zoomWhole = zoomFor(panel)
        val gainHorizontal =
            zoomFor(panel.copy(width = (panel.width / 2).coerceAtLeast(1))) / zoomWhole
        val gainVertical =
            zoomFor(panel.copy(height = (panel.height / 2).coerceAtLeast(1))) / zoomWhole
        if (max(gainHorizontal, gainVertical) < MIN_SPLIT_ZOOM_GAIN) return null
        return gainHorizontal >= gainVertical
    }

    fun isOverflowing(
        panel: PanelRegion,
        imageWidth: Int,
        imageHeight: Int,
        viewportWidth: Int,
        viewportHeight: Int,
    ): Boolean = splitHorizontallyOrNull(panel, imageWidth, imageHeight, viewportWidth, viewportHeight) != null

    /**
     * Applies the overflow behavior to the panel list. For SPLIT and SMART_SPLIT, overflowing
     * panels are divided into two halves along the axis that maximises zoom gain. SMART_SPLIT
     * uses [energySampler] to find the lowest-energy seam in the panel; falls back to
     * dead-centre when the sampler is null.
     *
     * @param energySampler Returns a FloatArray of energies along the requested split axis
     * (columns when `splitHorizontally` is true, rows otherwise). Length may differ from the
     * panel's pixel dimension — the split position is derived by normalising the index back to
     * panel pixel space.
     * @param balloons Detected speech-balloon rects in the same (original image) coordinate space
     * as [panels]. The SMART_SPLIT seam never lands inside a balloon when a bubble-free column
     * exists; empty means no constraint (the seam is chosen purely by energy, as before).
     */
    fun applyOverflow(
        panels: List<PanelRegion>,
        imageWidth: Int,
        imageHeight: Int,
        viewportWidth: Int,
        viewportHeight: Int,
        behavior: PanelOverflowBehavior,
        energySampler: ((panel: PanelRegion, splitHorizontally: Boolean) -> FloatArray)? = null,
        balloons: List<PanelRegion> = emptyList(),
    ): List<PanelRegion> {
        if (behavior == PanelOverflowBehavior.OFF) return panels
        return panels.flatMap { panel ->
            val box = panel.cropBox
            val splitHorizontally =
                splitHorizontallyOrNull(box, imageWidth, imageHeight, viewportWidth, viewportHeight)
            when {
                splitHorizontally == null -> listOf(panel)
                behavior == PanelOverflowBehavior.SMART_SPLIT && energySampler != null ->
                    box.splitAtSmartSeam(energySampler(box, splitHorizontally), splitHorizontally, balloons)
                else -> box.splitAtCenter(splitHorizontally)
            }
        }
    }

    private fun PanelRegion.splitAtCenter(isWide: Boolean): List<PanelRegion> =
        if (isWide) {
            val half = width / 2
            listOf(PanelRegion(x, y, half, height), PanelRegion(x + half, y, width - half, height))
        } else {
            val half = height / 2
            listOf(PanelRegion(x, y, width, half), PanelRegion(x, y + half, width, height - half))
        }

    private fun PanelRegion.splitAtSmartSeam(
        energies: FloatArray,
        isWide: Boolean,
        balloons: List<PanelRegion>,
    ): List<PanelRegion> {
        val axisLength = if (isWide) width else height
        if (energies.isEmpty()) return splitAtCenter(isWide)

        fun indexToPx(i: Int) = (i.toFloat() / energies.size * axisLength).roundToInt()

        // Only balloons that overlap this panel on the cross axis and are a modest fraction of the
        // split axis constrain the seam — a region spanning most of the panel is a false positive,
        // not a bubble to bend around.
        val maxSpan = axisLength * BALLOON_MAX_SPAN_FRACTION
        val relevant = balloons.filter { b ->
            if (isWide) b.width < maxSpan && b.y < bottom && b.bottom > y && b.x < right && b.right > x
            else b.height < maxSpan && b.x < right && b.right > x && b.y < bottom && b.bottom > y
        }

        // A seam at sampler index i crosses a balloon when its mapped coordinate falls inside one
        // (the seam spans the whole panel, so any overlapping balloon would be sliced).
        fun crossesBalloon(i: Int): Boolean {
            if (relevant.isEmpty()) return false
            return if (isWide) {
                val absX = x + indexToPx(i)
                relevant.any { b -> absX >= b.x && absX < b.right }
            } else {
                val absY = y + indexToPx(i)
                relevant.any { b -> absY >= b.y && absY < b.bottom }
            }
        }

        fun lowestEnergyIndex(range: IntRange): Int? {
            var minEnergy = Float.MAX_VALUE
            var minIndex: Int? = null
            for (i in range) {
                if (crossesBalloon(i)) continue
                if (energies[i] < minEnergy) {
                    minEnergy = energies[i]
                    minIndex = i
                }
            }
            return minIndex
        }

        // Prefer the middle third so the split never lands near an edge; widen only to the inner
        // two-thirds (never the outer sixths, which would yield a sliver half) when every
        // middle-third column would cut a balloon; dead-centre if no clear column is found.
        val start = energies.size / 3
        val end = ((energies.size * 2) / 3).coerceAtLeast(start + 1)
        val wideStart = energies.size / 6
        val wideEnd = ((energies.size * 5) / 6).coerceAtLeast(wideStart + 1)
        val minIndex = lowestEnergyIndex(start until end)
            ?: lowestEnergyIndex(wideStart until wideEnd)
            ?: return splitAtCenter(isWide)

        // Normalise sampler index → panel pixel coordinate, clamped so neither half is empty.
        val splitPx = indexToPx(minIndex).coerceIn(1, axisLength - 1)
        return if (isWide) {
            listOf(PanelRegion(x, y, splitPx, height), PanelRegion(x + splitPx, y, width - splitPx, height))
        } else {
            listOf(PanelRegion(x, y, width, splitPx), PanelRegion(x, y + splitPx, width, height - splitPx))
        }
    }
}
