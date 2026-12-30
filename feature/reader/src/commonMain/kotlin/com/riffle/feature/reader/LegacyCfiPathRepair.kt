package com.riffle.feature.reader

import com.riffle.core.database.AnnotationEntity
import com.riffle.core.domain.CfiChapterDocument
import com.riffle.core.domain.assembleCfiRange
import com.riffle.core.domain.epubCfiOps
import com.riffle.core.models.Annotation

/**
 * Rewrites annotation CFIs whose in-chapter path uses Riffle's legacy scheme (HTML parse, only
 * non-blank text nodes numbered) into standard paths (see [CfiChapterDocument]). A CFI is rewritten
 * only when the legacy reading is the one that matches what the annotation stored: its quote for a
 * highlight, otherwise its stored in-chapter progression. Annotations sharing a CFI (a highlight and
 * its emphasis siblings) are decided once and rewritten together, so they stay matched.
 * [chapterHtml] returns the annotation's chapter; [rewriteCfi] is `AnnotationStore.rewriteCfi`.
 */
suspend fun repairLegacyCfiPaths(
    annotations: List<Annotation>,
    chapterHtml: suspend (Annotation) -> String?,
    rewriteCfi: suspend (id: String, cfi: String) -> Annotation?,
): Int {
    var rewritten = 0
    val chapters = mutableMapOf<String, CfiChapterDocument?>()
    for ((cfi, group) in annotations.filter { it.cfi.startsWith("epubcfi(") }.groupBy { it.cfi }) {
        val representative = group.firstOrNull { it.type == AnnotationEntity.TYPE_HIGHLIGHT && it.textSnippet.isNotBlank() }
            ?: group.first()
        val html = chapterHtml(representative) ?: continue
        val chapter = chapters.getOrPut(html) { CfiChapterDocument(html) } ?: continue
        val standardCfi = standardFormOf(cfi, representative, html, chapter) ?: continue
        group.forEach { if (rewriteCfi(it.id, standardCfi) != null) rewritten++ }
    }
    return rewritten
}

private fun standardFormOf(cfi: String, annotation: Annotation, html: String, chapter: CfiChapterDocument): String? {
    val docPath = epubCfiOps().extractDocPath(cfi) ?: return null
    val prefix = cfi.substringBefore('!') + "!"
    val parts = docPath.split(',')
    val startPath = if (parts.size == 3) parts[0].trimEnd('/') + parts[1] else docPath
    val legacyStart = chapter.legacyCharAt(startPath) ?: return null
    val standardStart = chapter.standardCharAt(startPath)
    if (standardStart == legacyStart || !legacyReadingWins(annotation, html, chapter, legacyStart, standardStart)) return null
    val repaired = if (parts.size == 3) {
        val legacyEnd = chapter.legacyCharAt(parts[0].trimEnd('/') + parts[2]) ?: return null
        val start = chapter.docPathAtChar(legacyStart) ?: return null
        val end = chapter.docPathAtChar(legacyEnd) ?: return null
        assembleCfiRange(0, start, end).replaceFirst("epubcfi(/6/0!", prefix)
    } else {
        prefix + (chapter.docPathAtChar(legacyStart) ?: return null) + ")"
    }
    return repaired.takeIf { it != cfi }
}

private fun legacyReadingWins(
    annotation: Annotation,
    html: String,
    chapter: CfiChapterDocument,
    legacyStart: Long,
    standardStart: Long?,
): Boolean {
    if (annotation.type == AnnotationEntity.TYPE_HIGHLIGHT && annotation.textSnippet.isNotBlank()) {
        val text = readableBodyText(html)
        return quoteStartsAt(text, legacyStart, annotation.textSnippet) &&
            (standardStart == null || !quoteStartsAt(text, standardStart, annotation.textSnippet))
    }
    if (standardStart == null) return true
    val expected = (annotation.progression * chapter.readableChars).toLong()
    return kotlin.math.abs(legacyStart - expected) < kotlin.math.abs(standardStart - expected)
}

private fun quoteStartsAt(text: String, char: Long, quote: String): Boolean {
    val wanted = quote.filterNot(Char::isWhitespace).take(QUOTE_PROBE_CHARS)
    if (wanted.isEmpty() || char !in 0L until text.length) return false
    val found = StringBuilder()
    var i = char.toInt()
    while (i < text.length && found.length < wanted.length) {
        if (!text[i].isWhitespace()) found.append(text[i])
        i++
    }
    return found.toString() == wanted
}

private const val QUOTE_PROBE_CHARS = 24
