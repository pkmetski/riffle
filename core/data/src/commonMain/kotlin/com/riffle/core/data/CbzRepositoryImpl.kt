package com.riffle.core.data

import com.riffle.core.catalog.BookFormat
import com.riffle.core.catalog.CatalogRegistry
import com.riffle.core.catalog.CbzPageStreamCapability
import com.riffle.core.common.FileStore
import com.riffle.core.data.comic.NetworkComicPageSource
import com.riffle.core.domain.CbzDownloadResult
import com.riffle.core.domain.CbzLocalSource
import com.riffle.core.domain.CbzOpenResult
import com.riffle.core.domain.CbzRepository
import com.riffle.core.domain.ContentCacheAccessStore
import com.riffle.core.domain.ContentCacheArtifactKind
import com.riffle.core.domain.ContentCacheKey
import com.riffle.core.domain.DispatcherProvider
import com.riffle.core.domain.LocalAvailabilityEvents
import com.riffle.core.domain.ReadingPositionStore
import com.riffle.core.models.LibraryItem
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import okio.FileSystem
import okio.IOException
import okio.Path.Companion.toPath

/**
 * Platform-neutral [CbzRepository] backed by [FileStore] + [FileSystem] (okio).
 *
 * Files are stored at `<namespace>/<sourceId>/<itemId>.cbz` within each namespace:
 * - Downloads: [NS_CBZ_DOWNLOADS]
 * - Cache: [NS_CBZ_CACHE]
 *
 * Archive opening is platform-specific: Android uses a file-backed [CbzArchive] (JVM, random
 * access, streams pages on demand), iOS loads the archive bytes into an [IosCbzArchive] (Kotlin/
 * Native, in-memory ZIP parser). Subclasses implement [openLocalArchive] for each platform.
 */
