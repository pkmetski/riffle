package com.riffle.core.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CfiSpineMapTest {

    private val coverFirstOpf = listOf("OPS/cover.html", "OPS/title.html", "OPS/ch01.html", "OPS/ch02.html")
    private val coverFirstReadingOrder = listOf("OPS/title.html", "OPS/ch01.html", "OPS/ch02.html")
    private val coverFirst = CfiSpineMap(coverFirstReadingOrder, coverFirstOpf)

    private val middleOpf = listOf("ch01.html", "plate.html", "ch02.html", "ch03.html")
    private val middleReadingOrder = listOf("ch01.html", "ch02.html", "ch03.html")
    private val middle = CfiSpineMap(middleReadingOrder, middleOpf)

    @Test
    fun linearNoCoverShiftsEverySpineStepByOneItem() {
        assertEquals(4, coverFirst.spineStep(0))
        assertEquals(6, coverFirst.spineStep(1))
        assertEquals(8, coverFirst.spineStep(2))
    }

    @Test
    fun writeThenReadReturnsTheSameChapterWhenTheCoverIsLinearNo() {
        coverFirstReadingOrder.indices.forEach { index ->
            assertEquals(index, coverFirst.readingOrderIndex("epubcfi(/6/${coverFirst.spineStep(index)}!/4/2/1:0)"))
        }
    }

    @Test
    fun linearNoItemInTheMiddleOnlyShiftsTheChaptersAfterIt() {
        assertEquals(listOf(2, 6, 8), middleReadingOrder.indices.map(middle::spineStep))
        middleReadingOrder.indices.forEach { index ->
            assertEquals(index, middle.readingOrderIndex(middle.chapterCfi(index)))
        }
    }

    @Test
    fun spineWithoutLinearNoItemsKeepsTheReadingOrderNumbering() {
        val hrefs = listOf("a.html", "b.html", "c.html")
        val map = CfiSpineMap(hrefs, hrefs)

        assertEquals(listOf(2, 4, 6), hrefs.indices.map(map::spineStep))
        assertEquals("epubcfi(/6/4!/4/2)", map.chapterCfi(1))
        assertEquals(2, map.readingOrderIndex("epubcfi(/6/6!/4/10,/1:0,/1:5)"))
    }

    @Test
    fun withoutAnOpfSpineTheReadingOrderIsTheSpine() {
        val map = CfiSpineMap(coverFirstReadingOrder, opfSpineHrefs = null)

        assertEquals(2, map.spineStep(0))
        assertEquals(1, map.readingOrderIndex("epubcfi(/6/4!/4/2)"))
    }

    @Test
    fun cfiIntoALinearNoItemHasNoReadingOrderPosition() {
        assertNull(coverFirst.readingOrderIndex("epubcfi(/6/2!/4/2)"))
    }

    @Test
    fun hrefsMatchAcrossReadiumAndOpfSpellings() {
        assertEquals(6, coverFirst.spineStepForHref("/OPS/ch01.html"))
        assertNull(coverFirst.spineStepForHref("OPS/missing.html"))
    }

    @Test
    fun repairMovesAReadingOrderNumberedHighlightToItsChapter() {
        assertEquals(
            "epubcfi(/6/6!/4/56,/7:48,/16/1:0)",
            coverFirst.repairReadingOrderNumberedCfi("epubcfi(/6/4!/4/56,/7:48,/16/1:0)", chapterHref = "OPS/ch01.html"),
        )
    }

    @Test
    fun repairLeavesCorrectlyNumberedCfisAlone() {
        assertNull(coverFirst.repairReadingOrderNumberedCfi("epubcfi(/6/6!/4/56,/7:48,/16/1:0)", chapterHref = "OPS/ch01.html"))
    }

    @Test
    fun repairLeavesChaptersBeforeTheLinearNoItemAlone() {
        assertNull(middle.repairReadingOrderNumberedCfi("epubcfi(/6/2!/4/2/1:0)", chapterHref = "ch01.html"))
        assertEquals("epubcfi(/6/8!/4/2/1:0)", middle.repairReadingOrderNumberedCfi("epubcfi(/6/6!/4/2/1:0)", chapterHref = "ch03.html"))
    }

    @Test
    fun repairNeedsAnOpfSpineAndAKnownChapter() {
        assertNull(CfiSpineMap(coverFirstReadingOrder, null).repairReadingOrderNumberedCfi("epubcfi(/6/4!/4/2)", "OPS/ch01.html"))
        assertNull(coverFirst.repairReadingOrderNumberedCfi("epubcfi(/6/4!/4/2)", "OPS/elsewhere.html"))
        assertNull(coverFirst.repairReadingOrderNumberedCfi("{\"href\":\"OPS/ch01.html\"}", "OPS/ch01.html"))
    }

    @Test
    fun opfSpineIncludesLinearNoItemsResolvedAgainstTheOpfFolder() = kotlinx.coroutines.test.runTest {
        val entries = mapOf(
            "META-INF/container.xml" to """<?xml version="1.0"?><container><rootfiles><rootfile full-path="OPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""",
            "OPS/content.opf" to """
                <package xmlns="http://www.idpf.org/2007/opf">
                  <manifest>
                    <item id="cover" href="xhtml/cover.html" media-type="application/xhtml+xml"/>
                    <item id="ch1" href="xhtml/ch%2001.html" media-type="application/xhtml+xml"/>
                    <item href="../Text/notes.html" id="notes" media-type="application/xhtml+xml"/>
                  </manifest>
                  <spine toc="ncx">
                    <itemref idref="cover" linear="no"/>
                    <itemref idref="ch1"/>
                    <itemref idref="ghost"/>
                    <itemref idref='notes'/>
                  </spine>
                </package>
            """.trimIndent(),
        )

        assertEquals(
            listOf("OPS/xhtml/cover.html", "OPS/xhtml/ch 01.html", "", "Text/notes.html"),
            readOpfSpineHrefs { path -> entries[path] },
        )
    }

    @Test
    fun opfSpineIsNullWhenTheContainerIsMissing() = kotlinx.coroutines.test.runTest {
        assertNull(readOpfSpineHrefs { null })
    }
}
