package com.riffle.feature.reader.ui

/**
 * Computes the top Y at which the annotation actions sheet should be placed relative to a selection
 * anchor. Shared so both hosts anchor identically — Android is the source of truth and prefers the
 * sheet *above* the selection, dropping below only when it would not fit above (U-26).
 *
 * All values are in the same coordinate space (pixels or dp); the function is unit-agnostic.
 *
 * @param anchorTop top edge of the selection/anchor rect.
 * @param anchorBottom bottom edge of the selection/anchor rect.
 * @param sheetHeight measured/estimated height of the sheet.
 * @param containerHeight height of the container the sheet is placed within.
 * @param margin gap between the anchor edge and the sheet, and the minimum edge inset.
 * @param minTop lowest acceptable top for the "above" placement (e.g. a safe-area inset); defaults
 *   to [margin].
 */
fun annotationSheetTop(
    anchorTop: Float,
    anchorBottom: Float,
    sheetHeight: Float,
    containerHeight: Float,
    margin: Float,
    minTop: Float = margin,
): Float {
    val preferredTop = anchorTop - sheetHeight - margin
    val maxTop = containerHeight - sheetHeight - margin
    val top = if (preferredTop >= minTop) {
        preferredTop.coerceAtMost(maxTop)
    } else {
        (anchorBottom + margin).coerceAtMost(maxTop)
    }
    // Never place the sheet above the safe-area top, even in a container too short to fit it
    // (where maxTop can fall below minTop). Keeps the sheet on-screen rather than off the top edge.
    return top.coerceAtLeast(minTop)
}
