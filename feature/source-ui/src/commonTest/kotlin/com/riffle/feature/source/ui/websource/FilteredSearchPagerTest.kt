package com.riffle.feature.source.ui.websource

import com.riffle.core.catalog.BookFormat
import com.riffle.core.catalog.CatalogItem
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FilteredSearchPagerTest {

    private fun item(id: String, title: String, author: String = "", series: String? = null, description: String? = null) =
        CatalogItem(
            id = id,
            rootId = "root",
            title = title,
            author = author,
            coverUrl = null,
            ebookFormat = BookFormat.Epub,
            seriesName = series,
            description = description,
        )

    @Test
    fun keepsOnlyItemsMatchingEveryWord() = runTest {
        // Server returned any-word matches for "harry potter"; accumulator must drop the non-all-words ones.
        val server = listOf(
            item("1", "Harry Potter and the Stone"),
            item("2", "Harry and the Hendersons"),
            item("3", "Potter's Field"),
            item("4", "Harry J. Potter Returns"),
        )
        val page = accumulateFilteredSearchPage("harry potter", pageSize = 10, startPage = 0, excludeIds = emptySet()) {
            if (it == 0) server else emptyList()
        }
        assertEquals(listOf("1", "4"), page.items.map { it.id })
        assertFalse(page.hasMore)
    }

    @Test
    fun keepsFetchingPagesUntilAFullPageOfMatchesIsGathered() = runTest {
        // Each server page has exactly 1 match out of 2; need 2 matches, so it must pull 2 pages.
        val pages = mapOf(
            0 to listOf(item("a", "dune messiah"), item("x", "other")),
            1 to listOf(item("b", "dune part two"), item("y", "noise")),
            2 to listOf(item("c", "dune prophecy"), item("z", "filler")),
        )
        val page = accumulateFilteredSearchPage("dune", pageSize = 2, startPage = 0, excludeIds = emptySet()) {
            pages[it] ?: emptyList()
        }
        assertEquals(listOf("a", "b"), page.items.map { it.id })
        assertEquals(1, page.lastServerPage)
        assertTrue(page.hasMore)
    }

    @Test
    fun aShortServerPageMarksExhaustion() = runTest {
        val page = accumulateFilteredSearchPage("dune", pageSize = 5, startPage = 0, excludeIds = emptySet()) {
            if (it == 0) listOf(item("a", "dune one"), item("b", "dune two")) else emptyList()
        }
        assertEquals(listOf("a", "b"), page.items.map { it.id })
        assertFalse(page.hasMore)
    }

    @Test
    fun excludesAlreadyShownIdsAndDedupsWithinBatch() = runTest {
        val pages = mapOf(
            0 to listOf(item("a", "dune one"), item("a", "dune one dup"), item("b", "dune two")),
            1 to listOf(item("b", "dune two again"), item("c", "dune three")),
        )
        val page = accumulateFilteredSearchPage("dune", pageSize = 2, startPage = 0, excludeIds = setOf("a")) {
            pages[it] ?: emptyList()
        }
        assertEquals(listOf("b", "c"), page.items.map { it.id })
    }

    @Test
    fun matchesAcrossSeriesAndDescriptionFields() = runTest {
        val server = listOf(
            item("1", "The Caves of Steel", author = "Asimov", series = "Robot", description = "dawn of empire"),
            item("2", "Unrelated", author = "Nobody"),
        )
        val page = accumulateFilteredSearchPage("robot dawn", pageSize = 10, startPage = 0, excludeIds = emptySet()) {
            if (it == 0) server else emptyList()
        }
        assertEquals(listOf("1"), page.items.map { it.id })
    }

    @Test
    fun drainsThroughNonMatchingPagesToExhaustionRatherThanStrandingAnEmptyPage() = runTest {
        // Full non-matching pages must not stop the drain at an empty-but-hasMore page (which would
        // leave the grid with nothing to re-trigger loadMore); it keeps going until the source ends.
        var fetched = 0
        val page = accumulateFilteredSearchPage("nomatch", pageSize = 5, startPage = 0, excludeIds = emptySet()) {
            fetched++
            when {
                it < 2 -> List(5) { i -> item("p$it-$i", "something else") } // full pages, no match
                else -> emptyList() // short page → exhausted
            }
        }
        assertEquals(3, fetched)
        assertTrue(page.items.isEmpty())
        assertFalse(page.hasMore)
    }

    @Test
    fun findsMatchesSeveralNonMatchingPagesDeepAndReportsMore() = runTest {
        val pages = mapOf(
            0 to List(2) { item("a$it", "noise") },
            1 to List(2) { item("b$it", "noise") },
            2 to listOf(item("hit1", "dune one"), item("hit2", "dune two")),
        )
        val page = accumulateFilteredSearchPage("dune", pageSize = 2, startPage = 0, excludeIds = emptySet()) {
            pages[it] ?: emptyList()
        }
        assertEquals(listOf("hit1", "hit2"), page.items.map { it.id })
        assertEquals(2, page.lastServerPage)
        assertTrue(page.hasMore)
    }
}
