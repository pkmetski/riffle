package com.riffle.feature.library

import com.riffle.core.domain.AudioDownloadResult
import com.riffle.core.domain.AudiobookCacheRepository
import com.riffle.core.domain.AudiobookChapter
import com.riffle.core.domain.AudiobookChapterCacheRepository
import com.riffle.core.domain.AudiobookDownloadRepository
import com.riffle.core.domain.AudiobookDownloadResult
import com.riffle.core.domain.AudiobookPositionStore
import com.riffle.core.domain.AudiobookSession
import com.riffle.core.domain.CbzDownloadResult
import com.riffle.core.domain.CbzLocalSource
import com.riffle.core.domain.CbzRepository
import com.riffle.core.domain.EbookCfiTranslator
import com.riffle.core.domain.EbookCfiTranslatorFactory
import com.riffle.core.domain.LibraryMutator
import com.riffle.core.domain.LibraryRefreshResult
import com.riffle.core.domain.LibraryRefresher
import com.riffle.core.domain.ReadaloudAudioRepository
import com.riffle.core.domain.ReadaloudLinkRepository
import com.riffle.core.domain.ReadingSessionRepository
import com.riffle.core.domain.usecase.RecordItemOpened
import com.riffle.core.domain.usecase.UpdateReadingProgress
import com.riffle.core.models.AudiobookIdentityResult
import com.riffle.core.models.LibraryItem
import com.riffle.core.models.ProgressSyncCycleResult
import com.riffle.core.models.ReadaloudLink
import com.riffle.core.models.SessionPayload
import com.riffle.core.models.SyncSessionResult
import com.riffle.core.models.TocEntry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf

internal object NoopLibraryMutator : LibraryMutator {
    override suspend fun markItemOpened(itemId: String) = Unit
    override suspend fun currentReadingProgress(itemId: String): Float? = null
    override suspend fun currentReadingProgress(sourceId: String, itemId: String): Float? = null
    override suspend fun updateReadingProgress(itemId: String, progress: Float) = Unit
    override suspend fun updateReadingProgress(sourceId: String, itemId: String, progress: Float) = Unit
    override suspend fun deleteItem(sourceId: String, itemId: String) = Unit
}

internal object NoopReadingSessionRepository : ReadingSessionRepository {
    override suspend fun syncProgress(itemId: String, payload: SessionPayload) = SyncSessionResult.Success
    override suspend fun runSyncCycle(itemId: String, payload: SessionPayload, sourceId: String?) = ProgressSyncCycleResult.InSync
    override suspend fun markFinished(sourceId: String, itemId: String, finished: Boolean) = Unit
    override suspend fun touchOpenTimestamp(itemId: String) = Unit
}

internal object DetailNoopLibraryRefresher : LibraryRefresher {
    override suspend fun refreshLibraries() = LibraryRefreshResult.Success
    override suspend fun refreshLibraryItems(libraryId: String) = LibraryRefreshResult.Success
    override suspend fun refreshSeries(libraryId: String) = LibraryRefreshResult.Success
    override suspend fun refreshCollections(libraryId: String) = LibraryRefreshResult.Success
    override suspend fun refreshItemProgress(sourceId: String, itemId: String) = LibraryRefreshResult.Success
}

internal class NoopUpdateReadingProgress(
    val calls: MutableList<Pair<String, Float>> = mutableListOf(),
    val sourcedCalls: MutableList<Triple<String, String, Float>> = mutableListOf(),
) : UpdateReadingProgress(NoopLibraryMutator) {
    override suspend fun invoke(itemId: String, progress: Float) { calls += itemId to progress }
    override suspend fun invoke(sourceId: String, itemId: String, progress: Float) {
        sourcedCalls += Triple(sourceId, itemId, progress)
        calls += itemId to progress
    }
}

internal class NoopRecordItemOpened(
    val openedIds: MutableList<String> = mutableListOf(),
) : RecordItemOpened(NoopLibraryMutator, NoopReadingSessionRepository) {
    override suspend fun invoke(itemId: String) { openedIds += itemId }
}

internal object NoopCbzRepositoryFake : CbzRepository {
    override suspend fun openCbz(item: LibraryItem) = error("unused in test")
    override suspend fun downloadCbz(item: LibraryItem, onProgress: (downloaded: Long, total: Long) -> Unit) = error("unused in test")
    override suspend fun removeDownload(sourceId: String, itemId: String) = error("unused in test")
    override fun isDownloaded(sourceId: String, itemId: String) = false
    override fun isCached(sourceId: String, itemId: String) = false
    override suspend fun saveReadingPosition(sourceId: String, itemId: String, locatorJson: String) = error("unused in test")
    override suspend fun supportsStreaming(sourceId: String): Boolean = false
    override suspend fun fetchStreamingPageImage(sourceId: String, itemId: String, pageIndex: Int, maxWidth: Int?): ByteArray = error("unused in test")
    override suspend fun awaitCachedSource(item: LibraryItem): CbzLocalSource? = null
}

