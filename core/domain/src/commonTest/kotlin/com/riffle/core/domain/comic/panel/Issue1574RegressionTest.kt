package com.riffle.core.domain.comic.panel

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Regression for issue #1574. On a comic title page the right column stacks a profile panel over a
 * tall close-up panel (an "angry face"). A large white speech bubble sits inside the face. The
 * bubble is border-reachable white, so flood-fill treats it as a horizontal gutter and splits the
 * single face panel into two.
 *
 * The face cell is a single column — no vertical gutter can separate it — and the bubble band has no
 * near-background row: the face's artwork flanks the bubble on the left and bridges the band. A
 * genuine inter-panel gutter always leaves a near-empty row; an enclosed bubble does not. The
 * speech-bubble veto in [PrimaryPanelStrategy] suppresses that split (when the band's raw-luma dark
 * fraction sits in the bubble window) so the face stays one panel, while clean stacked-panel gutters
 * (near-zero dark rows) and interlocking multi-column bridges (dark fraction above the window) are
 * left untouched — the latter still split vertically first.
 *
 * The fixture is a geometry-faithful synthetic grid (no copyrighted art) built from the measured
 * page geometry: a top banner, a tall left panel, and a right column of a profile over a tall face
 * that holds a bubble. [issue1574FaceWithBubbleStaysOnePanel] pins the merge; the two boundary tests
 * pin the dark-fraction window that separates a bubble from a clean gutter and from an interlocking
 * bridge. The committed PNG `issue-1574-bubble-split-face.png` (loaded by the jvmTest counterpart)
 * is rendered from this same geometry and must detect the same panels.
 */
class Issue1574RegressionTest {

    private val detector = PanelDetector()

    private val pageW = 1360
    private val pageH = 1839

    private val light: Byte = 240.toByte()
    private val dark: Byte = 20.toByte()

    private fun fill(luma: ByteArray, x0: Int, y0: Int, x1: Int, y1: Int, color: Byte) {
        for (y in y0.coerceAtLeast(0) until y1.coerceAtMost(pageH)) {
            for (x in x0.coerceAtLeast(0) until x1.coerceAtMost(pageW)) {
                luma[y * pageW + x] = color
            }
        }
    }

    /**
     * [bubbleLeftX] is the left edge of the white band inside the face; the face's dark artwork fills
     * x665..bubbleLeftX and bridges the band. A smaller value = a wider bubble = a lower dark
     * fraction. 960 puts the band in the bubble window; 900 drops below the floor (reads as a clean
     * gutter); 1020 rises above the ceiling (reads as an interlocking bridge).
     */
    private fun page(bubbleLeftX: Int): PixelGrid {
        val luma = ByteArray(pageW * pageH)
        luma.fill(light)

        fill(luma, 30, 30, 1330, 470, dark) // top banner (title furniture)
        fill(luma, 30, 520, 640, 1650, dark) // tall left panel

        fill(luma, 665, 520, 1330, 800, dark) // profile
        fill(luma, 665, 825, 1330, 1650, dark) // tall face (the defect panel)

        // Speech bubble: a white band inside the face, reaching the right edge so flood-fill reaches
        // it. The face's artwork (x665..bubbleLeftX) flanks it on the left and bridges the band.
        fill(luma, bubbleLeftX, 1200, 1330, 1225, light)

        return PixelGrid(pageW, pageH, luma)
    }

    private fun List<PanelRegion>.hasPanel(x: Int, y: Int, w: Int, h: Int, tol: Int = 24): Boolean =
        any { abs(it.x - x) <= tol && abs(it.y - y) <= tol && abs(it.width - w) <= tol && abs(it.height - h) <= tol }

    private fun List<PanelRegion>.faceIsSplit(): Boolean =
        count { it.x in 640..700 && it.y in 800..1650 } >= 2

    @Test
    fun issue1574FaceWithBubbleStaysOnePanel() {
        val result = detector.detect(page(bubbleLeftX = 960), pageIndex = 24, originalWidth = pageW, originalHeight = pageH)
        val panels = result.panels

        assertEquals(
            PanelSource.Auto,
            result.source,
            "a clear multi-panel page must be detected, not collapsed to a whole-page Fallback; panels=$panels",
        )

        assertTrue(
            panels.hasPanel(663, 823, 669, 829),
            "the face panel must stay whole (the speech bubble must not split it); panels=$panels",
        )
        assertTrue(
            !panels.faceIsSplit(),
            "the face must be one panel, not split at the bubble band; panels=$panels",
        )
        // The profile above it stays a separate panel — the veto must not over-merge the column.
        assertTrue(
            panels.hasPanel(663, 518, 669, 283),
            "the profile panel above the face must remain separate; panels=$panels",
        )
    }

    @Test
    fun cleanGutterBelowWindowStillSplits() {
        // A wider white band (dark fraction below the bubble floor) reads as a genuine gutter and
        // must still split the column into two panels.
        val panels = detector.detect(page(bubbleLeftX = 900), pageIndex = 24, originalWidth = pageW, originalHeight = pageH).panels
        assertTrue(
            panels.faceIsSplit(),
            "a band below the bubble dark-fraction window must still split (not be vetoed); panels=$panels",
        )
    }

    @Test
    fun interlockingBridgeAboveWindowStillSplits() {
        // A narrower white band (dark fraction above the bubble ceiling) reads as an interlocking
        // bridge and must still split rather than being merged as a bubble.
        val panels = detector.detect(page(bubbleLeftX = 1020), pageIndex = 24, originalWidth = pageW, originalHeight = pageH).panels
        assertTrue(
            panels.faceIsSplit(),
            "a band above the bubble dark-fraction window must still split (not be vetoed); panels=$panels",
        )
    }
}
