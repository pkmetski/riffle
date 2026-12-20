package com.riffle.core.domain.comic.panel

import kotlin.test.assertEquals
import kotlin.test.Test

class PanelOrdererTest {

    private val orderer = PanelOrderer()

    @Test
    fun `2x2 grid is ordered top-left top-right bottom-left bottom-right`() {
        val panels = listOf(
            // Deliberately shuffled input to prove we don't just return insertion order.
            PanelRegion(x = 210, y = 290, width = 170, height = 250),
            PanelRegion(x = 20, y = 20, width = 170, height = 250),
            PanelRegion(x = 210, y = 20, width = 170, height = 250),
            PanelRegion(x = 20, y = 290, width = 170, height = 250),
        )
        val ordered = orderer.order(panels)
        assertEquals(listOf(20, 210, 20, 210), ordered.map { it.x })
        assertEquals(listOf(20, 20, 290, 290), ordered.map { it.y })
    }

    @Test
    fun `T-shape is top wide panel then bottom two left-to-right`() {
        val panels = listOf(
            PanelRegion(x = 210, y = 290, width = 170, height = 250),
            PanelRegion(x = 20, y = 20, width = 360, height = 250),
            PanelRegion(x = 20, y = 290, width = 170, height = 250),
        )
        val ordered = orderer.order(panels)
        assertEquals(20, ordered[0].y)
        assertEquals(360, ordered[0].width)
        assertEquals(20, ordered[1].x)
        assertEquals(290, ordered[1].y)
        assertEquals(210, ordered[2].x)
        assertEquals(290, ordered[2].y)
    }

    @Test
    fun `staircase each panel starts partway down the previous one reads top-to-bottom`() {
        val panels = listOf(
            PanelRegion(x = 20, y = 400, width = 300, height = 100),
            PanelRegion(x = 20, y = 20, width = 300, height = 100),
            PanelRegion(x = 20, y = 210, width = 300, height = 100),
        )
        val ordered = orderer.order(panels)
        assertEquals(listOf(20, 210, 400), ordered.map { it.y })
    }

    @Test
    fun `single-panel page returns that panel unchanged`() {
        val panel = PanelRegion(x = 0, y = 0, width = 400, height = 560)
        assertEquals(listOf(panel), orderer.order(listOf(panel)))
    }

    @Test
    fun `panels with slight y-jitter still cluster into the same row`() {
        // Real detection often lands panels off by a few pixels; they should still be one row.
        val panels = listOf(
            PanelRegion(x = 210, y = 24, width = 170, height = 246),
            PanelRegion(x = 20, y = 20, width = 170, height = 250),
        )
        val ordered = orderer.order(panels)
        assertEquals(20, ordered[0].x)
        assertEquals(210, ordered[1].x)
    }

    // --- Regression tests for issue #791 ---
    // The shortest-member sharesRowWith rule (introduced for #780) is order-dependent and breaks
    // the three layouts below. All three should be a single row sorted left-to-right.

    @Test
    fun `split middle column does not exile the bottom-half continuation panel`() {
        // CE1 from issue #791 (800×1200 page).
        // A tall left (A) and tall right (D) flank a short top-middle (B) and a taller
        // bottom-middle (C). B joining first makes it the shortest member; C then has zero
        // overlap with B and is wrongly exiled, producing A,B,D,C instead of A,B,C,D.
        val a = PanelRegion(x = 20, y = 40, width = 240, height = 560)   // tall left
        val b = PanelRegion(x = 280, y = 40, width = 240, height = 170)  // short mid-top
        val c = PanelRegion(x = 280, y = 230, width = 240, height = 370) // taller mid-bot
        val d = PanelRegion(x = 540, y = 40, width = 240, height = 560)  // tall right
        val ordered = orderer.order(listOf(a, b, d, c))                  // deliberately shuffled
        assertEquals(
            listOf(20, 280, 280, 540),
            ordered.map { it.x },
            "all four panels should be in one row sorted left-to-right",
        )
        assertEquals(
            listOf(40, 40, 230, 40),
            ordered.map { it.y },
            "within same x, top panel (B) precedes continuation (C)",
        )
    }

