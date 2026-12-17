package com.riffle.feature.library

import com.riffle.core.models.LibraryItem

fun nextInSeriesAfter(orderedSeriesItems: List<LibraryItem>, currentItemId: String): LibraryItem? {
    val index = orderedSeriesItems.indexOfFirst { it.id == currentItemId }
    if (index < 0) return null
    return orderedSeriesItems.getOrNull(index + 1)
}
