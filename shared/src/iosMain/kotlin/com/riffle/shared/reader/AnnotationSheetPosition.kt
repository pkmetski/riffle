package com.riffle.shared.reader

import com.riffle.feature.reader.ui.annotationSheetTop

/**
 * Computes the Y offset (in dp) at which the annotation actions sheet should be placed when
 * anchoring near a text selection.
 *
 * Delegates to the shared [annotationSheetTop] so iOS anchors identically to Android (source of
 * truth): the sheet prefers sitting *above* the selection, falling below only when it would not fit
 * above (U-26).
 *
 * @param selectionY   top of the selection rect, in navigator-view dp coordinates.
 * @param selectionHeight height of the selection rect, in the same coordinate space.
 * @param sheetEstimatedHeight estimated sheet height used to determine whether "above" fits.
 * @param margin gap between the selection edge and the sheet.
 * @param minAboveY minimum acceptable Y for the "above" placement (safe-area top + margin).
 * @param maxBelowY maximum acceptable Y for the sheet bottom (screen height).
 */
internal fun annotationSheetTargetY(
    selectionY: Float,
    selectionHeight: Float,
    sheetEstimatedHeight: Float = 80f,
    margin: Float = 8f,
    minAboveY: Float = 0f,
    maxBelowY: Float = Float.MAX_VALUE,
): Float = annotationSheetTop(
    anchorTop = selectionY,
    anchorBottom = selectionY + selectionHeight,
    sheetHeight = sheetEstimatedHeight,
    containerHeight = maxBelowY,
    margin = margin,
    minTop = minAboveY,
)