    @Test
    fun `leftward-descending terrace reads left-to-right as a single band`() {
        // CE2 from issue #791 (terrace: each panel starts a little lower and further left).
        // Under the shortest-member rule A is exiled because it overlaps C (the shortest
        // member, h=200) by only 40% → output B,C,A instead of A,B,C.
        val a = PanelRegion(x = 0, y = 120, width = 180, height = 280)   // bottom-left
        val b = PanelRegion(x = 200, y = 60, width = 180, height = 280)  // middle
        val c = PanelRegion(x = 400, y = 0, width = 180, height = 200)   // short top-right
        val ordered = orderer.order(listOf(c, b, a))                     // deliberately shuffled
        assertEquals(
            listOf(0, 200, 400),
            ordered.map { it.x },
            "terrace panels form one row, read left-to-right",
        )
    }

    @Test
    fun `caption strip does not collapse the band and exile the panel below it`() {
        // CE3 from issue #791.
        // A thin caption (D, h=40) joins the row first and becomes the shortest member.
        // B (which starts below D's bottom) then has zero overlap with D and is exiled,
        // producing A,D,C,B instead of A,D,B,C.
        val a = PanelRegion(x = 20, y = 20, width = 180, height = 280)  // tall left
        val d = PanelRegion(x = 220, y = 20, width = 180, height = 40)  // thin caption
        val b = PanelRegion(x = 220, y = 80, width = 180, height = 220) // panel below caption
        val c = PanelRegion(x = 620, y = 20, width = 180, height = 280) // tall right
        val ordered = orderer.order(listOf(a, d, c, b))                 // deliberately shuffled
        assertEquals(
            listOf(20, 220, 220, 620),
            ordered.map { it.x },
            "all four in one row, left-to-right (d before b at same x by y)",
        )
        assertEquals(
            listOf(20, 20, 80, 20),
            ordered.map { it.y },
            "D (top) precedes B (below it) at the same x column",
        )
    }

    @Test
    fun `CE1 result is stable regardless of input emission order`() {
        // Issue #791 also notes the shortest-member rule is order-dependent; verify the fix
        // produces A,B,C,D for all permutations of the equal-y triplet.
        val a = PanelRegion(x = 20, y = 40, width = 240, height = 560)
        val b = PanelRegion(x = 280, y = 40, width = 240, height = 170)
        val c = PanelRegion(x = 280, y = 230, width = 240, height = 370)
        val d = PanelRegion(x = 540, y = 40, width = 240, height = 560)
        val expectedX = listOf(20, 280, 280, 540)
        val expectedY = listOf(40, 40, 230, 40)
        for (input in listOf(
            listOf(a, b, c, d), listOf(d, b, a, c), listOf(b, d, a, c), listOf(a, d, b, c),
        )) {
            val ordered = orderer.order(input)
            assertEquals(expectedX, ordered.map { it.x }, "emission order $input → wrong x sequence")
            assertEquals(expectedY, ordered.map { it.y }, "emission order $input → wrong y sequence")
        }
    }

    // --- Regression tests for issue #896 ---
    // The exile check used member.y <= candidate.y, which fired even for panels sharing the
    // same y-coordinate, placing the second-processed equal-y panel into a new row and
    // producing wrong reading order. Fix: strictly less than (<).

    @Test
    fun `two panels sharing identical y are placed in the same row left-to-right issue 896`() {
        // Regression: exile check member.y <= candidate.y fired on equal-y panels when the
        // member x-overlapped the candidate. Fix: member.y < candidate.y (strictly less).
        val left = PanelRegion(x = 0, y = 609, width = 430, height = 459)    // y=609..1068
        val right = PanelRegion(x = 449, y = 609, width = 500, height = 459) // y=609..1068
        // Pass right first so right enters the row before left is processed (triggers old bug).
        val ordered = orderer.order(listOf(right, left))
        assertEquals(0, ordered[0].x, "left panel (x=0) must come first in reading order")
        assertEquals(449, ordered[1].x, "right panel (x=449) must come second in reading order")
    }

