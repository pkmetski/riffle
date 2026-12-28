package com.riffle.shared.library

import com.riffle.core.catalog.CatalogRegistry
import com.riffle.core.common.FileStore
import com.riffle.core.data.IosItemFiles
import com.riffle.core.data.NS_PDF_COVERS
import com.riffle.core.data.PdfRepositoryImpl
import com.riffle.core.domain.PublicationMetrics
import com.riffle.core.domain.PublicationMetricsRepository
import com.riffle.core.domain.ReadingPositionStore
import com.riffle.core.models.EbookFormat
import com.riffle.core.models.LibraryItem
import com.riffle.core.models.Source
import com.riffle.shared.reader.IosPdfDownloader
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.useContents
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.test.runTest
import platform.CoreGraphics.CGRectMake
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSUUID
import platform.Foundation.create
import platform.Foundation.writeToFile
import platform.PDFKit.PDFDocument
import platform.PDFKit.PDFPage
import platform.PDFKit.kPDFDisplayBoxMediaBox
import platform.UIKit.UIImage
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Drives the real iOS implementations that replaced IosNoOpPdfRepository /
 * IosNoOpPdfPageCountExtractor / IosNoOpCoverImageCopier (issue #1065): PDFKit page counting
 * against a genuine generated PDF, the metrics cache contract Android's
 * ExtractPdfPageCountUseCase also honours, and a security-scoped cover copy.
 */
@OptIn(ExperimentalForeignApi::class)
class IosPdfAndCoverTest {

    private val roots = mutableListOf<String>()

    @AfterTest
    fun cleanup() {
        roots.forEach { NSFileManager.defaultManager.removeItemAtPath(it, error = null) }
    }

    private inner class TempFileStore : FileStore {
        private val root = NSTemporaryDirectory() + "pdfcover_test_" + NSUUID().UUIDString()

        init {
            roots += root
        }

        override fun resolve(namespace: String, relativePath: String): String {
            val base = "$root/$namespace"
            NSFileManager.defaultManager.createDirectoryAtPath(base, true, null, null)
            val full = if (relativePath.isEmpty()) base else "$base/$relativePath"
            full.substringBeforeLast('/', "").takeIf { it.isNotEmpty() }?.let {
                NSFileManager.defaultManager.createDirectoryAtPath(it, true, null, null)
            }
            return full
        }

        override fun exists(namespace: String, relativePath: String): Boolean =
            NSFileManager.defaultManager.fileExistsAtPath(resolve(namespace, relativePath))
    }

    private object NoopPositionStore : ReadingPositionStore {
        override suspend fun save(sourceId: String, itemId: String, payload: String) = Unit
        override suspend fun load(sourceId: String, itemId: String): String? = null
        override suspend fun loadLocalUpdatedAt(sourceId: String, itemId: String): Long = 0L
        override suspend fun loadLastSyncedAt(sourceId: String, itemId: String): Long = 0L
        override suspend fun updateLocalTimestamp(sourceId: String, itemId: String, millis: Long) = Unit
        override suspend fun acceptServer(sourceId: String, itemId: String, payload: String, serverStamp: Long) = Unit
        override suspend fun markSyncedAt(sourceId: String, itemId: String, stamp: Long) = Unit
    }

    private object NoopCatalogRegistry : CatalogRegistry {
        override suspend fun forActive() = null
        override suspend fun forSource(source: Source) = null
        override suspend fun forSourceId(sourceId: String) = null
    }

    private fun pdfRepo(fileStore: FileStore) =
        PdfRepositoryImpl(fileStore = fileStore, catalogRegistry = NoopCatalogRegistry, positionStore = NoopPositionStore)

    private fun downloader(fileStore: FileStore) =
        IosPdfDownloader(NoopCatalogRegistry, fileStore)

    private class SpyCoverStore : com.riffle.core.data.pdfcover.GeneratedPdfCoverStore {
        val requested = mutableListOf<Pair<String, String>>()
        override fun coverUrlIfPresent(sourceId: String, itemId: String): String? = null
        override fun requestGeneration(item: LibraryItem) {
            requested += item.sourceId to item.id
        }
        override suspend fun generate(item: LibraryItem): Boolean = false
        override val changes = kotlinx.coroutines.flow.MutableSharedFlow<Unit>()
    }

    private fun writeFile(path: String, bytes: ByteArray): Boolean {
        val data = bytes.usePinned { pinned ->
            NSData.create(bytes = pinned.addressOf(0), length = bytes.size.toULong())
        }
        return data.writeToFile(path, atomically = true)
    }

    private class RecordingMetricsRepository(
        private var stored: PublicationMetrics? = null,
    ) : PublicationMetricsRepository {
        var saves = 0
        override suspend fun get(sourceId: String, itemId: String): PublicationMetrics? = stored
        override suspend fun save(sourceId: String, itemId: String, metrics: PublicationMetrics) {
            stored = metrics
            saves++
        }
    }

    private fun item(inode: String? = "ino-1") = LibraryItem(
        id = "i1",
        sourceId = "s1",
        libraryId = "lib1",
        title = "Doc",
        author = "Author",
        coverUrl = null,
        readingProgress = 0f,
        isCached = false,
        isDownloaded = false,
        ebookFormat = EbookFormat.Pdf,
        ebookFileIno = inode,
    )

    /** Writes a real 3-page PDF so PDFKit has something genuine to count. */
    private fun writePdf(path: String, pages: Int): Boolean {
        val doc = PDFDocument()
        repeat(pages) { index -> doc.insertPage(PDFPage(), atIndex = index.toULong()) }
        val data = doc.dataRepresentation() ?: return false
        return data.writeToFile(path, atomically = true)
    }

    /** Writes a single-page PDF with an explicit media box so the page has real bounds to render. */
    private fun writePdfWithBounds(path: String, width: Double, height: Double): Boolean {
        val doc = PDFDocument()
        val page = PDFPage()
        page.setBounds(CGRectMake(0.0, 0.0, width, height), forBox = kPDFDisplayBoxMediaBox)
        doc.insertPage(page, atIndex = 0u)
        val data = doc.dataRepresentation() ?: return false
        return data.writeToFile(path, atomically = true)
    }

    @Test
    fun `pdf repository reports not downloaded until a file exists`() {
        val fileStore = TempFileStore()
        val repo = pdfRepo(fileStore)

        assertFalse(repo.isDownloaded("s1", "i1"))
        assertFalse(repo.isCached("s1", "i1"))
    }

    @Test
    fun `pdf repository sees a downloaded file and prefers it over the cache copy`() {
        val fileStore = TempFileStore()
        val repo = pdfRepo(fileStore)
        val downloadPath = fileStore.resolve("pdf-downloads", IosItemFiles.relativePath("s1", "i1", ".pdf"))
        assertTrue(writePdf(downloadPath, pages = 1), "precondition: wrote the PDF")

        assertTrue(repo.isDownloaded("s1", "i1"))
        assertFalse(repo.isCached("s1", "i1"))
    }

    @Test
    fun `page count extractor reads the real page count through PDFKit`() = runTest {
        val fileStore = TempFileStore()
        writePdf(fileStore.resolve("pdf-downloads", IosItemFiles.relativePath("s1", "i1", ".pdf")), pages = 3)
        val metrics = RecordingMetricsRepository()

        val count = IosPdfPageCountExtractor(downloader(fileStore), metrics).extract(item())

        assertEquals(3, count)
        assertEquals(1, metrics.saves, "a freshly computed count must be cached")
    }

    @Test
    fun `page count extractor reuses a cached count for the same file inode`() = runTest {
        val fileStore = TempFileStore()
        // No file on disk at all: only the cache can answer.
        val metrics = RecordingMetricsRepository(PublicationMetrics(ebookFileIno = "ino-1", pageCount = 11))

        val count = IosPdfPageCountExtractor(downloader(fileStore), metrics).extract(item(inode = "ino-1"))

        assertEquals(11, count)
        assertEquals(0, metrics.saves, "a cache hit must not re-save")
    }

    @Test
    fun `page count extractor ignores a cached count from a different file inode`() = runTest {
        val fileStore = TempFileStore()
        writePdf(fileStore.resolve("pdf-downloads", IosItemFiles.relativePath("s1", "i1", ".pdf")), pages = 2)
        val metrics = RecordingMetricsRepository(PublicationMetrics(ebookFileIno = "stale-ino", pageCount = 99))

        val count = IosPdfPageCountExtractor(downloader(fileStore), metrics).extract(item(inode = "ino-1"))

        assertEquals(2, count, "a re-uploaded file must be re-counted, not served from the stale entry")
    }

    @Test
    fun `page count extractor returns null when the pdf is not stored locally`() = runTest {
        val fileStore = TempFileStore()

        assertNull(IosPdfPageCountExtractor(downloader(fileStore), RecordingMetricsRepository()).extract(item()))
    }

    @Test
    fun `cover copier stores a picked image and returns a stable file url`() = runTest {
        val fileStore = TempFileStore()
        val sourcePath = NSTemporaryDirectory() + "cover_" + NSUUID().UUIDString() + ".jpg"
        roots += sourcePath
        assertTrue(writeFile(sourcePath, ByteArray(64) { 9 }), "precondition: wrote source image")

        val copied = IosCoverImageCopier(fileStore).invoke("s1", "i1", NSURL.fileURLWithPath(sourcePath).absoluteString!!)

        assertNotNull(copied)
        assertTrue(copied.startsWith("file://"), "expected a file URL, got $copied")
        val storedPath = NSURL.URLWithString(copied)?.path
        assertNotNull(storedPath)
        assertTrue(NSFileManager.defaultManager.fileExistsAtPath(storedPath), "the copy must exist on disk")
    }

    @Test
    fun `localPath requests cover generation on a cache hit`() = runTest {
        val fileStore = TempFileStore()
        writePdf(fileStore.resolve("pdf-cache", IosItemFiles.relativePath("s1", "i1", ".pdf")), pages = 1)
        val store = SpyCoverStore()
        val downloader = IosPdfDownloader(NoopCatalogRegistry, fileStore, generatedPdfCoverStore = store)

        val path = downloader.localPath(item())

        assertNotNull(path)
        assertEquals(listOf("s1" to "i1"), store.requested)
    }

    @Test
    fun `first page cover renderer writes a capped jpeg`() = runTest {
        val fileStore = TempFileStore()
        val pdfPath = fileStore.resolve("pdf-downloads", IosItemFiles.relativePath("s1", "i1", ".pdf"))
        assertTrue(writePdfWithBounds(pdfPath, width = 2000.0, height = 1000.0), "precondition: wrote the PDF")
        val outPath = fileStore.resolve(NS_PDF_COVERS, "s1/i1.jpg")

        val ok = IosPdfFirstPageCoverRenderer().renderFirstPageCover(pdfPath, outPath)

        assertTrue(ok, "renderer should report success")
        assertTrue(NSFileManager.defaultManager.fileExistsAtPath(outPath), "cover must exist on disk")
        val image = UIImage(contentsOfFile = outPath)
        assertNotNull(image)
        val longerEdge = image.size.useContents { maxOf(width, height) }
        assertTrue(longerEdge <= 1080.0, "longer edge must be capped at 1080, was $longerEdge")
    }

    @Test
    fun `first page cover renderer returns false for a non pdf`() = runTest {
        val fileStore = TempFileStore()
        val badPath = fileStore.resolve("pdf-cache", IosItemFiles.relativePath("s1", "bad", ".pdf"))
        assertTrue(writeFile(badPath, "this is not a pdf".encodeToByteArray()), "precondition")
        val outPath = fileStore.resolve(NS_PDF_COVERS, "s1/bad.jpg")

        assertFalse(IosPdfFirstPageCoverRenderer().renderFirstPageCover(badPath, outPath))
    }

    @Test
    fun `cover copier returns null for a missing source image`() = runTest {
        val copied = IosCoverImageCopier(TempFileStore())
            .invoke("s1", "i1", NSURL.fileURLWithPath(NSTemporaryDirectory() + "absent.jpg").absoluteString!!)

        assertNull(copied)
    }
}
