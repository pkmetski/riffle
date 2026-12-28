package com.riffle.core.data.pdfcover

import com.riffle.core.common.FileStore
import com.riffle.core.data.NS_PDF_COVERS
import com.riffle.core.domain.DispatcherProvider
import com.riffle.core.logging.LogChannel
import com.riffle.core.logging.Logger
import com.riffle.core.models.EbookFormat
import com.riffle.core.models.LibraryItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

interface GeneratedPdfCoverStore {
    fun coverUrlIfPresent(sourceId: String, itemId: String): String?

    fun requestGeneration(item: LibraryItem)

    suspend fun generate(item: LibraryItem): Boolean

    val changes: SharedFlow<Unit>
}

class DefaultGeneratedPdfCoverStore(
    private val fileStore: FileStore,
    private val renderer: PdfFirstPageCoverRenderer,
    private val localPdfBytes: LocalPdfBytesProvider,
    private val dispatchers: DispatcherProvider,
    private val logger: Logger,
    private val scope: CoroutineScope,
) : GeneratedPdfCoverStore {

    private val lock = Mutex()
    private val inFlight = mutableMapOf<String, Deferred<Boolean>>()

    private val _changes = MutableSharedFlow<Unit>(extraBufferCapacity = 16)
    override val changes: SharedFlow<Unit> = _changes.asSharedFlow()

    override fun coverUrlIfPresent(sourceId: String, itemId: String): String? {
        val relative = pdfCoverRelativePath(sourceId, itemId)
        if (!fileStore.exists(NS_PDF_COVERS, relative)) return null
        return "file://" + fileStore.resolve(NS_PDF_COVERS, relative)
    }

    override fun requestGeneration(item: LibraryItem) {
        scope.async { generate(item) }
    }

    override suspend fun generate(item: LibraryItem): Boolean {
        if (item.ebookFormat != EbookFormat.Pdf) return false
        val relative = pdfCoverRelativePath(item.sourceId, item.id)
        if (fileStore.exists(NS_PDF_COVERS, relative)) return true

        val key = "${item.sourceId}/${item.id}"
        val deferred = lock.withLock {
            if (fileStore.exists(NS_PDF_COVERS, relative)) return true
            inFlight[key] ?: scope.async(dispatchers.default) { renderOnce(item, relative) }.also { inFlight[key] = it }
        }
        return try {
            deferred.await()
        } finally {
            lock.withLock { if (inFlight[key] === deferred) inFlight.remove(key) }
        }
    }

    private suspend fun renderOnce(item: LibraryItem, relative: String): Boolean {
        val pdfPath = localPdfBytes.localPdfPath(item) ?: return false
        val outputPath = fileStore.resolve(NS_PDF_COVERS, relative)
        val ok = renderer.renderFirstPageCover(pdfPath, outputPath)
        if (ok) {
            _changes.emit(Unit)
        } else {
            logger.w(LogChannel.Covers) { "PDF first-page cover render failed for ${item.sourceId}/${item.id}" }
        }
        return ok
    }
}