    @Test
    fun `panel starting one pixel below a spanning member is still exiled to the next row`() {
        // Boundary: member.y=0 < candidate.y=1 (strictly less) — exile still fires.
        // Verifies the fix (< instead of <=) does NOT break exile for the non-equal-y case.
        // The candidate spills 100px (20% of the shorter height) below the member's bottom so
        // the #907 tail gate is satisfied and the exile path — not same-band x-ordering — is
        // what this test pins. The candidate also sits LEFT of the member: same-band ordering
        // would emit it first, so the assertion flips red if the exile stops firing.
        val spanning = PanelRegion(x = 200, y = 0, width = 400, height = 500)  // x=200..600, y=0..500
        val lower = PanelRegion(x = 0, y = 1, width = 400, height = 599)       // x=0..400, y=1..600
        // exile: member.y(0) < candidate.y(1) ✓, overlap=(500-1)/599=0.83 ≥ 0.5 ✓,
        // tail=(600-500)/min(599,500)=0.20 ≥ 0.03 ✓
        val ordered = orderer.order(listOf(lower, spanning))
        assertEquals(spanning, ordered[0], "spanning panel must be first")
        assertEquals(lower, ordered[1], "lower panel must be exiled to second row")
    }

    @Test
    fun `tall spanning panel still exiles the lower panel in its own column issue 780 shape`() {
        // Regression guard: the union+exile fix must not re-introduce the #780 bug.
        // Mirrors the real fixture geometry from the #780 test in PanelDetectorImageTest:
        //   tall-left   x=0..460,  y=200..1080
        //   upper-right x=520..800, y=200..510  (no x-overlap with tall-left)
        //   lower-right x=446..800, y=510..1120 (x-overlaps tall-left; extends past its bottom)
        // Correct order: tall-left → upper-right → lower-right.
        val tallLeft = PanelRegion(x = 0, y = 200, width = 460, height = 880)    // x=0..460, y=200..1080
        val upperRight = PanelRegion(x = 520, y = 200, width = 280, height = 310) // x=520..800, y=200..510
        val lowerRight = PanelRegion(x = 446, y = 510, width = 354, height = 610) // x=446..800, y=510..1120
        val ordered = orderer.order(listOf(lowerRight, upperRight, tallLeft))     // shuffled
        assertEquals(3, ordered.size)
        assertEquals(tallLeft, ordered[0], "tall-left must be first")
        assertEquals(upperRight, ordered[1], "upper-right must be second")
        assertEquals(lowerRight, ordered[2], "lower-right must be last")
    }

    // --- Regression tests for issue #907 ---
    // The exile rule (issue #780) used member.bottom <= candidate.bottom, so a row panel that
    // ends at EXACTLY the same y as a right-column spanning panel — zero tail below it — was
    // still exiled into its own row, splitting the left column's rows across bands and reading
    // the tall column between them. A candidate only "spills below" a spanning member when a
    // meaningful tail (≥ 3% of its height) sticks out below the member's bottom.

