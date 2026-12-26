package com.riffle.core.data

import com.riffle.core.catalog.BookFormat
import com.riffle.core.catalog.CatalogRegistry
import com.riffle.core.common.FileStore
import com.riffle.core.domain.ContentCacheAccessStore
import com.riffle.core.domain.ContentCacheArtifactKind
import com.riffle.core.domain.ContentCacheKey
import com.riffle.core.domain.EpubDownloadResult
import com.riffle.core.domain.EpubOpenResult
import com.riffle.core.domain.LocalAvailabilityEvents
import com.riffle.core.domain.OpenableEpubRepository
import com.riffle.core.domain.ReadingPositionStore
import com.riffle.core.models.LibraryItem
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okio.FileSystem
import okio.Path.Companion.toPath

/**
 * Platform-neutral [OpenableEpubRepository] backed by [FileStore] + [FileSystem] (okio).
 *
 * Files are stored at `<namespace>/<sourceId>/<itemId>.epub` within each namespace:
 * - Downloads: [NS_EPUB_DOWNLOADS]
 * - Cache: [NS_EPUB_CACHE]
 *
 * On Android, the [FileStore] is `AndroidContentFileStore`, the single store shared with the
 * Downloads scanner, which maps the namespace constants to the directories the legacy
 * [LocalStoreImpl] used — so on-disk paths are unchanged.
 * On iOS, the [FileStore] is [IosFileStore], rooted in the Documents directory.
 *
 * The open path (openEpub, openEpubForMetadata, cacheEpub) is part of this shared implementation,
 * so both hosts resolve an EPUB file through the same okio-backed code.
 */
