package com.riffle.feature.reader

import com.riffle.core.database.AnnotationEntity
import com.riffle.core.domain.CfiSpineMap
import com.riffle.core.models.Annotation
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class SpineStepRepairTest {

    private val spineMap = CfiSpineMap(
        readingOrderHrefs = listOf("OPS/title.html", "OPS/ch01.html", "OPS/ch02.html"),
        opfSpineHrefs = listOf("OPS/cover.html", "OPS/title.html", "OPS/ch01.html", "OPS/ch02.html"),
    )

    private fun annotation(id: String, cfi: String, chapterHref: String, type: String = AnnotationEntity.TYPE_HIGHLIGHT) = Annotation(
        id = id,
        sourceId = "s",
        itemId = "i",
        type = type,
        cfi = cfi,
        color = AnnotationEntity.COLOR_YELLOW,
        note = null,
        textSnippet = "",
        textBefore = "",
        textAfter = "",
        chapterHref = chapterHref,
        spineIndex = 0,
        progression = 0.0,
        bookmarkTitle = "",
        createdAt = 0L,
        updatedAt = 0L,
    )

    @Test
    fun rewritesOnlyTheAnnotationsNumberedByReadingOrder() = runTest {
        val rewrites = mutableMapOf<String, String>()
        val annotations = listOf(
            annotation("legacy-highlight", "epubcfi(/6/4!/4/56,/7:48,/16/1:0)", "OPS/ch01.html"),
            annotation("legacy-emphasis", "epubcfi(/6/4!/4/56,/7:48,/16/1:0)", "OPS/ch01.html", AnnotationEntity.TYPE_EMPHASIS),
            annotation("legacy-bookmark", "epubcfi(/6/6!/4/2)", "OPS/ch02.html", AnnotationEntity.TYPE_BOOKMARK),
            annotation("already-correct", "epubcfi(/6/6!/4/10,/1:0,/1:4)", "OPS/ch01.html"),
            annotation("locator-json", """{"href":"OPS/ch01.html"}""", "OPS/ch01.html", AnnotationEntity.TYPE_BOOKMARK),
        )

        val count = repairReadingOrderNumberedCfis(annotations, spineMap) { id, cfi ->
            rewrites[id] = cfi
            annotations.first { it.id == id }.copy(cfi = cfi)
        }

        assertEquals(3, count)
        assertEquals(
            mapOf(
                "legacy-highlight" to "epubcfi(/6/6!/4/56,/7:48,/16/1:0)",
                "legacy-emphasis" to "epubcfi(/6/6!/4/56,/7:48,/16/1:0)",
                "legacy-bookmark" to "epubcfi(/6/8!/4/2)",
            ),
            rewrites,
        )
    }

    @Test
    fun aRepairedBookHasNothingLeftToRewrite() = runTest {
        val repaired = listOf(annotation("h", "epubcfi(/6/6!/4/56,/7:48,/16/1:0)", "OPS/ch01.html"))

        val count = repairReadingOrderNumberedCfis(repaired, spineMap) { _, _ -> error("nothing to rewrite") }

        assertEquals(0, count)
    }
}