internal class NoopCbzRepository(
    private val downloaded: Boolean = false,
    private val cached: Boolean = false,
    private val downloadResult: CbzDownloadResult? = null,
) : CbzRepository {
    override suspend fun openCbz(item: LibraryItem) = error("unused in test")
    override suspend fun downloadCbz(
        item: LibraryItem,
        onProgress: (downloaded: Long, total: Long) -> Unit,
    ) = downloadResult ?: error("unused in test")
    override suspend fun removeDownload(sourceId: String, itemId: String) = error("unused in test")
    override fun isDownloaded(sourceId: String, itemId: String) = downloaded
    override fun isCached(sourceId: String, itemId: String) = cached
    override suspend fun saveReadingPosition(sourceId: String, itemId: String, locatorJson: String) = error("unused in test")
    override suspend fun supportsStreaming(sourceId: String): Boolean = false
    override suspend fun fetchStreamingPageImage(sourceId: String, itemId: String, pageIndex: Int, maxWidth: Int?): ByteArray = error("unused in test")
    override suspend fun awaitCachedSource(item: LibraryItem): CbzLocalSource? = null
}

internal object NoopReadaloudAudioRepository : ReadaloudAudioRepository {
    override fun isAudioAvailable(sourceId: String, itemId: String): Boolean = false
    override suspend fun probeSizeBytes(sourceId: String, itemId: String): Long? = null
    override suspend fun downloadAudio(sourceId: String, bookId: String, onProgress: (Long, Long) -> Unit): AudioDownloadResult =
        AudioDownloadResult.Success
    override suspend fun removeAudio(sourceId: String, itemId: String): Long = 0L
}

internal object DetailNoopReadaloudLinkRepository : ReadaloudLinkRepository {
    override fun observeAll(): Flow<List<ReadaloudLink>> = flowOf(emptyList())
    override fun observeLinkedAbsItemIds(): Flow<Set<String>> = flowOf(emptySet())
    override suspend fun findByAbsItem(absSourceId: String, absLibraryItemId: String): ReadaloudLink? = null
    override suspend fun findByStorytellerBook(storytellerSourceId: String, storytellerBookId: String): List<ReadaloudLink> = emptyList()
    override suspend fun unlinkAbsItem(absSourceId: String, absLibraryItemId: String) = Unit
    override suspend fun countForSource(sourceId: String): Int = 0
    override suspend fun updateIdentityResult(absSourceId: String, absLibraryItemId: String, result: AudiobookIdentityResult) = Unit
}

internal object NoopAudiobookDownloadRepository : AudiobookDownloadRepository {
    override fun isDownloaded(sourceId: String, itemId: String): Boolean = false
    override fun localSession(sourceId: String, itemId: String): AudiobookSession? = null
    override suspend fun download(
        sourceId: String,
        itemId: String,
        onProgress: (downloaded: Long, total: Long) -> Unit,
    ): AudiobookDownloadResult = AudiobookDownloadResult.Success
    override suspend fun remove(sourceId: String, itemId: String): Long = 0L
}

internal object NoopAudiobookCacheRepository : AudiobookCacheRepository {
    override fun isCached(sourceId: String, itemId: String): Boolean = false
    override fun localSession(sourceId: String, itemId: String): AudiobookSession? = null
    override suspend fun awaitCachedAudiobook(sourceId: String, itemId: String, session: AudiobookSession) = Unit
    override suspend fun remove(sourceId: String, itemId: String): Long = 0L
}

internal class NoopEbookCfiTranslatorFactory : EbookCfiTranslatorFactory {
    override fun forItem(sourceId: String, itemId: String): EbookCfiTranslator? = null
}

internal class NoopAudiobookPositionStore : AudiobookPositionStore {
    override suspend fun save(sourceId: String, itemId: String, payload: Double) = Unit
    override suspend fun load(sourceId: String, itemId: String): Double? = null
    override suspend fun loadLocalUpdatedAt(sourceId: String, itemId: String): Long = 0L
    override suspend fun loadLastSyncedAt(sourceId: String, itemId: String): Long = 0L
    override suspend fun updateLocalTimestamp(sourceId: String, itemId: String, millis: Long) = Unit
    override suspend fun acceptServer(sourceId: String, itemId: String, payload: Double, serverStamp: Long) = Unit
    override suspend fun markSyncedAt(sourceId: String, itemId: String, stamp: Long) = Unit
}

internal class NoopEpubTocExtractor : EpubTocExtractor {
    override suspend fun extract(item: LibraryItem): List<TocEntry> = emptyList()
    override suspend fun extractDetails(item: LibraryItem, temporary: Boolean): EpubDetails = EpubDetails(emptyList(), null)
}

