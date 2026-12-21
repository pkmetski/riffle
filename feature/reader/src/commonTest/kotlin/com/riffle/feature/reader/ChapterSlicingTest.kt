package com.riffle.feature.reader

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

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
    fun `single block taller than cap is split into pixel bands`() {
        val slices = ContinuousPositionTracker.computeChapterSlices(
            blockBottomOffsetsPx = listOf(20000),
            contentHeightPx = 20000,
            maxRenderableHeightPx = 8192,
        )
        assertEquals(
            listOf(
                ContinuousPositionTracker.ChapterSlice(0, 0, 8192, pixelTopPx = 0, banded = true),
                ContinuousPositionTracker.ChapterSlice(0, 0, 8192, pixelTopPx = 8192, banded = true),
                ContinuousPositionTracker.ChapterSlice(0, 0, 3616, pixelTopPx = 16384, banded = true),
            ),
            slices,
        )
    }

    @Test
    fun `giant block mid-chapter flushes then bands`() {
        val slices = ContinuousPositionTracker.computeChapterSlices(
            blockBottomOffsetsPx = listOf(4000, 24000, 28000),
            contentHeightPx = 28000,
            maxRenderableHeightPx = 8192,
        )
        assertEquals(
            listOf(
                ContinuousPositionTracker.ChapterSlice(0, 0, 4000),
                ContinuousPositionTracker.ChapterSlice(1, 1, 8192, pixelTopPx = 0, banded = true),
                ContinuousPositionTracker.ChapterSlice(1, 1, 8192, pixelTopPx = 8192, banded = true),
                ContinuousPositionTracker.ChapterSlice(1, 1, 3616, pixelTopPx = 16384, banded = true),
                ContinuousPositionTracker.ChapterSlice(2, 2, 4000),
            ),
            slices,
        )
    }

    @Test
    fun `over-cap final slice from trailing padding is banded`() {
        val slices = ContinuousPositionTracker.computeChapterSlices(
            blockBottomOffsetsPx = listOf(9000),
            contentHeightPx = 9000,
            maxRenderableHeightPx = 8192,
        )
        assertEquals(
            listOf(
                ContinuousPositionTracker.ChapterSlice(0, 0, 8192, pixelTopPx = 0, banded = true),
                ContinuousPositionTracker.ChapterSlice(0, 0, 808, pixelTopPx = 8192, banded = true),
            ),
            slices,
        )
    }

    // Raster-window gating: a tall chapter slices into many stacked WebViews; only those near the
    // viewport may stay rasterised or Chromium's tile budget is exceeded and the overflow paints
    // white. These pin that a slice is kept rasterised iff it intersects the viewport ± 1 viewport.

    @Test
    fun `slice inside the viewport is within the raster window`() {
        assertTrue(
            ContinuousPositionTracker.sliceWithinRasterWindow(
                sliceTopPx = 2600, sliceHeightPx = 2600, scrollY = 3000, viewportHeightPx = 2600,
            ),
        )
    }

    @Test
    fun `slice one viewport ahead is kept rasterised by the margin`() {
        assertTrue(
            ContinuousPositionTracker.sliceWithinRasterWindow(
                sliceTopPx = 6000, sliceHeightPx = 2000, scrollY = 3000, viewportHeightPx = 2600,
            ),
        )
    }

    @Test
    fun `slice far below the viewport is outside the raster window`() {
        assertFalse(
            ContinuousPositionTracker.sliceWithinRasterWindow(
                sliceTopPx = 20000, sliceHeightPx = 2600, scrollY = 3000, viewportHeightPx = 2600,
            ),
        )
    }

    @Test
    fun `slice far above the viewport is outside the raster window`() {
        assertFalse(
            ContinuousPositionTracker.sliceWithinRasterWindow(
                sliceTopPx = 0, sliceHeightPx = 2600, scrollY = 30000, viewportHeightPx = 2600,
            ),
        )
    }

    @Test
    fun `only a bounded slice count survives for a very tall chapter`() {
        val sliceHeight = 2600
        val viewport = 2600
        val scrollY = 52000
        val visible = (0 until 40).count { i ->
            ContinuousPositionTracker.sliceWithinRasterWindow(
                sliceTopPx = i * sliceHeight,
                sliceHeightPx = sliceHeight,
                scrollY = scrollY,
                viewportHeightPx = viewport,
            )
        }
        assertTrue(visible in 1..5, "expected a bounded resident slice set, got $visible")
    }

    @Test
    fun `materialized set is bounded and excludes far slices for a tall chapter`() {
        val slices = (0 until 50).map { ContinuousPositionTracker.ChapterSlice(it, it, 2600) }
        val indices = ContinuousPositionTracker.materializedSliceIndices(
            slices = slices,
            slotTopPx = 0,
            scrollY = 52000,
            viewportHeightPx = 2600,
        )
        assertTrue(indices.size in 1..5, "expected a bounded resident set, got ${indices.size}")
        assertFalse(0 in indices, "slice 0 is a chapter away above the viewport and must be dropped")
        assertFalse(49 in indices, "slice 49 is a chapter away below the viewport and must be dropped")
        assertTrue(20 in indices, "the slice at the viewport (scrollY/2600) must stay rasterised")
    }

    @Test
    fun `materialized set slides forward as the reader scrolls down`() {
        val slices = (0 until 50).map { ContinuousPositionTracker.ChapterSlice(it, it, 2600) }
        val near = ContinuousPositionTracker.materializedSliceIndices(slices, 0, 2600, 2600)
        val far = ContinuousPositionTracker.materializedSliceIndices(slices, 0, 52000, 2600)
        assertTrue(1 in near && 1 !in far, "a slice resident near the top is dropped once scrolled past")
        assertTrue(20 in far && 20 !in near, "a slice is rasterised only once the viewport reaches it")
    }

    @Test
    fun `materialized set honours the chapter slot offset`() {
        val slices = (0 until 50).map { ContinuousPositionTracker.ChapterSlice(it, it, 2600) }
        val indices = ContinuousPositionTracker.materializedSliceIndices(
            slices = slices,
            slotTopPx = 100000,
            scrollY = 100000,
            viewportHeightPx = 2600,
        )
        assertTrue(0 in indices, "slot-relative slice 0 is at the viewport top")
        assertFalse(20 in indices, "slice 20 is deep below; the slot offset must shift the window")
    }

    @Test
    fun `safe slice cap leaves GPU headroom below the bitmap max`() {
        assertEquals(12288, ContinuousPositionTracker.safeSliceCapPx(16384), "three quarters of the GPU bitmap max")
    }

    @Test
    fun `safe slice cap never falls below the default renderable height`() {
        assertEquals(
            ContinuousPositionTracker.DEFAULT_MAX_RENDERABLE_HEIGHT_PX,
            ContinuousPositionTracker.safeSliceCapPx(4096),
            "three quarters of 4096 (3072) is coerced up to the default floor",
        )
        assertEquals(
            ContinuousPositionTracker.DEFAULT_MAX_RENDERABLE_HEIGHT_PX,
            ContinuousPositionTracker.safeSliceCapPx(0),
            "a zero/unknown bitmap max falls back to the default floor",
        )
    }
}
