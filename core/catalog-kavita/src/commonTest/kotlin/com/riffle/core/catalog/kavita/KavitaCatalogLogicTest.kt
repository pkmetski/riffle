package com.riffle.core.catalog.kavita

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KavitaCatalogLogicTest {

    // region pageProgressFor — opening an unread book must not mark it in-progress (#7)

    @Test
    fun unreadChapterReportsNoProgress() {
        // Kavita get-progress returns pageNum 0 for a never-opened chapter; a known page count must
        // NOT inflate that to 1/totalPages (the bug that marked a book in-progress on detail open).
        assertNull(KavitaCatalog.pageProgressFor(pageNum = 0, totalPages = 102))
    }

    @Test
    fun unreadChapterWithoutPageCountReportsNoProgress() {
        assertNull(KavitaCatalog.pageProgressFor(pageNum = 0, totalPages = null))
    }

    @Test
    fun midwayChapterReportsFractionalProgress() {
        val p = KavitaCatalog.pageProgressFor(pageNum = 49, totalPages = 102)!!
        assertEquals(50f / 102f, p.fraction)
        assertTrue(!p.isFinished)
    }

    @Test
    fun lastPageReportsFinished() {
        val p = KavitaCatalog.pageProgressFor(pageNum = 101, totalPages = 102)!!
        assertEquals(1f, p.fraction)
        assertTrue(p.isFinished)
    }

    @Test
    fun singlePageFinishedBookIsNotDroppedAsUnread() {
        // A 1-page book marked finished pushes pageNum 0 (totalPages - 1); that genuine finish must
        // survive even though pageNum is 0.
        val p = KavitaCatalog.pageProgressFor(pageNum = 0, totalPages = 1)!!
        assertEquals(1f, p.fraction)
        assertTrue(p.isFinished)
    }

    // endregion

    // region displayTitleFor — comic issues must get unique titles so the library dedup keeps them

    @Test
    fun singleChapterSeriesUsesSeriesName() {
        assertEquals(
            "Dune",
            KavitaCatalog.displayTitleFor("Dune", chapterTitle = "", range = "Dune", number = "-100000", singleChapter = true),
        )
    }

    @Test
    fun comicIssueWhoseTitleIsBareNumberGetsSeriesPrefixedIssue() {
        // Real Kavita shape: every comic chapter's title == its number == "1","2"… Without the
        // series prefix these collide across series and the shared title-dedup eats all but one.
        assertEquals(
            "Asterix #1",
            KavitaCatalog.displayTitleFor("Asterix", chapterTitle = "1", range = "1", number = "1", singleChapter = false),
        )
        assertEquals(
            "Asterix #2",
            KavitaCatalog.displayTitleFor("Asterix", chapterTitle = "2", range = "2", number = "2", singleChapter = false),
        )
    }

    @Test
    fun comicIssueAcrossDifferentSeriesDoesNotCollide() {
        val a = KavitaCatalog.displayTitleFor("Asterix", "1", "1", "1", singleChapter = false)
        val b = KavitaCatalog.displayTitleFor("Tintin", "1", "1", "1", singleChapter = false)
        assertTrue(a != b, "distinct series' issue #1 must produce distinct titles, got '$a' and '$b'")
    }

    @Test
    fun namedChapterKeepsItsTitleUnderSeries() {
        assertEquals(
            "Saga — The Will",
            KavitaCatalog.displayTitleFor("Saga", chapterTitle = "The Will", range = "3", number = "3", singleChapter = false),
        )
    }

    @Test
    fun specialSentinelRangeNeverLeaksIntoTheTitle() {
        assertEquals(
            "Bulgarian Folk Tales",
            KavitaCatalog.displayTitleFor(
                "Bulgarian Folk Tales",
                chapterTitle = "",
                range = KavitaCatalog.KAVITA_SPECIAL_NUMBER,
                number = KavitaCatalog.KAVITA_SPECIAL_NUMBER,
                singleChapter = false,
            ),
        )
    }

    // endregion

    // region parsePluginVersion — version read from the non-admin Plugin/version endpoint (#2)

    @Test
    fun parsesJsonQuotedVersion() {
        assertEquals("0.9.2.0", KavitaCatalog.parsePluginVersion("\"0.9.2.0\""))
    }

    @Test
    fun parsesPlainTextVersion() {
        assertEquals("0.9.2.0", KavitaCatalog.parsePluginVersion("0.9.2.0"))
    }

    @Test
    fun blankVersionIsNull() {
        assertNull(KavitaCatalog.parsePluginVersion("  "))
    }

    // endregion
}
