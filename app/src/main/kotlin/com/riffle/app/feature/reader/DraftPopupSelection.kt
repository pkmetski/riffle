package com.riffle.app.feature.reader

import com.riffle.core.models.EmphasisStyle
import com.riffle.core.models.HighlightColor
import com.riffle.feature.reader.resolveAnnotationSheetColor

/**
 * Pure derivation of the highlight-actions popup's pre-selected state (swatch + emphasis chips).
 *
 * Extracted from [EpubReaderScreen]'s popup block so the selection rules are JVM-testable without
 * standing up Compose. The rules — one place, one truth:
 *
 * - **Persisted annotation** (`isDraft = false`): `selectedColor` reflects the row's stored color;
 *   empty color → `null` (∅ shown); `emphasisStyles` reflects the sibling emphasis row at the same
 *   CFI, empty otherwise.
 * - **Pending draft** (`isDraft = true`): pre-select the per-book last-used COLOUR (+ emphasis) so
 *   dismissing the sheet with no explicit pick auto-commits the "last color" annotation the user is
 *   used to. `selectedColor` = last-used color, shown as `null` (∅) ONLY when the user has
 *   explicitly cleared THIS draft's colour ([draftColorCleared]) — never inherited from a per-book
 *   "last pick was ∅" preference, which used to make every new highlight on the book discard
 *   silently on dismiss. `emphasisStyles` = last-used emphasis set.
 */
internal fun resolveDraftPopupSelection(
    isDraft: Boolean,
    persistedColor: String?,
    persistedEmphasisStyles: Set<EmphasisStyle>,
    lastUsedHighlightColor: HighlightColor,
    draftColorCleared: Boolean,
    lastUsedEmphasisStyles: Set<EmphasisStyle>,
): DraftPopupSelection {
    val color = resolveAnnotationSheetColor(
        persistedColor = if (isDraft) null else persistedColor,
        lastUsedHighlightColor = lastUsedHighlightColor,
        lastUsedColorIsNone = draftColorCleared,
    )
    val emphasisStyles = if (isDraft) lastUsedEmphasisStyles else persistedEmphasisStyles
    return DraftPopupSelection(selectedColor = color, emphasisStyles = emphasisStyles)
}

internal data class DraftPopupSelection(
    val selectedColor: HighlightColor?,
    val emphasisStyles: Set<EmphasisStyle>,
)

/**
 * Commit-time guard: returns `true` when [commitDraft] should abort without creating any DB row.
 *
 * ∅ colour + no emphasis means the resulting annotation row would be invisible and carry no
 * formatting — a phantom that the tombstone in [AnnotationSession.dismissHighlightActions] would
 * normally clean up. The tombstone relies on `awaitAnnotation(500ms)`, which can race with Room
 * Flow propagation and leave the phantom row behind. Skipping the create entirely is more
 * reliable, and is consistent with [shouldAutoCommitDraftOnDismiss]: dismiss with ∅+nothing also
 * discards without committing.
 */
internal fun shouldDiscardPhantomDraftCommit(
    initialColor: String,
    combinedStyles: Set<EmphasisStyle>,
    note: String? = null,
): Boolean = initialColor.isEmpty() && combinedStyles.isEmpty() && note == null

/**
 * Note-editor close on a pending draft: returns `true` when the draft must be committed.
 *
 * A non-null [note] always commits — the user typed a note on a fresh selection, and a ∅-colour
 * annotation carrying a note is a valid row, not a phantom. With no note, the close is equivalent
 * to dismissing the actions popup, so [shouldAutoCommitDraftOnDismiss] decides preset-commit vs
 * discard.
 */
internal fun shouldCommitDraftOnNoteEditorClose(
    note: String?,
    draftColorCleared: Boolean,
    lastUsedEmphasisStyles: Set<EmphasisStyle>,
): Boolean = note != null || shouldAutoCommitDraftOnDismiss(draftColorCleared, lastUsedEmphasisStyles)

/**
 * Dismiss behaviour predicate for a pending draft.
 *
 * Returns `true` when the popup's dismiss should COMMIT the draft using the per-book last-used
 * preset (colour + emphasis) instead of discarding — "dismissal only discards when no colour and
 * no formatting." The draft discards ONLY when the user has explicitly cleared this draft's colour
 * ([draftColorCleared]) AND no emphasis preset is remembered. A fresh draft always has
 * `draftColorCleared = false`, so closing it always commits a visible highlight — it never inherits
 * a per-book sticky-∅ default (which caused silent-vanish on close).
 */
internal fun shouldAutoCommitDraftOnDismiss(
    draftColorCleared: Boolean,
    lastUsedEmphasisStyles: Set<EmphasisStyle>,
): Boolean = !draftColorCleared || lastUsedEmphasisStyles.isNotEmpty()