internal class NoopPdfPageCountExtractor : PdfPageCountExtractor {
    override suspend fun extract(item: LibraryItem): Int? = null
}

internal class NoopCoverImageCopier : CoverImageCopier {
    override suspend fun invoke(sourceId: String, sourceItemId: String, contentUriString: String): String? = null
}

internal class RecordingLocalFileMetadataOverrideSaver : LocalFileMetadataOverrideSaver {
    var lastUpsertedCoverUrl: String? = null
    var invoked = false
    override suspend fun invoke(
        sourceId: String,
        sourceItemId: String,
        title: String?,
        author: String?,
        seriesName: String?,
        seriesIndex: Double?,
        coverUrl: String?,
    ) {
        invoked = true
        lastUpsertedCoverUrl = coverUrl
    }
}

internal class NoopLocalFileMetadataOverrideSaver : LocalFileMetadataOverrideSaver {
    override suspend fun invoke(
        sourceId: String,
        sourceItemId: String,
        title: String?,
        author: String?,
        seriesName: String?,
        seriesIndex: Double?,
        coverUrl: String?,
    ) = Unit
}

internal class FakeAudiobookChapterCacheRepository(
    private val chapters: List<AudiobookChapter> = emptyList(),
) : AudiobookChapterCacheRepository {
    override suspend fun getCachedChapters(sourceId: String, itemId: String): List<AudiobookChapter>? = chapters.ifEmpty { null }
    override suspend fun getStaleCachedChapters(sourceId: String, itemId: String): List<AudiobookChapter>? = chapters.ifEmpty { null }
    override suspend fun fetchAndCacheChapters(sourceId: String, itemId: String): List<AudiobookChapter> = chapters
}

internal fun noopFetchAudiobookChaptersUseCase() = FetchAudiobookChaptersUseCase(FakeAudiobookChapterCacheRepository())

internal class RecordingWebSourceLibraryItemUpserter : WebSourceLibraryItemUpserter {
    val upserts = mutableListOf<Pair<String, com.riffle.core.catalog.CatalogItem>>()
    override suspend fun upsert(sourceId: String, item: com.riffle.core.catalog.CatalogItem) {
        upserts += sourceId to item
    }
}

internal object NoopSourceRepository : com.riffle.core.domain.SourceRepository {
    override fun observeAll(): Flow<List<com.riffle.core.models.Source>> = flowOf(emptyList())
    override suspend fun getActive(): com.riffle.core.models.Source? = null
    override suspend fun commit(
        pending: com.riffle.core.domain.PendingSource,
        hiddenLibraryIds: Set<String>,
    ): com.riffle.core.domain.CommitSourceResult = throw UnsupportedOperationException()
    override suspend fun setActive(sourceId: String) = Unit
    override suspend fun remove(sourceId: String) = Unit
    override suspend fun getSourceVersion(sourceId: String): String? = null
}

internal class NoopMarkReadAcrossDimensions : com.riffle.core.domain.usecase.MarkReadAcrossDimensions(
    NoopLibraryMutator,
    NoopReadingSessionRepository,
    DetailNoopReadaloudLinkRepository,
    NoopSourceRepository,
) {
    val calls = mutableListOf<Triple<String, String, Boolean>>()
    override suspend fun invoke(sourceId: String, itemId: String, finished: Boolean) { calls += Triple(sourceId, itemId, finished) }
}

internal class CountingEpubTocExtractor(private val details: EpubDetails) : EpubTocExtractor {
    var extractDetailsCalls = 0
    override suspend fun extract(item: LibraryItem): List<TocEntry> = details.tocEntries
    override suspend fun extractDetails(item: LibraryItem, temporary: Boolean): EpubDetails {
        extractDetailsCalls++
        return details
    }
}

internal class CountingPdfPageCountExtractor(private val value: Int?) : PdfPageCountExtractor {
    var extractCalls = 0
    override suspend fun extract(item: LibraryItem): Int? {
        extractCalls++
        return value
    }
}

internal class CountingAudiobookChapterCacheRepository(
    private val chapters: List<AudiobookChapter> = emptyList(),
) : AudiobookChapterCacheRepository {
    var getCachedCalls = 0
    override suspend fun getCachedChapters(sourceId: String, itemId: String): List<AudiobookChapter>? {
        getCachedCalls++
        return chapters.ifEmpty { null }
    }
    override suspend fun getStaleCachedChapters(sourceId: String, itemId: String): List<AudiobookChapter>? = chapters.ifEmpty { null }
    override suspend fun fetchAndCacheChapters(sourceId: String, itemId: String): List<AudiobookChapter> = chapters
}

/** A commonMain-safe stand-in for java.io.IOException, used where tests only need a Failure cause. */
internal class TestIOException(message: String = "io") : Exception(message)
