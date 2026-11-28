package com.riffle.feature.reader

import kotlin.test.Test
import kotlin.test.assertEquals

class ChapterSlicingTest {

    @Test
    fun `fits in one slice when content under the cap`() {
        val slices = ContinuousPositionTracker.computeChapterSlices(
            blockBottomOffsetsPx = listOf(1000, 2000, 3000),
            contentHeightPx = 3000,
            maxRenderableHeightPx = 8192,
        )
        assertEquals(listOf(ContinuousPositionTracker.ChapterSlice(0, 2, 3000)), slices)
    }

    @Test
    fun `splits at block boundary just under the cap`() {
        val slices = ContinuousPositionTracker.computeChapterSlices(
            blockBottomOffsetsPx = listOf(4000, 8000, 12000, 16000),
            contentHeightPx = 16000,
            maxRenderableHeightPx = 8192,
        )
        assertEquals(
            listOf(
                ContinuousPositionTracker.ChapterSlice(0, 1, 8000),
                ContinuousPositionTracker.ChapterSlice(2, 3, 8000),
            ),
            slices,
        )
    }

    @Test
    fun `content exactly at cap is one slice`() {
        val slices = ContinuousPositionTracker.computeChapterSlices(
            blockBottomOffsetsPx = listOf(8192),
            contentHeightPx = 8192,
            maxRenderableHeightPx = 8192,
        )
        assertEquals(listOf(ContinuousPositionTracker.ChapterSlice(0, 0, 8192)), slices)
    }

    @Test
    fun `single block taller than cap is its own slice`() {
        val slices = ContinuousPositionTracker.computeChapterSlices(
            blockBottomOffsetsPx = listOf(20000),
            contentHeightPx = 20000,
            maxRenderableHeightPx = 8192,
        )
        assertEquals(listOf(ContinuousPositionTracker.ChapterSlice(0, 0, 20000)), slices)
    }

    @Test
    fun `giant block mid-chapter flushes then stands alone`() {
        val slices = ContinuousPositionTracker.computeChapterSlices(
            blockBottomOffsetsPx = listOf(4000, 24000, 28000),
            contentHeightPx = 28000,
            maxRenderableHeightPx = 8192,
        )
        assertEquals(
            listOf(
                ContinuousPositionTracker.ChapterSlice(0, 0, 4000),
                ContinuousPositionTracker.ChapterSlice(1, 1, 20000),
                ContinuousPositionTracker.ChapterSlice(2, 2, 4000),
            ),
            slices,
        )
    }
}
