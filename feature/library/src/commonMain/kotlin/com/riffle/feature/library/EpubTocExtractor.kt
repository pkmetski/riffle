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

    // temporary=true deletes any file fetched purely for metadata (already-local files are kept).
    suspend fun extractDetails(item: LibraryItem, temporary: Boolean = false): EpubDetails
}
