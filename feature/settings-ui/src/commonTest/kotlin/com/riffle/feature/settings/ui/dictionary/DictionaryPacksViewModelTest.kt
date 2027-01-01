package com.riffle.feature.settings.ui.dictionary

import com.riffle.core.dictionary.DictionaryPackState
import com.riffle.core.dictionary.InstalledPack
import com.riffle.core.dictionary.LanguageCatalog
import com.riffle.core.dictionary.LanguageCatalogEntry
import com.riffle.core.dictionary.PackDownloaderInterface
import com.riffle.core.dictionary.PackStore
import com.riffle.feature.library.DefaultDownloadManager
import com.riffle.feature.library.DownloadState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private class FakePackDownloader(var result: Boolean = true) : PackDownloaderInterface {
    var downloadCalls = 0
    override suspend fun download(
        entry: LanguageCatalogEntry,
        onProgress: (downloaded: Long, total: Long) -> Unit,
    ): Boolean {
        downloadCalls++
        return result
    }
}

class DictionaryPacksViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @BeforeTest fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @AfterTest fun tearDown() {
        Dispatchers.resetMain()
    }

    private val installedFrench = InstalledPack(
        languageTag = "fr",
        packVersion = "2026-08-18",
        installedAt = 0L,
        sizeBytes = 120_000_000L,
        attributionHtml = "<a>Wiktionary</a>",
        licenseUrl = "https://cc.org",
    )

    @Test
    fun `catalog returns all LanguageCatalog entries`() {
        val vm = viewModel()
        assertEquals(LanguageCatalog.all, vm.catalog)
    }

    @Test
    fun `installedPacks reflects PackStore`() = runTest {
        val vm = viewModel(installed = listOf(installedFrench))
        advanceUntilIdle()
        assertEquals(1, vm.installedPacks.value.size)
        assertEquals("fr", vm.installedPacks.value[0].languageTag)
    }

    @Test
    fun `enqueueDownload starts download via DownloadManager`() = runTest {
        val downloader = FakePackDownloader(result = true)
        val vm = viewModel(downloader = downloader)
        val frEntry = LanguageCatalog.entryFor("fr")!!
        vm.enqueueDownload(frEntry)
        advanceUntilIdle()
        assertEquals(DownloadState.Downloaded, vm.downloadStates.value[DictionaryPacksViewModel.downloadKey("fr")])
    }

    @Test
    fun `enqueueDownload sets InProgress state while downloading`() = runTest {
        val downloader = FakePackDownloader(result = true)
        val vm = viewModel(downloader = downloader)
        val frEntry = LanguageCatalog.entryFor("fr")!!
        vm.enqueueDownload(frEntry)
        // State is InProgress immediately after start() before the coroutine runs
        assertTrue(vm.downloadStates.value[DictionaryPacksViewModel.downloadKey("fr")] is DownloadState.InProgress)
    }

    @Test
    fun `enqueueUpdate delegates for known language`() = runTest {
        val downloader = FakePackDownloader(result = true)
        val vm = viewModel(downloader = downloader)
        vm.enqueueUpdate("fr")
        advanceUntilIdle()
        assertEquals(1, downloader.downloadCalls)
    }

    @Test
    fun `enqueueUpdate is no-op for unknown language`() = runTest {
        val downloader = FakePackDownloader(result = true)
        val vm = viewModel(downloader = downloader)
        vm.enqueueUpdate("xx")
        advanceUntilIdle()
        assertEquals(0, downloader.downloadCalls)
    }

    @Test
    fun `download failure sets NotDownloaded state`() = runTest {
        val downloader = FakePackDownloader(result = false)
        val vm = viewModel(downloader = downloader)
        val frEntry = LanguageCatalog.entryFor("fr")!!
        vm.enqueueDownload(frEntry)
        advanceUntilIdle()
        assertEquals(DownloadState.NotDownloaded, vm.downloadStates.value[DictionaryPacksViewModel.downloadKey("fr")])
    }

    @Test
    fun `duplicate enqueueDownload while in progress is a no-op`() = runTest {
        val downloader = FakePackDownloader(result = true)
        val vm = viewModel(downloader = downloader)
        val frEntry = LanguageCatalog.entryFor("fr")!!
        vm.enqueueDownload(frEntry)
        vm.enqueueDownload(frEntry) // second tap while in progress
        advanceUntilIdle()
        assertEquals(1, downloader.downloadCalls)
    }

    @Test
    fun `cancelDownload clears in-progress download state`() = runTest {
        val vm = viewModel(downloader = FakePackDownloader(result = true))
        val frEntry = LanguageCatalog.entryFor("fr")!!
        val key = DictionaryPacksViewModel.downloadKey("fr")
        vm.enqueueDownload(frEntry)
        assertTrue(vm.downloadStates.value[key] is DownloadState.InProgress)
        vm.cancelDownload("fr")
        assertEquals(null, vm.downloadStates.value[key])
    }

    // --- Helpers ---

    private fun viewModel(
        installed: List<InstalledPack> = emptyList(),
        downloader: PackDownloaderInterface = FakePackDownloader(result = true),
    ): DictionaryPacksViewModel {
        val packStore = object : PackStore {
            override fun observeInstalledPacks(): Flow<List<InstalledPack>> = flowOf(installed)
            override fun observePackState(languageTag: String) = flowOf(DictionaryPackState.NOT_INSTALLED)
            override suspend fun deleteInstalledPack(languageTag: String) {}
        }
        val downloadManager = DefaultDownloadManager(CoroutineScope(testDispatcher))
        return DictionaryPacksViewModel(packStore, downloader, downloadManager)
    }
}
