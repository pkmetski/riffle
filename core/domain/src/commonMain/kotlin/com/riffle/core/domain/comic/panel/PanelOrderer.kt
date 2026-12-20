package com.riffle.core.domain.comic.panel

/**
 * Sorts an unordered set of panel regions into reading order.
 *
 * Row-band heuristic: cluster panels into horizontal rows by y-overlap, sort rows top-to-bottom,
 * sort panels within a row left-to-right. Handles Western grid, terrace, T-shape, and staircase
 * layouts correctly; degrades on layouts with heavy vertical overlap (splash-with-insets) — for
 * those the user's escape hatch on the peek overlay is the intended answer.
 *
 * RTL manga stays deferred (ADR 0050). When it lands, only the within-row sort flips.
 */
class PanelOrderer(
    private val rowOverlapFraction: Double = 0.5,
) {
    private companion object {
        // A band panel at least this tall (relative to the band's y-extent) is a spanning column
        // standing beside a sub-grid, not a member of a single horizontal row. The sub-grid panels
        // in #1451 are ~0.5× the band height; a genuine spanning column is ~1.0×, so 0.75 sits
        // safely between the two populations.
        const val SPANNING_COLUMN_FRACTION = 0.75
    }

    /**
     * Return the input panels in reading order. Stable: for a pair of panels that overlap on both
     * axes, the one with the smaller y wins the row assignment, then the smaller x wins the row
     * position — so a Fallback single-region page returns the same single region unchanged.
     */
    fun order(panels: List<PanelRegion>): List<PanelRegion> {
        if (panels.size <= 1) return panels

        // Sort candidates top-to-bottom first so rows accumulate in reading order.
        val byY = panels.sortedBy { it.y }
        val rows = mutableListOf<MutableList<PanelRegion>>()

        for (panel in byY) {
            val row = rows.firstOrNull { existing -> sharesRowWith(existing, panel) }
            if (row != null) row.add(panel) else rows.add(mutableListOf(panel))
        }

        // Rows are already discovered top-to-bottom; order the panels within each band.
        return rows.flatMap { band -> orderBand(band) }
    }

    /**
     * Order the panels inside one row-band. The common case is a single horizontal strip of
     * panels, read left-to-right. But a tall panel spanning several true rows pulls those rows'
     * panels into one band (its cumulative y-extent covers them all). When the panels beside that
     * spanning column themselves form a multi-row sub-grid, a plain left-to-right sort interleaves
     * the sub-grid's rows (issue #1451: a tall-left column beside a 2×2 grid read mid-bottom
     * before mid-top). Detect that shape and read the sub-grid row-by-row, placing each spanning
     * column before or after the grid by its horizontal position — which keeps the mirror layouts
     * (#907 tall-right column after a left stack, #791 tall flanks around a split middle) correct.
     */
    private fun orderBand(band: List<PanelRegion>): List<PanelRegion> {
        if (band.size <= 1) return band
        val bandTop = band.minOf { it.y }
        val bandBottom = band.maxOf { it.bottom }
        val bandHeight = bandBottom - bandTop
        val (spanning, grid) = band.partition {
            it.height.toDouble() >= bandHeight * SPANNING_COLUMN_FRACTION
        }
        if (spanning.isEmpty() || grid.size < 2) return band.sortedBy { it.x }
        val subRows = clusterRows(grid)
        if (subRows.size < 2) return band.sortedBy { it.x }
        val gridOrdered = subRows.flatMap { subRow -> subRow.sortedBy { it.x } }
        val gridCenter = (grid.minOf { it.x } + grid.maxOf { it.right }) / 2
        val before = spanning.filter { (it.x + it.right) / 2 < gridCenter }.sortedBy { it.x }
        val after = spanning.filter { (it.x + it.right) / 2 >= gridCenter }.sortedBy { it.x }
        return before + gridOrdered + after
    }

    private fun clusterRows(panels: List<PanelRegion>): List<List<PanelRegion>> {
        val byY = panels.sortedBy { it.y }
        val rows = mutableListOf<MutableList<PanelRegion>>()
        for (panel in byY) {
            val row = rows.firstOrNull { existing -> sharesRowWith(existing, panel) }
            if (row != null) row.add(panel) else rows.add(mutableListOf(panel))
        }
        return rows
    }

    private fun sharesRowWith(row: List<PanelRegion>, candidate: PanelRegion): Boolean {
        // Base: candidate must y-overlap the row's cumulative y-extent by at least
        // [rowOverlapFraction] of the shorter of (row extent, candidate height).
        val rowTop = row.minOf { it.y }
        val rowBottom = row.maxOf { it.bottom }
        val overlapTop = maxOf(rowTop, candidate.y)
        val overlapBottom = minOf(rowBottom, candidate.bottom)
        if (overlapBottom <= overlapTop) return false
        val overlap = overlapBottom - overlapTop
        val shorter = minOf(rowBottom - rowTop, candidate.height)
        if (overlap.toDouble() / shorter.toDouble() < rowOverlapFraction) return false
        // Exile: a row member that x-overlaps the candidate, starts at or above it, and whose
        // y-range overlaps ≥ [rowOverlapFraction] of the candidate's height while a MEANINGFUL
        // tail of the candidate (≥ 3% of its height) sticks out below the member signals the
        // candidate is "spilling below" a spanning panel and belongs in the next row. This fixes
        // #780 (tall-left absorbs lower-right despite lower-right starting 310 px below
        // upper-right) while leaving mixed-height single-band layouts intact (#791): in those
        // cases either the member doesn't x-overlap the candidate, or the overlap fraction is
        // below the threshold because the panels are y-adjacent rather than y-overlapping.
        //
        // The tail must be ≥ 3% of the SHORTER of (candidate, member) height (#907): a row panel
        // that ends level with a right-column spanning panel (tail = 0, or a couple of rounding
        // pixels) is BESIDE the column, not below it — exiling it splits the left column's rows
        // across bands and reads the tall column in the middle. #780's genuine spill has a 40px
        // tail (6.6% of the candidate); page-34's false spill has 0px. Measuring against the
        // shorter height keeps the required spill absolute-ish when the candidate itself is very
        // tall (3% of a tall candidate would otherwise demand an unrealistically large tail).
        return row.none { member ->
            member.right > candidate.x && member.x < candidate.right &&
                member.y < candidate.y &&
                (candidate.bottom - member.bottom).toDouble() /
                minOf(candidate.height, member.height).toDouble() >= 0.03 &&
                (member.bottom - candidate.y).toDouble() / candidate.height.toDouble() >= rowOverlapFraction
        }
    }
}
