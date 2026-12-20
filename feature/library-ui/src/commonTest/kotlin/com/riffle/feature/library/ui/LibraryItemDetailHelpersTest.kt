package com.riffle.feature.library.ui

import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import com.riffle.core.domain.AudiobookChapter
import com.riffle.core.models.TocEntry
import com.riffle.feature.library.ChaptersState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LibraryItemDetailHelpersTest {

    // useTwoPaneDetailLayout ------------------------------------------------------

    @Test
    fun twoPaneRequiresBothWidthAndHeight() {
        assertTrue(useTwoPaneDetailLayout(widthDp = 1000f, heightDp = 800f))
        assertTrue(useTwoPaneDetailLayout(widthDp = 800f, heightDp = 1200f))
    }

    @Test
    fun landscapePhoneUsesPhoneLayout() {
        assertFalse(useTwoPaneDetailLayout(widthDp = 900f, heightDp = 400f))
    }

    @Test
    fun phonePortraitUsesPhoneLayout() {
        assertFalse(useTwoPaneDetailLayout(widthDp = 400f, heightDp = 850f))
    }

    @Test
    fun twoPaneBoundaryExactlyMeetsBreakpoints() {
        assertTrue(
            useTwoPaneDetailLayout(
                widthDp = EXPANDED_WIDTH_BREAKPOINT_DP.toFloat(),
                heightDp = EXPANDED_HEIGHT_BREAKPOINT_DP.toFloat(),
            ),
        )
        assertFalse(
            useTwoPaneDetailLayout(
                widthDp = EXPANDED_WIDTH_BREAKPOINT_DP.toFloat(),
                heightDp = EXPANDED_HEIGHT_BREAKPOINT_DP - 1f,
            ),
        )
        assertFalse(
            useTwoPaneDetailLayout(
                widthDp = EXPANDED_WIDTH_BREAKPOINT_DP - 1f,
                heightDp = EXPANDED_HEIGHT_BREAKPOINT_DP.toFloat(),
            ),
        )
    }

    // coverDimensions -------------------------------------------------------------

    @Test
    fun coverDimensionsBookIsPortraitWhenUnconstrained() {
        assertEquals(CoverDimensions(360f, 540f), coverDimensions(availableWidthDp = 360f, isAudiobook = false))
    }

    @Test
    fun coverDimensionsAudiobookIsSquareWhenUnconstrained() {
        assertEquals(CoverDimensions(360f, 360f), coverDimensions(availableWidthDp = 360f, isAudiobook = true))
    }

    @Test
    fun coverDimensionsBookClampsHeightAndShrinksWidth() {
        assertEquals(
            CoverDimensions(200f, 300f),
            coverDimensions(availableWidthDp = 360f, isAudiobook = false, maxHeightDp = 300f),
        )
    }

    @Test
    fun coverDimensionsAudiobookClampsToSquare() {
        assertEquals(
            CoverDimensions(200f, 200f),
            coverDimensions(availableWidthDp = 360f, isAudiobook = true, maxHeightDp = 200f),
        )
    }

    @Test
    fun coverDimensionsIgnoresCapAboveNaturalHeight() {
        assertEquals(
            CoverDimensions(360f, 540f),
            coverDimensions(availableWidthDp = 360f, isAudiobook = false, maxHeightDp = 600f),
        )
    }

    @Test
    fun coverDimensionsUsesCoverRatioWhenProvidedSoWideCoversAreNotCropped() {
        assertEquals(
            CoverDimensions(360f, 180f),
            coverDimensions(availableWidthDp = 360f, isAudiobook = false, coverHeightToWidthRatio = 0.5f),
        )
    }

    @Test
    fun coverDimensionsFallsBackToPortraitWhenCoverRatioNull() {
        assertEquals(
            CoverDimensions(360f, 540f),
            coverDimensions(availableWidthDp = 360f, isAudiobook = false, coverHeightToWidthRatio = null),
        )
    }

    @Test
    fun coverDimensionsIgnoresNonPositiveCoverRatio() {
        assertEquals(
            CoverDimensions(360f, 540f),
            coverDimensions(availableWidthDp = 360f, isAudiobook = false, coverHeightToWidthRatio = 0f),
        )
    }

    @Test
    fun coverDimensionsClampsHeightUsingCoverRatio() {
        assertEquals(
            CoverDimensions(150f, 300f),
            coverDimensions(
                availableWidthDp = 360f,
                isAudiobook = false,
                maxHeightDp = 300f,
                coverHeightToWidthRatio = 2f,
            ),
        )
    }

    @Test
    fun coverDimensionsCapsTallCoverToPortraitHeightSoCtaStaysVisible() {
        assertEquals(
            CoverDimensions(270f, 540f),
            coverDimensions(availableWidthDp = 360f, isAudiobook = false, coverHeightToWidthRatio = 2f),
        )
    }

    @Test
    fun coverDimensionsKeepsAudiobookSquareEvenWithCoverRatio() {
        assertEquals(
            CoverDimensions(360f, 360f),
            coverDimensions(availableWidthDp = 360f, isAudiobook = true, coverHeightToWidthRatio = 0.5f),
        )
    }

    // formatCompactDuration -------------------------------------------------------

    @Test
    fun formatCompactDurationHoursAndMinutes() {
        assertEquals("1h 30m", formatCompactDuration(5400.0))
    }

    @Test
    fun formatCompactDurationHoursOnly() {
        assertEquals("2h", formatCompactDuration(7200.0))
    }

    @Test
    fun formatCompactDurationMinutesOnly() {
        assertEquals("45m", formatCompactDuration(2700.0))
    }

    @Test
    fun formatCompactDurationZero() {
        assertEquals("0m", formatCompactDuration(0.0))
    }

    @Test
    fun formatCompactDurationLessThanOneMinute() {
        assertEquals("0m", formatCompactDuration(59.0))
    }

    // ebookReadingTimeText --------------------------------------------------------

    @Test
    fun ebookReadingTimeTextNotStarted() {
        val result = ebookReadingTimeText(
            totalSec = 3600L,
            readingProgress = 0f,
            estimated = { "EST:$it" },
        )
        assertEquals("EST:1h", result)
    }

    @Test
    fun ebookReadingTimeTextInProgress() {
        val result = ebookReadingTimeText(
            totalSec = 3600L,
            readingProgress = 0.5f,
            estimatedTotal = { "TOTAL:$it" },
            estimatedTotalRemaining = { total, rem -> "TOTAL:$total REM:$rem" },
        )
        assertEquals("TOTAL:1h REM:30m", result)
    }

    @Test
    fun ebookReadingTimeTextFinished() {
        val result = ebookReadingTimeText(
            totalSec = 7200L,
            readingProgress = 1.0f,
            estimatedTotal = { "TOTAL:$it" },
        )
        assertEquals("TOTAL:2h", result)
    }

    @Test
    fun ebookReadingTimeTextNearlyFinishedTreatedAsFinished() {
        val result = ebookReadingTimeText(
            totalSec = 3600L,
            readingProgress = 0.99f,
            estimatedTotal = { "TOTAL:$it" },
        )
        assertEquals("TOTAL:1h", result)
    }

    // pageCountText ---------------------------------------------------------------

    @Test
    fun pageCountTextNotStarted() {
        val result = pageCountText(
            pages = 300,
            readingProgress = 0f,
            formatPages = { "$it pages" },
        )
        assertEquals("300 pages", result)
    }

    @Test
    fun pageCountTextInProgress() {
        val result = pageCountText(
            pages = 300,
            readingProgress = 0.5f,
            formatPages = { "$it pages" },
            formatPagesRead = { read, total -> "$read of $total read" },
        )
        assertEquals("150 of 300 read", result)
    }

    @Test
    fun pageCountTextEmptyForZeroPages() {
        val result = pageCountText(pages = 0, readingProgress = 0f)
        assertEquals("", result)
    }

    @Test
    fun pageCountTextClampsToAtLeastOnePage() {
        val result = pageCountText(
            pages = 100,
            readingProgress = 0.001f,
            formatPagesRead = { read, total -> "$read/$total" },
        )
        assertEquals("1/100", result)
    }

    // htmlBlurb -------------------------------------------------------------------

    @Test
    fun htmlBlurbRemovesTags() {
        assertEquals("Hello world", htmlBlurb("<b>Hello</b> <i>world</i>").text)
    }

    @Test
    fun htmlBlurbPreservesBoldSpan() {
        val result = htmlBlurb("<b>Hello</b>")
        assertEquals("Hello", result.text)
        val spans = result.spanStyles
        assertEquals(1, spans.size)
        assertEquals(FontWeight.Bold, spans[0].item.fontWeight)
    }

    @Test
    fun htmlBlurbPreservesItalicSpan() {
        val result = htmlBlurb("<i>Hello</i>")
        assertEquals("Hello", result.text)
        val spans = result.spanStyles
        assertEquals(1, spans.size)
        assertEquals(FontStyle.Italic, spans[0].item.fontStyle)
    }

    @Test
    fun htmlBlurbDecodesNamedEntities() {
        assertEquals("A & B <C> D", htmlBlurb("A &amp; B &lt;C&gt; D").text)
    }

    @Test
    fun htmlBlurbHandlesNumericEntities() {
        assertEquals("'quoted'", htmlBlurb("&#39;quoted&#39;").text)
    }

    @Test
    fun htmlBlurbCollapsesWhitespace() {
        assertEquals("Hello world", htmlBlurb("Hello   world").text.trim())
    }

    // Lone-surrogate handling (&#xD800; etc.) is Ksoup-implementation-defined; not tested.

    // topLevelTocCount ------------------------------------------------------------

    @Test
    fun topLevelTocCountCountsOnlyTopLevelEntries() {
        val toc = listOf(
            TocEntry(
                title = "Chapter 1",
                href = "c1",
                children = listOf(
                    TocEntry(title = "1.1", href = "c1-1"),
                    TocEntry(title = "1.2", href = "c1-2", children = listOf(TocEntry(title = "1.2.1", href = "c1-2-1"))),
                ),
            ),
            TocEntry(title = "Chapter 2", href = "c2", children = listOf(TocEntry(title = "2.1", href = "c2-1"))),
            TocEntry(title = "Chapter 3", href = "c3"),
        )

        assertEquals(3, topLevelTocCount(toc))
    }

    @Test
    fun topLevelTocCountIgnoresNestingDepth() {
        val flat = listOf(TocEntry("A", "a"), TocEntry("B", "b"))
        val nested = listOf(
            TocEntry("A", "a", children = List(50) { TocEntry("A$it", "a$it") }),
            TocEntry("B", "b", children = List(50) { TocEntry("B$it", "b$it") }),
        )

        assertEquals(topLevelTocCount(flat), topLevelTocCount(nested))
    }

    @Test
    fun topLevelTocCountEmptyIsZero() {
        assertEquals(0, topLevelTocCount(emptyList()))
    }

    @Test
    fun topLevelTocCountUnwrapsBlankTitleWrapper() {
        val wrapped = listOf(
            TocEntry(
                title = "",
                href = "nav",
                children = listOf(
                    TocEntry("Chapter 1", "c1", children = listOf(TocEntry("1.1", "c1-1"))),
                    TocEntry("Chapter 2", "c2"),
                    TocEntry("Chapter 3", "c3"),
                ),
            ),
        )

        assertEquals(3, topLevelTocCount(wrapped))
    }

    @Test
    fun topLevelTocCountTitledContainerCountsAsOne() {
        val named = listOf(
            TocEntry("Part I", "p1", children = listOf(TocEntry("Chapter 1", "c1"), TocEntry("Chapter 2", "c2"))),
        )

        assertEquals(1, topLevelTocCount(named))
    }

    // multiChapterListOrNull ------------------------------------------------------

    private fun chapter(index: Int) =
        AudiobookChapter(index = index, startSec = index * 60.0, endSec = (index + 1) * 60.0, title = "Ch $index")

    @Test
    fun multiChapterListIsNullWhileLoading() {
        assertNull(multiChapterListOrNull(ChaptersState.Loading))
    }

    @Test
    fun multiChapterListIsNullForNoChapters() {
        assertNull(multiChapterListOrNull(ChaptersState.Ready(emptyList())))
    }

    @Test
    fun multiChapterListIsNullForASingleChapter() {
        assertNull(multiChapterListOrNull(ChaptersState.Ready(listOf(chapter(0)))))
    }

    @Test
    fun multiChapterListReturnsChaptersForTwoOrMore() {
        val chapters = listOf(chapter(0), chapter(1))
        assertEquals(chapters, multiChapterListOrNull(ChaptersState.Ready(chapters)))
    }
}
