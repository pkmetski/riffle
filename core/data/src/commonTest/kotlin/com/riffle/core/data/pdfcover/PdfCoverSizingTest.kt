package com.riffle.core.data.pdfcover

import kotlin.test.Test
import kotlin.test.assertEquals

class PdfCoverSizingTest {
    @Test
    fun keepsSizeWhenSmallerThanCap() {
        assertEquals(CoverSize(800, 600), coverTargetSize(800, 600, 1080))
    }

    @Test
    fun capsLongerEdgeWhenWidthDominates() {
        assertEquals(CoverSize(1080, 540), coverTargetSize(2160, 1080, 1080))
    }

    @Test
    fun capsLongerEdgeWhenHeightDominates() {
        assertEquals(CoverSize(360, 1080), coverTargetSize(1000, 3000, 1080))
    }

    @Test
    fun capsSquarePage() {
        assertEquals(CoverSize(1080, 1080), coverTargetSize(2000, 2000, 1080))
    }
}
