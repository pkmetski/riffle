package com.riffle.core.domain

import com.riffle.core.models.LibraryItem
import okio.Path

sealed class EpubDownloadResult {
    data object Success : EpubDownloadResult()
    data object AlreadyDownloaded : EpubDownloadResult()
    data class NetworkError(val cause: Throwable) : EpubDownloadResult()
}

sealed class EpubOpenResult {
    data class Success(
        val epubFile: Path,
        val lastPosition: String?,
        val temporary: Boolean = false,
    ) : EpubOpenResult()
    data class NetworkError(val cause: Throwable) : EpubOpenResult()
    data object Offline : EpubOpenResult()
}

interface EpubRepository {
    suspend fun downloadEpub(
        item: LibraryItem,
        onProgress: (downloaded: Long, total: Long) -> Unit = { _, _ -> },
    ): EpubDownloadResult
    suspend fun removeDownload(sourceId: String, itemId: String)
    fun isDownloaded(sourceId: String, itemId: String): Boolean
    fun isCached(sourceId: String, itemId: String): Boolean
    suspend fun saveReadingPosition(sourceId: String, itemId: String, cfi: String)
    suspend fun loadLastPosition(sourceId: String, itemId: String): String? = null
    suspend fun loadLastPositionHref(sourceId: String, itemId: String): String? = null
}

/**
 * [EpubRepository] plus the file-resolving open path. Previously `JvmEpubRepository` in jvmMain;
 * lifted to commonMain with [EpubOpenResult.Success.epubFile] expressed as an [okio.Path] so the
 * shared result exposes no `java.*`. Readium `Publication` construction stays host-side.
 */
interface OpenableEpubRepository : EpubRepository {
    suspend fun openEpub(item: LibraryItem): EpubOpenResult
    suspend fun openEpubForMetadata(item: LibraryItem): EpubOpenResult = openEpub(item)
    /** Write a pre-assembled EPUB to the cache store and fire [LocalAvailabilityEvents]; no-op when already local. */
    suspend fun cacheEpub(sourceId: String, itemId: String, bytes: ByteArray)
}
