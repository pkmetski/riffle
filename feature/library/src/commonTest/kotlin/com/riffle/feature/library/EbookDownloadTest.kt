package com.riffle.feature.library

import com.riffle.core.domain.CbzDownloadResult
import com.riffle.core.domain.CbzLocalSource
import com.riffle.core.domain.CbzOpenResult
import com.riffle.core.domain.CbzRepository
import com.riffle.core.domain.EpubDownloadResult
import com.riffle.core.domain.EpubRepository
import com.riffle.core.domain.PdfDownloadResult
import com.riffle.core.domain.PdfRepository
import com.riffle.core.models.EbookFormat
import com.riffle.core.models.LibraryItem
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

private fun item(format: EbookFormat) = LibraryItem(
    id = "42",
    libraryId = "lib",
    title = "t",
    author = "",
    coverUrl = null,
    readingProgress = 0f,
    isCached = false,
    isDownloaded = false,
    ebookFormat = format,
    sourceId = "src",
)

private class FakeEpubRepository(private val result: EpubDownloadResult) : EpubRepository {
    override suspend fun downloadEpub(item: LibraryItem, onProgress: (Long, Long) -> Unit) = result
    override suspend fun removeDownload(sourceId: String, itemId: String) = Unit
    override fun isDownloaded(sourceId: String, itemId: String) = false
    override fun isCached(sourceId: String, itemId: String) = false
    override suspend fun saveReadingPosition(sourceId: String, itemId: String, cfi: String) = Unit
}

private class FakePdfRepository(private val result: PdfDownloadResult) : PdfRepository {
    override suspend fun downloadPdf(item: LibraryItem, onProgress: (Long, Long) -> Unit) = result
    override suspend fun removeDownload(sourceId: String, itemId: String) = Unit
    override fun isDownloaded(sourceId: String, itemId: String) = false
    override fun isCached(sourceId: String, itemId: String) = false
    override suspend fun saveReadingPosition(sourceId: String, itemId: String, locatorJson: String) = Unit
}

private class FakeCbzRepository(private val result: CbzDownloadResult) : CbzRepository {
    override suspend fun openCbz(item: LibraryItem): CbzOpenResult = error("unused")
    override suspend fun downloadCbz(item: LibraryItem, onProgress: (Long, Long) -> Unit) = result
    override suspend fun removeDownload(sourceId: String, itemId: String) = Unit
    override fun isDownloaded(sourceId: String, itemId: String) = false
    override fun isCached(sourceId: String, itemId: String) = false
    override suspend fun saveReadingPosition(sourceId: String, itemId: String, locatorJson: String) = Unit
    override suspend fun supportsStreaming(sourceId: String) = false
    override suspend fun fetchStreamingPageImage(sourceId: String, itemId: String, pageIndex: Int, maxWidth: Int?): ByteArray = error("unused")
    override suspend fun awaitCachedSource(item: LibraryItem): CbzLocalSource? = null
}

class EbookDownloadTest {

    @Test
    fun ebookDownloadKeyMatchesLegacyFormat() {
        assertEquals("ebook:src:42", ebookDownloadKey("src", "42"))
    }

    @Test
    fun epubSuccessMapsToDownloaded() = runTest {
        val state = downloadEbookItem(
            item(EbookFormat.Epub),
            FakeEpubRepository(EpubDownloadResult.Success),
            FakePdfRepository(PdfDownloadResult.Success),
            FakeCbzRepository(CbzDownloadResult.Success),
        ) { _, _ -> }
        assertEquals(DownloadState.Downloaded, state)
    }

    @Test
    fun cbzNetworkErrorMapsToNotDownloaded() = runTest {
        val state = downloadEbookItem(
            item(EbookFormat.Cbz),
            FakeEpubRepository(EpubDownloadResult.Success),
            FakePdfRepository(PdfDownloadResult.Success),
            FakeCbzRepository(CbzDownloadResult.NetworkError(RuntimeException())),
        ) { _, _ -> }
        assertEquals(DownloadState.NotDownloaded, state)
    }

    @Test
    fun unsupportedFormatMapsToNotDownloaded() = runTest {
        val state = downloadEbookItem(
            item(EbookFormat.Unsupported),
            FakeEpubRepository(EpubDownloadResult.Success),
            FakePdfRepository(PdfDownloadResult.Success),
            FakeCbzRepository(CbzDownloadResult.Success),
        ) { _, _ -> }
        assertEquals(DownloadState.NotDownloaded, state)
    }
}
