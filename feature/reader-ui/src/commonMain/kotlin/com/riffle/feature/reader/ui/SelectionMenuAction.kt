package com.riffle.feature.reader.ui

/**
 * The text-selection action menu, shared so Android's `ActionMode`, Android's continuous-mode
 * selection callback, and the iOS selection strip all present the same items in the same order.
 *
 * Android is the source of truth; the canonical order encoded by [selectionMenuActions] is exactly
 * the order Android's paged `ActionMode` builds (menu order 0..5): Copy, Annotate, Play, Search,
 * Share, Look up. The three conditional items drop out when their capability is absent.
 */
enum class SelectionMenuAction {
    Copy,
    Annotate,
    PlayFromHere,
    Search,
    Share,
    LookUp,
}

/**
 * Returns the selection-menu items in canonical order, honoring the per-capability gates.
 *
 * @param annotationsAvailable whether the book supports annotations (adds Annotate).
 * @param readaloudAvailable whether readaloud is active (adds Play from here).
 * @param lookupAvailable whether dictionary/system look-up is available (adds Look up).
 */
fun selectionMenuActions(
    annotationsAvailable: Boolean,
    readaloudAvailable: Boolean,
    lookupAvailable: Boolean,
): List<SelectionMenuAction> = buildList {
    add(SelectionMenuAction.Copy)
    if (annotationsAvailable) add(SelectionMenuAction.Annotate)
    if (readaloudAvailable) add(SelectionMenuAction.PlayFromHere)
    add(SelectionMenuAction.Search)
    add(SelectionMenuAction.Share)
    if (lookupAvailable) add(SelectionMenuAction.LookUp)
}
