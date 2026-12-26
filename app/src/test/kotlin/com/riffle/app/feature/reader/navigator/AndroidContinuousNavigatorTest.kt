package com.riffle.app.feature.reader.navigator

import com.riffle.feature.reader.ContinuousSlotGeometry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Pins [AndroidContinuousNavigator]'s translation onto its host-provided view operations. The iOS
 * counterpart is `IosContinuousNavigatorTest` (shared/src/iosTest), and the shared contract both
 * actuals satisfy is `ContinuousNavigatorSeamContractTest` (feature:reader commonTest, which runs
 * on `iosSimulatorArm64Test`).
 */
class AndroidContinuousNavigatorTest {

    private val appended = mutableListOf<Int>()
    private val evicted = mutableListOf<Int>()
    private val injected = mutableListOf<Pair<Int, String>>()
    private val scrolls = mutableListOf<Pair<Int, Boolean>>()
    private var paintGateReleases = 0

    private fun navigator(
        loaded: Set<Int> = setOf(2, 3, 4),
        viewport: Int = 900,
        scrollY: Int = 120,
        heights: Map<Int, Int> = mapOf(3 to 1500),
        geometry: Map<Int, ContinuousSlotGeometry> = mapOf(3 to ContinuousSlotGeometry(400, 1500)),
    ) = AndroidContinuousNavigator(
        loadedIndices = { loaded },
        viewportHeight = { viewport },
        scrollY = { scrollY },
        appendSlotOp = { appended.add(it) },
        evictSlotOp = { evicted.add(it) },
        injectSliceCssOp = { index, css -> injected.add(index to css) },
        measureChapterHeightOp = { heights[it] },
        scrollToYOp = { y, smooth -> scrolls.add(y to smooth) },
        releasePaintGateOp = { paintGateReleases++ },
        slotGeometryOp = { geometry[it] },
    )

    @Test
    fun propertiesReadThroughToTheHost() {
        val nav = navigator()
        assertEquals(setOf(2, 3, 4), nav.loadedSlotIndices)
        assertEquals(900, nav.viewportHeightPx)
        assertEquals(120, nav.currentScrollY)
    }

    @Test
    fun appendAndEvictForwardTheChapterIndex() {
        val nav = navigator()
        nav.appendSlot(5)
        nav.evictSlot(2)
        assertEquals(listOf(5), appended)
        assertEquals(listOf(2), evicted)
    }

    @Test
    fun injectSliceCssForwardsIndexAndCss() {
        val nav = navigator()
        nav.injectSliceCss(3, "body{color:red}")
        assertEquals(listOf(3 to "body{color:red}"), injected)
    }

    @Test
    fun measureChapterHeightReturnsHostMeasurement() {
        val nav = navigator()
        assertEquals(1500, nav.measureChapterHeightPx(3))
        assertNull(nav.measureChapterHeightPx(2))
    }

    @Test
    fun scrollToYPreservesTheSmoothFlag() {
        val nav = navigator()
        nav.scrollToY(640, smooth = true)
        nav.scrollToY(0, smooth = false)
        assertEquals(listOf(640 to true, 0 to false), scrolls)
    }

    @Test
    fun releasePaintGateDelegates() {
        val nav = navigator()
        nav.releasePaintGate()
        nav.releasePaintGate()
        assertEquals(2, paintGateReleases)
    }

    @Test
    fun slotGeometryReturnsHostGeometryOrNull() {
        val nav = navigator()
        assertEquals(ContinuousSlotGeometry(400, 1500), nav.slotGeometry(3))
        assertNull(nav.slotGeometry(9))
    }
}
