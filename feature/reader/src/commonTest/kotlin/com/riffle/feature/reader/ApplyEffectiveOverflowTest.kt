package com.riffle.feature.reader

import com.riffle.core.domain.comic.PanelOverflowBehavior
import com.riffle.core.domain.comic.panel.PagePanels
import com.riffle.core.domain.comic.panel.PanelRegion
import com.riffle.core.domain.comic.panel.PanelSource
import kotlin.test.Test
import kotlin.test.assertEquals

class ApplyEffectiveOverflowTest {

    private val widePanel = PanelRegion(x = 0, y = 0, width = 1080, height = 300)
    private val page = PagePanels(
        pageIndex = 0,
        imageWidth = 1080,
        imageHeight = 1500,
        panels = listOf(widePanel),
        source = PanelSource.Auto,
    )

    // Global energy min (0f at col 400) sits inside the balloon; next-lowest clear column is 650.
    private val sampler: (PanelRegion, Boolean) -> FloatArray = { panel, _ ->
        FloatArray(panel.width) { col ->
            when (col) {
                400 -> 0f
                650 -> 1f
                else -> 1_000f
            }
        }
    }
    private val balloon = PanelRegion(x = 360, y = 0, width = 120, height = 300)

    @Test
    fun smartSplitForwardsBalloonsSoSeamAvoidsTheBubble() {
        val result = applyEffectiveOverflow(
            page, PanelOverflowBehavior.SMART_SPLIT, viewportW = 1080, viewportH = 1920,
            sampler = sampler, balloons = listOf(balloon),
        )
        assertEquals(2, result.panels.size)
        assertEquals(650, result.panels[0].width)
    }

    @Test
    fun plainSplitIgnoresSamplerAndBalloons() {
        val result = applyEffectiveOverflow(
            page, PanelOverflowBehavior.SPLIT, viewportW = 1080, viewportH = 1920,
            sampler = sampler, balloons = listOf(balloon),
        )
        assertEquals(2, result.panels.size)
        assertEquals(540, result.panels[0].width) // dead-centre, sampler/balloons not consulted
    }
}
