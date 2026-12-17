package com.riffle.feature.library

import com.riffle.core.domain.CbzDownloadResult
import com.riffle.core.domain.CbzRepository
import com.riffle.core.domain.EpubDownloadResult
import com.riffle.core.domain.EpubRepository
import com.riffle.core.domain.PdfDownloadResult
import com.riffle.core.domain.PdfRepository
import com.riffle.core.models.EbookFormat
import com.riffle.core.models.LibraryItem

fun ebookDownloadKey(sourceId: String, id: String) = "ebook:$sourceId:$id"

suspend fun downloadEbookItem(
    item: LibraryItem,
    epubRepository: EpubRepository,
    pdfRepository: PdfRepository,
    cbzRepository: CbzRepository,
    onProgress: (downloaded: Long, total: Long) -> Unit,
): DownloadState {
    val ok: Boolean = when (item.ebookFormat) {
        EbookFormat.Epub -> when (epubRepository.downloadEpub(item, onProgress)) {
            EpubDownloadResult.Success, EpubDownloadResult.AlreadyDownloaded -> true
            is EpubDownloadResult.NetworkError -> false
        }
        EbookFormat.Pdf -> when (pdfRepository.downloadPdf(item, onProgress)) {
            PdfDownloadResult.Success, PdfDownloadResult.AlreadyDownloaded -> true
            is PdfDownloadResult.NetworkError -> false
        }
        EbookFormat.Cbz -> when (cbzRepository.downloadCbz(item, onProgress)) {
            CbzDownloadResult.Success, CbzDownloadResult.AlreadyDownloaded -> true
            is CbzDownloadResult.NetworkError -> false
        }
        else -> return DownloadState.NotDownloaded
    }
    return if (ok) DownloadState.Downloaded else DownloadState.NotDownloaded
}
