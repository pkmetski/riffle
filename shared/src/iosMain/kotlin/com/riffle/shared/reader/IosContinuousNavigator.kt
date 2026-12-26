package com.riffle.shared.reader

import com.riffle.feature.reader.ContinuousNavigatorSeam
import com.riffle.feature.reader.ContinuousSlotGeometry
import com.riffle.feature.reader.continuousSliceCssInjectionJs

/**
 * iOS implementation of [ContinuousNavigatorSeam] (#1507). A thin delegate over
 * [IosContinuousNavigatorBridge], which the Swift side backs with `IosContinuousScrollView`'s
 * existing view operations. The Android reference actual is
 * [com.riffle.app.feature.reader.navigator.AndroidContinuousNavigator].
 *
 * Slice CSS is injected through the shared [continuousSliceCssInjectionJs], so both platforms stamp
 * the identical `<style>` element — the parity convergence this seam exists to enable.
 */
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
        bridge.measuredHeightPx(chapterIndex).takeIf { it >= 0 }

    override fun scrollToY(y: Int, smooth: Boolean) = bridge.scrollToY(y, smooth)

    override fun releasePaintGate() = bridge.releasePaintGate()

    override fun slotGeometry(chapterIndex: Int): ContinuousSlotGeometry? {
        val top = bridge.slotTopPx(chapterIndex)
        if (top < 0) return null
        return ContinuousSlotGeometry(topPx = top, heightPx = bridge.slotHeightPx(chapterIndex))
    }
}
