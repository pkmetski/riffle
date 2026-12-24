package com.riffle.app.feature.reader.session

import com.riffle.core.models.Annotation
import com.riffle.feature.reader.AnnotationAnchorEdit
import com.riffle.feature.reader.annotationNavigationEdit
import org.readium.r2.shared.publication.Locator

/**
 * Applies the shared [annotationNavigationEdit] decision to a Readium [Locator].
 *
 * The decision lives in `feature:reader` commonMain; this host applier exists because
 * `ReaderSessionLifecycle` already holds a resolved [Locator] (building one from JSON would need
 * href parsing, which is unavailable off-device), so it edits the locator in place via `copy`.
 */
internal fun Locator.withAnnotationNavigationAnchor(annotation: Annotation?): Locator =
    when (val edit = annotationNavigationEdit(annotation, locations.progression)) {
        AnnotationAnchorEdit.None -> this
        is AnnotationAnchorEdit.Bookmark ->
            copy(locations = locations.copy(fragments = edit.fragments, progression = edit.progression))
        is AnnotationAnchorEdit.Highlight ->
            copy(text = Locator.Text(before = edit.before, highlight = edit.highlight, after = edit.after))
    }
