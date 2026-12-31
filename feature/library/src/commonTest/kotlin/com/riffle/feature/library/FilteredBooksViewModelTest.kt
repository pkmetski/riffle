package com.riffle.feature.library

import androidx.lifecycle.SavedStateHandle
import com.riffle.core.domain.LibraryItemOfflineAvailability
import com.riffle.core.domain.LibraryObserver
import com.riffle.core.domain.PendingSource
import com.riffle.core.domain.ReadaloudLinkRepository
import com.riffle.core.domain.SourceReachabilityObserver
import com.riffle.core.domain.SourceRepository
import com.riffle.core.domain.TokenStorage
import com.riffle.core.models.AudiobookIdentityResult
import com.riffle.core.models.Collection
import com.riffle.core.models.EbookFormat
import com.riffle.core.models.Library
import com.riffle.core.models.LibraryItem
import com.riffle.core.models.ReadaloudLink
import com.riffle.core.models.Series
import com.riffle.core.models.Source
import com.riffle.core.models.SourceUrl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Pins the Riffle-source facet fix: the aggregated Riffle view shows items from every Source, so a
 * facet tap must resolve against the tapped item's own Source — not the DB's active Source. Before
 * the fix the ViewModel read the active-Source-scoped `observeLibraryItems`, so tapping author/year
 * on a non-active-Source item returned nothing. Runs on iOS too via `iosSimulatorArm64Test`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class FilteredBooksViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @BeforeTest fun setUp() { Dispatchers.setMain(testDispatcher) }

    @AfterTest fun tearDown() { Dispatchers.resetMain() }

    private fun item(id: String, sourceId: String, author: String) = LibraryItem(
        id = id, libraryId = "lib1", title = id, author = author,
        coverUrl = null, readingProgress = 0f, isCached = false, isDownloaded = false,
        ebookFormat = EbookFormat.Epub, sourceId = sourceId,
    )

    private fun viewModel(
        observer: LibraryObserver,
        sourceId: String,
    ) = FilteredBooksViewModel(
        savedStateHandle = SavedStateHandle(
            mapOf(
                FilteredBooksViewModel.ROUTE_ARG_LIBRARY_ID to "lib1",
                FilteredBooksViewModel.ROUTE_ARG_SOURCE_ID to sourceId,
                FilteredBooksViewModel.ROUTE_ARG_FACET_TYPE to FacetType.AUTHOR.name,
                FilteredBooksViewModel.ROUTE_ARG_FACET_VALUE to "Herbert",
            ),
        ),
        libraryObserver = observer,
        sourceRepository = FakeSourceRepository(activeSourceId = "abs"),
        tokenStorage = FakeTokenStorage,
        offlineAvailability = AlwaysOffline,
        reachabilityObserver = FakeReachability(reachable = true),
        readaloudLinkRepository = EmptyReadaloudLinks,
    )

    // Subscribes to the WhileSubscribed `items` flow and drains the scheduler so the assertion sees
    // the computed value — including the empty list, so a reverted fix fails deterministically
    // rather than hanging on `first { it.isNotEmpty() }`.
    private fun TestScope.resultsOf(vm: FilteredBooksViewModel): List<LibraryItem> {
        var latest: List<LibraryItem> = emptyList()
        val job = launch { vm.items.collect { latest = it } }
        advanceUntilIdle()
        job.cancel()
        return latest
    }

    @Test
    fun facetResolvesAgainstTappedItemSource_notActiveSource() = runTest {
        // Active Source is "abs" and has no matching author; the tapped book lives in "komga".
        val observer = FakeLibraryObserver(
            activeSourceItems = listOf(item("a1", "abs", "Someone Else")),
            itemsBySource = mapOf("komga" to listOf(item("k1", "komga", "Herbert"))),
        )

        val results = resultsOf(viewModel(observer, sourceId = "komga"))

        assertEquals(listOf("k1"), results.map { it.id })
    }

    @Test
    fun blankSourceId_fallsBackToActiveSourceObserver() = runTest {
        val observer = FakeLibraryObserver(
            activeSourceItems = listOf(item("a1", "abs", "Herbert")),
            itemsBySource = mapOf("komga" to listOf(item("k1", "komga", "Herbert"))),
        )

        val results = resultsOf(viewModel(observer, sourceId = ""))

        assertEquals(listOf("a1"), results.map { it.id })
    }

    @Test
    fun authTokenIsFetchedForFacetSource_notActiveSource() = runTest {
        val observer = FakeLibraryObserver(
            activeSourceItems = emptyList(),
            itemsBySource = mapOf("komga" to listOf(item("k1", "komga", "Herbert"))),
        )

        val vm = viewModel(observer, sourceId = "komga")
        advanceUntilIdle()

        // Active Source is "abs" (see FakeSourceRepository), so an active-Source token would be
        // "token-abs" and fail cover auth for the komga items the grid now shows.
        assertEquals("token-komga", vm.authToken)
    }

    private class FakeLibraryObserver(
        private val activeSourceItems: List<LibraryItem>,
        private val itemsBySource: Map<String, List<LibraryItem>>,
    ) : LibraryObserver {
        override fun observeLibraryItems(libraryId: String): Flow<List<LibraryItem>> = flowOf(activeSourceItems)
        override fun observeLibraryItemsForSource(sourceId: String, libraryId: String): Flow<List<LibraryItem>> =
            flowOf(itemsBySource[sourceId] ?: emptyList())
        override fun observeLibraries(): Flow<List<Library>> = flowOf(emptyList())
        override fun observeLibraries(sourceId: String): Flow<List<Library>> = flowOf(emptyList())
        override fun observeUngroupedLibraryItems(libraryId: String): Flow<List<LibraryItem>> = flowOf(emptyList())
        override fun observeInProgressItems(libraryId: String): Flow<List<LibraryItem>> = flowOf(emptyList())
        override fun observeFinishedItems(libraryId: String): Flow<List<LibraryItem>> = flowOf(emptyList())
        override fun observeRecentlyAddedItems(libraryId: String): Flow<List<LibraryItem>> = flowOf(emptyList())
        override fun observeContinueSeriesItems(libraryId: String): Flow<List<LibraryItem>> = flowOf(emptyList())
        override fun observeAllBooks(libraryId: String): Flow<List<LibraryItem>> = flowOf(emptyList())
        override fun observeSeries(libraryId: String): Flow<List<Series>> = flowOf(emptyList())
        override fun observeCollections(libraryId: String): Flow<List<Collection>> = flowOf(emptyList())
        override fun observeSeriesItems(seriesId: String): Flow<List<LibraryItem>> = flowOf(emptyList())
        override fun observeCollectionItems(collectionId: String): Flow<List<LibraryItem>> = flowOf(emptyList())
        override suspend fun getItem(itemId: String): LibraryItem? = null
        override fun observeItem(itemId: String): Flow<LibraryItem?> = flowOf(null)
        override suspend fun getItem(sourceId: String, itemId: String): LibraryItem? = null
        override suspend fun getLibrary(libraryId: String): Library? = null
        override suspend fun getSeriesIdForItem(sourceId: String, itemId: String): String? = null
    }

    private class FakeReachability(reachable: Boolean) : SourceReachabilityObserver {
        private val state = MutableStateFlow(reachable)
        override val reachability: StateFlow<Map<String, Boolean>> = MutableStateFlow(emptyMap())
        override val anyUnreachable: StateFlow<Boolean> = MutableStateFlow(!reachable)
        override fun isReachable(sourceId: String): StateFlow<Boolean> = state
        override fun isReachableNow(sourceId: String): Boolean = state.value
    }

    private class FakeSourceRepository(private val activeSourceId: String) : SourceRepository {
        override fun observeAll(): Flow<List<Source>> = flowOf(emptyList())
        override suspend fun getActive(): Source? =
            Source(activeSourceId, SourceUrl.parse("http://localhost")!!, true, false, "test")
        override suspend fun commit(pending: PendingSource, hiddenLibraryIds: Set<String>) = throw UnsupportedOperationException()
        override suspend fun setActive(sourceId: String) {}
        override suspend fun remove(sourceId: String) {}
        override suspend fun getSourceVersion(sourceId: String): String? = null
    }

    private object FakeTokenStorage : TokenStorage {
        override suspend fun saveToken(sourceId: String, token: String) {}
        override suspend fun getToken(sourceId: String): String = "token-$sourceId"
        override suspend fun deleteToken(sourceId: String) {}
    }

    private object AlwaysOffline : LibraryItemOfflineAvailability {
        override fun isAvailableOffline(item: LibraryItem): Boolean = true
    }

    private object EmptyReadaloudLinks : ReadaloudLinkRepository {
        override fun observeAll(): Flow<List<ReadaloudLink>> = flowOf(emptyList())
        override fun observeLinkedAbsItemIds(): Flow<Set<String>> = flowOf(emptySet())
        override suspend fun findByAbsItem(absSourceId: String, absLibraryItemId: String): ReadaloudLink? = null
        override suspend fun findByStorytellerBook(storytellerSourceId: String, storytellerBookId: String): List<ReadaloudLink> = emptyList()
        override suspend fun unlinkAbsItem(absSourceId: String, absLibraryItemId: String) {}
        override suspend fun countForSource(sourceId: String): Int = 0
        override suspend fun updateIdentityResult(absSourceId: String, absLibraryItemId: String, result: AudiobookIdentityResult) {}
    }
}