    @Test
    fun `issue 907 page 34 - three left rows read before the right column panel that ends level with row 3`() {
        // Real page-34 geometry (1987×3054): three stacked wide rows on the left, one borderless
        // tall panel on the right spanning all three rows and ending level with row 3
        // (both bottom at y=1480). Expected reading order: the three rows top-to-bottom, then
        // the tall column — mirroring the bottom half of the same page, where the left spanning
        // column is read first and then the right cells top-to-bottom.
        val top = PanelRegion(x = 124, y = 117, width = 1378, height = 423)
        val row2 = PanelRegion(x = 124, y = 557, width = 1369, height = 419)
        val tallRight = PanelRegion(x = 1484, y = 117, width = 464, height = 1363)
        val row3 = PanelRegion(x = 124, y = 993, width = 1380, height = 487)
        val leftTall = PanelRegion(x = 8, y = 1514, width = 798, height = 1540)
        val mid = PanelRegion(x = 835, y = 1542, width = 1043, height = 674)
        val bottomRight = PanelRegion(x = 835, y = 2237, width = 1043, height = 817)
        val ordered = orderer.order(listOf(top, row2, tallRight, row3, leftTall, mid, bottomRight))
        assertEquals(
            listOf(top, row2, row3, tallRight, leftTall, mid, bottomRight),
            ordered,
            "expected rows 1-3 then tall right column, then bottom group; got $ordered",
        )
    }

    @Test
    fun `zero tail below a spanning member does not exile - equal bottoms stay in one band`() {
        // Boundary: candidate ends exactly level with the spanning member (tail = 0 < 3%).
        val spanning = PanelRegion(x = 500, y = 0, width = 300, height = 1000)
        val rowA = PanelRegion(x = 0, y = 0, width = 520, height = 480)   // x-overlaps spanning by 20
        val rowB = PanelRegion(x = 0, y = 520, width = 520, height = 480) // bottom=1000 == spanning
        val ordered = orderer.order(listOf(rowA, spanning, rowB))
        assertEquals(
            listOf(rowA, rowB, spanning),
            ordered,
            "equal-bottom candidate must stay in the band (rows then column); got $ordered",
        )
    }

    @Test
    fun `issue 1451 tall-left column beside a 2x2 grid reads the grid row-major`() {
        // Real page-9 geometry (999×1500): a top splash, a tall-left column spanning the two
        // middle rows, a 2×2 grid to its right, and a bottom row. The tall-left column pulls both
        // middle rows into one band; the plain left-to-right sort then reads mid-bottom (x=210)
        // before mid-top (x=255). Correct order: splash, tall-left, then the grid row-by-row
        // (mid-top, right-top, mid-bottom, right-bottom), then the bottom row.
        val splash = PanelRegion(x = 43, y = 84, width = 925, height = 328)
        val tallLeft = PanelRegion(x = 48, y = 422, width = 207, height = 660)
        val midTop = PanelRegion(x = 255, y = 422, width = 362, height = 325)
        val rightTop = PanelRegion(x = 627, y = 422, width = 341, height = 325)
        val midBot = PanelRegion(x = 210, y = 756, width = 368, height = 326)
        val rightBot = PanelRegion(x = 589, y = 756, width = 378, height = 326)
        val bottomWide = PanelRegion(x = 54, y = 1090, width = 728, height = 324)
        val bottomRight = PanelRegion(x = 794, y = 1091, width = 175, height = 323)
        val ordered = orderer.order(
            listOf(bottomRight, rightTop, midTop, midBot, rightBot, tallLeft, bottomWide, splash),
        )
        assertEquals(
            listOf(splash, tallLeft, midTop, rightTop, midBot, rightBot, bottomWide, bottomRight),
            ordered,
            "tall-left column must be read, then the grid row-major; got $ordered",
        )
    }

    @Test
    fun `tail above 3 percent of candidate height still exiles issue 780 preserved`() {
        // Boundary: candidate sticks out 60px below the member (60/600 = 10% ≥ 3%) → exiled.
        val spanning = PanelRegion(x = 0, y = 0, width = 460, height = 1060)
        val upperRight = PanelRegion(x = 520, y = 0, width = 280, height = 500)
        val lowerRight = PanelRegion(x = 446, y = 520, width = 354, height = 600) // bottom=1120 > 1060
        val ordered = orderer.order(listOf(lowerRight, upperRight, spanning))
        assertEquals(
            listOf(spanning, upperRight, lowerRight),
            ordered,
            "spilling candidate (10% tail) must be exiled below the spanning column; got $ordered",
        )
    }
}
