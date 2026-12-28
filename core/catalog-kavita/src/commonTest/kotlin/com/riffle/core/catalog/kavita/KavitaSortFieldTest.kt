package com.riffle.core.catalog.kavita

import com.riffle.core.catalog.SortKey
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Pins the SortKey -> Kavita API sortField mapping.
 *
 * The load-bearing assertion is [addedAtMapsToLastChapterAdded]: "Recently Added" must order a
 * series by when its newest volume was added (Kavita field 4, LastChapterAdded) so a long-standing
 * series that just got a new book rises to the top — matching ABS's per-item addedAt ordering and
 * Kavita's own web UI. It previously mapped to CreatedDate (field 2), which only reflected when the
 * series record was first created, so newly-added volumes never surfaced. The field numbers are
 * verified against a live Kavita v0.9.x server: field 3 is LastModifiedDate, field 4 is
 * LastChapterAdded.
 */
class KavitaSortFieldTest {

    @Test
    fun addedAtMapsToLastChapterAdded() {
        assertEquals(KavitaSortField.LAST_CHAPTER_ADDED, KavitaCatalog.sortFieldFor(SortKey.ADDED_AT))
    }

    @Test
    fun lastChapterAddedIsKavitaFieldFour() {
        assertEquals(4, KavitaSortField.LAST_CHAPTER_ADDED)
        assertEquals(3, KavitaSortField.LAST_MODIFIED)
    }

    @Test
    fun titleAndAuthorMapToSortName() {
        assertEquals(KavitaSortField.SORT_NAME, KavitaCatalog.sortFieldFor(SortKey.TITLE))
        assertEquals(KavitaSortField.SORT_NAME, KavitaCatalog.sortFieldFor(SortKey.AUTHOR))
    }

    @Test
    fun publishedYearMapsToReleaseYear() {
        assertEquals(KavitaSortField.RELEASE_YEAR, KavitaCatalog.sortFieldFor(SortKey.PUBLISHED_YEAR))
    }

    @Test
    fun recentlyOpenedMapsToLastModified() {
        assertEquals(KavitaSortField.LAST_MODIFIED, KavitaCatalog.sortFieldFor(SortKey.RECENTLY_OPENED))
    }
}