abstract class CbzRepositoryImpl(
    protected val fileStore: FileStore,
    protected val catalogRegistry: CatalogRegistry,
    protected val positionStore: ReadingPositionStore,
    protected val localAvailabilityEvents: LocalAvailabilityEvents = NoopLocalAvailabilityEvents,
    protected val contentCacheAccessStore: ContentCacheAccessStore = com.riffle.core.domain.NoopContentCacheAccessStore,
    protected val fileSystem: FileSystem = FileSystem.SYSTEM,
    protected val dispatchers: DispatcherProvider,
) : CbzRepository {

    protected fun downloadPath(sourceId: String, itemId: String): String =
        fileStore.resolve(NS_CBZ_DOWNLOADS, "$sourceId/$itemId.cbz")

    protected fun cachePath(sourceId: String, itemId: String): String =
        fileStore.resolve(NS_CBZ_CACHE, "$sourceId/$itemId.cbz")

    protected fun contentCacheKey(item: LibraryItem): ContentCacheKey =
        ContentCacheKey(item.sourceId, item.id, ContentCacheArtifactKind.Cbz)

    /**
     * Opens the archive at [path] (absolute path on disk) and returns [CbzOpenResult.Success], or
     * null if the file is missing, truncated, or otherwise unreadable.
     */
    protected abstract suspend fun openLocalArchive(path: String, lastPosition: String?): CbzOpenResult.Success?

    override suspend fun openCbz(item: LibraryItem): CbzOpenResult {
        val lastPosition = positionStore.load(item.sourceId, item.id)
        val dl = downloadPath(item.sourceId, item.id)
        if (fileSystem.exists(dl.toPath())) {
            openLocalArchive(dl, lastPosition)?.let { return it }
            runCatching { fileSystem.delete(dl.toPath()) }
        }
        val cache = cachePath(item.sourceId, item.id)
        if (fileSystem.exists(cache.toPath())) {
            contentCacheAccessStore.markAccessed(contentCacheKey(item))
            openLocalArchive(cache, lastPosition)?.let { return it }
            runCatching { fileSystem.delete(cache.toPath()) }
        }
        val catalog = catalogRegistry.forSourceId(item.sourceId)
            ?: return CbzOpenResult.NetworkError(IllegalStateException("No catalog for item"))

        val streamCap = catalog as? CbzPageStreamCapability
        if (streamCap != null) {
            val pageCount = try {
                streamCap.fetchCbzPageCount(item.id)
            } catch (t: Throwable) {
                return CbzOpenResult.NetworkError(t)
            }
            if (pageCount <= 0) {
                return CbzOpenResult.NetworkError(
                    IllegalStateException("Server returned zero page count for ${item.id}"),
                )
            }
            return CbzOpenResult.Streaming(
                imageSource = NetworkComicPageSource(
                    sourceId = item.sourceId,
                    itemId = item.id,
                    count = pageCount,
                    repository = this,
                    readAheadCount = 2,
                    ioDispatcher = dispatchers.io,
                ),
                thumbnailSource = NetworkComicPageSource(
                    sourceId = item.sourceId,
                    itemId = item.id,
                    count = pageCount,
                    repository = this,
                    thumbnailWidth = 300,
                    ioDispatcher = dispatchers.io,
                ),
                pageCount = pageCount,
                lastPosition = lastPosition,
            )
        }

        return try {
            streamArchiveToFileAtomically(item, cache)
            contentCacheAccessStore.markAccessed(contentCacheKey(item))
            localAvailabilityEvents.notifyChanged(item.sourceId, item.id)
            openLocalArchive(cache, lastPosition)
                ?: CbzOpenResult.NetworkError(IllegalStateException("Downloaded file is invalid"))
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            CbzOpenResult.NetworkError(t)
        }
    }

    override suspend fun downloadCbz(
        item: LibraryItem,
        onProgress: (downloaded: Long, total: Long) -> Unit,
    ): CbzDownloadResult {
        val dlPath = downloadPath(item.sourceId, item.id)
        if (fileSystem.exists(dlPath.toPath())) return CbzDownloadResult.AlreadyDownloaded
        val cPath = cachePath(item.sourceId, item.id)
        if (fileSystem.exists(cPath.toPath())) {
            return promoteCacheToDownload(item.sourceId, item.id, cPath, dlPath, onProgress)
        }
        return try {
            streamArchiveToFileAtomically(item, dlPath, onProgress)
            localAvailabilityEvents.notifyChanged(item.sourceId, item.id)
            CbzDownloadResult.Success
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            CbzDownloadResult.NetworkError(t)
        }
    }

    // Stages bytes in a sibling `.part`, atomically renamed only after a complete, openable archive
    // lands, so isCached/isDownloaded and the promotion guard never see an incomplete transfer.
    private suspend fun streamArchiveToFileAtomically(
        item: LibraryItem,
        destPath: String,
        onProgress: ((downloaded: Long, total: Long) -> Unit)? = null,
    ) {
        val catalog = catalogRegistry.forSourceId(item.sourceId)
            ?: throw IllegalStateException("No catalog for item")
        val dest = destPath.toPath()
        val partial = "$destPath.part".toPath()
        try {
            var written = 0L
            var expected = -1L
            catalog.withFileStream(item.id, BookFormat.Cbz, item.ebookFileIno) { stream ->
                expected = stream.contentLength
                val progress = onProgress?.let { CumulativeDownloadProgress(expected, it) }
                dest.parent?.let { fileSystem.createDirectories(it) }
                fileSystem.write(partial) {
                    val buf = ByteArray(CHUNK_BYTES)
                    while (true) {
                        val read = stream.channel.readAvailable(buf, 0, buf.size)
                        if (read <= 0) break
                        write(buf, 0, read)
                        written += read
                        progress?.record(read.toLong())
                    }
                }
            }
            if (expected > 0L && written < expected) {
                throw IOException("Truncated CBZ for ${item.id}: wrote $written of $expected bytes")
            }
            fileSystem.atomicMove(partial, dest)
            // Sources that stream without a content length can still drop mid-transfer; an archive
            // that will not open is not a usable cache, so reject it rather than leave it promotable.
            if (openLocalArchive(destPath, null) == null) {
                runCatching { fileSystem.delete(dest) }
                throw IOException("Incomplete or unreadable CBZ for ${item.id}")
            }
        } catch (e: CancellationException) {
            runCatching { fileSystem.delete(partial) }
            throw e
        } catch (t: Throwable) {
            runCatching { fileSystem.delete(partial) }
            throw t
        }
    }

    private fun promoteCacheToDownload(
        sourceId: String,
        itemId: String,
        fromPath: String,
        toPath: String,
        onProgress: (Long, Long) -> Unit,
    ): CbzDownloadResult {
        val from = fromPath.toPath()
        val to = toPath.toPath()
        return try {
            to.parent?.let { fileSystem.createDirectories(it) }
            try {
                fileSystem.atomicMove(from, to)
            } catch (_: Exception) {
                fileSystem.copy(from, to)
                runCatching { fileSystem.delete(from) }
            }
            val size = runCatching { fileSystem.metadata(to).size ?: 0L }.getOrDefault(0L)
            onProgress(size, size)
            localAvailabilityEvents.notifyChanged(sourceId, itemId)
            CbzDownloadResult.Success
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            runCatching { fileSystem.delete(to) }
            CbzDownloadResult.NetworkError(t)
        }
    }

    override suspend fun removeDownload(sourceId: String, itemId: String) {
        runCatching { fileSystem.delete(downloadPath(sourceId, itemId).toPath()) }
        runCatching { fileSystem.delete(cachePath(sourceId, itemId).toPath()) }
        localAvailabilityEvents.notifyChanged(sourceId, itemId)
    }

    override fun isDownloaded(sourceId: String, itemId: String): Boolean =
        fileSystem.exists(downloadPath(sourceId, itemId).toPath())

    override fun isCached(sourceId: String, itemId: String): Boolean =
        fileSystem.exists(cachePath(sourceId, itemId).toPath())

    override suspend fun saveReadingPosition(sourceId: String, itemId: String, locatorJson: String) {
        positionStore.save(sourceId, itemId, locatorJson)
    }

    override suspend fun supportsStreaming(sourceId: String): Boolean =
        catalogRegistry.forSourceId(sourceId) is CbzPageStreamCapability

    override suspend fun fetchStreamingPageImage(
        sourceId: String,
        itemId: String,
        pageIndex: Int,
        maxWidth: Int?,
    ): ByteArray {
        val cap = catalogRegistry.forSourceId(sourceId) as? CbzPageStreamCapability
            ?: throw IllegalStateException("No CbzPageStreamCapability for source $sourceId")
        return cap.fetchCbzPageImage(itemId, pageIndex, maxWidth)
    }

    override suspend fun awaitCachedSource(item: LibraryItem): CbzLocalSource? {
        val existing = resolveLocalPath(item)
        if (existing != null) {
            val result = openLocalArchive(existing, null)
            if (result != null) {
                return CbzLocalSource(
                    imageSource = result.imageSource,
                    pageCount = result.pageCount,
                    bookmarks = result.bookmarks,
                )
            }
            runCatching { fileSystem.delete(existing.toPath()) }
        }
        val path = fetchToCache(item) ?: return null
        val result = openLocalArchive(path, null) ?: return null
        return CbzLocalSource(
            imageSource = result.imageSource,
            pageCount = result.pageCount,
            bookmarks = result.bookmarks,
        )
    }

    protected suspend fun resolveLocalPath(item: LibraryItem): String? {
        val dl = downloadPath(item.sourceId, item.id)
        if (fileSystem.exists(dl.toPath())) return dl
        val cache = cachePath(item.sourceId, item.id)
        if (fileSystem.exists(cache.toPath())) {
            contentCacheAccessStore.markAccessed(contentCacheKey(item))
            return cache
        }
        return null
    }

    protected suspend fun fetchToCache(item: LibraryItem): String? {
        val cache = cachePath(item.sourceId, item.id)
        return try {
            streamArchiveToFileAtomically(item, cache)
            contentCacheAccessStore.markAccessed(contentCacheKey(item))
            localAvailabilityEvents.notifyChanged(item.sourceId, item.id)
            cache
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
    }

    companion object {
        internal const val CHUNK_BYTES = 64 * 1024
    }
}
