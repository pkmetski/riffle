package com.riffle.feature.reader

import com.riffle.core.domain.CfiSpineMap
import com.riffle.core.models.Annotation

/**
 * Moves annotations whose CFI was numbered by reading-order position (see [CfiSpineMap]) onto
 * the OPF numbering, keyed by each annotation's own chapter. Runs on every open; once a book's
 * annotations are repaired it finds nothing to do. [rewriteCfi] is `AnnotationStore.rewriteCfi`.
 * Returns how many were rewritten.
 */
suspend fun repairReadingOrderNumberedCfis(
    annotations: List<Annotation>,
    spineMap: CfiSpineMap,
    rewriteCfi: suspend (id: String, cfi: String) -> Annotation?,
): Int = annotations.count { annotation ->
    val repaired = spineMap.repairReadingOrderNumberedCfi(annotation.cfi, annotation.chapterHref)
    repaired != null && rewriteCfi(annotation.id, repaired) != null
}
