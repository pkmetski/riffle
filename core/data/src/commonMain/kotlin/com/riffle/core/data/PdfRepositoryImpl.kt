package com.riffle.core.data

import com.riffle.core.catalog.BookFormat
import com.riffle.core.catalog.CatalogRegistry
import com.riffle.core.common.FileStore
import com.riffle.core.data.pdfcover.GeneratedPdfCoverStore
import com.riffle.core.domain.LocalAvailabilityEvents
import com.riffle.core.domain.PdfDownloadResult
import com.riffle.core.domain.PdfRepository
import com.riffle.core.domain.ReadingPositionStore
import com.riffle.core.models.LibraryItem
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okio.FileSystem
import okio.Path.Companion.toPath

open class PdfRepositoryImpl(
    protected val fileStore: FileStore,
    protected val catalogRegistry: CatalogRegistry,
    protected val positionStore: ReadingPositionStore,
    protected val localAvailabilityEvents: LocalAvailabilityEvents = NoopLocalAvailabilityEvents,
    protected val fileSystem: FileSystem = FileSystem.SYSTEM,
    protected val generatedPdfCoverStore: GeneratedPdfCoverStore? = null,
) : PdfRepository {

    private val fetchLocks = mutableMapOf<Pair<String, String>, Mutex>()
    private val fetchLocksGuard = Mutex()

    protected suspend fun lockFor(sourceId: String, itemId: String): Mutex = fetchLocksGuard.withLock {
        fetchLocks.getOrPut(sourceId to itemId) { Mutex() }
    }

    protected fun downloadPath(sourceId: String, itemId: String): String =
        fileStore.resolve(NS_PDF_DOWNLOADS, "$sourceId/$itemId.pdf")

    protected fun cachePath(sourceId: String, itemId: String): String =
        fileStore.resolve(NS_PDF_CACHE, "$sourceId/$itemId.pdf")

    override suspend fun downloadPdf(
        item: LibraryItem,
        onProgress: (downloaded: Long, total: Long) -> Unit,
    ): PdfDownloadResult {
        if (isDownloaded(item.sourceId, item.id)) return PdfDownloadResult.AlreadyDownloaded
        if (isCached(item.sourceId, item.id)) return promoteCacheToDownloads(item, onProgress)
        val catalog = catalogRegistry.forSourceId(item.sourceId)
            ?: return PdfDownloadResult.NetworkError(IllegalStateException("No catalog for item"))
        return lockFor(item.sourceId, item.id).withLock {
            if (isDownloaded(item.sourceId, item.id)) return@withLock PdfDownloadResult.AlreadyDownloaded
            if (isCached(item.sourceId, item.id)) return@withLock promoteCacheToDownloads(item, onProgress)
            val destPath = downloadPath(item.sourceId, item.id).toPath()
            try {
                catalog.withFileStream(item.id, BookFormat.Pdf, item.ebookFileIno) { stream ->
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
                generatedPdfCoverStore?.requestGeneration(item)
                PdfDownloadResult.Success
            } catch (e: CancellationException) {
                runCatching { fileSystem.delete(destPath) }
                throw e
            } catch (t: Throwable) {
                runCatching { fileSystem.delete(destPath) }
                PdfDownloadResult.NetworkError(t)
            }
        }
    }

    private suspend fun promoteCacheToDownloads(
        item: LibraryItem,
        onProgress: (downloaded: Long, total: Long) -> Unit,
    ): PdfDownloadResult {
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
            generatedPdfCoverStore?.requestGeneration(item)
            PdfDownloadResult.Success
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            runCatching { fileSystem.delete(to) }
            PdfDownloadResult.NetworkError(t)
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

    companion object {
        internal const val CHUNK_BYTES = 64 * 1024
    }
}
