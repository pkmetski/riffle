package com.riffle.app.feature.library

import com.riffle.core.domain.CbzDownloadResult
import com.riffle.core.domain.JvmCbzRepository

/** Shared test double for ViewModel tests that don't exercise the CBZ path. */
internal class NoopCbzRepository(
    private val downloaded: Boolean = false,
    private val cached: Boolean = false,
    private val downloadResult: CbzDownloadResult? = null,
) : JvmCbzRepository {
    override fun isDownloaded(sourceId: String, itemId: String) = downloaded
    override fun isCached(sourceId: String, itemId: String) = cached
    override suspend fun openCbz(item: com.riffle.core.models.LibraryItem) = error("unused in test")
    override suspend fun downloadCbz(
        item: com.riffle.core.models.LibraryItem,
        onProgress: (downloaded: Long, total: Long) -> Unit,
    ) = downloadResult ?: error("unused in test")
    override suspend fun removeDownload(sourceId: String, itemId: String) = error("unused in test")
    override suspend fun saveReadingPosition(sourceId: String, itemId: String, locatorJson: String) = error("unused in test")
    override suspend fun supportsStreaming(sourceId: String): Boolean = false
    override suspend fun fetchStreamingPageImage(sourceId: String, itemId: String, pageIndex: Int, maxWidth: Int?): ByteArray = error("unused in test")
    override suspend fun awaitCachedSource(item: com.riffle.core.models.LibraryItem): com.riffle.core.domain.CbzLocalSource? = null
    override suspend fun awaitCachedFile(item: com.riffle.core.models.LibraryItem): java.io.File? = null
}
