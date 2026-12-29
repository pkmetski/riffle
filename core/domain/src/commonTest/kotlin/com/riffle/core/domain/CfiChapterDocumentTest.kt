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
    fun footnotesMatchTheCfisEpubJsWritesAndReads() {
        assertMatchesEpubJs(footnotes, footnotesEpubJsVectors)
    }

    @Test
    fun selfClosedAnchorHeadingMatchesTheCfisEpubJsWritesAndReads() {
        assertMatchesEpubJs(headingWithSelfClosedAnchor, headingEpubJsVectors)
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

    private fun assertMatchesEpubJs(chapter: String, vectors: List<Pair<Long, String>>) {
        val document = CfiChapterDocument(chapter)
        vectors.forEach { (char, path) ->
            assertEquals(path, document.docPathAtChar(char), "write char $char")
            assertEquals(char, document.standardCharAt(path), "read $path")
        }
    }

    // Written by epub.js 0.3.93 (Audiobookshelf's CFI code) for the first, middle and last char of each slot.
    private val footnotesEpubJsVectors = listOf(
        0L to "/4/2[pgepubid00060]/2/1:0",
        4L to "/4/2[pgepubid00060]/2/1:4",
        8L to "/4/2[pgepubid00060]/2/1:8",
        9L to "/4/2[pgepubid00060]/4/4/1:0",
        10L to "/4/2[pgepubid00060]/4/4/1:1",
        11L to "/4/2[pgepubid00060]/4/4/1:2",
        12L to "/4/2[pgepubid00060]/4/5:0",
        54L to "/4/2[pgepubid00060]/4/5:42",
        96L to "/4/2[pgepubid00060]/4/5:84",
        97L to "/4/2[pgepubid00060]/6/4/1:0",
        98L to "/4/2[pgepubid00060]/6/4/1:1",
        99L to "/4/2[pgepubid00060]/6/4/1:2",
        100L to "/4/2[pgepubid00060]/6/5:0",
        118L to "/4/2[pgepubid00060]/6/5:18",
        136L to "/4/2[pgepubid00060]/6/5:36",
        137L to "/4/2[pgepubid00060]/6/6/1:0",
        142L to "/4/2[pgepubid00060]/6/6/1:5",
        146L to "/4/2[pgepubid00060]/6/6/1:9",
        147L to "/4/2[pgepubid00060]/6/7:0",
        185L to "/4/2[pgepubid00060]/6/7:38",
        222L to "/4/2[pgepubid00060]/6/7:75",
    )

    private val headingEpubJsVectors = listOf(
        0L to "/4/2/1:0",
        4L to "/4/2/1:4",
        7L to "/4/2/1:7",
        8L to "/4/4/4/1:0",
        12L to "/4/4/4/1:4",
        15L to "/4/4/4/1:7",
    )

    private fun xhtml(body: String) =
        """<html xmlns="http://www.w3.org/1999/xhtml"><head><title>t</title></head><body>$body</body></html>"""
}
