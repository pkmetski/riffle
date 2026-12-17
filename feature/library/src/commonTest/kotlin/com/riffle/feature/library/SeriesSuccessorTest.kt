package com.riffle.feature.library

import com.riffle.core.models.EbookFormat
import com.riffle.core.models.LibraryItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private fun item(id: String) = LibraryItem(
    id = id,
    libraryId = "lib",
    title = id,
    author = "",
    coverUrl = null,
    readingProgress = 0f,
    isCached = false,
    isDownloaded = false,
    ebookFormat = EbookFormat.Epub,
)

class SeriesSuccessorTest {

    @Test
    fun returnsItemAfterCurrent() {
        assertEquals("b", nextInSeriesAfter(listOf(item("a"), item("b"), item("c")), "a")?.id)
    }

    @Test
    fun returnsNullWhenCurrentIsLast() {
        assertNull(nextInSeriesAfter(listOf(item("a"), item("b")), "b"))
    }

    @Test
    fun returnsNullWhenCurrentAbsent() {
        assertNull(nextInSeriesAfter(listOf(item("a"), item("b")), "zzz"))
    }

    @Test
    fun returnsNullOnEmptyList() {
        assertNull(nextInSeriesAfter(emptyList(), "a"))
    }

    @Test
    fun returnsNullOnSingletonSeries() {
        assertNull(nextInSeriesAfter(listOf(item("a")), "a"))
    }
}
