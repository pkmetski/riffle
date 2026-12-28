package com.riffle.core.data.pdfcover

import com.riffle.core.models.LibraryItem
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

class SpyGeneratedPdfCoverStore : GeneratedPdfCoverStore {
    val requested = mutableListOf<Pair<String, String>>()

    override fun coverUrlIfPresent(sourceId: String, itemId: String): String? = null

    override fun requestGeneration(item: LibraryItem) {
        requested += item.sourceId to item.id
    }

    override suspend fun generate(item: LibraryItem): Boolean = false

    override val changes: SharedFlow<Unit> = MutableSharedFlow()
}
