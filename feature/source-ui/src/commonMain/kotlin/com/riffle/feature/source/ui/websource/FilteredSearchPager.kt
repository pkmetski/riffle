package com.riffle.feature.source.ui.websource

import com.riffle.core.catalog.CatalogItem
import com.riffle.core.common.SearchQueryMatcher

internal data class FilteredSearchPage(
    val items: List<CatalogItem>,
    val lastServerPage: Int,
    val hasMore: Boolean,
)

/**
 * A query word may match any of these fields. Blank/null fields are ignored by the matcher, so a
 * web source that only populates title/author still matches on what it actually returned — no
 * extra per-item detail fetch is performed.
 */
internal fun CatalogItem.searchFields(): List<String?> =
    listOf(title, author, seriesName, description)

/**
 * Narrows a server's (often any-word) search to all-words-must-match semantics without breaking
 * infinite scroll. Server pages are fetched starting at [startPage] and post-filtered with
 * [SearchQueryMatcher] until at least [pageSize] *new* matches are gathered (deduped against
 * [excludeIds] and within the batch), or the source is exhausted — a raw page shorter than
 * [pageSize] marks the server end. [maxServerPages] caps how many pages a single call will pull so
 * a query that matches almost nothing can't spin unbounded; when the cap is hit with the source not
 * yet exhausted, [FilteredSearchPage.hasMore] stays true and the next call resumes past
 * [FilteredSearchPage.lastServerPage].
 */
internal suspend fun accumulateFilteredSearchPage(
    query: String,
    pageSize: Int,
    startPage: Int,
    excludeIds: Set<String>,
    maxServerPages: Int = 20,
    fetchServerPage: suspend (page: Int) -> List<CatalogItem>,
): FilteredSearchPage {
    val words = SearchQueryMatcher.words(query)
    val collected = mutableListOf<CatalogItem>()
    val seen = HashSet(excludeIds)
    var page = startPage
    var exhausted = false
    var pagesFetched = 0
    while (collected.size < pageSize && pagesFetched < maxServerPages) {
        val raw = fetchServerPage(page)
        pagesFetched++
        if (raw.size < pageSize) exhausted = true
        for (item in raw) {
            if (!seen.add(item.id)) continue
            if (SearchQueryMatcher.matchesAllWords(words, item.searchFields())) {
                collected.add(item)
            }
        }
        page++
        if (exhausted) break
    }
    return FilteredSearchPage(
        items = collected,
        lastServerPage = page - 1,
        hasMore = !exhausted,
    )
}
