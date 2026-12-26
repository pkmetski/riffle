package com.riffle.shared.reader

import com.riffle.feature.reader.ContinuousNavigatorSeam
import com.riffle.feature.reader.ContinuousSlotGeometry
import com.riffle.feature.reader.continuousSliceCssInjectionJs

/** iOS [ContinuousNavigatorSeam] actual: thin delegate over the Swift-backed [IosContinuousNavigatorBridge]. */
class IosContinuousNavigator(
    private val bridge: IosContinuousNavigatorBridge,
) : ContinuousNavigatorSeam {

    override val loadedSlotIndices: Set<Int>
        get() = bridge.loadedSlotIndicesCsv()
            .split(',')
            .mapNotNull { it.trim().toIntOrNull() }
            .toSet()

    override val viewportHeightPx: Int get() = bridge.viewportHeightPx()

    override val currentScrollY: Int get() = bridge.currentScrollY()

    override fun appendSlot(chapterIndex: Int) = bridge.appendSlot(chapterIndex)

    override fun evictSlot(chapterIndex: Int) = bridge.evictSlot(chapterIndex)

    override fun injectSliceCss(chapterIndex: Int, css: String) =
        bridge.evaluateChapterJs(chapterIndex, continuousSliceCssInjectionJs(css))

    override fun measureChapterHeightPx(chapterIndex: Int): Int? =
        bridge.measuredHeightPx(chapterIndex).takeIf { it > 0 }

    override fun scrollToY(y: Int, smooth: Boolean) = bridge.scrollToY(yPx = y, smooth = smooth)

    override fun releasePaintGate() = bridge.releasePaintGate()

    override fun slotGeometry(chapterIndex: Int): ContinuousSlotGeometry? {
        val top = bridge.slotTopPx(chapterIndex)
        if (top < 0) return null
        return ContinuousSlotGeometry(topPx = top, heightPx = bridge.slotHeightPx(chapterIndex))
    }
}
