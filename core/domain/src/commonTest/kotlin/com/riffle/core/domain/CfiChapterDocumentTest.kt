package com.riffle.core.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CfiChapterDocumentTest {

    // Trimmed from the footnotes chapter of Project Gutenberg ebook #45109 (public domain). Every
    // note opens with a self-closed `<a id="fnN"/>`, then a link, then the note's text: as XHTML
    // that text is the slot after the 2nd element child (/5); an HTML parse closes the first anchor
    // when the second opens and numbers the text /1.
    private val footnotes = """
        <?xml version='1.0' encoding='utf-8'?>
        <html xmlns="http://www.w3.org/1999/xhtml" lang="en">
        <head><meta charset="utf-8"/><title>Footnotes</title></head>
        <body><div class="chapter" id="pgepubid00060">
        <h2>Footnotes</h2>
        <p class="footnote">
        <a id="fn1"/> <a href="ch5.xhtml#fnref1" class="pginternal">[1]</a>
        Happiness, the effect of virtue, is the mark which God has set up for us to aim
        at.
        </p>
        <p class="footnote">
        <a id="fn2"/> <a href="ch5.xhtml#fnref2" class="pginternal">[2]</a>
        Chapter XV of the third book of the <i>Discourses</i>, which, with the
        exception of some very trifling differences, is the same.
        </p>
        </div></body>
        </html>
    """.trimIndent()

    private val headingStart = 0L
    private val note1LinkStart = "Footnotes".length.toLong()
    private val note1TextStart = note1LinkStart + "[1]".length
    private val note1Text = "\nHappiness, the effect of virtue, is the mark which God has set up for us to aim\nat.\n"
    private val note2LinkStart = note1TextStart + note1Text.length
    private val note2TextStart = note2LinkStart + "[2]".length
    private val note2Lead = "\nChapter XV of the third book of the "
    private val afterItalicStart = note2TextStart + note2Lead.length + "Discourses".length

    @Test
    fun selfClosedAnchorsAreEmptyAndTextStepsNumberSlots() {
        val document = CfiChapterDocument(footnotes)

        assertEquals(note1TextStart + 1, document.standardCharAt("/4/2/4/5:1"))
        assertEquals(afterItalicStart, document.standardCharAt("/4/2/6/7:0"))
    }

    @Test
    fun writingAPositionGivesTheStandardPathBack() {
        val document = CfiChapterDocument(footnotes)

        assertEquals("/4/2[pgepubid00060]/2/1:0", document.docPathAtChar(headingStart))
        assertEquals("/4/2[pgepubid00060]/4/5:1", document.docPathAtChar(note1TextStart + 1))
        assertEquals("/4/2[pgepubid00060]/6/7:0", document.docPathAtChar(afterItalicStart))
    }

    @Test
    fun everyReadableCharacterRoundTrips() {
        val document = CfiChapterDocument(footnotes)

        (0 until document.readableChars).forEach { char ->
            assertEquals(char, document.standardCharAt(document.docPathAtChar(char)!!), "char $char")
        }
    }

    @Test
    fun whitespaceBeforeTheTextCountsInTheSlotOffset() {
        val document = CfiChapterDocument(footnotes)

        assertEquals(note1TextStart, document.standardCharAt("/4/2/4/5:0"))
        assertEquals("/4/2[pgepubid00060]/4/5:0", document.docPathAtChar(note1TextStart))
    }

    @Test
    fun expectedPositionChoosesBetweenTwoValidReadings() {
        val document = CfiChapterDocument(footnotes)

        assertEquals(note1LinkStart, document.standardCharAt("/4/2/4/1:0"))
        assertEquals(note1TextStart, document.legacyCharAt("/4/2/4/1:0"))
        assertEquals(note1TextStart, document.charAt("/4/2/4/1:0", expectedChar = note1TextStart))
        assertEquals(note1LinkStart, document.charAt("/4/2/4/1:0"))
    }

    @Test
    fun legacyRifflePathsStillResolve() {
        val document = CfiChapterDocument(headingWithSelfClosedAnchor)

        assertNull(document.standardCharAt("/4/4/2[part_2]/2/1:0"))
        assertEquals("Opening.".length.toLong(), document.charAt("/4/4/2[part_2]/2/1:0"))
    }

    @Test
    fun unresolvablePathOpensAtTheDeepestElementThatExists() {
        val document = CfiChapterDocument(footnotes)

        assertNull(document.charAt("/4/2/6/2/99/1:0"))
        assertEquals(note2LinkStart, document.charAtOrNearest("/4/2/6/99/1:0"))
        assertEquals(0L, document.charAtOrNearest("/99/1:0"))
    }

    @Test
    fun idAssertionCorrectsAStaleIndex() {
        val document = CfiChapterDocument(footnotes)

        assertEquals(note2LinkStart, document.standardCharAt("/4/2/8[fn2]"))
    }

    @Test
    fun plainHtmlChaptersUseTheSameNumbering() {
        val document = CfiChapterDocument("<html><body><p><b>Note</b> text here</p></body></html>")

        assertEquals("/4/2/3:1", document.docPathAtChar("Note".length + 1L))
    }

    @Test
    fun scriptAndStyleTextIsNotReadable() {
        val document = CfiChapterDocument(xhtml("<style>p{}</style><p>Text</p>"))

        assertEquals(4L, document.readableChars)
        assertEquals("/4/4/1:0", document.docPathAtChar(0))
    }

    // An HTML parse nests <em> inside the self-closed anchor; the file has it as a sibling.
    private val headingWithSelfClosedAnchor = xhtml("<p>Opening.</p><h2><a id=\"part_2\"/><em>Part Two</em></h2>")

    private fun xhtml(body: String) =
        """<html xmlns="http://www.w3.org/1999/xhtml"><head><title>t</title></head><body>$body</body></html>"""
}
