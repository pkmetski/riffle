package com.riffle.feature.library

import com.riffle.core.domain.ConnectivityObserver
import com.riffle.core.domain.DispatcherProvider
import com.riffle.core.domain.LibraryItemOfflineAvailability
import com.riffle.core.domain.LibraryObserver
import com.riffle.core.domain.SourceRepository
import com.riffle.core.domain.TokenStorage
import com.riffle.core.models.Collection
import com.riffle.core.models.EbookFormat
import com.riffle.core.models.Library
import com.riffle.core.models.LibraryItem
import com.riffle.core.models.Series
import com.riffle.core.models.Source
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The expanded "See all" section screen must apply the same offline filter as the collapsed
 * shelf — otherwise tapping "+N more" offline reveals items that are not available offline and
 * cannot be opened. Regression for the in-progress "X more" offline leak.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LibrarySectionViewModelOfflineTest {

    private val testDispatcher = StandardTestDispatcher()

    @BeforeTest fun setUp() { Dispatchers.setMain(testDispatcher) }
    @AfterTest fun tearDown() { Dispatchers.resetMain() }

    // One flow per section source so each test can drive exactly the section type it builds a VM for,
    // proving the offline filter is applied uniformly regardless of section type.
    private val sectionFlow = MutableStateFlow<List<LibraryItem>>(emptyList())

    private class FakeConnectivityObserver(online: Boolean = true) : ConnectivityObserver {
        val state = MutableStateFlow(online)
        override val isOnline: StateFlow<Boolean> = state
    }

    private fun fakeObserver(): LibraryObserver = object : LibraryObserver {
        override fun observeLibraries(): Flow<List<Library>> = MutableStateFlow(emptyList())
        override fun observeLibraries(sourceId: String): Flow<List<Library>> = MutableStateFlow(emptyList())
        override fun observeLibraryItems(libraryId: String): Flow<List<LibraryItem>> = MutableStateFlow(emptyList())
        override fun observeUngroupedLibraryItems(libraryId: String): Flow<List<LibraryItem>> = MutableStateFlow(emptyList())
        override fun observeInProgressItems(libraryId: String): Flow<List<LibraryItem>> = sectionFlow
        override fun observeFinishedItems(libraryId: String): Flow<List<LibraryItem>> = sectionFlow
        override fun observeRecentlyAddedItems(libraryId: String): Flow<List<LibraryItem>> = sectionFlow
        override fun observeAllBooks(libraryId: String): Flow<List<LibraryItem>> = sectionFlow
        override fun observeSeries(libraryId: String): Flow<List<Series>> = MutableStateFlow(emptyList())
        override fun observeCollections(libraryId: String): Flow<List<Collection>> = MutableStateFlow(emptyList())
        override fun observeSeriesItems(seriesId: String): Flow<List<LibraryItem>> = MutableStateFlow(emptyList())
        override fun observeContinueSeriesItems(libraryId: String): Flow<List<LibraryItem>> = MutableStateFlow(emptyList())
        override fun observeCollectionItems(collectionId: String): Flow<List<LibraryItem>> = MutableStateFlow(emptyList())
        override suspend fun getItem(itemId: String): LibraryItem? = null
        override fun observeItem(itemId: String): Flow<LibraryItem?> = MutableStateFlow<LibraryItem?>(null)
        override suspend fun getItem(sourceId: String, itemId: String): LibraryItem? = null
        override suspend fun getLibrary(libraryId: String): Library? = null
        override suspend fun getSeriesIdForItem(sourceId: String, itemId: String): String? = null
    }

    private val noOpSourceRepo = object : SourceRepository {
        override fun observeAll(): Flow<List<Source>> = MutableStateFlow(emptyList())
        override suspend fun getActive(): Source? = null
        override suspend fun commit(pending: com.riffle.core.domain.PendingSource, hiddenLibraryIds: Set<String>): com.riffle.core.domain.CommitSourceResult =
            throw UnsupportedOperationException()
        override suspend fun setActive(sourceId: String) {}
        override suspend fun remove(sourceId: String) {}
        override suspend fun getSourceVersion(sourceId: String): String? = null
    }

    private val noOpTokenStorage = object : TokenStorage {
        override suspend fun saveToken(sourceId: String, token: String) {}
        override suspend fun getToken(sourceId: String): String? = null
        override suspend fun deleteToken(sourceId: String) {}
    }

    private fun makeVm(
        sectionType: LibrarySectionType = LibrarySectionType.IN_PROGRESS,
        connectivityObserver: ConnectivityObserver = FakeConnectivityObserver(),
        downloadedIds: Set<String> = emptySet(),
    ) = LibrarySectionViewModel(
        libraryId = "lib-1",
        sectionType = sectionType,
        libraryObserver = fakeObserver(),
        sourceRepository = noOpSourceRepo,
        tokenStorage = noOpTokenStorage,
        offlineAvailability = object : LibraryItemOfflineAvailability {
            override fun isAvailableOffline(item: LibraryItem): Boolean = item.id in downloadedIds
        },
        connectivityObserver = connectivityObserver,
        dispatchers = object : DispatcherProvider {
            override val main = testDispatcher
            override val mainImmediate = testDispatcher
            override val io = testDispatcher
            override val default = testDispatcher
        },
    )

    private fun item(id: String) = LibraryItem(
        id = id, libraryId = "lib-1", title = id, author = "Author", coverUrl = null,
        readingProgress = 0.5f, isCached = false, isDownloaded = false, ebookFormat = EbookFormat.Epub,
    )

    @Test
    fun whenOnlineAllInProgressItemsAreReturned() = runTest {
        val vm = makeVm(connectivityObserver = FakeConnectivityObserver(online = true))
        backgroundScope.launch { vm.items.collect {} }
        sectionFlow.value = listOf(item("a"), item("b"), item("c"))
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf(item("a"), item("b"), item("c")), vm.items.value)
    }

    @Test
    fun whenOfflineOnlyLocallyAvailableItemsAreReturned() = runTest {
        val vm = makeVm(connectivityObserver = FakeConnectivityObserver(online = false), downloadedIds = setOf("a"))
        backgroundScope.launch { vm.items.collect {} }
        sectionFlow.value = listOf(item("a"), item("b"), item("c"))
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf(item("a")), vm.items.value)
    }

    @Test
    fun whenOfflineAndNothingDownloadedTheListIsEmpty() = runTest {
        val vm = makeVm(connectivityObserver = FakeConnectivityObserver(online = false))
        backgroundScope.launch { vm.items.collect {} }
        sectionFlow.value = listOf(item("a"), item("b"))
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(emptyList<LibraryItem>(), vm.items.value)
    }

    @Test
    fun itemsRefilterWhenConnectivityChangesFromOfflineToOnline() = runTest {
        val connectivity = FakeConnectivityObserver(online = false)
        val vm = makeVm(connectivityObserver = connectivity, downloadedIds = setOf("a"))
        backgroundScope.launch { vm.items.collect {} }
        sectionFlow.value = listOf(item("a"), item("b"))
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf(item("a")), vm.items.value)

        connectivity.state.value = true
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf(item("a"), item("b")), vm.items.value)
    }

    // The offline filter must apply to every expanded section, not just In Progress — the "See all"
    // screen is reached from Finished, Recently added and All books too, and from web-source browse.
    @Test
    fun offlineFilterAppliesToEverySectionTypeThatExpands() = runTest {
        val expandableSections = listOf(
            LibrarySectionType.IN_PROGRESS,
            LibrarySectionType.FINISHED,
            LibrarySectionType.RECENTLY_ADDED,
            LibrarySectionType.ALL_BOOKS,
        )
        for (sectionType in expandableSections) {
            sectionFlow.value = emptyList()
            val vm = makeVm(
                sectionType = sectionType,
                connectivityObserver = FakeConnectivityObserver(online = false),
                downloadedIds = setOf("a"),
            )
            backgroundScope.launch { vm.items.collect {} }
            sectionFlow.value = listOf(item("a"), item("b"), item("c"))
            testDispatcher.scheduler.advanceUntilIdle()
            assertEquals(listOf(item("a")), vm.items.value, "offline filter missing for $sectionType")
        }
    }
}
