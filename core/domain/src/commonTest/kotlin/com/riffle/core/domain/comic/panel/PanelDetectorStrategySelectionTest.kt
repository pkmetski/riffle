package com.riffle.core.domain.comic.panel

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Pins the orchestrator's strategy-selection contract (epic #1545): a base strategy provides the
 * baseline, each later strategy is consulted only when its [PanelDetectionStrategy.appliesTo] gate
 * fires, and a candidate is adopted only when strictly better than the CURRENT best — so a new
 * mechanism (#1529, #1530) can be added as a peer that abstains by default without regressing the
 * corpus. Fakes drive the loop directly so the assertions don't depend on any real page geometry.
 */
class PanelDetectorStrategySelectionTest {

    @Test
    fun baseResultIsReturnedAndCandidateNotSegmentedWhenGateDoesNotFire() {
        val base = FakeStrategy("base", applies = true, result = autoPanels(3))
        val candidate = FakeStrategy("cand", applies = false, result = autoPanels(5))
        val detector = PanelDetector(PanelDetectionConfig(), listOf(base, candidate))

        val result = detector.detect(validGrid(), pageIndex = 0, originalWidth = 400, originalHeight = 560)

        assertEquals(3, result.panels.size, "base result must survive when no candidate applies")
        assertEquals(1, candidate.appliesToCalls, "candidate must be consulted for applicability")
        assertEquals(0, candidate.segmentCalls, "a candidate whose gate is false must never segment")
    }

    @Test
    fun strictlyBetterCandidateIsAdopted() {
        val base = FakeStrategy("base", applies = true, result = autoPanels(2))
        val candidate = FakeStrategy("cand", applies = true, result = autoPanels(4))
        val detector = PanelDetector(PanelDetectionConfig(), listOf(base, candidate))

        val result = detector.detect(validGrid(), pageIndex = 0, originalWidth = 400, originalHeight = 560)

        assertEquals(4, result.panels.size)
        assertEquals(1, candidate.segmentCalls)
    }

    @Test
    fun candidateIsRejectedWhenNotStrictlyBetter() {
        val base = FakeStrategy("base", applies = true, result = autoPanels(3))
        val candidate = FakeStrategy("cand", applies = true, result = autoPanels(2))
        val detector = PanelDetector(PanelDetectionConfig(), listOf(base, candidate))

        val result = detector.detect(validGrid(), pageIndex = 0, originalWidth = 400, originalHeight = 560)

        assertEquals(3, result.panels.size, "a worse candidate must not replace the current best")
    }

    @Test
    fun laterWorseCandidateCannotOverrideABetterEarlierOne() {
        val base = FakeStrategy("base", applies = true, result = autoPanels(2))
        val better = FakeStrategy("better", applies = true, result = autoPanels(4))
        val worse = FakeStrategy("worse", applies = true, result = autoPanels(3))
        val detector = PanelDetector(PanelDetectionConfig(), listOf(base, better, worse))

        val result = detector.detect(validGrid(), pageIndex = 0, originalWidth = 400, originalHeight = 560)

        assertEquals(4, result.panels.size, "selection is relative to the current best, not the baseline")
        assertEquals(1, worse.appliesToCalls, "the later strategy is still consulted")
    }

    @Test
    fun candidateReturningNullLeavesTheCurrentBestUntouched() {
        val base = FakeStrategy("base", applies = true, result = autoPanels(2))
        val candidate = FakeStrategy("cand", applies = true, result = null)
        val detector = PanelDetector(PanelDetectionConfig(), listOf(base, candidate))

        val result = detector.detect(validGrid(), pageIndex = 0, originalWidth = 400, originalHeight = 560)

        assertEquals(2, result.panels.size)
    }

    private fun autoPanels(count: Int): PagePanels = PagePanels(
        pageIndex = 0,
        imageWidth = 400,
        imageHeight = 560,
        panels = (0 until count).map { PanelRegion(10 + it, 10, 40, 40) },
        source = PanelSource.Auto,
    )

    private fun validGrid(width: Int = 400, height: Int = 560): PixelGrid {
        val luma = ByteArray(width * height) { 240.toByte() }
        for (yy in 20 until height - 20) {
            for (xx in 20 until width - 20) {
                luma[yy * width + xx] = 20.toByte()
            }
        }
        return PixelGrid(width, height, luma)
    }

    private class FakeStrategy(
        override val name: String,
        private val applies: Boolean,
        private val result: PagePanels?,
    ) : PanelDetectionStrategy {
        var appliesToCalls = 0
        var segmentCalls = 0

        override fun appliesTo(input: PanelStrategyInput, current: PagePanels?): Boolean {
            appliesToCalls++
            return applies
        }

        override fun segment(input: PanelStrategyInput): PagePanels? {
            segmentCalls++
            return result
        }
    }
}
