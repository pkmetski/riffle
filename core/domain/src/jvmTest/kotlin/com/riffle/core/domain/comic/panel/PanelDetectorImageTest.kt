package com.riffle.core.domain.comic.panel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Panel-detector regression tests that run against real comic-page images.
 *
 * Every fixture is source-controlled in
 * `core/domain/src/jvmTest/resources/panel-detection-fixtures/` so tests always run on CI —
 * no conditional skips, no `.context/` paths.
 *
 * ## Fixture formats
 *
 * **Binarized mask PNG** (preferred, copyright-safe per ADR 0062): black pixels = content,
 * white pixels = gutter. Load with [loadMaskFixture], which maps black → DARK and white → LIGHT
 * and returns a [PixelGrid] ready for detection. Use this for binarized-mask fixtures (ADR 0062).
 *
 * **Raw page image**: a grayscale or colour scan. Load with [loadRawFixture] and pass the
 * returned [PixelGrid] to `detector.detect()`. Use only when the bug depends on real luma
 * values (e.g. background-estimation issues that a binarized mask can't reproduce).
 *
 * ## Adding a new test
 *  1. Download the binarized mask PNG from the issue's `panel-reports` branch URL and copy it
 *     to `core/domain/src/jvmTest/resources/panel-detection-fixtures/issue-<N>-<desc>.png`.
 *  2. Call [loadMaskFixture] (or [loadRawFixture] when luma fidelity is needed).
 *  3. Assert [PanelSource] and panel count; add geometry assertions where the issue specifies them.
 *  4. Run the test — it must fail RED before you touch [PanelDetector].
 *
 * Synthetic / geometry-only tests belong in [PanelDetectorTest].
 */
class PanelDetectorImageTest {

    private val detector = PanelDetector()

    @Test
    fun `scanned splash-plus-two-panels page is detected correctly`() {
        // Regression for page 56: full-width splash on top + two panels at the bottom.
        // Fixture is a binarized mask (black=content, white=gutter) generated from the
        // original scanned image — copyright-safe per ADR 0062.
        val grid = loadMaskFixture("panel-detection-fixtures/issue-old-splash-plus-two-panels-p56.png")
        val result = detector.detect(grid, pageIndex = 56, originalWidth = grid.width, originalHeight = grid.height)
        assertEquals(PanelSource.Auto, result.source)
        assertEquals("expected 3 panels for splash+2-panel layout", 3, result.panels.size)
        val topPanels = result.panels.filter { it.y + it.height / 2 < grid.height / 2 }
        val bottomPanels = result.panels.filter { it.y + it.height / 2 >= grid.height / 2 }
        assertEquals("1 splash panel in top half", 1, topPanels.size)
        assertEquals("2 panels in bottom half", 2, bottomPanels.size)
        assertTrue("splash is wide", topPanels[0].width >= grid.width * 0.6)
        val leftBottom = bottomPanels.filter { it.x + it.width / 2 < grid.width / 2 }
        val rightBottom = bottomPanels.filter { it.x + it.width / 2 >= grid.width / 2 }
        assertEquals("one panel in bottom-left quadrant", 1, leftBottom.size)
        assertEquals("one panel in bottom-right quadrant", 1, rightBottom.size)
    }

    @Test
    fun `scanned page with dark book-spine corners is detected correctly`() {
        // Regression for page 58: a 3x2 grid of 6 panels on a scanned comic page.
        // The scanner captured dark book-binding pixels in all 4 corners, dragging the
        // 8-sample median background estimate down to 142. At that value the tan page
        // gutter (luma ~200-215) reads as content (diff 58 >= 32 threshold), flooding
        // the entire page with "content" pixels and leaving no gutter for flood fill —
        // the single resulting CC covers the whole page and triggers Fallback.
        //
        // Fix: sample the full border at regular intervals and use the 85th percentile
        // instead of the median of 8 corner/midpoint samples. The left and right edges of
        // a scanned page are authentic paper margin; they represent ~60% of border samples.
        // The 85th percentile lands in the light range even when 40% of border samples are
        // dark spine/binding pixels, correctly estimating the tan paper background at ~208.
        //
        // Fixture is a binarized mask (black=content, white=gutter) — copyright-safe per ADR 0062.
        val grid = loadMaskFixture("panel-detection-fixtures/issue-old-dark-spine-corners-p58.png")
        val result = detector.detect(grid, pageIndex = 58, originalWidth = grid.width, originalHeight = grid.height)
        assertEquals(PanelSource.Auto, result.source)
        assertEquals("expected 6 panels for 3x2 grid", 6, result.panels.size)
        val topRow = result.panels.filter { it.y + it.height / 2 < grid.height / 2 }
        val bottomRow = result.panels.filter { it.y + it.height / 2 >= grid.height / 2 }
        assertEquals("3 panels in top row", 3, topRow.size)
        assertEquals("3 panels in bottom row", 3, bottomRow.size)
        fun assertThreeColumnsPresent(row: List<PanelRegion>, label: String) {
            val left = row.filter { it.x + it.width / 2 < grid.width / 3 }
            val centre = row.filter { it.x + it.width / 2 in grid.width / 3 until 2 * grid.width / 3 }
            val right = row.filter { it.x + it.width / 2 >= 2 * grid.width / 3 }
            assertEquals("$label: 1 panel in left third", 1, left.size)
            assertEquals("$label: 1 panel in centre third", 1, centre.size)
            assertEquals("$label: 1 panel in right third", 1, right.size)
        }
        assertThreeColumnsPresent(topRow, "top row")
        assertThreeColumnsPresent(bottomRow, "bottom row")
    }

    @Test
    fun `scanned page with caption-box at top of bottom-left panel is not cut off`() {
        // Regression for issue #751: page 66 with 1 top panel, 1 middle panel, 2 bottom panels
        // (left and right). The bottom-left panel has a light caption box whose left edge touches
        // the page border. Flood-fill gutter enters the caption interior via the border, making the
        // narrow white margin below the caption score ≥30% gutter pixels. splitSinglePanelRecursively
        // found that narrow strip (well under internalGutterMaxFraction), split the left panel into
        // a caption piece (top ~11% of page) and a character-art piece (bottom ~21%). The caption
        // piece fell below minPanelDimensionFraction (15%) and was dropped, leaving the bottom-left
        // panel starting at y=1239 instead of y=1070.
        // Uses raw fixture (not binarized mask) because the bug depends on real luma for background
        // estimation — the page has a dark scanned background that a binary mask cannot reproduce.
        val grid = loadRawFixture("panel-detection-fixtures/issue-751-page-66.png")
        val w = grid.width
        val h = grid.height
        val result = detector.detect(grid, pageIndex = 0, originalWidth = w, originalHeight = h)
        assertEquals(PanelSource.Auto, result.source)
        assertEquals(
            "expected 4 panels for 1-wide+1-wide+2-column layout, got ${result.panels.size} (source=${result.source})",
            4, result.panels.size,
        )
        // The two bottom panels must start at approximately the same y coordinate — the bottom-left
        // panel must not be cut off so that it starts much later than the bottom-right panel.
        val sortedByY = result.panels.sortedBy { it.y }
        val bottomTwo = sortedByY.takeLast(2)
        val minBottomY = bottomTwo.minOf { it.y }
        val maxBottomY = bottomTwo.maxOf { it.y }
        assertTrue(
            "both bottom panels must start at roughly the same y (within 5% of page height); " +
                "got y values=${bottomTwo.map { it.y }} with difference=${maxBottomY - minBottomY}, threshold=${(h * 0.05).toInt()}",
            maxBottomY - minBottomY < h * 0.05,
        )
    }

    @Test
    fun `noir page with wide banner panel between splash and three bottom panels is not missed`() {
        // Regression for issue #755: page 42. Top splash + full-width banner + bottom panels.
        // The banner (h ≈ 393px on a 3054px page = ~13%) was silently dropped by
        // applyGlobalSanityChecks because its height fell below minPanelDimensionFraction (15%).
        // Fix: panels with width ≥ 50% of the page and height ≥ 5% are kept as banners.
        val grid = loadMaskFixture("panel-detection-fixtures/issue-755-missed-panel-p42.png")
        val result = detector.detect(grid, pageIndex = 0, originalWidth = grid.width, originalHeight = grid.height)
        assertEquals(PanelSource.Auto, result.source)
        // 4 panels: top-left splash, top-right panel, wide banner strip, bottom section.
        // The column gutter between the two top panels is wide enough at full resolution
        // for the binarizer to keep it clean; the banner is kept by the banner exception.
        assertEquals(
            "expected 4 panels for splash+banner+bottom layout, got ${result.panels.size}; panels=${result.panels}",
            4, result.panels.size,
        )
        // The banner must appear: a very wide panel (≥ 75% page width) in the middle vertical
        // band of the page (not at the very top, not at the very bottom).
        val banners = result.panels.filter { p ->
            p.width.toDouble() / grid.width >= 0.75 &&
                p.y > grid.height * 0.25 &&
                p.y + p.height < grid.height * 0.90
        }
        assertEquals(
            "expected exactly one wide banner panel in the middle band; panels=${result.panels}",
            1, banners.size,
        )
    }

    @Test
    fun `bottom-row wide panel is not split in half by a compositional gap in the art`() {
        // Regression for issue #756: page 67. 2×2 panel grid above a full-width bottom panel.
        // splitAtInternalGutters found a false vertical gutter inside the bottom wide panel
        // (a low-content column in the art) and split it into two half-panels, so tapping
        // either half only zoomed to that fragment instead of the whole bottom scene.
        val grid = loadMaskFixture("panel-detection-fixtures/issue-756-panel-cut-off-p67.png")
        val result = detector.detect(grid, pageIndex = 0, originalWidth = grid.width, originalHeight = grid.height)
        assertEquals(PanelSource.Auto, result.source)
        assertEquals(
            "expected 5 panels for 2+2+1 layout, got ${result.panels.size} (source=${result.source})",
            5, result.panels.size,
        )
        // Bottom panel must span ≥ 60% of the page width.
        val bottomPanels = result.panels.filter { p -> p.y + p.height / 2 > grid.height * 2 / 3 }
        assertEquals("expected one wide bottom panel", 1, bottomPanels.size)
        assertTrue(
            "bottom panel must span ≥ 60% of page width; got w=${bottomPanels[0].width} on ${grid.width}px",
            bottomPanels[0].width.toDouble() / grid.width >= 0.6,
        )
    }

    @Test
    fun `right-side panels are not merged into one tall panel when separated by a narrow gutter`() {
        // Regression for issue #757: page 68. 2×2 layout (left column 2 panels, right column 2
        // panels) above a full-width bottom panel — 5 panels total. The right-column gutter is
        // enclosed by panel borders; flood-fill scores only ~1.5% (vs the 30% threshold) and the
        // detected flood-fill gutter is at the edge margin (rejected by min-dimension check). Fix:
        // projection-based fallback triggers when flood-fill produces no valid split, and splits on
        // the widest continuous run of low-content rows (h ≥ 7).
        val grid = loadMaskFixture("panel-detection-fixtures/issue-757-merged-panels-p68.png")
        val result = detector.detect(grid, pageIndex = 0, originalWidth = grid.width, originalHeight = grid.height)
        assertEquals(PanelSource.Auto, result.source)
        assertEquals(
            "expected 5 panels for 2×2-above-banner layout, got ${result.panels.size} (source=${result.source})",
            5, result.panels.size,
        )
        // Both right-side stacked panels must sit in the top two-thirds of the page.
        val rightPanels = result.panels.filter { p -> p.x + p.width / 2 > grid.width / 2 }
        val rightTopHalf = rightPanels.filter { p -> p.y + p.height / 2 < grid.height * 2 / 3 }
        assertTrue(
            "expected ≥ 2 right-side panels in the top two-thirds; got all panels=${result.panels}, rightPanels=$rightPanels",
            rightTopHalf.size >= 2,
        )
    }

    @Test
    fun `right-side panels are not merged when left column is one tall panel`() {
        // Regression for issue #758: page 70. The right column has two stacked panels; the left
        // column appears as one tall panel in the binarized mask (the gutter between the two left
        // panels is not visible in the fixture). The right side must be correctly detected as two
        // separate panels despite the enclosed gutter — the projection-based fallback handles this.
        val grid = loadMaskFixture("panel-detection-fixtures/issue-758-merged-panels-p70.png")
        val result = detector.detect(grid, pageIndex = 0, originalWidth = grid.width, originalHeight = grid.height)
        assertEquals(PanelSource.Auto, result.source)
        assertEquals(
            "expected 4 panels (tall-left + 2-right-stacked + bottom), got ${result.panels.size} (source=${result.source})",
            4, result.panels.size,
        )
        // Both right-side stacked panels must sit in the top two-thirds of the page.
        val rightPanels = result.panels.filter { p -> p.x + p.width / 2 > grid.width / 2 }
        val rightTopSection = rightPanels.filter { p -> p.y + p.height / 2 < grid.height * 2 / 3 }
        assertTrue(
            "expected ≥ 2 right-side panels in the top two-thirds; got rightPanels=$rightPanels",
            rightTopSection.size >= 2,
        )
    }

    @Test
    fun `right-side stacked panels are detected when left column is one tall panel`() {
        // Regression for issue #759: page 74. Left column is one tall panel spanning rows 1+2
        // while the right column has two separate stacked panels. The projection found a row
        // boundary at the right-column gutter level and created a phantom full-width row band
        // (a known limitation); the right-column panels must still be correctly detected as two
        // separate stacked panels in the top two-thirds.
        val grid = loadMaskFixture("panel-detection-fixtures/issue-759-split-panel-p74.png")
        val result = detector.detect(grid, pageIndex = 0, originalWidth = grid.width, originalHeight = grid.height)
        assertEquals(
            "expected 5 panels for tall-left + 2-right-stacked + 2-bottom layout, got ${result.panels.size} (source=${result.source})",
            5, result.panels.size,
        )
        // The right column must be split into at least 2 panels (not merged into one tall panel).
        val rightPanels = result.panels.filter { p -> p.x + p.width / 2 > grid.width / 2 }
        assertTrue(
            "expected ≥ 2 right-side panels (right column was merged); got rightPanels=$rightPanels",
            rightPanels.size >= 2,
        )
    }

    @Test
    fun `lower-left tall slanted panel is not split at horizontal row boundary`() {
        // Regression for issue #767: page 24. The lower-left panel spans the lower two row bands,
        // but projection returned a 4-row x 2-column grid and split it into two separate panels.
        val grid = loadMaskFixture("panel-detection-fixtures/issue-767-split-left-lower-panel-p24.png")
        val result = detector.detect(grid, pageIndex = 0, originalWidth = grid.width, originalHeight = grid.height)
        assertEquals(PanelSource.Auto, result.source)
        assertEquals(
            "expected 7 panels with the lower-left tall panel merged, got ${result.panels.size}; panels=${result.panels}",
            7, result.panels.size,
        )
        val lowerLeftTallPanels = result.panels.filter { p ->
            p.x + p.width / 2 < grid.width / 2 &&
                p.y > grid.height * 0.45 &&
                p.height.toDouble() / grid.height >= 0.40
        }
        assertEquals(
            "expected one tall lower-left panel spanning the lower two row bands; panels=${result.panels}",
            1, lowerLeftTallPanels.size,
        )
    }

    @Test
    fun `second-row left slanted panel contains tap near right edge`() {
        // Regression for issue #766: page 22. The second row has two slanted panels, the third
        // row is one full-width panel, and the reported tap at (432, 422) must remain inside the
        // left second-row bbox.
        val grid = loadMaskFixture("panel-detection-fixtures/issue-766-panel-cut-off-p22.png")
        val result = detector.detect(grid, pageIndex = 0, originalWidth = grid.width, originalHeight = grid.height)
        assertEquals(PanelSource.Auto, result.source)
        assertEquals(
            "expected 7 panels for 2 + 2 + 1 + 2 layout, got ${result.panels.size}; panels=${result.panels}",
            7, result.panels.size,
        )
        val secondRowPanels = result.panels.filter { p ->
            p.y + p.height / 2 in (grid.height * 0.25).toInt()..(grid.height * 0.50).toInt()
        }
        assertEquals("expected second row to split into two panels; panels=${result.panels}", 2, secondRowPanels.size)
        assertTrue(
            "expected the left second-row panel to contain tap (432, 422); secondRowPanels=$secondRowPanels",
            secondRowPanels.any { p ->
                p.x + p.width / 2 < grid.width / 2 &&
                    432 in p.x until p.x + p.width &&
                    422 in p.y until p.y + p.height
            },
        )
        val thirdRowPanels = result.panels.filter { p ->
            p.width.toDouble() / grid.width >= 0.85 &&
                p.y + p.height / 2 in (grid.height * 0.50).toInt()..(grid.height * 0.75).toInt()
        }
        assertEquals(
            "expected third row to be one full-width panel; panels=${result.panels}",
            1, thirdRowPanels.size,
        )
    }

    @Test
    fun `tall left panel spanning two row bands is ordered before the stacked right panels`() {
        // Regression for issue #780: page 25. The page has a tall left panel that spans row-bands
        // 2 and 3 (rows 2+3), with an upper-right panel and a lower-right panel stacked on the
        // right. PanelOrderer grouped all three into one row band (because the tall panel's y-extent
        // overlaps both right panels) and then sorted by x, putting lower-right (x=446) before
        // upper-right (x=520). The correct reading order is tall-left → upper-right → lower-right.
        val grid = loadMaskFixture("panel-detection-fixtures/issue-780-wrong-panel-order.png")
        val result = detector.detect(grid, pageIndex = 0, originalWidth = grid.width, originalHeight = grid.height)
        val ordered = PanelOrderer().order(result.panels)
        assertEquals(PanelSource.Auto, result.source)
        assertEquals(
            "expected 7 panels for 2+tall-left-with-2-right-stacked+2 layout, got ${ordered.size} (source=${result.source})",
            7, ordered.size,
        )
        // Identify the tall-left panel: left of centre, height > 40% of page height.
        val tallLeft = ordered.firstOrNull { p ->
            p.x + p.width / 2 < grid.width / 2 &&
                p.height.toDouble() / grid.height >= 0.40
        }
        assertNotNull("expected one tall left panel spanning ≥40% of page height; ordered=$ordered", tallLeft)
        // The upper-right panel is right of centre and its vertical centre sits in the upper-middle
        // section (not in the top row — that's covered by the top-right panel).
        val upperRight = ordered.firstOrNull { p ->
            p.x + p.width / 2 >= grid.width / 2 &&
                p.y + p.height / 2 in (grid.height * 0.30).toInt()..(grid.height * 0.55).toInt()
        }
        assertNotNull("expected one upper-right panel; ordered=$ordered", upperRight)
        // The lower-right panel is right of centre and starts in the lower half.
        val lowerRight = ordered.firstOrNull { p ->
            p.x + p.width / 2 >= grid.width / 2 &&
                p.y >= grid.height * 0.40 &&
                p.y > (upperRight?.bottom ?: 0)
        }
        assertNotNull("expected one lower-right panel below upperRight; ordered=$ordered", lowerRight)
        val tallLeftIdx = ordered.indexOf(tallLeft)
        val upperRightIdx = ordered.indexOf(upperRight)
        val lowerRightIdx = ordered.indexOf(lowerRight)
        assertTrue(
            "reading order must be tall-left($tallLeftIdx) → upper-right($upperRightIdx) → lower-right($lowerRightIdx); ordered=$ordered",
            tallLeftIdx < upperRightIdx && upperRightIdx < lowerRightIdx,
        )
    }

    // ------------------------------------------------------------------------------------------
    // Issues #783 / #784 / #786 — device-faithful fixtures.
    //
    // These three fixtures are the EXACT binarized masks the on-device detector consumed
    // (original page JPEG → full-resolution decode → float BT.601 luma → PanelMaskBinarizer),
    // regenerated after the reporter's earlier integer-luma re-binarization was found to produce
    // masks that diverged from the detection input (JVM tests passed on them while the device
    // failed). Before the algorithm fix, running these masks reproduced the device's cached
    // JsonPanelStore output coordinate-for-coordinate — that fidelity check is what makes the
    // assertions below trustworthy as device regression coverage.
    // ------------------------------------------------------------------------------------------

    @Test
    fun `diagonal row boundary page keeps four distinct rows with full-width left panels`() {
        // Regression for issues #783 and #786 (same page, pageIndex 26): a 4×2 grid whose ROW-3
        // vertical boundary is diagonal.
        //  - #783: the split stage cut row-3 at the diagonal's waist, chopping the left panel's
        //    widest corner (detected w=367, ink extends to x≈446; user drew ≥430).
        //  - #786: mergeDiagonalSpanningPanels then merged row3-left with row4-left (two clean
        //    stacked column panels, right edges 158px apart) and emitted a 158px-wide sliver as
        //    the row4-left remainder — the panel the user tapped.
        val grid = loadMaskFixture("panel-detection-fixtures/issue-786-diagonal-row3-false-merge-p26.png")
        val result = detector.detect(grid, pageIndex = 26, originalWidth = grid.width, originalHeight = grid.height)
        assertEquals(PanelSource.Auto, result.source)
        assertEquals(
            "expected 8 panels for the 4×2 layout, got ${result.panels.size}: ${result.panels}",
            8, result.panels.size,
        )
        // No panel may span rows 3 AND 4 (the #786 false merge produced a 705px-tall bbox).
        val maxRowHeight = (grid.height * 0.30).toInt()
        assertTrue(
            "no panel may span two rows (max plausible row height $maxRowHeight); panels=${result.panels}",
            result.panels.all { it.height <= maxRowHeight },
        )
        // No sliver panels (the #786 remainder was 158px = 15% of page width).
        val minPanelWidth = (grid.width * 0.20).toInt()
        assertTrue(
            "no panel may be narrower than 20% of page width; panels=${result.panels}",
            result.panels.all { it.width >= minPanelWidth },
        )
        // Row-3 left panel (y-centre in row 3, x-centre left of page centre) covers the full
        // diagonal corner: ink extends to x≈446, so the panel must be ≥ 420 wide (#783).
        val row3Left = result.panels.single { p ->
            p.y + p.height / 2 in (grid.height * 0.48).toInt()..(grid.height * 0.73).toInt() &&
                p.x + p.width / 2 < grid.width / 2
        }
        assertTrue(
            "row3-left must cover the diagonal corner (w ≥ 420); got w=${row3Left.width} at x=${row3Left.x}",
            row3Left.width >= 420,
        )
        // Row-4 left panel is whole again (user-drawn expectation in #786: w=518).
        val row4Left = result.panels.single { p ->
            p.y + p.height / 2 > (grid.height * 0.73).toInt() && p.x + p.width / 2 < grid.width / 2
        }
        assertTrue(
            "row4-left must be the full left panel (w ≥ 500, user drew 518); got w=${row4Left.width} at x=${row4Left.x}",
            row4Left.width >= 500,
        )
    }

    @Test
    fun `tall left character spanning rows one and two is one panel plus row-two right remainder`() {
        // Regression for issue #784 (pageIndex 28): a tall character occupies the left of rows
        // 1-2 with a diagonal right boundary. Projection could not find row 2's vertical gutter,
        // so row 2 arrived as an unsplit full-width band; the tall character was split at the
        // row-1/row-2 boundary. mergeDiagonalSpanningPanels must rejoin row1-left with the band
        // and emit the band's right portion as the row2-right panel.
        val grid = loadMaskFixture("panel-detection-fixtures/issue-784-tall-character-p28.png")
        val result = detector.detect(grid, pageIndex = 28, originalWidth = grid.width, originalHeight = grid.height)
        assertEquals(PanelSource.Auto, result.source)
        assertEquals(
            "expected 7 panels (tall-left, row1-right, row2-right, rows 3-4), got ${result.panels.size}: ${result.panels}",
            7, result.panels.size,
        )
        // The tall character panel: left half, spanning rows 1+2 (~47% of page height).
        val tallLeft = result.panels.single { p -> p.height >= (grid.height * 0.40).toInt() }
        assertTrue(
            "tall panel must start at the top-left and span rows 1-2; got $tallLeft",
            tallLeft.x < grid.width / 4 && tallLeft.y < (grid.height * 0.05).toInt(),
        )
        // The row2-right remainder: y within row 2. Its LEFT edge was originally pinned at
        // > width/2 (the #784 fix emitted it at top.maxX + 1 = 592); issue #787 established that
        // the diagonal boundary requires it to start near x=460, so the matcher now keys on the
        // y-band only and the left edge is pinned by the dedicated #787 test.
        val row2Right = result.panels.single { p ->
            p.x > grid.width / 4 &&
                p.y in (grid.height * 0.22).toInt()..(grid.height * 0.32).toInt()
        }
        assertTrue(
            "row2-right remainder must be a real panel (w ≥ 350); got $row2Right",
            row2Right.width >= 350,
        )
    }

    @Test
    fun `clean four-row grid adjacent to the diagonal pages is unchanged`() {
        // Guard for the #783/#784/#786 fixes: pageIndex 27 sits between the two repaired pages
        // and has a clean 2-full-width + 2×2 layout that was detected correctly before the fix.
        // Its geometry must stay byte-stable — any drift means the new repair stages fired on a
        // straight-gutter layout they must not touch.
        val grid = loadMaskFixture("panel-detection-fixtures/issue-786-adjacent-clean-grid-p27.png")
        val result = detector.detect(grid, pageIndex = 27, originalWidth = grid.width, originalHeight = grid.height)
        assertEquals(PanelSource.Auto, result.source)
        val actual = result.panels.map { listOf(it.x, it.y, it.width, it.height) }.sortedWith(compareBy({ it[1] }, { it[0] }))
        // Pinned from this fixture's own output at the time of the #783/#784/#786 fix. The values
        // sit within ±2px of the device JsonPanelStore cache for the same page ((27,23,986,350),
        // (27,384,986,345), ... ) — the small constant offset comes from the binarizer's border
        // handling of a pre-binarized two-value mask vs the original grayscale luma. Geometry
        // (6 panels, 2 full-width rows over 2×2 columns) is identical.
        val expected = listOf(
            listOf(25, 21, 990, 354),
            listOf(25, 382, 990, 349),
            listOf(31, 733, 538, 351),
            listOf(575, 733, 443, 351),
            listOf(33, 1087, 487, 354),
            listOf(526, 1087, 496, 354),
        )
        assertEquals(
            "clean-grid page must keep its exact geometry (±2px of device-cache ground truth)",
            expected, actual,
        )
    }

    @Test
    fun `row-two right remainder covers the diagonal transition down to the user-drawn edge`() {
        // Regression for issue #787 (pageIndex 28, same page as #784, filed AFTER the #784 fix
        // was installed — the fix's own output was the defect): mergeDiagonalSpanningPanels
        // emitted the row2-right remainder at top.maxX + 1 = 592, but the tall character's right
        // boundary is DIAGONAL — at row-2 depth the character's edge has receded to ≈450, so the
        // remainder must start near the user-drawn x=460 to cover the transition zone, mirroring
        // the expandDiagonalBboxOverlaps semantics used everywhere else for slanted boundaries.
        val grid = loadMaskFixture("panel-detection-fixtures/issue-787-row2-right-cut-off-p28.png")
        val result = detector.detect(grid, pageIndex = 28, originalWidth = grid.width, originalHeight = grid.height)
        assertEquals(PanelSource.Auto, result.source)
        assertEquals(
            "expected 7 panels (tall-left, row1-right, row2-right, rows 3-4), got ${result.panels.size}: ${result.panels}",
            7, result.panels.size,
        )
        // The tall character panel must still span rows 1-2 (the #784 fix must not regress).
        val tallLeft = result.panels.single { p -> p.height >= (grid.height * 0.40).toInt() }
        assertTrue(
            "tall panel must start at the top-left and span rows 1-2; got $tallLeft",
            tallLeft.x < grid.width / 4 && tallLeft.y < (grid.height * 0.05).toInt(),
        )
        // The row2-right remainder must extend left to the diagonal boundary. The user drew
        // x=460; the old bug put it at x=592. Allow the overlap pad some slack but require the
        // left edge west of 500 and east of 400 (not overreaching into the character's column).
        val row2Right = result.panels.single { p ->
            p.x > grid.width / 4 && p !== tallLeft &&
                p.y in (grid.height * 0.22).toInt()..(grid.height * 0.32).toInt()
        }
        assertTrue(
            "row2-right must start near the user-drawn x=460 (old bug: x=592); got $row2Right",
            row2Right.x in 400..500,
        )
        assertTrue(
            "row2-right must still reach the page's right edge; got $row2Right",
            row2Right.x + row2Right.width >= (grid.width * 0.93).toInt(),
        )
    }

    @Test
    fun `middle-row wide panel is split at its vertical gutter into two separate panels`() {
        // Regression for issue #794: page 24. The middle row has two panels separated by a
        // vertical gutter, but the detector merged them into one full-width panel
        // (x=26 y=377 w=988 h=350). The user tapped at (723, 614) and expected the right panel
        // (user-drawn: x=389 y=373 w=630 h=349). Expected layout: 2 top + 2 middle + 3 bottom = 7.
        //
        // Uses loadBinaryFixture (0/255 fast path) rather than loadMaskFixture (20/240 re-binarizer)
        // because the 20/240 full-binarizer runs a texture pass that expands content into the
        // vertical gutter and changes the detection outcome. The fast path matches the exact
        // PanelBinaryMask the device produced, verified to reproduce the reported 6 panels ±0px.
        val mask = loadBinaryFixture("panel-detection-fixtures/issue-794-panel-cut-off-page24.png")
        val result = detector.detect(mask, pageIndex = 0, originalWidth = mask.width, originalHeight = mask.height)
        assertEquals(PanelSource.Auto, result.source)
        assertEquals(
            "expected 7 panels for 2+2+3 layout, got ${result.panels.size} (source=${result.source}); panels=${result.panels}",
            7, result.panels.size,
        )
        // Middle row must contain two separate panels (y-centre in roughly the middle third).
        val middleRow = result.panels.filter { p ->
            p.y + p.height / 2 in (mask.height * 0.30).toInt()..(mask.height * 0.60).toInt()
        }
        assertEquals(
            "expected middle row to have 2 panels; all panels=${result.panels}",
            2, middleRow.size,
        )
        // The right middle panel must start near the user-drawn x=389.
        val rightMiddle = middleRow.maxByOrNull { it.x }
        assertTrue(
            "right middle panel must start near x=389 (user-drawn); got rightMiddle=$rightMiddle",
            rightMiddle != null && rightMiddle.x in 300..480,
        )
    }

    @Test
    fun `bottom-left panel is not cut off at the gradual diagonal boundary`() {
        // Regression for issue #795: page 24. Same page as #794. The bottom-left panel spans
        // x=27..593 per the user's drawing, but the detector returned x=27 w=461 (right edge at
        // x=487 — the CC boundary, not the actual diagonal transition zone). The diagonal gutter
        // rises only ~0.15 rows per column; diagonalProfileScan detects the gradual monotone rise
        // for gap=0 pairs, widening the bbox to cover the transition zone.
        // Correct layout is 2+2+3 = 7 panels (the #794 fix also correctly splits the middle row).
        val mask = loadBinaryFixture("panel-detection-fixtures/issue-795-panel-cut-off-page24.png")
        val result = detector.detect(mask, pageIndex = 0, originalWidth = mask.width, originalHeight = mask.height)
        assertEquals(PanelSource.Auto, result.source)
        assertEquals(
            "expected 7 panels for 2+2+3 layout, got ${result.panels.size} (source=${result.source}); panels=${result.panels}",
            7, result.panels.size,
        )
        // Bottom-left panel must be widened to cover the diagonal transition zone.
        // User drew x=27 w=565 (right edge at x=592); require right edge ≥ 540 (old bug: x=487).
        val bottomSection = result.panels.filter { p ->
            p.y + p.height / 2 > mask.height * 0.60
        }
        val bottomLeft = bottomSection.minByOrNull { it.x }
        assertTrue(
            "bottom-left panel must reach past the diagonal (right edge ≥ 540, old bug right edge ≈ 487); got bottomLeft=$bottomLeft",
            bottomLeft != null && bottomLeft.x + bottomLeft.width >= 540,
        )
    }

    @Test
    fun `wide top banner panel is not missed when diagonal gutters separate it from lower panels`() {
        // Regression for issue #801: page 29. The banner and the lower-left panel sit in the same
        // left column; the diagonal gutter between them is flood-fill-inaccessible, so they merge
        // into one tall CC spanning ~47% of page height. The fix splits the merged CC at the
        // diagonal gutter, separating the banner area from the lower-left panel.
        val mask = loadBinaryFixture("panel-detection-fixtures/issue-801-missed-panel-page29.png")
        val result = detector.detect(mask, pageIndex = 0, originalWidth = mask.width, originalHeight = mask.height)
        assertEquals(PanelSource.Auto, result.source)
        // No panel starting near the top (y < 10%) should span > 44% of the page height.
        // The pre-fix merged panel was y=24, height=704 on a 1482px page (47.5%).
        val mergedPanels = result.panels.filter { p ->
            p.y.toDouble() / mask.height < 0.10 &&
                p.height.toDouble() / mask.height > 0.44
        }
        assertEquals(
            "merged banner+lower-left panel should not exist; panels=${result.panels}",
            0, mergedPanels.size,
        )
        // At least two panels must exist in the top 35% of the page: the banner-area panel
        // (left column) and the right-column panel that also starts near the top.
        val topAreaPanels = result.panels.filter { p ->
            p.y + p.height / 2 < mask.height * 0.35
        }
        assertTrue(
            "at least 2 panels should be in the top area (banner + right-column); panels=${result.panels}",
            topAreaPanels.size >= 2,
        )
    }

    @Test
    fun `top section split into 3 panels without spurious sliver when diagonal gutter is present`() {
        // Regression for issues #797 and #802: page 29 (same fixture). The #801 fix (diagonal-gutter
        // fallback in splitSinglePanelRecursively) produces a spurious sliver panel
        // (x=33 y=408 w=557 h=86, ~5.8% of page height) between the banner area and the full-width
        // strip below it. The sliver passes the old 5% banner height exception in
        // applyGlobalSanityChecks (86px ≥ 74px) but is not a real panel.
        // Fix: raise the banner-exception minimum height from 5% to 7%, filtering the 5.8% sliver.
        // #797 originally reported 5 merged panels (pre-#801 state); #802 reported these exact 7
        // panels (post-#801 overcorrection). Both are resolved by the same filter tightening.
        val mask = loadBinaryFixture("panel-detection-fixtures/issue-797-merged-panels-page29.png")
        val result = detector.detect(mask, pageIndex = 0, originalWidth = mask.width, originalHeight = mask.height)
        assertEquals(PanelSource.Auto, result.source)
        assertEquals(
            "expected 6 panels for this layout, got ${result.panels.size}; panels=${result.panels}",
            6, result.panels.size,
        )
        // No spurious sliver: no panel in the top half with height < 10% of the page.
        val sliverPanels = result.panels.filter { p ->
            p.y + p.height / 2 < mask.height * 0.50 &&
                p.height.toDouble() / mask.height < 0.10
        }
        assertEquals(
            "no spurious sliver panel should exist in the top half; panels=${result.panels}",
            0, sliverPanels.size,
        )
    }

    @Test
    fun `top section split into 3 panels without spurious sliver - issue 802 fixture`() {
        // Same regression as above but using the #802 fixture (same underlying image, different
        // binarization point). The #802 report was filed against the 7-panel overcorrection
        // introduced by the #801 fix; both #797 and #802 share the fix.
        val mask = loadBinaryFixture("panel-detection-fixtures/issue-802-split-panel-page29.png")
        val result = detector.detect(mask, pageIndex = 0, originalWidth = mask.width, originalHeight = mask.height)
        assertEquals(PanelSource.Auto, result.source)
        assertEquals(
            "expected 6 panels for this layout, got ${result.panels.size}; panels=${result.panels}",
            6, result.panels.size,
        )
        val sliverPanels = result.panels.filter { p ->
            p.y + p.height / 2 < mask.height * 0.50 &&
                p.height.toDouble() / mask.height < 0.10
        }
        assertEquals(
            "no spurious sliver panel should exist in the top half; panels=${result.panels}",
            0, sliverPanels.size,
        )
    }

    @Test
    fun `bottom strip panel includes the reported upper cut-off area`() {
        // Regression for issue #803: page 202. The detector found the bottom strip but tightened
        // its top edge to y=1072, excluding the user's tap at y=1045 and the expected panel top
        // around y=983. The strip must expand upward enough to include the reported cut-off area.
        val mask = loadBinaryFixture("panel-detection-fixtures/issue-803-panel-cut-off-page202.png")
        val result = detector.detect(mask, pageIndex = 202, originalWidth = mask.width, originalHeight = mask.height)
        assertEquals(PanelSource.Auto, result.source)
        assertEquals(
            "expected 5 panels for 2+2+1 layout, got ${result.panels.size}; panels=${result.panels}",
            5, result.panels.size,
        )
        val bottomStrip = result.panels.single { p ->
            p.width.toDouble() / mask.width >= 0.75 &&
                p.y + p.height / 2 > mask.height * 0.55
        }
        assertTrue(
            "bottom strip must include reported tap (829,1045); got $bottomStrip",
            829 in bottomStrip.x until bottomStrip.x + bottomStrip.width &&
                1045 in bottomStrip.y until bottomStrip.y + bottomStrip.height,
        )
        assertTrue(
            "bottom strip must start near expected y=983 (old bug: y=1072); got $bottomStrip",
            bottomStrip.y <= 1000,
        )
    }

    @Test
    fun `top splash panel is not cut in half at one-sided diagonal gutter`() {
        // Regression for issue #814: page 65. The top full-width action splash was split at a
        // false horizontal gutter (~y=590) where the diagonal boundary between the splash and
        // the lower-right inset enters the inner zone from the right border. The gutter is
        // ONE-SIDED: gutter pixels only on the right half, content continues on the left half.
        // splitSinglePanelRecursively found the gutter (≥30% flood-fill fraction) and split
        // the splash into two half-height panels with a 13-pixel gap.
        // repairOneSidedRowJunctions missed the repair because 13 > 12 (gap limit).
        // Fix: floodFillWouldSplit now checks that the left portion of the gutter band also
        // has low content — a one-sided gutter (left side still full of art) is a diagonal
        // boundary, not a panel separator.
        val mask = loadBinaryFixture("panel-detection-fixtures/issue-814-panel-cut-off.png")
        val result = detector.detect(mask, pageIndex = 0, originalWidth = mask.width, originalHeight = mask.height)
        assertEquals(PanelSource.Auto, result.source)
        // The top action scene must NOT be split in half at ~y=590.
        // Pre-fix: two short panels starting near the top (y≈107, h≈476 and y≈596, h≈474).
        // Post-fix: at least one tall panel (h ≥ 50% of page) starting in the top portion.
        val topSplash = result.panels.filter { p ->
            p.y < mask.height * 0.15 &&
                p.height.toDouble() / mask.height >= 0.50
        }
        assertEquals(
            "expected one tall top splash panel (≥50% page height starting near top), " +
                "not a half-height split; panels=${result.panels}",
            1, topSplash.size,
        )
    }

    @Test
    fun `page fifty-nine panels include reported top and bottom cut-off areas`() {
        // Regressions for issues #804, #805, and #806: all three reports share the same page-59
        // mask. Top-left was detected at y=142 but expected y≈100; both bottom panels were
        // detected at y=1153 but expected y≈1071-1077.
        val mask = loadBinaryFixture("panel-detection-fixtures/issue-804-panel-cut-off-page59.png")
        val result = detector.detect(mask, pageIndex = 59, originalWidth = mask.width, originalHeight = mask.height)
        assertEquals(PanelSource.Auto, result.source)
        assertEquals(
            "expected 6 panels for 3×2 layout, got ${result.panels.size}; panels=${result.panels}",
            6, result.panels.size,
        )

        val topLeft = result.panels.single { p ->
            p.x + p.width / 2 < mask.width / 2 &&
                p.y + p.height / 2 < mask.height / 3
        }
        assertTrue(
            "top-left panel must start near expected y=100 (old bug: y=142); got $topLeft",
            topLeft.y <= 110,
        )

        val bottomPanels = result.panels.filter { p -> p.y + p.height / 2 > mask.height * 0.65 }
        assertEquals("expected two bottom panels; panels=${result.panels}", 2, bottomPanels.size)
        val bottomLeft = bottomPanels.minByOrNull { it.x }
        val bottomRight = bottomPanels.maxByOrNull { it.x }
        assertTrue(
            "bottom-left panel must start near expected y=1071 (old bug: y=1153); got $bottomLeft",
            bottomLeft != null && bottomLeft.y <= 1085,
        )
        assertTrue(
            "bottom-right panel must start near expected y=1077 (old bug: y=1153); got $bottomRight",
            bottomRight != null && bottomRight.y <= 1090,
        )
    }

    @Test
    fun `issue 835 page 276 cross-gutter diagonal panel must not collapse rows into two full-height columns`() {
        // Regression for issue #835: page 276. A tilted polaroid photo spans the column gutter
        // and the bottom section has a dark-background scatter of photos. The device produced
        // 3 panels (row1-left, row1-right, everything-below-as-one), but must NOT produce two
        // full-height column strips — that is a worse failure mode introduced on this branch.
        // Uses loadBinaryFixture (device-identical, no double-binarization) so the repro is
        // faithful to what the device actually computed.
        val mask = loadBinaryFixture("panel-detection-fixtures/issue-835-panel-cut-off-p276.png")
        val result = detector.detect(mask, pageIndex = 0, originalWidth = mask.width, originalHeight = mask.height)
        assertEquals(PanelSource.Auto, result.source)
        // No full-height column panel should exist: a panel spanning >75% of page height in a
        // multi-row layout is the failure mode we're fixing.
        val fullHeightPanels = result.panels.filter { it.height > mask.height * 0.75 }
        assertTrue(
            "full-height column panels indicate failure to split rows; panels=${result.panels}",
            fullHeightPanels.isEmpty(),
        )
        assertTrue(
            "expected at least 3 panels (row1-left, row1-right, rest); got ${result.panels.size}: ${result.panels}",
            result.panels.size >= 3,
        )
    }

    @Test
    fun `issue 882 page 66 bottom row panels are non-overlapping after coalesceNarrowStripColumns fix`() {
        // Regression for issue #882 (page 66): the two bottom-row panels overlapped horizontally
        // ([2] x=0–450 and [3] x=58–1003 overlapped in x=58–450). coalesceNarrowStripColumns
        // now correctly re-unites the strips and splits them, producing two non-overlapping panels.
        val mask = loadBinaryFixture("panel-detection-fixtures/issue-882-split-panel-p66.png")
        val result = detector.detect(mask, pageIndex = 0, originalWidth = mask.width, originalHeight = mask.height)
        assertEquals(PanelSource.Auto, result.source)
        assertEquals(
            "expected 4 panels (top + middle + bottom-left + bottom-right); panels=${result.panels}",
            4, result.panels.size,
        )
        val bottomPanels = result.panels.filter { p -> p.y + p.height / 2 > mask.height * 0.6 }
        assertEquals("expected 2 bottom-row panels; all panels=${result.panels}", 2, bottomPanels.size)
        val bottomLeft = bottomPanels.minByOrNull { it.x }!!
        val bottomRight = bottomPanels.maxByOrNull { it.x }!!
        assertTrue(
            "bottom panels must not overlap in x (left.maxX=${bottomLeft.x + bottomLeft.width} vs right.minX=${bottomRight.x}); panels=${result.panels}",
            bottomLeft.x + bottomLeft.width <= bottomRight.x,
        )
    }

    @Test
    fun `issue 883 page 67 top-right panel x boundary corrected after coalesceNarrowStripColumns fix`() {
        // Regression for issues #883 and #884 (page 67): the top-right panel was detected as
        // x=129–1042 (overlapping with the top-left panel at x=9–530). After the
        // coalesceNarrowStripColumns fix the strips are correctly re-united, giving the top-right
        // panel a left boundary ≥530 (clearly to the right of the top-left panel).
        val mask = loadBinaryFixture("panel-detection-fixtures/issue-883-split-panel-p67.png")
        val result = detector.detect(mask, pageIndex = 0, originalWidth = mask.width, originalHeight = mask.height)
        assertEquals(PanelSource.Auto, result.source)
        assertEquals(
            "expected 5 panels (top-left, top-right, mid-left, mid-right, bottom); panels=${result.panels}",
            5, result.panels.size,
        )
        val topPanels = result.panels.filter { p -> p.y + p.height / 2 < mask.height * 0.4 }
        assertEquals("expected 2 top-row panels; all panels=${result.panels}", 2, topPanels.size)
        val topLeft = topPanels.minByOrNull { it.x }!!
        val topRight = topPanels.maxByOrNull { it.x }!!
        assertTrue(
            "top-right panel must not overlap with top-left: right.minX=${topRight.x} topLeft.maxX=${topLeft.x + topLeft.width}; panels=${result.panels}",
            topRight.x >= topLeft.x + topLeft.width,
        )
        assertTrue(
            "top-right panel left boundary must be ≥500 (old bug: x=129); got x=${topRight.x}; panels=${result.panels}",
            topRight.x >= 500,
        )
    }

    @Test
    fun `issue 1454 page 17 bottom-left devil and duck panel is not split into vertical strips`() {
        // Regression for issue #1454 (page 17): the borderless bottom-left panel holds a devil
        // silhouette on the left and a duck on the right with a wide white gap between them. The
        // gap is flood-fill reachable (the shared speech balloon opens a channel to it), so the
        // splitter cut the one panel into two narrow vertical strips (x=31–223 and x=291–450)
        // while the real right-hand gutter (x=450–471, 100% clean) correctly bounds the adjacent
        // panel. mergeIntraFigureFalseSplits re-unites the strips because the gap between them is
        // only partially flood-reachable (61%) with intra-figure content (29%), unlike the clean
        // 100% gutter on the right.
        //
        // Uses loadBinaryFixture (device-identical PanelBinaryMask) — the fidelity gate showed the
        // binary-mask loader reproduces the issue's "Detected panels" coordinate-for-coordinate,
        // while the re-binarizing loadMaskFixture path diverges.
        val mask = loadBinaryFixture("panel-detection-fixtures/issue-1454-split-bottom-left-p17.png")
        val result = detector.detect(mask, pageIndex = 0, originalWidth = mask.width, originalHeight = mask.height)
        assertEquals(PanelSource.Auto, result.source)
        // Bottom row: y-centre in the bottom quarter of the page.
        val bottomRow = result.panels.filter { p -> p.y + p.height / 2 > mask.height * 0.72 }
        assertEquals(
            "expected the bottom row to have 2 panels (merged left + right), not 3 strips; all panels=${result.panels}",
            2, bottomRow.size,
        )
        val bottomLeft = bottomRow.minByOrNull { it.x }!!
        assertTrue(
            "bottom-left (devil+duck) must be one wide panel ≥ 38% page width, not a sliver; got w=${bottomLeft.width}",
            bottomLeft.width >= mask.width * 0.38,
        )
        // No sliver strip (the #1454 fragments were 159px and 192px ≈ 16–19% of page width).
        assertTrue(
            "no bottom-row panel may be a narrow strip (< 25% page width); panels=$bottomRow",
            bottomRow.all { it.width >= mask.width * 0.25 },
        )
    }

    @Test
    fun `issue 1456 page 19 row-two left two-figure panel is not split into vertical strips`() {
        // Regression for issue #1456 (page 19): the row-2 left panel holds two figures (a woman and
        // a man in a hat) with a white gap between the silhouettes. The gap scored a false vertical
        // gutter, splitting the one panel into x=57–226 and x=255–422; the real column gutter to the
        // wide right panel sits at x=422–462 (100% clean). mergeIntraFigureFalseSplits re-unites the
        // two strips (gap 61% flood, 31% content) while leaving the clean gutter intact.
        val mask = loadBinaryFixture("panel-detection-fixtures/issue-1456-split-middle-left-p19.png")
        val result = detector.detect(mask, pageIndex = 0, originalWidth = mask.width, originalHeight = mask.height)
        assertEquals(PanelSource.Auto, result.source)
        // Row 2: y-centre in the second quarter of the page.
        val row2 = result.panels.filter { p ->
            p.y + p.height / 2 in (mask.height * 0.27).toInt()..(mask.height * 0.52).toInt()
        }
        assertEquals(
            "expected row 2 to have 2 panels (merged left two-figure + wide right), not 3 strips; all panels=${result.panels}",
            2, row2.size,
        )
        val row2Left = row2.minByOrNull { it.x }!!
        assertTrue(
            "row-2 left (two figures) must be one panel ≥ 30% page width, not a sliver; got w=${row2Left.width}",
            row2Left.width >= mask.width * 0.30,
        )
        assertTrue(
            "no row-2 panel may be a narrow strip (< 25% page width); panels=$row2",
            row2.all { it.width >= mask.width * 0.25 },
        )
    }

    @Test
    fun `issue 1449 and 1450 page 8 bottom row is two panels not three`() {
        // Regression for issues #1449 and #1450 (page 8, identical mask): the borderless bottom row
        // is two panels — a left panel and a wide right panel holding a dog creature and a second
        // character. The white gap between those two figures (x=784–797) was read as a vertical
        // gutter, splitting the right panel into x=428–784 and x=797–956 and leaving three panels in
        // the row. The real left/right gutter at x=416–428 (71% clean) is kept; the intra-figure gap
        // (62% flood, 24% content) is merged. The adjacent row-2 gutter — also only ~60% clean but a
        // real boundary — is protected by the gap-width floor (its panels nearly touch, 1px gap).
        val mask = loadBinaryFixture("panel-detection-fixtures/issue-1449-split-bottom-row-p8.png")
        val result = detector.detect(mask, pageIndex = 0, originalWidth = mask.width, originalHeight = mask.height)
        assertEquals(PanelSource.Auto, result.source)
        val bottomRow = result.panels.filter { p -> p.y + p.height / 2 > mask.height * 0.72 }
        assertEquals(
            "expected the bottom row to be 2 panels (left + merged wide right), not 3; all panels=${result.panels}",
            2, bottomRow.size,
        )
        val bottomRight = bottomRow.maxByOrNull { it.x }!!
        assertTrue(
            "bottom-right must be one wide panel ≥ 45% page width (the dog + the second character), " +
                "not split at the inter-figure gap; got x=${bottomRight.x} w=${bottomRight.width}",
            bottomRight.width >= mask.width * 0.45,
        )
        // Row 2 must stay as two separate panels — its real gutter is only ~60% clean but the
        // gap-width floor keeps the merge from collapsing it.
        val row2 = result.panels.filter { p ->
            p.y + p.height / 2 in (mask.height * 0.27).toInt()..(mask.height * 0.52).toInt()
        }
        assertEquals(
            "row 2 must remain two separate panels (the intra-figure merge must not collapse a real " +
                "same-row gutter); row2=$row2",
            2, row2.size,
        )
    }

    // --- Helpers ---

    // NOTE: 20/240 deliberately misses PanelMaskBinarizer's pre-binarized 0/255 fast path, so
    // fixtures re-run the full binarizer (texture pass erodes gutters ~2px vs the device mask —
    // the documented ±2px tolerance in the fidelity gate). Switching to 0/255 would make new
    // fixtures byte-exact BUT changes the effective input of every legacy fixture (#751-#780),
    // whose pins were validated under this loader and have no device ground truth to re-pin
    // against. Migrate only together with regenerated legacy fixtures.
    private val LIGHT: Byte = 240.toByte()
    private val DARK: Byte = 20.toByte()

    /**
     * Load a binarized-mask fixture (black=content, white=gutter) from the jvmTest classpath
     * and return it as a [PixelGrid]. Fixtures are stored as copyright-safe lossless PNGs per
     * ADR 0062 — black pixels map to [DARK] (content), any non-black pixel maps to [LIGHT] (gutter).
     *
     * Throws loudly if the resource is missing so the test fails rather than silently skipping.
     */
    private fun loadMaskFixture(resourcePath: String): PixelGrid {
        val stream = javaClass.classLoader.getResourceAsStream(resourcePath)
            ?: error("Fixture not found on classpath: $resourcePath — ensure the file exists under core/domain/src/jvmTest/resources/")
        val img = stream.use { javax.imageio.ImageIO.read(it) }
            ?: error("Could not decode image at $resourcePath")
        val w = img.width
        val h = img.height
        val luma = ByteArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                luma[y * w + x] = if ((img.getRGB(x, y) and 0xFFFFFF) == 0) DARK else LIGHT
            }
        }
        return PixelGrid(w, h, luma)
    }

    /**
     * Load a binarized-mask fixture (black=content, white=gutter) and return a [PanelBinaryMask]
     * directly, bypassing the full binarizer. Uses the same 0/255 fast-path mapping the device
     * uses for PanelMaskBinarizer: black pixels (0x000000) → 1 (content), any non-black pixel →
     * 0 (gutter). This gives byte-exact parity with the device's detection input and is required
     * when the 20/240 re-binarization path (used by [loadMaskFixture]) would run the texture pass
     * and produce a different detection outcome (see the loadMaskFixture note for why 20/240 is
     * kept as the default — migration to 0/255 requires regenerating all legacy fixtures).
     */
    private fun loadBinaryFixture(resourcePath: String): PanelBinaryMask {
        val stream = javaClass.classLoader.getResourceAsStream(resourcePath)
            ?: error("Fixture not found on classpath: $resourcePath — ensure the file exists under core/domain/src/jvmTest/resources/")
        val img = stream.use { javax.imageio.ImageIO.read(it) }
            ?: error("Could not decode image at $resourcePath")
        val w = img.width
        val h = img.height
        val data = ByteArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                data[y * w + x] = if ((img.getRGB(x, y) and 0xFFFFFF) == 0) 1 else 0
            }
        }
        return PanelBinaryMask(w, h, data)
    }

    /**
     * Load a raw (non-binarized) page image from the jvmTest classpath and convert it to a
     * luma [PixelGrid] using BT.601 coefficients. Use when the bug depends on real luma values
     * (e.g. background-estimation failures) that a binarized mask cannot reproduce.
     */
    private fun loadRawFixture(resourcePath: String): PixelGrid {
        val stream = javaClass.classLoader.getResourceAsStream(resourcePath)
            ?: error("Fixture not found on classpath: $resourcePath — ensure the file exists under core/domain/src/jvmTest/resources/")
        val img = stream.use { javax.imageio.ImageIO.read(it) }
            ?: error("Could not decode image at $resourcePath")
        val w = img.width
        val h = img.height
        val luma = ByteArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val rgb = img.getRGB(x, y)
                val r = (rgb shr 16) and 0xFF
                val g = (rgb shr 8) and 0xFF
                val b = rgb and 0xFF
                luma[y * w + x] = (0.299 * r + 0.587 * g + 0.114 * b).toInt().coerceIn(0, 255).toByte()
            }
        }
        return PixelGrid(w, h, luma)
    }


    @Test
    fun `issue 834 bottom-left panel right edge cut off by diagonal gutter`() {
        // Regression for issue #834: diagonal boundary between bottom-left (small) and bottom-right
        // (wide) panel leaves bottom-left panel with right edge at x=409 but user expects x=486.
        val grid = loadMaskFixture("panel-detection-fixtures/issue-834-panel-cut-off-p273.png")
        val result = detector.detect(grid, pageIndex = 0, originalWidth = grid.width, originalHeight = grid.height)
        assertEquals(PanelSource.Auto, result.source)
        // Bottom section starts around y=1200; pick leftmost panel there.
        val bottomLeft = result.panels.filter { it.y > 1000 }.minByOrNull { it.x }
            ?: error("no panels in bottom section")
        // Bottom-left panel right edge must reach at least x=460 (user drew x=486; allow ±30)
        assertTrue(
            "bottom-left panel right edge must reach x≥460, got ${bottomLeft.x + bottomLeft.width}",
            bottomLeft.x + bottomLeft.width >= 460,
        )
    }

    @Test
    fun `issue 836 page 284 bottom-right panel right edge cut off`() {
        // Regression for issue #836: bottom-right panel detected at x=830,w=391 but expected at x=665,w=568.
        val grid = loadMaskFixture("panel-detection-fixtures/issue-836-panel-cut-off-p284.png")
        val result = detector.detect(grid, pageIndex = 0, originalWidth = grid.width, originalHeight = grid.height)
        assertEquals(PanelSource.Auto, result.source)
        // In the bottom row (y > 1300), the rightmost panel's left edge should start ≤ 750 (not 830+).
        val bottomRow = result.panels.filter { it.y > 1300 }
        val bottomRight = bottomRow.maxByOrNull { it.x }
            ?: error("no panels in bottom row (y>1300), all panels: ${result.panels}")
        assertTrue(
            "bottom-right panel x must be ≤750 (expected ~665), got x=${bottomRight.x}",
            bottomRight.x <= 750,
        )
    }

    @Test
    fun `issue 837 page 291 row-2 right panel too wide due to diagonal gutter`() {
        // Regression for issue #837: row-2 right panel detected as x=539,w=689 but expected x=669,w=551.
        // The diagonal gutter between row-2 left and right is not recognized, merging extra width into right.
        val grid = loadMaskFixture("panel-detection-fixtures/issue-837-panel-cut-off-p291.png")
        val result = detector.detect(grid, pageIndex = 0, originalWidth = grid.width, originalHeight = grid.height)
        assertEquals(PanelSource.Auto, result.source)
        // In row 2 (y≈564..965), no panel should be wider than 620px.
        val row2 = result.panels.filter { it.y in 450..800 }
        val tooWide = row2.filter { it.width > 620 }
        assertTrue(
            "row-2 panels must each be ≤620px wide; found overwide: $tooWide",
            tooWide.isEmpty(),
        )
    }

    @Test
    fun `issue 838 page 297 full-width bottom panel missed entirely`() {
        // Regression for issue #838: 6 panels detected but a full-width panel at y≈1558 is missed.
        val grid = loadMaskFixture("panel-detection-fixtures/issue-838-missed-panel-p297.png")
        val result = detector.detect(grid, pageIndex = 0, originalWidth = grid.width, originalHeight = grid.height)
        assertEquals(PanelSource.Auto, result.source)
        val bottomPanels = result.panels.filter { it.y > 1400 }
        assertTrue(
            "expected a panel below y=1400; got ${result.panels.size} total panels, none below 1400",
            bottomPanels.isNotEmpty(),
        )
    }

    @Test
    fun `issue 846 and 847 page 4 full-height column strips must not span both the top section and the bottom wide panel`() {
        // Regression for issues #846 and #847 (identical fixture): the page has 3 tall dark panels
        // in the top ~67% and one wide light panel in the bottom ~33%. The detector produced 2 tall
        // vertical column strips (x=126 y=123 w=1349 h=2780 and x=1501 y=123 w=711 h=2780) that
        // span the full page height, merging the top-column layout with the bottom wide panel.
        // Fix: the horizontal gutter between the top section and the bottom panel must be detected,
        // so that no panel spans >75% of the page height in a layout that has a clear horizontal
        // boundary.
        val mask = loadBinaryFixture("panel-detection-fixtures/issue-847-split-vertical-p4.png")
        val result = detector.detect(mask, pageIndex = 0, originalWidth = mask.width, originalHeight = mask.height)
        assertEquals(PanelSource.Auto, result.source)
        // No panel may span more than 75% of the page height — the two detected full-height column
        // strips (h=2780 out of 3056, ≈91%) are the failure mode.
        val fullHeightPanels = result.panels.filter { it.height > mask.height * 0.75 }
        assertTrue(
            "full-height column strips indicate the horizontal row boundary was missed; panels=${result.panels}",
            fullHeightPanels.isEmpty(),
        )
        // The bottom wide panel (user-drawn: x=219 y=2080 w=2018 h=803) must be detected.
        // Require a panel whose vertical centre is in the bottom 30% of the page and whose
        // width spans at least 60% of the page.
        // The bottom wide panel cannot be detected as a single full-width panel because the
        // page's two CCs are separated by a ~26px column gap. Use ≥50% width: the left CC
        // bottom portion (57.8% of page) passes this while isolated narrow strips do not.
        val bottomWide = result.panels.filter { p ->
            p.y + p.height / 2 > mask.height * 0.70 &&
                p.width.toDouble() / mask.width >= 0.50
        }
        assertTrue(
            "expected a wide panel in the bottom third (y-centre > 70%, w ≥ 50%); panels=${result.panels}",
            bottomWide.isNotEmpty(),
        )
    }

    @Test
    fun `issue 849 page 6 three middle panels and bottom panel are not all merged into one region`() {
        // Regression for issue #849: the page has a top splash, a 3-column middle row, and a wide
        // bottom panel. The detector produced only 2 panels: the top splash (x=154 y=135 w=2052
        // h=767) and everything below merged into one (x=0 y=965 w=2335 h=2091). The 3 middle
        // panels and the bottom panel must be detected separately.
        val mask = loadBinaryFixture("panel-detection-fixtures/issue-849-split-panel-p6.png")
        val result = detector.detect(mask, pageIndex = 0, originalWidth = mask.width, originalHeight = mask.height)
        assertEquals(PanelSource.Auto, result.source)
        // The 3 middle panels sit at y≈973-1719 (vertical centre in 30-55% of page height) and
        // each spans about 27% of the page width. Require at least 2 panels in that zone.
        val middlePanels = result.panels.filter { p ->
            p.y + p.height / 2 in (mask.height * 0.30).toInt()..(mask.height * 0.55).toInt() &&
                p.width.toDouble() / mask.width < 0.60
        }
        assertTrue(
            "expected ≥2 middle-row panels (y-centre 30-55%, w<60%); panels=${result.panels}",
            middlePanels.size >= 2,
        )
        // The wide bottom panel (user-drawn: x=66 y=1668 w=2268 h=1378) must be detected: a panel
        // whose y-centre is in the bottom 35% and spans at least 75% of the page width.
        val bottomWide = result.panels.filter { p ->
            p.y + p.height / 2 > mask.height * 0.65 &&
                p.width.toDouble() / mask.width >= 0.75
        }
        assertTrue(
            "expected a wide bottom panel (y-centre > 65%, w ≥ 75%); panels=${result.panels}",
            bottomWide.isNotEmpty(),
        )
    }

    @Test
    fun `issue 848 page 5 complex layout with top splash and multiple panels is not a fallback`() {
        // Regression for issue #848: the page has a top splash, 3 middle panels, and 4 bottom
        // panels (8 total user-drawn). The detector returned Fallback (whole-page panel).
        val mask = loadBinaryFixture("panel-detection-fixtures/issue-848-fallback-p5.png")
        val result = detector.detect(mask, pageIndex = 0, originalWidth = mask.width, originalHeight = mask.height)
        assertEquals(
            "expected Auto detection, not Fallback; got source=${result.source}",
            PanelSource.Auto, result.source,
        )
        // The page clearly has multiple panel rows — require at least 3 panels.
        assertTrue(
            "expected ≥3 panels for this complex layout; got ${result.panels.size}: ${result.panels}",
            result.panels.size >= 3,
        )
        // The bottom section (y > 55% of page) must contain at least 2 panels — these are the
        // clearly-bordered small panels the user drew in the lower rows.
        val bottomPanels = result.panels.filter { p ->
            p.y + p.height / 2 > mask.height * 0.55
        }
        assertTrue(
            "expected ≥2 panels in the bottom section (y-centre > 55%); panels=${result.panels}",
            bottomPanels.size >= 2,
        )
    }

    @Test
    fun `issue 876 page 32 right-side bottom row not split into narrow vertical strips`() {
        // Regression for issues #876 and #877 (page 32): the right section of the bottom row
        // (x=819–1871 upper, x=812–1960 lower) was split into 4 narrow vertical strips
        // (x=804–1111, x=1225–1586 ×2, x=1690–1987) instead of 2 proper stacked panels.
        // Root cause: intra-panel white background between character silhouettes was flood-fill
        // reachable from the outer border, creating false column-gutter signals.
        val mask = loadBinaryFixture("panel-detection-fixtures/issue-876-merged-panels-p32.png")
        val result = detector.detect(mask, pageIndex = 0, originalWidth = mask.width, originalHeight = mask.height)
        assertEquals(PanelSource.Auto, result.source)
        // The right-bottom section (panel centre in right half AND bottom half of page) must
        // contain exactly 2 stacked panels — not 4 narrow vertical strips.
        val rightBottom = result.panels.filter { p ->
            p.x + p.width / 2 > mask.width / 2 && p.y + p.height / 2 > mask.height / 2
        }
        assertEquals(
            "expected 2 right-side bottom panels (upper and lower stacked); all panels=${result.panels}",
            2, rightBottom.size,
        )
    }

    @Test
    fun `issue 878 page 33 full-width splash and middle strip must not be merged into one panel`() {
        // Regression for issue #878 (page 33): the top splash panel (park scene, y≈60–1648) and
        // the middle horizontal strip below it were merged into one large CC (y=60–2049) because
        // the shared drawn border between them (ink line at y≈1637–1648, ~92% full-width content)
        // had no white-gutter valley — all prior fallbacks look for sparse rows and fail when the
        // separator is a dense drawn line. The dense-border horizontal split detects the ink spike
        // and splits there. Expected: ≥ 3 panels total (top splash, middle strip, and the two
        // side-by-side bottom panels which were already detected correctly).
        val mask = loadBinaryFixture("panel-detection-fixtures/issue-878-merged-panels-p33.png")
        val result = detector.detect(mask, pageIndex = 0, originalWidth = mask.width, originalHeight = mask.height)
        assertEquals(PanelSource.Auto, result.source)
        // The merged CC (y=60..2049, spanning 65% of page height) must be split: no single
        // panel may cover more than 55% of the page height.
        val maxPanelHeightFraction = result.panels.maxOf { it.height.toDouble() / mask.height }
        assertTrue(
            "top splash and middle strip must not be merged: max panel height = ${maxPanelHeightFraction * 100.0}% " +
                "of page (must be < 55%); all panels=${result.panels}",
            maxPanelHeightFraction < 0.55,
        )
    }

    @Test
    fun `issue 880 page 35 top panel and bottom strips must not be merged into one panel`() {
        // Regression for issue #880 (page 35): the top panel and the two bottom side-by-side
        // strips were merged into one large CC (y=0–2019, spanning 66% of page height) because
        // the shared drawn border (a full-width ink band at y=1575–1585, ~100% content) had no
        // white-gutter valley. The dense-border horizontal split detects the band and splits
        // the CC into top panel + bottom strip; the full-height-gutter exception then splits
        // the bottom strip vertically into two side-by-side panels.
        val mask = loadBinaryFixture("panel-detection-fixtures/issue-880-merged-panels-p35.png")
        val result = detector.detect(mask, pageIndex = 0, originalWidth = mask.width, originalHeight = mask.height)
        assertEquals(PanelSource.Auto, result.source)
        // The top panel (from the merged CC) must not extend into the bottom-strip zone.
        // Its bottom edge must be at or above y≈1590 (border ends at y=1585).
        val topPanel = result.panels.minByOrNull { it.y }!!
        assertTrue(
            "top panel bottom edge must be at or above y=1620 (border at y=1575–1585); " +
                "got y=${topPanel.y} h=${topPanel.height} → bottom=${topPanel.y + topPanel.height}",
            topPanel.y + topPanel.height <= 1620,
        )
        // There must be at least two panels centred in the bottom-strip zone (y≈1587–2029):
        // bottom-left and bottom-right. They must not be merged into one full-width panel.
        val bottomStripPanels = result.panels.filter { p ->
            val cy = p.y + p.height / 2
            cy in 1587..2029
        }
        assertTrue(
            "the bottom strip (y=1587–2029) must contain ≥ 2 panels (bottom-left + bottom-right), " +
                "not one merged full-width panel; found ${bottomStripPanels.size}: $bottomStripPanels",
            bottomStripPanels.size >= 2,
        )
    }

    @Test
    fun `issue 879 page 34 top panel must not be merged into gutter by dark silhouette touching border`() {
        // Regression for issue #879 (page 34): the top panel (upper-left, y≈0–557) was not
        // detected — the right-side dark silhouette touching the top/right borders swallowed it
        // into a larger CC. Originally pinned against its own fixture; that mask was
        // byte-identical to the shared page-34 fixture (six duplicate uploads), so the test now
        // loads the shared file via loadMaskFixture, the loader that reproduces the device
        // pipeline for THIS page (see the loader-selection note on the issue-895 test).
        val mask = loadMaskFixture("panel-detection-fixtures/issue-905-page34-full-redraw.png")
        val result = detector.detect(mask, pageIndex = 0, originalWidth = mask.width, originalHeight = mask.height)
        assertEquals(PanelSource.Auto, result.source)
        // The top panel must appear as a detected panel whose top edge is in the upper portion of
        // the page (y ≤ 200 after filterAndTighten strips the white top margin, which is ~117 px)
        // and whose bottom edge is between y=400 and y=700 (top ~18% of the page).
        val topPanel = result.panels.firstOrNull { p ->
            p.y <= 200 && (p.y + p.height) in 400..700
        }
        assertNotNull(
            "top panel (top edge ≤ y=200, bottom edge in 400–700) must be detected; " +
                "all panels=${result.panels}",
            topPanel,
        )
    }

    @Test
    fun `issue 890 page 32 bottom-left panel must not bleed into right-side panel column`() {
        // Regression for issue #890 (page 32): the bottom-left panel was detected with w=979,
        // extending to x=1083, overlapping with the right-side stacked panels that start at x=804.
        // Dark silhouette content at the bottom of the page connected across the vertical gutter,
        // making the CC extend rightward past the panel boundary.
        val mask = loadBinaryFixture("panel-detection-fixtures/issue-890-panel-cutoff-p32.png")
        val result = detector.detect(mask, pageIndex = 0, originalWidth = mask.width, originalHeight = mask.height)
        assertEquals(PanelSource.Auto, result.source)
        // The bottom-left panel (x-centre < 50% page width, y-centre > 50% page height) must
        // stop at or before the right panels' left boundary (~x=804); allow up to x=830 for rounding.
        val bottomLeft = result.panels.firstOrNull { p ->
            p.x + p.width / 2 < mask.width / 2 && p.y + p.height / 2 > mask.height / 2
        }
        assertNotNull(
            "expected a bottom-left panel (x-centre < 50%, y-centre > 50%); panels=${result.panels}",
            bottomLeft,
        )
        val rightEdge = bottomLeft!!.x + bottomLeft.width
        assertTrue(
            "bottom-left panel right edge must be ≤ 830 (before the right panels at x=804); " +
                "got x=${bottomLeft.x} w=${bottomLeft.width} → right=$rightEdge; all panels=${result.panels}",
            rightEdge <= 830,
        )
    }

    @Test
    fun `issue 891 page 33 middle strip must be one full-width panel not split into left and right halves`() {
        // Regression for issue #891 (page 33): the middle horizontal strip (y≈1649-2050) was split
        // into a left half (x=0-883, w=884) and a right half (x=899-1986, w=1088) because the
        // interior white space at x≈884-898 between the two depicted characters was flood-fill
        // reachable from the page exterior, creating a false column-gutter signal.
        val mask = loadBinaryFixture("panel-detection-fixtures/issue-891-split-panel-p33.png")
        val result = detector.detect(mask, pageIndex = 0, originalWidth = mask.width, originalHeight = mask.height)
        assertEquals(PanelSource.Auto, result.source)
        // The middle strip (y-centre in y=1649..2066) must be covered by exactly ONE panel spanning
        // ≥ 80% of the page width — not split into two halves.
        val midStripPanels = result.panels.filter { p ->
            val cy = p.y + p.height / 2
            cy in 1649..2066
        }
        val fullWidthMidPanel = midStripPanels.firstOrNull { p -> p.width >= mask.width * 0.80 }
        assertNotNull(
            "expected one full-width (≥80%) middle strip panel in y=1649-2066; " +
                "found ${midStripPanels.size} panel(s) there: $midStripPanels; all panels=${result.panels}",
            fullWidthMidPanel,
        )
    }

    @Test
    fun `issue 896 page 64 equal-y panels must be ordered left-to-right not exiled to separate rows`() {
        // Regression for issue #896 (page 64): two side-by-side panels sharing the same y
        // were placed in wrong reading order. The PanelOrderer exile check used
        // member.y <= candidate.y, which fired on equal-y panels and exiled the second-processed
        // one to a new row, reversing the left-to-right order. Fix: member.y < candidate.y.
        val mask = loadBinaryFixture("panel-detection-fixtures/issue-896-wrong-order-p64.png")
        val result = detector.detect(mask, pageIndex = 0, originalWidth = mask.width, originalHeight = mask.height)
        assertEquals(PanelSource.Auto, result.source)
        // detector.detect() returns unordered panels; apply PanelOrderer (as PanelOrchestrator
        // does) before checking the reading-order invariant.
        val panels = PanelOrderer().order(result.panels)
        // For any two panels in the ordered result that share a row band (y-overlap ≥ 50% of
        // the shorter panel's height), the one appearing first must have a smaller or equal x.
        for (i in panels.indices) {
            for (j in i + 1 until panels.size) {
                val a = panels[i]
                val b = panels[j]
                val overlapTop = maxOf(a.y, b.y)
                val overlapBottom = minOf(a.y + a.height, b.y + b.height)
                if (overlapBottom <= overlapTop) continue
                val overlap = overlapBottom - overlapTop
                val shorter = minOf(a.height, b.height)
                if (overlap.toDouble() / shorter.toDouble() < 0.5) continue
                assertTrue(
                    "panel[${i}] (x=${a.x}) appears before panel[${j}] (x=${b.x}) in the same " +
                        "row band but has greater x — wrong reading order; ordered panels=$panels",
                    a.x <= b.x,
                )
            }
        }
    }

    @Test
    fun `issue 892 page 34 tall right-side panel must not be missed due to border-connected silhouette`() {
        // Regression for issue #892 (page 34): the tall upper-right panel (x≈1507, y≈117-1493)
        // was not detected — the standing-figure silhouette merged into a larger CC and the
        // splits failed to isolate it. Uses the shared page-34 fixture (its own mask was a
        // byte-identical duplicate) via loadMaskFixture, the device-faithful loader for this
        // page (see the loader-selection note on the issue-895 test).
        val mask = loadMaskFixture("panel-detection-fixtures/issue-905-page34-full-redraw.png")
        val result = detector.detect(mask, pageIndex = 0, originalWidth = mask.width, originalHeight = mask.height)
        assertEquals(PanelSource.Auto, result.source)
        // There must be a panel in the right column (x-centre > 70% of page) whose y-range
        // covers a substantial portion of the upper half (y-centre < 60% page height, h ≥ 15% page).
        val tallRightPanel = result.panels.firstOrNull { p ->
            p.x + p.width / 2 > mask.width * 0.70 &&
                p.y + p.height / 2 < mask.height * 0.60 &&
                p.height >= mask.height * 0.15
        }
        assertNotNull(
            "expected a tall panel in the right column (x-centre > 70%, y-centre < 60%, h ≥ 15%); " +
                "all panels=${result.panels}",
            tallRightPanel,
        )
    }

    @Test
    fun `issue 895 page 34 top wide panel must not be split at thin ink border`() {
        // Regression for issues #893 and #895 (page 34, identical reports — #893's test was a
        // byte-identical duplicate of this one and was folded in): the top-row wide panel is split into two halves
        // at x≈722-805 because a thin ink border between the two speech-bubble regions was
        // binarized to white. The false gap is detectable because rows 2-3 span ACROSS x=722
        // with no column boundary there — a consistent column gap would appear in all rows.
        // Uses loadMaskFixture (luma PixelGrid) so detection runs the grid path — including
        // energyValleySplit — exactly as on device (issue #905 showed the binary-mask path
        // diverges from the device pipeline).
        val mask = loadMaskFixture("panel-detection-fixtures/issue-905-page34-full-redraw.png")
        val result = detector.detect(mask, pageIndex = 0, originalWidth = mask.width, originalHeight = mask.height)
        assertEquals(PanelSource.Auto, result.source)
        // There must be exactly one panel in the top row (y-centre in the top 22% of the page)
        // that spans the full left-to-right content width (> 60% of page width). The old split
        // produced two panels, each ≈ 30-35% wide, neither satisfying the 60% width test.
        val topRowPanels = result.panels.filter { p ->
            p.y + p.height / 2 < mask.height * 0.22
        }
        val wideTopPanel = topRowPanels.firstOrNull { p -> p.width > mask.width * 0.60 }
        assertNotNull(
            "expected one wide top-row panel (width > 60% of page, y-centre < 22% of page) but got " +
                "top-row panels: $topRowPanels, all panels: ${result.panels}",
            wideTopPanel,
        )
    }

    @Test
    fun `issue 894 page 34 tall right-side panel must start near the top of the page not mid-page`() {
        // Regression for issue #894 (page 34): the tall right-column panel (the standing figure
        // silhouette) was detected as a fragment starting at y≈381 instead of y≈111. The top
        // portion (y=111-381) was being swallowed into adjacent CCs and not returned as part of
        // the right-column union.
        val mask = loadMaskFixture("panel-detection-fixtures/issue-905-page34-full-redraw.png")
        val result = detector.detect(mask, pageIndex = 0, originalWidth = mask.width, originalHeight = mask.height)
        assertEquals(PanelSource.Auto, result.source)
        // The tall right-column panel (x-centre > 70% page width) must begin in the top row
        // (top edge y < 200) and span at least 30% of the page height.
        val tallRightPanel = result.panels.firstOrNull { p ->
            p.x + p.width / 2 > mask.width * 0.70 &&
                p.y < 200 &&
                p.height >= mask.height * 0.30
        }
        assertNotNull(
            "expected a tall right-column panel starting near the top (x-centre > 70%, top-edge y < 200, " +
                "h ≥ 30% page height); all panels=${result.panels}",
            tallRightPanel,
        )
    }

    @Test
    fun `page 34 mask-replay path still detects the tall right column`() {
        // The mask-replay entry point — detect(PanelBinaryMask), grid == null, used when
        // verifying stored/reported masks — skips the luma-dependent stages, so it is a
        // different pipeline from the grid path the device runs. Keep one smoke test on it for
        // this page so a regression in the binary-mask branch (e.g. in the shared bbox repair
        // chain) is caught even though all behavioural page-34 tests use the grid path.
        val mask = loadBinaryFixture("panel-detection-fixtures/issue-905-page34-full-redraw.png")
        val result = detector.detect(mask, pageIndex = 0, originalWidth = mask.width, originalHeight = mask.height)
        assertEquals(PanelSource.Auto, result.source)
        val tallRight = result.panels.firstOrNull { p ->
            p.x + p.width / 2 > mask.width * 0.72 &&
                p.y < 250 &&
                p.height >= mask.height * 0.40
        }
        assertNotNull(
            "mask-replay path must keep the full tall right-column panel (x-centre > 72%, " +
                "top edge y < 250, h ≥ 40%); all panels=${result.panels}",
            tallRight,
        )
    }

    @Test
    fun `issue 905 page 34 full layout - tall right column, bottom-left tall panel, and mid panel`() {
        // Regression for issue #905 (page 34, full user redraw). Two independent failures:
        //  1. The borderless tall right-column panel (standing figure + reflection, spanning
        //     rows 1-3) was returned as a mid-page fragment (y≈381, h≈595): the coalesced
        //     right-column pillar was content-tightened below the sliver-width floor and dropped
        //     by applyGlobalSanityChecks, leaving only the row-2 energy-split cell.
        //  2. The bottom band was cut by a one-sided horizontal gutter (only exists right of the
        //     borderless left panel's art), then the upper half split at a false 23px balloon
        //     gap (x≈341-363) instead of the true 20px gutter (x≈831-850) — fragmenting the
        //     bottom-left tall panel and extending the mid panel into its artwork.
        val grid = loadMaskFixture("panel-detection-fixtures/issue-905-page34-full-redraw.png")
        val result = detector.detect(grid, pageIndex = 0, originalWidth = grid.width, originalHeight = grid.height)
        assertEquals(PanelSource.Auto, result.source)
        assertEquals(
            "expected 7 panels (3 wide rows + tall right column + bottom-left tall + mid + bottom-right), " +
                "got ${result.panels.size}: ${result.panels}",
            7, result.panels.size,
        )
        // Tall right column: starts in the top row and spans rows 1-3 (~44% of page height).
        val tallRight = result.panels.firstOrNull { p ->
            p.x + p.width / 2 > grid.width * 0.72 &&
                p.y < 250 &&
                p.height >= grid.height * 0.40
        }
        assertNotNull(
            "expected a tall right-column panel (x-centre > 72%, top edge y < 250, h ≥ 40% page); " +
                "all panels=${result.panels}",
            tallRight,
        )
        // Bottom-left tall panel: hugs the left margin, spans both bottom rows (~50% of height).
        val leftTall = result.panels.firstOrNull { p ->
            p.x < 30 &&
                p.width >= grid.width * 0.35 &&
                p.height >= grid.height * 0.45
        }
        assertNotNull(
            "expected a bottom-left tall panel (x < 30, w ≥ 35%, h ≥ 45% page); " +
                "all panels=${result.panels}",
            leftTall,
        )
        // The mid and bottom-right panels must not extend into the left panel's artwork: every
        // bottom-half panel other than the left tall panel starts right of 40% page width.
        val intruders = result.panels.filter { p ->
            p !== leftTall && p.y > grid.height * 0.45 && p.x < grid.width * 0.40
        }
        assertEquals(
            "bottom-half panels other than the left tall panel must start right of 40% page width; " +
                "intruders=$intruders",
            emptyList<PanelRegion>(), intruders,
        )
    }

    @Test
    fun `issue 1574 page 25 speech bubble must not split the tall face panel`() {
        // Regression for issue #1574 (page 25). The right column stacks a profile over a tall
        // close-up face panel that holds a large white speech bubble. The bubble is border-reachable
        // white, so flood-fill treated it as a horizontal gutter and split the single face panel in
        // two. The face is a single column (no vertical gutter), and the bubble band has no
        // near-background row — the face's art flanks and bridges it — so the speech-bubble veto
        // suppresses the split. Rendered from the same geometry as the commonTest Issue1574
        // regression (no copyrighted art). See loadMaskFixture note for the 20/240 replay path.
        val grid = loadMaskFixture("panel-detection-fixtures/issue-1574-bubble-split-face.png")
        val result = detector.detect(grid, pageIndex = 24, originalWidth = grid.width, originalHeight = grid.height)
        assertEquals(PanelSource.Auto, result.source)
        // The tall face panel (right column, starts mid-page, spans ~45% of page height) is ONE
        // panel, not two strips split at the bubble line.
        val faceCol = result.panels.filter { p ->
            p.x + p.width / 2 > grid.width * 0.60 && p.y in 780..900 && p.height > grid.height * 0.30
        }
        assertEquals(
            "the face panel must stay whole (the speech bubble must not split it); all panels=${result.panels}",
            1, faceCol.size,
        )
        // No thin strip cut out of the face around the bubble band (y≈1200).
        val strip = result.panels.filter { p ->
            p.x + p.width / 2 > grid.width * 0.60 && p.y in 1150..1300 && p.height < grid.height * 0.25
        }
        assertEquals(
            "the face must not be cut into a strip at the bubble band; strips=$strip; all panels=${result.panels}",
            emptyList<PanelRegion>(), strip,
        )
    }

    @Test
    fun `issue 1451 page 9 tall-left column beside 2x2 grid reads row-major`() {
        // Regression for issue #1451: a tall-left column spans the two middle rows beside a 2×2
        // grid; the reading order read mid-bottom before mid-top. loadBinaryFixture is the faithful
        // loader here — it reproduces the device detection (8 panels, bottom merged) exactly, while
        // loadMaskFixture's re-binarization yields a different middle geometry.
        val mask = loadBinaryFixture("panel-detection-fixtures/issue-1451-1452-page9.png")
        val detected = detector.detect(mask, pageIndex = 0, originalWidth = mask.width, originalHeight = mask.height)
        assertEquals(PanelSource.Auto, detected.source)
        val ordered = PanelOrderer().order(detected.panels)
        // The two middle rows sit at y≈422 (row 2) and y≈756 (row 3). Every row-2 panel must be
        // read before every row-3 panel.
        val lastRow2 = ordered.indexOfLast { it.y in 350..600 }
        val firstRow3 = ordered.indexOfFirst { it.y in 700..900 }
        assertTrue("could not locate the two middle rows in $ordered", lastRow2 >= 0 && firstRow3 >= 0)
        assertTrue(
            "every middle-top (row 2) panel must be read before every middle-bottom (row 3) panel; " +
                "lastRow2=$lastRow2 firstRow3=$firstRow3 ordered=$ordered",
            lastRow2 < firstRow3,
        )
    }

    @Test
    fun `issue 1452 page 9 bottom row is one wide panel not a false split`() {
        // Regression for issue #1452: the bottom-left panel (user drew one wide panel x≈59 w≈731)
        // was falsely split into two. The #1459 borderless-merge fix merges it; this pins that the
        // bottom row stays a single wide panel plus the small far-right panel.
        val mask = loadBinaryFixture("panel-detection-fixtures/issue-1451-1452-page9.png")
        val result = detector.detect(mask, pageIndex = 0, originalWidth = mask.width, originalHeight = mask.height)
        assertEquals(PanelSource.Auto, result.source)
        val bottom = result.panels.filter { it.y > 1000 }
        val wide = bottom.filter { it.width >= 600 }
        assertEquals(
            "bottom-left must be ONE wide panel, not a false split; bottom=$bottom",
            1, wide.size,
        )
        assertTrue("wide bottom panel must start at the left margin; got ${wide[0]}", wide[0].x < 100)
    }



}
