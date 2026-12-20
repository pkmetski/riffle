package com.riffle.feature.reader.ui

import com.riffle.core.domain.comic.panel.PagePanels
import com.riffle.core.domain.comic.panel.PanelFitTransform
import com.riffle.core.domain.comic.panel.PanelRegion
import com.riffle.core.domain.comic.panel.PanelSource
import com.riffle.core.domain.comic.panel.cropBox
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class PanelCameraTransformTest {

    private val panel = PanelRegion(
        x = 200, y = 200, width = 400, height = 300,
        crop = PanelRegion(x = 100, y = 100, width = 700, height = 500),
    )
    private val pagePanels = PagePanels(
        pageIndex = 0, imageWidth = 1000, imageHeight = 1500, panels = listOf(panel), source = PanelSource.Auto,
    )

    @Test
    fun panelCameraFitsTheCropBoxWhenACropIsPresent() {
        val actual = panelCameraTransform(1080, 1920, pagePanels, panel)
        val cropFit = PanelFitTransform.compute(1080, 1920, 1000, 1500, panel.cropBox)
        val artworkFit = PanelFitTransform.compute(1080, 1920, 1000, 1500, panel)
        assertEquals(cropFit, actual)
        assertNotEquals(artworkFit, actual)
    }
}
