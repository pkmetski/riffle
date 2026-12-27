package com.riffle.feature.reader.ui

import com.riffle.core.domain.comic.panel.PanelRegion
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PanelReportEditingTest {

    private val region = PanelRegion(x = 10, y = 10, width = 40, height = 40)

    @Test
    fun hitTest_nearSelectedCorner_returnsHandle() {
        val hit = hitTestDrawnPanels(
            panels = listOf(region),
            selectedIndex = 0,
            imageX = 11f,
            imageY = 11f,
            handleRadiusImagePx = 8f,
        )
        assertEquals(PanelHitTarget.Handle(0, PanelHandle.TopLeft), hit)
    }

    @Test
    fun hitTest_insideSelectedBody_returnsBody() {
        val hit = hitTestDrawnPanels(
            panels = listOf(region),
            selectedIndex = 0,
            imageX = 30f,
            imageY = 30f,
            handleRadiusImagePx = 8f,
        )
        assertEquals(PanelHitTarget.Body(0), hit)
    }

    @Test
    fun hitTest_cornerOfUnselectedPanel_isBodyNotHandle() {
        val other = PanelRegion(x = 100, y = 10, width = 40, height = 40)
        val hit = hitTestDrawnPanels(
            panels = listOf(region, other),
            selectedIndex = 0,
            imageX = 100f,
            imageY = 10f,
            handleRadiusImagePx = 8f,
        )
        assertEquals(PanelHitTarget.Body(1), hit)
    }

    @Test
    fun hitTest_emptySpace_returnsNone() {
        val hit = hitTestDrawnPanels(
            panels = listOf(region),
            selectedIndex = 0,
            imageX = 150f,
            imageY = 90f,
            handleRadiusImagePx = 8f,
        )
        assertEquals(PanelHitTarget.None, hit)
    }

    @Test
    fun hitTest_overlappingBodies_returnsTopmostLastDrawn() {
        val lower = PanelRegion(x = 10, y = 10, width = 60, height = 60)
        val upper = PanelRegion(x = 20, y = 20, width = 60, height = 60)
        val hit = hitTestDrawnPanels(
            panels = listOf(lower, upper),
            selectedIndex = null,
            imageX = 40f,
            imageY = 40f,
            handleRadiusImagePx = 8f,
        )
        assertEquals(PanelHitTarget.Body(1), hit)
    }

    @Test
    fun resize_bottomRight_growsFromTopLeft() {
        val r = resizePanel(region, PanelHandle.BottomRight, 80, 80, 200, 100, minSizeImagePx = 8)
        assertEquals(PanelRegion(x = 10, y = 10, width = 70, height = 70), r)
    }

    @Test
    fun resize_topLeft_keepsBottomRightFixed() {
        val r = resizePanel(region, PanelHandle.TopLeft, 0, 0, 200, 100, minSizeImagePx = 8)
        assertEquals(PanelRegion(x = 0, y = 0, width = 50, height = 50), r)
    }

    @Test
    fun resize_belowMinSize_clampsToMin() {
        val r = resizePanel(region, PanelHandle.BottomRight, 12, 12, 200, 100, minSizeImagePx = 8)
        assertEquals(8, r.width)
        assertEquals(8, r.height)
        assertEquals(10, r.x)
        assertEquals(10, r.y)
    }

    @Test
    fun resize_clampsToImageBounds() {
        val r = resizePanel(region, PanelHandle.BottomRight, 999, 999, 200, 100, minSizeImagePx = 8)
        assertTrue(r.right <= 199, "right=${r.right}")
        assertTrue(r.bottom <= 99, "bottom=${r.bottom}")
    }

    @Test
    fun move_translatesWithinBounds() {
        val r = movePanel(region, dxImage = 20, dyImage = 5, imageWidth = 200, imageHeight = 100)
        assertEquals(PanelRegion(x = 30, y = 15, width = 40, height = 40), r)
    }

    @Test
    fun move_clampsAtRightBottomEdge() {
        val r = movePanel(region, dxImage = 1000, dyImage = 1000, imageWidth = 200, imageHeight = 100)
        assertEquals(159, r.x)
        assertEquals(59, r.y)
        assertEquals(40, r.width)
        assertEquals(40, r.height)
    }

    @Test
    fun move_clampsAtLeftTopEdge() {
        val r = movePanel(region, dxImage = -1000, dyImage = -1000, imageWidth = 200, imageHeight = 100)
        assertEquals(0, r.x)
        assertEquals(0, r.y)
    }
}
