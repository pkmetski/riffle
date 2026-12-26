package com.riffle.app.feature.reader.navigator

import com.riffle.feature.reader.ContinuousNavigatorSeam
import com.riffle.feature.reader.ContinuousSlotGeometry

/**
 * Android implementation of [ContinuousNavigatorSeam] (#1507). A thin delegate over
 * `ContinuousWindowController`'s current view operations — the controller keeps owning the
 * `WebView`/`NestedScrollView`; this adapter only exposes the per-chapter primitives behind the
 * platform-neutral contract the orchestration logic lifted in #1508–#1510 will drive.
 *
 * Host-provided seams (same pattern as [AndroidEpubNavigator]): the WebView/stack operations come
 * from the controller and the scroll operations from the `ContinuousScrollPort`, wired as lambdas
 * by `ContinuousReaderView` so this class stays independently unit-testable without an Android view.
 */
internal class AndroidContinuousNavigator(
    private val loadedIndices: () -> Set<Int>,
    private val viewportHeight: () -> Int,
    private val scrollY: () -> Int,
    private val appendSlotOp: (chapterIndex: Int) -> Unit,
    private val evictSlotOp: (chapterIndex: Int) -> Unit,
    private val injectSliceCssOp: (chapterIndex: Int, css: String) -> Unit,
    private val measureChapterHeightOp: (chapterIndex: Int) -> Int?,
    private val scrollToYOp: (y: Int, smooth: Boolean) -> Unit,
    private val releasePaintGateOp: () -> Unit,
    private val slotGeometryOp: (chapterIndex: Int) -> ContinuousSlotGeometry?,
) : ContinuousNavigatorSeam {

    override val loadedSlotIndices: Set<Int> get() = loadedIndices()

    override val viewportHeightPx: Int get() = viewportHeight()

    override val currentScrollY: Int get() = scrollY()

    override fun appendSlot(chapterIndex: Int) = appendSlotOp(chapterIndex)

    override fun evictSlot(chapterIndex: Int) = evictSlotOp(chapterIndex)

    override fun injectSliceCss(chapterIndex: Int, css: String) = injectSliceCssOp(chapterIndex, css)

    override fun measureChapterHeightPx(chapterIndex: Int): Int? = measureChapterHeightOp(chapterIndex)

    override fun scrollToY(y: Int, smooth: Boolean) = scrollToYOp(y, smooth)

    override fun releasePaintGate() = releasePaintGateOp()

    override fun slotGeometry(chapterIndex: Int): ContinuousSlotGeometry? = slotGeometryOp(chapterIndex)
}
