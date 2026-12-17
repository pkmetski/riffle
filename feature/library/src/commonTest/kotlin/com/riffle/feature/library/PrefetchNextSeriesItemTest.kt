package com.riffle.feature.library

import com.riffle.core.models.EbookFormat
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PrefetchNextSeriesItemTest {

    private fun prefetcher(
        enabled: Boolean = true,
        online: Boolean = true,
        metered: Boolean = false,
        opened: com.riffle.core.models.LibraryItem = prefetchItem("a"),
        seriesId: String? = "s1",
        seriesItems: List<com.riffle.core.models.LibraryItem> = listOf(prefetchItem("a"), prefetchItem("b")),
        downloadManager: RecordingDownloadManager = RecordingDownloadManager(),
    ): Pair<PrefetchNextSeriesItem, RecordingDownloadManager> {
        val items = (seriesItems + opened).associateBy { it.sourceId to it.id }
        val seriesIdMap = if (seriesId != null) mapOf((opened.sourceId to opened.id) to seriesId) else emptyMap()
        val observer = PrefetchFakeLibraryObserver(
            itemsBySourceAndId = items,
            seriesIdByItem = seriesIdMap,
            seriesItems = if (seriesId != null) mapOf(seriesId to seriesItems) else emptyMap(),
        )
        val useCase = PrefetchNextSeriesItem(
            FakeAutoDownloadStore(enabled),
            observer,
            FakeConnectivity(online = online, metered = metered),
            downloadManager,
            FakeEpubRepo(),
            FakePdfRepo(),
            FakeCbzRepo(),
        )
        return useCase to downloadManager
    }

    @Test
    fun prefetchesExactlyNextItemOnHappyPath() = runTest {
        val (useCase, dm) = prefetcher()
        useCase("a")
        assertEquals(listOf("ebook:src:b"), dm.startedKeys)
    }

    @Test
    fun doesNothingWhenToggleOff() = runTest {
        val (useCase, dm) = prefetcher(enabled = false)
        useCase("a")
        assertTrue(dm.startedKeys.isEmpty())
    }

    @Test
    fun doesNothingWhenOffline() = runTest {
        val (useCase, dm) = prefetcher(online = false)
        useCase("a")
        assertTrue(dm.startedKeys.isEmpty())
    }

    @Test
    fun doesNothingWhenMetered() = runTest {
        val (useCase, dm) = prefetcher(metered = true)
        useCase("a")
        assertTrue(dm.startedKeys.isEmpty())
    }

    @Test
    fun doesNothingWhenItemNotInSeries() = runTest {
        val (useCase, dm) = prefetcher(seriesId = null)
        useCase("a")
        assertTrue(dm.startedKeys.isEmpty())
    }

    @Test
    fun doesNothingWhenCurrentIsLastInSeries() = runTest {
        val (useCase, dm) = prefetcher(seriesItems = listOf(prefetchItem("a")))
        useCase("a")
        assertTrue(dm.startedKeys.isEmpty())
    }

    @Test
    fun doesNothingWhenNextAlreadyDownloaded() = runTest {
        val (useCase, dm) = prefetcher(
            seriesItems = listOf(prefetchItem("a"), prefetchItem("b", isDownloaded = true)),
        )
        useCase("a")
        assertTrue(dm.startedKeys.isEmpty())
    }

    @Test
    fun doesNothingWhenNextIsUnsupportedFormat() = runTest {
        val (useCase, dm) = prefetcher(
            seriesItems = listOf(prefetchItem("a"), prefetchItem("b", format = EbookFormat.Unsupported)),
        )
        useCase("a")
        assertTrue(dm.startedKeys.isEmpty())
    }

    @Test
    fun doesNothingWhenNextIsPdf() = runTest {
        val (useCase, dm) = prefetcher(
            seriesItems = listOf(prefetchItem("a"), prefetchItem("b", format = EbookFormat.Pdf)),
        )
        useCase("a")
        assertTrue(dm.startedKeys.isEmpty())
    }

    @Test
    fun doesNothingWhenNextAlreadyInProgress() = runTest {
        val dm = RecordingDownloadManager()
        dm.seedState("ebook:src:b", DownloadState.InProgress(10))
        val (useCase, _) = prefetcher(downloadManager = dm)
        useCase("a")
        assertTrue(dm.startedKeys.isEmpty())
    }
}
