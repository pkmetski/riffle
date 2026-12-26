package com.riffle.shared.reader

import com.riffle.feature.reader.CONTINUOUS_SLICE_CSS_STYLE_ID
import com.riffle.feature.reader.ContinuousSlotGeometry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Drives [IosContinuousNavigator]'s translation over a fake [IosContinuousNavigatorBridge] on the
 * iOS code path (`iosSimulatorArm64Test`). The Android counterpart is `AndroidContinuousNavigatorTest`
 * (app/src/test); the shared contract is `ContinuousNavigatorSeamContractTest` (feature:reader
 * commonTest). The Swift bridge itself is covered by `IosContinuousNavigatorBridgeTests` (XCTest).
 */
class IosContinuousNavigatorTest {

    private class FakeBridge : IosContinuousNavigatorBridge {
        var loadedCsv = "2,3,4"
        var viewport = 812
        var scrollY = 100
        val appended = mutableListOf<Int>()
        val evicted = mutableListOf<Int>()
        val evaluated = mutableListOf<Pair<Int, String>>()
        val scrolls = mutableListOf<Pair<Int, Boolean>>()
        var paintGateReleases = 0
        var heights = mapOf(3 to 1500)
        var tops = mapOf(3 to 400)

        override fun loadedSlotIndicesCsv() = loadedCsv
        override fun viewportHeightPx() = viewport
        override fun currentScrollY() = scrollY
        override fun appendSlot(chapterIndex: Int) {
            appended.add(chapterIndex)
        }
        override fun evictSlot(chapterIndex: Int) {
            evicted.add(chapterIndex)
        }
        override fun evaluateChapterJs(chapterIndex: Int, script: String) {
            evaluated.add(chapterIndex to script)
        }
        override fun measuredHeightPx(chapterIndex: Int) = heights[chapterIndex] ?: -1
        override fun scrollToY(y: Int, smooth: Boolean) {
            scrolls.add(y to smooth)
        }
        override fun releasePaintGate() {
            paintGateReleases++
        }
        override fun slotTopPx(chapterIndex: Int) = tops[chapterIndex] ?: -1
        override fun slotHeightPx(chapterIndex: Int) = heights[chapterIndex] ?: -1
    }

    @Test
    fun loadedSlotIndicesParsesTheCsv() {
        val bridge = FakeBridge()
        assertEquals(setOf(2, 3, 4), IosContinuousNavigator(bridge).loadedSlotIndices)
        bridge.loadedCsv = ""
        assertTrue(IosContinuousNavigator(bridge).loadedSlotIndices.isEmpty())
    }

    @Test
    fun propertiesReadThroughToTheBridge() {
        val nav = IosContinuousNavigator(FakeBridge())
        assertEquals(812, nav.viewportHeightPx)
        assertEquals(100, nav.currentScrollY)
    }

    @Test
    fun appendAndEvictForwardTheChapterIndex() {
        val bridge = FakeBridge()
        val nav = IosContinuousNavigator(bridge)
        nav.appendSlot(5)
        nav.evictSlot(2)
        assertEquals(listOf(5), bridge.appended)
        assertEquals(listOf(2), bridge.evicted)
    }

    @Test
    fun injectSliceCssStampsTheSharedStyleScript() {
        val bridge = FakeBridge()
        IosContinuousNavigator(bridge).injectSliceCss(3, "body{color:red}")
        val (index, script) = bridge.evaluated.single()
        assertEquals(3, index)
        assertTrue(script.contains(CONTINUOUS_SLICE_CSS_STYLE_ID), "uses the shared slice-css injector")
        assertTrue(script.contains("body{color:red}"))
    }

    @Test
    fun measureChapterHeightMapsSentinelToNull() {
        val nav = IosContinuousNavigator(FakeBridge())
        assertEquals(1500, nav.measureChapterHeightPx(3))
        assertNull(nav.measureChapterHeightPx(2), "-1 from the bridge becomes null")
    }

    @Test
    fun scrollAndPaintGateDelegate() {
        val bridge = FakeBridge()
        val nav = IosContinuousNavigator(bridge)
        nav.scrollToY(640, smooth = true)
        nav.releasePaintGate()
        assertEquals(listOf(640 to true), bridge.scrolls)
        assertEquals(1, bridge.paintGateReleases)
    }

    @Test
    fun slotGeometryMapsSentinelTopToNull() {
        val nav = IosContinuousNavigator(FakeBridge())
        assertEquals(ContinuousSlotGeometry(topPx = 400, heightPx = 1500), nav.slotGeometry(3))
        assertNull(nav.slotGeometry(9), "-1 top from the bridge becomes null")
    }
}
