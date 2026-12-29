package com.riffle.shared.reader

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Unit tests for [annotationSheetTargetY].
 *
 * U-26: iOS now anchors identically to Android (source of truth) — the sheet prefers sitting
 * *above* the selection, dropping below only when it would not fit above. The previous iOS-only
 * "prefer below" behaviour is gone. Android counterpart: [com.riffle.feature.reader.ui]
 * `AnnotationSheetAnchorTest`, which exercises the shared `annotationSheetTop` on the iOS path too.
 */
class AnnotationSheetPositionTest {

    @Test
    fun sheetAboveSelectionByDefault() {
        // Prefer above: selectionY=200, sheetEst=80, margin=8 → above at 200-80-8=112.
        val y = annotationSheetTargetY(selectionY = 200f, selectionHeight = 20f, maxBelowY = 900f)
        assertEquals(112f, y, "sheet should prefer above the selection, matching Android")
    }

    @Test
    fun sheetFallsBelowWhenAboveDoesNotFit() {
        // Selection near top: above = 40-80-8 = -48 < minAboveY=0 → falls below at (40+20)+8=68.
        val y = annotationSheetTargetY(selectionY = 40f, selectionHeight = 20f, maxBelowY = 900f)
        assertEquals(68f, y, "sheet falls below only when above would not fit")
    }

    @Test
    fun sheetAboveForLowSelection() {
        // Low selection, above fits: 720-80-8=632 (≥ minAboveY, ≤ maxTop=800-80-8=712).
        val y = annotationSheetTargetY(
            selectionY = 720f,
            selectionHeight = 20f,
            maxBelowY = 800f,
        )
        assertEquals(632f, y, "sheet sits above a low selection")
    }

    @Test
    fun customSheetEstimateAndMargin() {
        // sheetEst=60, margin=4: above at 100-60-4=36, ≥ minAboveY=0.
        val y = annotationSheetTargetY(selectionY = 100f, selectionHeight = 30f, sheetEstimatedHeight = 60f, margin = 4f, maxBelowY = 900f)
        assertEquals(36f, y)
    }

    @Test
    fun resultIsNeverNegative() {
        // selectionY=0 → above negative → below at (0+5)+8=13, positive.
        val y = annotationSheetTargetY(selectionY = 0f, selectionHeight = 5f, maxBelowY = 900f)
        assertTrue(y >= 0f, "targetY must never be negative (expected ≥ 0, got $y)")
    }

    @Test
    fun minAboveYPreventsHidingBehindStatusBar_whenFallingBack() {
        // Low selection, above fits and clears the safe-area top: 780-80-8=692 (≥ minAboveY=50).
        val y = annotationSheetTargetY(selectionY = 780f, selectionHeight = 20f, minAboveY = 50f, maxBelowY = 850f)
        assertEquals(692f, y)
    }

    @Test
    fun minAboveYClampsAboveFallback() {
        // Degenerate container (maxBelowY=80, sheet=80): neither placement fits cleanly; the result
        // is floored at minAboveY=0 rather than going off the top edge.
        val y = annotationSheetTargetY(selectionY = 10f, selectionHeight = 5f, minAboveY = 0f, maxBelowY = 80f)
        assertEquals(0f, y, "above fallback is clamped to minAboveY in a container too short to fit the sheet")
    }
}
