package com.riffle.core.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Shared coverage for the ID-anchoring helpers lifted to `commonMain`
 * ([extractCfiElementIds], [hasElementWithId], [extractAnchorFromCfi]) — runs on both the JVM and
 * `iosSimulatorArm64Test` tiers against the ksoup-backed implementation. The DOM-walking jsoup path
 * stays in jvmTest's `EpubCfiTranslatorTest`; the ksoup DOM path is covered by
 * `KsoupEpubCfiTranslatorTest`.
 */
class EpubCfiAnchorTest {

    @Test
    fun `extractCfiElementIds returns deepest-first for multi-ID path`() {
        val ids = extractCfiElementIds("/4[body]/10[para5]/2/1:0")
        assertEquals(listOf("para5", "body"), ids)
    }

    @Test
    fun `extractCfiElementIds returns empty for path with no assertions`() {
        assertTrue(extractCfiElementIds("/4/10/2/1:0").isEmpty())
    }

    @Test
    fun `extractCfiElementIds skips odd steps`() {
        val ids = extractCfiElementIds("/4[body]/2/1:0")
        assertEquals(listOf("body"), ids)
    }

    @Test
    fun `extractCfiElementIds handles single ID`() {
        assertEquals(listOf("s1"), extractCfiElementIds("/4/12[s1]/1:0"))
    }

    @Test
    fun `extractCfiElementIds ignores empty assertions`() {
        assertTrue(extractCfiElementIds("/4[]/2/1:0").isEmpty())
    }

    @Test
    fun `extractCfiElementIds with ID on last element step before text offset`() {
        assertEquals(listOf("p2"), extractCfiElementIds("/4/4[p2]/1:7"))
    }

    @Test
    fun `hasElementWithId returns true when id exists`() {
        val html = "<html><body><p id=\"target\">Hello</p></body></html>"
        assertTrue(hasElementWithId(html, "target"))
    }

    @Test
    fun `hasElementWithId returns false when id absent`() {
        val html = "<html><body><p>Hello</p></body></html>"
        assertFalse(hasElementWithId(html, "target"))
    }

    @Test
    fun `hasElementWithId returns false for empty html`() {
        assertFalse(hasElementWithId("<html><body></body></html>", "anything"))
    }

    @Test
    fun `hasElementWithId finds deeply nested element`() {
        val html = "<html><body><div><section><p id=\"deep\">Text</p></section></div></body></html>"
        assertTrue(hasElementWithId(html, "deep"))
        assertFalse(hasElementWithId(html, "shallow"))
    }

    @Test
    fun `extractAnchorFromCfi returns innermost element id present in html`() {
        val html = "<html><body><div id=\"outer\"><p id=\"inner\">Hello</p></div></body></html>"
        val cfi = "epubcfi(/6/4!/4/2[outer]/2[inner]/1:5)"
        assertEquals("inner", extractAnchorFromCfi(cfi, html))
    }

    @Test
    fun `extractAnchorFromCfi falls back to next id when innermost is absent`() {
        val html = "<html><body><div id=\"outer\"><p>Hello</p></div></body></html>"
        val cfi = "epubcfi(/6/4!/4/2[outer]/2[missing]/1:5)"
        assertEquals("outer", extractAnchorFromCfi(cfi, html))
    }

    @Test
    fun `extractAnchorFromCfi returns null when no element ids in cfi`() {
        val html = "<html><body><p>Hello</p></body></html>"
        assertNull(extractAnchorFromCfi("epubcfi(/6/4!/4/2/1:5)", html))
    }

    @Test
    fun `extractAnchorFromCfi returns null when no ids match html`() {
        val html = "<html><body><p>Hello</p></body></html>"
        assertNull(extractAnchorFromCfi("epubcfi(/6/4!/4/2[gone]/1:5)", html))
    }

    @Test
    fun `extractAnchorFromCfi works with range cfi extracting id from base path`() {
        val html = "<html><body><p id=\"p1\">Hello world</p></body></html>"
        val cfi = "epubcfi(/6/4!/4/2[p1]/1,/1:0,/1:5)"
        assertEquals("p1", extractAnchorFromCfi(cfi, html))
    }

    @Test
    fun `extractAnchorFromCfi anchors on range start paragraph when range spans two siblings`() {
        val html = "<html><body><div id=\"chap\"><p id=\"p-14\">Some text.</p><p id=\"p-15\">More text.</p></div></body></html>"
        val cfi = "epubcfi(/6/4!/4/2[chap],/2[p-14]/1:418,/4[p-15]/1:1)"
        assertEquals("p-14", extractAnchorFromCfi(cfi, html))
    }

    @Test
    fun `extractAnchorFromCfi falls back within range start half when start paragraph id is missing`() {
        val html = "<html><body><div id=\"chap\"><p>Some text.</p><p id=\"p-15\">More text.</p></div></body></html>"
        val cfi = "epubcfi(/6/4!/4/2[chap],/2[p-14]/1:418,/4[p-15]/1:1)"
        assertEquals("chap", extractAnchorFromCfi(cfi, html))
    }
}