open class EpubRepositoryImpl(
    protected val fileStore: FileStore,
    private val catalogRegistry: CatalogRegistry,
    protected val positionStore: ReadingPositionStore,
    protected val localAvailabilityEvents: LocalAvailabilityEvents = NoopLocalAvailabilityEvents,
    protected val contentCacheAccessStore: ContentCacheAccessStore = com.riffle.core.domain.NoopContentCacheAccessStore,
    protected val fileSystem: FileSystem = FileSystem.SYSTEM,
) : OpenableEpubRepository {

    private val fetchLocks = mutableMapOf<Pair<String, String>, Mutex>()
    private val fetchLocksGuard = Mutex()

    protected suspend fun lockFor(sourceId: String, itemId: String): Mutex = fetchLocksGuard.withLock {
        fetchLocks.getOrPut(sourceId to itemId) { Mutex() }
    }

    protected fun downloadPath(sourceId: String, itemId: String): String =
        fileStore.resolve(NS_EPUB_DOWNLOADS, "$sourceId/$itemId.epub")

    protected fun cachePath(sourceId: String, itemId: String): String =
        fileStore.resolve(NS_EPUB_CACHE, "$sourceId/$itemId.epub")

    protected fun contentCacheKey(sourceId: String, itemId: String): ContentCacheKey =
        ContentCacheKey(sourceId, itemId, ContentCacheArtifactKind.Epub)

    override suspend fun downloadEpub(
        item: LibraryItem,
        onProgress: (downloaded: Long, total: Long) -> Unit,
    ): EpubDownloadResult {
        if (isDownloaded(item.sourceId, item.id)) return EpubDownloadResult.AlreadyDownloaded
        if (isCached(item.sourceId, item.id)) return promoteCacheToDownloads(item, onProgress)
        val catalog = catalogRegistry.forSourceId(item.sourceId)
            ?: return EpubDownloadResult.NetworkError(IllegalStateException("No catalog for item"))
        return lockFor(item.sourceId, item.id).withLock {
            if (isDownloaded(item.sourceId, item.id)) return@withLock EpubDownloadResult.AlreadyDownloaded
            if (isCached(item.sourceId, item.id)) return@withLock promoteCacheToDownloads(item, onProgress)
            val destPath = downloadPath(item.sourceId, item.id).toPath()
            try {
                catalog.withFileStream(item.id, BookFormat.Epub, item.ebookFileIno) { stream ->
                    val progress = CumulativeDownloadProgress(stream.contentLength, onProgress)
                    fileSystem.createDirectories(destPath.parent!!)
                    fileSystem.write(destPath) {
                        val buffer = ByteArray(CHUNK_BYTES)
                        while (true) {
                            val read = stream.channel.readAvailable(buffer, 0, buffer.size)
                            if (read <= 0) break
                            write(buffer, 0, read)
                            progress.record(read.toLong())
                        }
                    }
                }
                localAvailabilityEvents.notifyChanged(item.sourceId, item.id)
                EpubDownloadResult.Success
            } catch (e: CancellationException) {
                runCatching { fileSystem.delete(destPath) }
                throw e
            } catch (t: Throwable) {
                runCatching { fileSystem.delete(destPath) }
                EpubDownloadResult.NetworkError(t)
            }
        }
    }

    private suspend fun promoteCacheToDownloads(
        item: LibraryItem,
        onProgress: (downloaded: Long, total: Long) -> Unit,
    ): EpubDownloadResult {
        val from = cachePath(item.sourceId, item.id).toPath()
        val to = downloadPath(item.sourceId, item.id).toPath()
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
            localAvailabilityEvents.notifyChanged(item.sourceId, item.id)
            EpubDownloadResult.Success
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            runCatching { fileSystem.delete(to) }
            EpubDownloadResult.NetworkError(t)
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

    override suspend fun saveReadingPosition(sourceId: String, itemId: String, cfi: String) {
        positionStore.save(sourceId, itemId, cfi)
    }

    override suspend fun loadLastPosition(sourceId: String, itemId: String): String? =
        positionStore.load(sourceId, itemId)

    override suspend fun loadLastPositionHref(sourceId: String, itemId: String): String? {
        val json = loadLastPosition(sourceId, itemId) ?: return null
        return runCatching {
            json.substringAfter("\"href\":\"", "").substringBefore("\"").trimStart('/').takeIf { it.isNotEmpty() }
        }.getOrNull()
    }

    // A unique suffix per call: two concurrent metadata extractions of the same item must not
    // share one temp file (the caller reads + deletes it outside lockFor), or one caller's delete
    // or re-write would corrupt the other's Readium parse.
    private fun metadataTmpPath(sourceId: String, itemId: String): String {
        val token = kotlin.random.Random.nextLong().toULong().toString(16)
        return fileStore.resolve(NS_EPUB_METADATA_TMP, "$sourceId/$itemId.$token.epub")
    }

    override suspend fun openEpub(item: LibraryItem): EpubOpenResult {
        val download = downloadPath(item.sourceId, item.id).toPath()
        val cache = cachePath(item.sourceId, item.id).toPath()
        when {
            fileSystem.exists(download) -> {
                return EpubOpenResult.Success(download, positionStore.load(item.sourceId, item.id))
            }
            fileSystem.exists(cache) -> {
                contentCacheAccessStore.markAccessed(contentCacheKey(item.sourceId, item.id))
                return EpubOpenResult.Success(cache, positionStore.load(item.sourceId, item.id))
            }
        }
        val catalog = catalogRegistry.forSourceId(item.sourceId)
            ?: return EpubOpenResult.NetworkError(IllegalStateException("No catalog for item"))
        return lockFor(item.sourceId, item.id).withLock {
            val downloadAfterLock = downloadPath(item.sourceId, item.id).toPath()
            val cacheAfterLock = cachePath(item.sourceId, item.id).toPath()
            when {
                fileSystem.exists(downloadAfterLock) ->
                    return@withLock EpubOpenResult.Success(downloadAfterLock, positionStore.load(item.sourceId, item.id))
                fileSystem.exists(cacheAfterLock) -> {
                    contentCacheAccessStore.markAccessed(contentCacheKey(item.sourceId, item.id))
                    return@withLock EpubOpenResult.Success(cacheAfterLock, positionStore.load(item.sourceId, item.id))
                }
            }
            try {
                writeFromCatalog(catalog, item, cacheAfterLock)
                contentCacheAccessStore.markAccessed(contentCacheKey(item.sourceId, item.id))
                localAvailabilityEvents.notifyChanged(item.sourceId, item.id)
                EpubOpenResult.Success(cacheAfterLock, positionStore.load(item.sourceId, item.id))
            } catch (e: CancellationException) {
                runCatching { fileSystem.delete(cacheAfterLock) }
                throw e
            } catch (t: Throwable) {
                runCatching { fileSystem.delete(cacheAfterLock) }
                EpubOpenResult.NetworkError(t)
            }
        }
    }

    override suspend fun openEpubForMetadata(item: LibraryItem): EpubOpenResult {
        val download = downloadPath(item.sourceId, item.id).toPath()
        val cache = cachePath(item.sourceId, item.id).toPath()
        when {
            fileSystem.exists(download) -> return EpubOpenResult.Success(download, lastPosition = null)
            fileSystem.exists(cache) -> return EpubOpenResult.Success(cache, lastPosition = null)
        }
        val catalog = catalogRegistry.forSourceId(item.sourceId)
            ?: return EpubOpenResult.NetworkError(IllegalStateException("No catalog for item"))
        return lockFor(item.sourceId, item.id).withLock {
            val dlAfterLock = downloadPath(item.sourceId, item.id).toPath()
            val cAfterLock = cachePath(item.sourceId, item.id).toPath()
            when {
                fileSystem.exists(dlAfterLock) -> return@withLock EpubOpenResult.Success(dlAfterLock, lastPosition = null)
                fileSystem.exists(cAfterLock) -> return@withLock EpubOpenResult.Success(cAfterLock, lastPosition = null)
            }
            val temp = metadataTmpPath(item.sourceId, item.id).toPath()
            try {
                writeFromCatalog(catalog, item, temp)
                EpubOpenResult.Success(epubFile = temp, lastPosition = null, temporary = true)
            } catch (e: CancellationException) {
                runCatching { fileSystem.delete(temp) }
                throw e
            } catch (t: Throwable) {
                runCatching { fileSystem.delete(temp) }
                EpubOpenResult.NetworkError(t)
            }
        }
    }

    override suspend fun cacheEpub(sourceId: String, itemId: String, bytes: ByteArray) {
        if (isDownloaded(sourceId, itemId) || isCached(sourceId, itemId)) return
        val path = cachePath(sourceId, itemId).toPath()
        fileSystem.createDirectories(path.parent!!)
        fileSystem.write(path) { write(bytes) }
        localAvailabilityEvents.notifyChanged(sourceId, itemId)
    }

    private suspend fun writeFromCatalog(
        catalog: com.riffle.core.catalog.Catalog,
        item: LibraryItem,
        dest: okio.Path,
    ) {
        catalog.withFileStream(item.id, BookFormat.Epub, item.ebookFileIno) { stream ->
            fileSystem.createDirectories(dest.parent!!)
            fileSystem.write(dest) {
                val buffer = ByteArray(CHUNK_BYTES)
                while (true) {
                    val read = stream.channel.readAvailable(buffer, 0, buffer.size)
                    if (read <= 0) break
                    write(buffer, 0, read)
                }
            }
        }
    }

    companion object {
        internal const val CHUNK_BYTES = 64 * 1024
    }
}
