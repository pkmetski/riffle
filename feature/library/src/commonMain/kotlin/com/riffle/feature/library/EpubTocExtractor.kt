package com.riffle.feature.library

import com.riffle.core.models.LibraryItem
import com.riffle.core.models.TocEntry

data class EpubDetails(
    val tocEntries: List<TocEntry>,
    val totalPositions: Int?,
    val epubVersion: String? = null,
)

interface EpubTocExtractor {
    suspend fun extract(item: LibraryItem): List<TocEntry>

    /**
     * @param temporary when true, any file fetched purely to read metadata is deleted afterwards
     * (no persistent cache growth) — used by the background length prefetcher. Already-local files
     * are never deleted. Defaults to false so the on-demand detail-screen path keeps caching.
     */
    suspend fun extractDetails(item: LibraryItem, temporary: Boolean = false): EpubDetails
}
