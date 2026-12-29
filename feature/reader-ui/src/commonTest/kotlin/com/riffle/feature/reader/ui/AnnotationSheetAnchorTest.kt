package com.riffle.feature.reader.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AnnotationSheetAnchorTest {

    @Test
    fun prefersAboveWhenItFits() {
        // Anchor well down the screen; sheet fits above → placed above the anchor top.
        val top = annotationSheetTop(
            anchorTop = 500f,
            anchorBottom = 540f,
            sheetHeight = 80f,
            containerHeight = 1000f,
            margin = 8f,
        )
        // 500 - 80 - 8 = 412
        assertEquals(412f, top)
    }

    @Test
    fun fallsBelowWhenAboveDoesNotFit() {
        // Anchor near the very top; "above" would be negative → placed below the anchor bottom.
        val top = annotationSheetTop(
            anchorTop = 20f,
            anchorBottom = 60f,
            sheetHeight = 80f,
            containerHeight = 1000f,
            margin = 8f,
        )
        // preferredTop = 20 - 80 - 8 = -68 < margin → below = 60 + 8 = 68
        assertEquals(68f, top)
    }

    @Test
    fun aboveIsPreferredOverBelowForMidScreenAnchor() {
        // Regression pin for U-26: iOS used to prefer below; it must now prefer above like Android.
        val anchorTop = 600f
        val anchorBottom = 640f
        val top = annotationSheetTop(
            anchorTop = anchorTop,
            anchorBottom = anchorBottom,
            sheetHeight = 100f,
            containerHeight = 1200f,
            margin = 10f,
        )
        assertTrue(top < anchorTop, "sheet should sit above the anchor top")
    }
}
