package com.riffle.feature.source.ui.websource

import com.riffle.core.catalog.CatalogItem
import com.riffle.core.common.SearchQueryMatcher

internal data class FilteredSearchPage(
    val items: List<CatalogItem>,
    val lastServerPage: Int,
    val hasMore: Boolean,
)

internal fun CatalogItem.searchFields(): List<String?> =
    listOf(title, author, seriesName, description)

// Drains server pages until [pageSize] all-words matches are gathered or the source is exhausted
// (a raw page shorter than [pageSize]). Never returns empty while more remains — an empty grid
// would otherwise never re-trigger loadMore, stranding matches deeper in the (finite) result set.
internal suspend fun accumulateFilteredSearchPage(
    query: String,
    pageSize: Int,
    startPage: Int,
    excludeIds: Set<String>,
    fetchServerPage: suspend (page: Int) -> List<CatalogItem>,
): FilteredSearchPage {
    val words = SearchQueryMatcher.words(query)
    val collected = mutableListOf<CatalogItem>()
    val seen = HashSet(excludeIds)
    var page = startPage
    var exhausted = false
    while (collected.size < pageSize && !exhausted) {
        val raw = fetchServerPage(page)
        if (raw.size < pageSize) exhausted = true
        for (item in raw) {
            if (!seen.add(item.id)) continue
            if (SearchQueryMatcher.matchesAllWords(words, item.searchFields())) {
                collected.add(item)
            }
        }
        page++
    }
    return FilteredSearchPage(
        items = collected,
        lastServerPage = page - 1,
        hasMore = !exhausted,
    )
}
