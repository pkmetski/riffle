package com.riffle.core.catalog.kavita

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KavitaCfiXPathConverterTest {

    private val htmlWithIds =
        """
        <html><body>
            <p id="p1">First paragraph of text.</p>
            <div id="sec">
                <p id="p2">Second paragraph lives here.</p>
                <p id="p3">Third paragraph is last.</p>
            </div>
        </body></html>
        """.trimIndent()

    private val htmlNoIds =
        """
        <html><body>
            <p>Alpha paragraph.</p>
            <p>Beta paragraph.</p>
            <p>Gamma paragraph.</p>
        </body></html>
        """.trimIndent()

    @Test
    fun cfiWithIdAssertionProducesIdAnchoredXPath() {
        // doc-path body(/2) > div(/4)[sec] > p(/2)[p2] > text(/1):5
        val xpath = KavitaCfiXPathConverter.cfiDocPathToXPath("/2/4[sec]/2[p2]/1:5", htmlWithIds)
        assertEquals("//*[@id='p2']", xpath)
    }

    @Test
    fun idAnchoredXPathResolvesBackToElementCfi() {
        val cfi = KavitaCfiXPathConverter.xPathToCfiDocPath("//*[@id='p2']", htmlWithIds)
        assertNotNull(cfi)
        // Resolving the produced CFI's XPath must land on the same element — element-anchored round trip.
        val backXPath = KavitaCfiXPathConverter.cfiDocPathToXPath(cfi, htmlWithIds)
        assertEquals("//*[@id='p2']", backXPath)
    }

    @Test
    fun structuralFallbackWhenNoIds() {
        // Start from a resolvable structural XPath (the second paragraph) and assert an
        // element-anchored round trip XPath → CFI → XPath. This exercises the structural walk
        // (no ids present) and the auto-inserted <head> shifting <body>'s step index.
        val startXPath = "/html[1]/body[1]/p[2]"
        val cfi = KavitaCfiXPathConverter.xPathToCfiDocPath(startXPath, htmlNoIds)
        assertNotNull(cfi)
        assertTrue(cfi.startsWith("/"), "CFI doc-path should be absolute: $cfi")
        assertEquals(startXPath, KavitaCfiXPathConverter.cfiDocPathToXPath(cfi, htmlNoIds))
    }

    @Test
    fun rangeCfiProducesStartAndEndXPaths() {
        // epubcfi(/6/4!/2/4[sec],/2[p2]/1:0,/4[p3]/1:4) — start p2, end p3
        val pair = KavitaCfiXPathConverter.cfiRangeToXPaths(
            "epubcfi(/6/4!/2/4[sec],/2[p2]/1:0,/4[p3]/1:4)",
            htmlWithIds,
        )
        assertNotNull(pair)
        assertEquals("//*[@id='p2']", pair.first)
        assertEquals("//*[@id='p3']", pair.second)
    }

    @Test
    fun nonRangeCfiYieldsSameStartAndEnd() {
        val pair = KavitaCfiXPathConverter.cfiRangeToXPaths("epubcfi(/6/4!/2/2[p1]/1:0)", htmlWithIds)
        assertNotNull(pair)
        assertEquals(pair.first, pair.second)
        assertEquals("//*[@id='p1']", pair.first)
    }

    @Test
    fun unparseableInputReturnsNull() {
        assertNull(KavitaCfiXPathConverter.cfiDocPathToXPath("not-a-cfi", htmlWithIds))
        assertNull(KavitaCfiXPathConverter.xPathToCfiDocPath("//*[@id='missing']", htmlWithIds))
        assertNull(KavitaCfiXPathConverter.cfiRangeToXPaths("epubcfi(/6/4!/99/99/1:0)", htmlWithIds))
    }
}
