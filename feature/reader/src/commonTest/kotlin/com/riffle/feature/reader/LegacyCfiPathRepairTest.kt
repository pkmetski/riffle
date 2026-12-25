package com.riffle.feature.reader

import com.riffle.core.database.AnnotationEntity
import com.riffle.core.models.Annotation
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class LegacyCfiPathRepairTest {

    // The h2 opens with a self-closed anchor: an HTML parse nests <em> inside it, the file doesn't.
    private val chapter = """
        <?xml version="1.0" encoding="utf-8"?>
        <html xmlns="http://www.w3.org/1999/xhtml">
        <head><title>t</title></head>
        <body>
        <p>First paragraph.</p>
        <h2><a id="page_10"/><em>Book Two</em></h2>
        <p><b>Bold</b>tail text</p>
        </body>
        </html>
    """.trimIndent()
    private val readableChars = "First paragraph.Book TwoBoldtail text".length.toDouble()

    // No dangling anchor: an HTML parse and an XHTML parse agree, so a legacy path here is often a
    // valid standard path too, pointing somewhere else.
    private val plainChapter = """
        <html xmlns="http://www.w3.org/1999/xhtml"><head><title>t</title></head>
        <body><p>First paragraph.</p><p><b>Bold</b>tail text</p></body></html>
    """.trimIndent()
    private val plainReadableChars = "First paragraph.Boldtail text".length.toDouble()

    private fun annotation(
        id: String,
        cfi: String,
        type: String = AnnotationEntity.TYPE_HIGHLIGHT,
        snippet: String = "",
        progression: Double = 0.0,
    ) = Annotation(
        id = id, sourceId = "s", itemId = "i", type = type, cfi = cfi,
        color = AnnotationEntity.COLOR_YELLOW, note = null, textSnippet = snippet,
        textBefore = "", textAfter = "", chapterHref = "ch02.xhtml", spineIndex = 0,
        progression = progression, bookmarkTitle = "", createdAt = 0L, updatedAt = 0L,
    )

    private suspend fun repair(annotations: List<Annotation>, html: String = chapter): Map<String, String> {
        val rewrites = mutableMapOf<String, String>()
        repairLegacyCfiPaths(annotations, chapterHtml = { html }) { id, cfi ->
            rewrites[id] = cfi
            annotations.first { it.id == id }.copy(cfi = cfi)
        }
        return rewrites
    }

    @Test
    fun legacyHighlightAndItsEmphasisMoveToTheStandardPathTogether() = runTest {
        val legacy = "epubcfi(/6/26!/4/4/2[page_10]/2,/1:0,/1:7)"

        val rewrites = repair(
            listOf(
                annotation("h", legacy, snippet = "Book Two", progression = 16 / readableChars),
                annotation("em", legacy, type = AnnotationEntity.TYPE_EMPHASIS),
            ),
        )

        assertEquals(mapOf("h" to "epubcfi(/6/26!/4/4/4,/1:0,/1:7)", "em" to "epubcfi(/6/26!/4/4/4,/1:0,/1:7)"), rewrites)
    }

    @Test
    fun standardHighlightIsLeftAlone() = runTest {
        val rewrites = repair(listOf(annotation("h", "epubcfi(/6/26!/4/4/4,/1:0,/1:7)", snippet = "Book Two")))

        assertEquals(emptyMap(), rewrites)
    }

    @Test
    fun legacyPathThatIsAlsoAValidStandardPathIsDecidedByTheQuote() = runTest {
        val rewrites = repair(
            listOf(
                annotation("legacy-tail", "epubcfi(/6/26!/4/4,/1:0,/1:3)", snippet = "tail"),
                annotation("standard-bold", "epubcfi(/6/26!/4/4/2,/1:0,/1:3)", snippet = "Bold"),
            ),
            html = plainChapter,
        )

        assertEquals(mapOf("legacy-tail" to "epubcfi(/6/26!/4/4,/3:0,/3:3)"), rewrites)
    }

    @Test
    fun bookmarkWithoutAQuoteIsDecidedByItsStoredPosition() = runTest {
        val tailStart = "First paragraph.Bold".length

        val rewrites = repair(
            listOf(annotation("bm", "epubcfi(/6/26!/4/4/1:0)", type = AnnotationEntity.TYPE_BOOKMARK, progression = tailStart / plainReadableChars)),
            html = plainChapter,
        )

        assertEquals(mapOf("bm" to "epubcfi(/6/26!/4/4/3:0)"), rewrites)
    }

    @Test
    fun nonCfiAnnotationsAreIgnored() = runTest {
        val rewrites = repair(listOf(annotation("ios-bookmark", """{"href":"ch02.xhtml"}""", type = AnnotationEntity.TYPE_BOOKMARK)))

        assertEquals(emptyMap(), rewrites)
    }
}
