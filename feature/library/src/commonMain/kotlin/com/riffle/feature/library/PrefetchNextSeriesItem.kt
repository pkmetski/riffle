package com.riffle.feature.library

import com.riffle.core.domain.AutoDownloadNextInSeriesPreferencesStore
import com.riffle.core.domain.CbzRepository
import com.riffle.core.domain.ConnectivityObserver
import com.riffle.core.domain.EpubRepository
import com.riffle.core.domain.LibraryObserver
import com.riffle.core.domain.PdfRepository
import com.riffle.core.models.EbookFormat
import kotlinx.coroutines.flow.first

fun interface NextSeriesPrefetcher {
    suspend operator fun invoke(openedItemId: String)
}

class PrefetchNextSeriesItem(
    private val preferences: AutoDownloadNextInSeriesPreferencesStore,
    private val libraryObserver: LibraryObserver,
    private val connectivity: ConnectivityObserver,
    private val downloadManager: DownloadManager,
    private val epubRepository: EpubRepository,
    private val pdfRepository: PdfRepository,
    private val cbzRepository: CbzRepository,
) : NextSeriesPrefetcher {
    override suspend fun invoke(openedItemId: String) {
        if (!preferences.enabled.first()) return
        if (!connectivity.isOnline.value || connectivity.isMetered()) return

        val opened = libraryObserver.getItem(openedItemId) ?: return
        val seriesId = libraryObserver.getSeriesIdForItem(opened.sourceId, opened.id) ?: return
        val next = nextInSeriesAfter(libraryObserver.observeSeriesItems(seriesId).first(), opened.id) ?: return
        if (next.ebookFormat != EbookFormat.Epub && next.ebookFormat != EbookFormat.Cbz) return
        if (next.isDownloaded) return

        val key = ebookDownloadKey(next.sourceId, next.id)
        val current = downloadManager.states.value[key]
        if (current is DownloadState.InProgress || current == DownloadState.Downloaded) return

        downloadManager.start(key) { onProgress ->
            downloadEbookItem(next, epubRepository, pdfRepository, cbzRepository, onProgress)
        }
    }
}
