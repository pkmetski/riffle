package com.riffle.core.catalog.kavita

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KavitaCfiXPathConverterTest {

    // A Kavita `book-page` fragment: a single wrapping <div class="calibre"> (= Kavita's //body),
    // leading <style> nodes (which must not shift <p>/<div> sibling indices), ids on some elements.
    private val page =
        """
        <div class=" calibre">
            <style>@page{margin:0}</style>
            <p>The widest field of all is the mind of a single reader.</p>
            <div id="sec">
                <p id="para2">Beta paragraph lives inside a section here.</p>
                <p>Gamma paragraph is the last one in the section.</p>
            </div>
        </div>
        """.trimIndent()

    @Test
    fun outboundLocatesTextAndBuildsStructuralXPath() {
        val anchor = KavitaCfiXPathConverter.riffleSelectionToKavitaXPaths(
            pageHtml = page,
            selectedText = "widest field",
            textBefore = "The ",
            textAfter = " of all",
        )
        assertNotNull(anchor)
        // The <style> sibling must not count toward the <p> index: first <p> under //body is p[1].
        assertEquals("//body/p[1]", anchor.startXPath)
        assertEquals("//body/p[1]", anchor.endXPath)
        assertEquals("widest field".length, anchor.highlightCount)
    }

    @Test
    fun outboundPrefersIdAnchoredXPathWhenElementHasId() {
        val anchor = KavitaCfiXPathConverter.riffleSelectionToKavitaXPaths(
            pageHtml = page,
            selectedText = "Beta paragraph",
            textBefore = "",
            textAfter = " lives",
        )
        assertNotNull(anchor)
        assertEquals("id(\"para2\")", anchor.startXPath)
        assertEquals("id(\"para2\")", anchor.endXPath)
    }

    @Test
    fun outboundRangeSpansTwoElements() {
        val anchor = KavitaCfiXPathConverter.riffleSelectionToKavitaXPaths(
            pageHtml = page,
            selectedText = "lives inside a section here.\nGamma paragraph",
            textBefore = "Beta paragraph ",
            textAfter = " is the last",
        )
        assertNotNull(anchor)
        assertEquals("id(\"para2\")", anchor.startXPath)
        // End lands in the sibling <p> (no id) under #sec: //body/div[1]/p[2].
        assertEquals("//body/div[1]/p[2]", anchor.endXPath)
    }

    @Test
    fun outboundReturnsNullWhenTextAbsent() {
        assertNull(
            KavitaCfiXPathConverter.riffleSelectionToKavitaXPaths(
                pageHtml = page,
                selectedText = "this text does not appear anywhere",
                textBefore = "",
                textAfter = "",
            ),
        )
    }

    @Test
    fun inboundResolvesIdXPathToTextAnchorWithContext() {
        val anchor = KavitaCfiXPathConverter.kavitaAnnotationToRiffleAnchor(
            pageHtml = page,
            startXPath = "id(\"para2\")",
            endXPath = "id(\"para2\")",
            selectedText = "Beta paragraph",
        )
        assertNotNull(anchor)
        assertEquals("Beta paragraph", anchor.textSnippet)
        assertTrue(anchor.textAfter.startsWith(" lives"), "textAfter=${anchor.textAfter}")
        assertTrue(anchor.withinPageProgression in 0.0..1.0)
    }

    @Test
    fun inboundStructuralXPathRoundTripsFromOutbound() {
        val out = KavitaCfiXPathConverter.riffleSelectionToKavitaXPaths(
            pageHtml = page,
            selectedText = "Gamma paragraph",
            textBefore = "here. ",
            textAfter = " is the last",
        )
        assertNotNull(out)
        val back = KavitaCfiXPathConverter.kavitaAnnotationToRiffleAnchor(
            pageHtml = page,
            startXPath = out.startXPath,
            endXPath = out.endXPath,
            selectedText = "Gamma paragraph",
        )
        assertNotNull(back)
        assertEquals("Gamma paragraph", back.textSnippet)
    }

    @Test
    fun inboundFallsBackToElementTextWhenSnippetBlank() {
        val anchor = KavitaCfiXPathConverter.kavitaAnnotationToRiffleAnchor(
            pageHtml = page,
            startXPath = "id(\"para2\")",
            endXPath = "id(\"para2\")",
            selectedText = "",
        )
        assertNotNull(anchor)
        assertTrue(anchor.textSnippet.contains("Beta paragraph"), "snippet=${anchor.textSnippet}")
    }

    @Test
    fun inboundReturnsNullWhenXPathUnresolvable() {
        assertNull(
            KavitaCfiXPathConverter.kavitaAnnotationToRiffleAnchor(
                pageHtml = page,
                startXPath = "id(\"missing\")",
                endXPath = "id(\"missing\")",
                selectedText = "",
            ),
        )
    }
}
