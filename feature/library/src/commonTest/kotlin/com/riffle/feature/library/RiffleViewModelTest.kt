package com.riffle.feature.library

import com.riffle.core.domain.AnnotatedBook
import com.riffle.core.domain.AnnotationsLibraryRepository
import com.riffle.core.domain.CommitSourceResult
import com.riffle.core.domain.LibraryItemOfflineAvailability
import com.riffle.core.domain.LibraryObserver
import com.riffle.core.domain.PendingSource
import com.riffle.core.domain.SourceAuthState
import com.riffle.core.domain.SourceReachabilityObserver
import com.riffle.core.domain.SourceRepository
import com.riffle.core.domain.ToReadRepository
import com.riffle.core.domain.TokenStorage
import com.riffle.core.models.Collection
import com.riffle.core.models.EbookFormat
import com.riffle.core.models.Library
import com.riffle.core.models.LibraryItem
import com.riffle.core.models.Series
import com.riffle.core.models.Source
import com.riffle.core.models.SourceType
import com.riffle.core.models.SourceUrl
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class RiffleViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @BeforeTest fun before() { Dispatchers.setMain(dispatcher) }
    @AfterTest fun after() { Dispatchers.resetMain() }

    // region In Progress

    @Test
    fun inProgressEmitsItemsFromAllSourcesObserver() = runTest(dispatcher) {
        val items = listOf(libraryItem("A", "src1"), libraryItem("B", "src2"))
        val observer = fakeObserver(inProgressAllSources = MutableStateFlow(items))
        val vm = makeViewModel(libraryObserver = observer)
        advanceTimeBy(1)
        assertEquals(listOf("A", "B"), vm.inProgress.first().map { it.id })
        vm.viewModelScope.cancel()
    }

    @Test
    fun inProgressEmitsEmptyListWhenNoItems() = runTest(dispatcher) {
        val vm = makeViewModel()
        advanceTimeBy(1)
        assertTrue(vm.inProgress.first().isEmpty())
        vm.viewModelScope.cancel()
    }

    // endregion

    // region Continue Series

    @Test
    fun continueSeriesEmitsItemsFromAllSourcesObserver() = runTest(dispatcher) {
        val items = listOf(libraryItem("X", "src1"), libraryItem("Y", "src2"))
        val observer = fakeObserver(continueSeriesAllSources = MutableStateFlow(items))
        val vm = makeViewModel(libraryObserver = observer)
        advanceTimeBy(1)
        assertEquals(listOf("X", "Y"), vm.continueSeries.first().map { it.id })
        vm.viewModelScope.cancel()
    }

    // endregion

    // region Annotations

    @Test
    fun annotationsAggregateAcrossAllSources() = runTest(dispatcher) {
        val books = listOf(
            annotatedBook("src1", "item1", latestUpdatedAt = 200),
            annotatedBook("src2", "item2", latestUpdatedAt = 100),
        )
        val repo = FakeAllSourcesAnnotationsRepo(books)
        val vm = makeViewModel(annotationsRepo = repo)
        advanceTimeBy(1)
        val result = vm.annotations.first()
        assertEquals(listOf("item1", "item2"), result.map { it.itemId })
        vm.viewModelScope.cancel()
    }

    @Test
    fun annotationsEmptyWhenRepoReturnsEmpty() = runTest(dispatcher) {
        val vm = makeViewModel()
        advanceTimeBy(1)
        assertTrue(vm.annotations.first().isEmpty())
        vm.viewModelScope.cancel()
    }

    // endregion

    // region To Read refresh

    @Test
    fun toReadRefreshesForKomgaSourcesNotJustAbs() = runTest(dispatcher) {
        // Regression: RiffleViewModel only called refreshForSource for ABS sources, so Komga
        // "To Read" items were never populated in the Riffle unified home screen.
        val komgaSource = source("komga-1", type = SourceType.KOMGA)
        val komgaLibrary = Library(id = "lib-k1", name = "Komga Library", mediaType = "book", isUnsupported = false)
        val tracker = TrackingToReadRepository()
        val observer = fakeObserver(librariesBySourceId = mapOf("komga-1" to listOf(komgaLibrary)))
        val sourceRepo = FakeMultiSourceRepository(listOf(komgaSource))

        val vm = makeViewModel(
            libraryObserver = observer,
            sourceRepository = sourceRepo,
            toReadRepository = tracker,
        )
        advanceTimeBy(1)

        assertTrue(
            tracker.refreshedPairs.contains("komga-1" to "lib-k1"),
            "refreshForSource must be called for Komga source libraries; got ${tracker.refreshedPairs}",
        )
        vm.viewModelScope.cancel()
    }

    // endregion

    // region Offline — projection of SourceReachabilityObserver onto the home sections

    @Test
    fun isOfflineFalseWhenAllSourcesReachable() = runTest(dispatcher) {
        val vm = makeViewModel(reachabilityObserver = FakeReachabilityObserver(anyUnreachable = false))
        advanceTimeBy(1)
        assertFalse(vm.isOffline.first())
        vm.viewModelScope.cancel()
    }

    @Test
    fun isOfflineTrueWhenReachabilityObserverReportsUnreachable() = runTest(dispatcher) {
        // Covers both "device transport down" and "a source's server is unreachable" — the
        // observer folds transport into anyUnreachable, so the VM reads a single signal.
        val vm = makeViewModel(reachabilityObserver = FakeReachabilityObserver(anyUnreachable = true))
        advanceUntilIdle()
        assertTrue(vm.isOffline.first())
        vm.viewModelScope.cancel()
    }

    @Test
    fun inProgressShowsOnlyLocallyAvailableItemsWhenOffline() = runTest(dispatcher) {
        // When offline, Riffle hub must show locally-cached items regardless of readingProgress:
        // the offline switch uses observeAllLibraryItemsAllSources() filtered by
        // offlineAvailability.isAvailableOffline(), so only truly local items appear.
        val available = libraryItem("available", "src1")
        val unavailable = libraryItem("unavailable", "src2")
        val allItems = listOf(available, unavailable)
        val observer = fakeObserver(allItemsAllSources = MutableStateFlow(allItems))
        val vm = makeViewModel(
            libraryObserver = observer,
            reachabilityObserver = FakeReachabilityObserver(anyUnreachable = true),
            offlineAvailability = SelectiveOfflineAvailability(setOf("available")),
        )
        advanceUntilIdle()
        assertEquals(listOf("available"), vm.inProgress.first().map { it.id })
        vm.viewModelScope.cancel()
    }

    @Test
    fun inProgressShowsCachedItemWithZeroProgressWhenOffline() = runTest(dispatcher) {
        // An EPUB cached locally but never opened has readingProgress=0.0 and is excluded by the
        // in-progress SQL filter; when offline the hub must surface it because the user CAN read it.
        val cached = libraryItem("cached-unread", "src1", readingProgress = 0.0f)
        val uncached = libraryItem("uncached", "src1", readingProgress = 0.3f)
        val observer = fakeObserver(allItemsAllSources = MutableStateFlow(listOf(cached, uncached)))
        val vm = makeViewModel(
            libraryObserver = observer,
            reachabilityObserver = FakeReachabilityObserver(anyUnreachable = true),
            offlineAvailability = SelectiveOfflineAvailability(setOf("cached-unread")),
        )
        advanceUntilIdle()
        assertEquals(listOf("cached-unread"), vm.inProgress.first().map { it.id })
        vm.viewModelScope.cancel()
    }

    @Test
    fun inProgressShowsAllItemsWhenOnline() = runTest(dispatcher) {
        val items = listOf(libraryItem("A", "src1"), libraryItem("B", "src2"))
        val observer = fakeObserver(inProgressAllSources = MutableStateFlow(items))
        val vm = makeViewModel(
            libraryObserver = observer,
            reachabilityObserver = FakeReachabilityObserver(anyUnreachable = false),
        )
        advanceTimeBy(1)
        assertEquals(listOf("A", "B"), vm.inProgress.first().map { it.id })
        vm.viewModelScope.cancel()
    }

    @Test
    fun continueSeriesIsEmptyWhenOffline() = runTest(dispatcher) {
        // Continue Series requires network to be actionable; when offline, the section is hidden.
        val items = listOf(libraryItem("kept", "src1"), libraryItem("dropped", "src2"))
        val observer = fakeObserver(continueSeriesAllSources = MutableStateFlow(items))
        val vm = makeViewModel(
            libraryObserver = observer,
            reachabilityObserver = FakeReachabilityObserver(anyUnreachable = true),
        )
        advanceUntilIdle()
        assertTrue(vm.continueSeries.first().isEmpty())
        vm.viewModelScope.cancel()
    }

    @Test
    fun toReadShowsItemsWhenOffline() = runTest(dispatcher) {
        // toRead is not gated on connectivity: the to-read list is stored locally and should
        // always be visible so the user knows what to queue for download, even without network.
        val absSource = source("s1", type = SourceType.ABS)
        val library = Library(id = "lib-s1", name = "Library", mediaType = "book", isUnsupported = false)
        val item = libraryItem("book1", "s1")
        val baseObserver = fakeObserver(librariesBySourceId = mapOf("s1" to listOf(library)))
        val observer = object : LibraryObserver by baseObserver {
            override fun observeLibraryItemsForSource(sourceId: String, libraryId: String): Flow<List<LibraryItem>> =
                flowOf(listOf(item))
        }
        val toReadRepo = object : ToReadRepository {
            override fun observeToReadItemIds(libraryId: String): Flow<Set<String>> = flowOf(setOf("book1"))
            override suspend fun refresh(libraryId: String): Boolean = true
            override suspend fun refreshForSource(sourceId: String, libraryId: String): Boolean = true
            override suspend fun isInToRead(libraryItemId: String, libraryId: String): Boolean = false
            override suspend fun addToToRead(libraryItemId: String, libraryId: String): Boolean = true
            override suspend fun removeFromToRead(libraryItemId: String, libraryId: String): Boolean = true
        }
        val vm = makeViewModel(
            libraryObserver = observer,
            sourceRepository = FakeMultiSourceRepository(listOf(absSource)),
            reachabilityObserver = FakeReachabilityObserver(anyUnreachable = true),
            toReadRepository = toReadRepo,
            offlineAvailability = AlwaysUnavailableOfflineAvailability,
        )
        advanceUntilIdle()
        assertEquals(listOf("book1"), vm.toRead.first().map { it.id }, "toRead must show items when offline")
        vm.viewModelScope.cancel()
    }

    @Test
    fun inProgressFiltersToOfflineAvailableWhenSourceUnreachable() = runTest(dispatcher) {
        // The reachability observer reports a source unreachable (captive portal / server down)
        // even though the device transport claims online — items cannot be streamed, so inProgress
        // must filter to locally available items. The VM reads only the observer's folded signal.
        val absSource = source("abs-1", type = SourceType.ABS)
        val cached = libraryItem("cached", "abs-1")
        val uncached = libraryItem("uncached", "abs-1")
        val allItems = MutableStateFlow(listOf(cached, uncached))
        val observer = fakeObserver(allItemsAllSources = allItems)
        val vm = makeViewModel(
            libraryObserver = observer,
            sourceRepository = FakeMultiSourceRepository(listOf(absSource)),
            reachabilityObserver = FakeReachabilityObserver(anyUnreachable = true),
            offlineAvailability = SelectiveOfflineAvailability(setOf("cached")),
        )
        advanceUntilIdle()
        assertTrue(vm.isOffline.first(), "banner must show when a source is unreachable")
        assertEquals(
            listOf("cached"),
            vm.inProgress.first().map { it.id },
            "inProgress must filter to offline-available items when the source is unreachable",
        )
        vm.viewModelScope.cancel()
    }

    // endregion

    // region Auth tokens

    @Test
    fun authTokenMapPopulatedForEachSource() = runTest(dispatcher) {
        val s1 = source("src1")
        val s2 = source("src2")
        val storage = object : TokenStorage {
            override suspend fun saveToken(sourceId: String, token: String) {}
            override suspend fun getToken(sourceId: String): String? = when (sourceId) {
                "src1" -> "token-src1"
                "src2" -> "token-src2"
                else -> null
            }
            override suspend fun deleteToken(sourceId: String) {}
        }
        val vm = makeViewModel(
            sourceRepository = FakeMultiSourceRepository(listOf(s1, s2)),
            tokenStorage = storage,
        )
        advanceTimeBy(1)
        assertEquals("token-src1", vm.authTokenMap["src1"], "authTokenMap must include src1 token")
        assertEquals("token-src2", vm.authTokenMap["src2"], "authTokenMap must include src2 token")
        vm.viewModelScope.cancel()
    }

    @Test
    fun authTokenMapUsesEmptyStringForMissingToken() = runTest(dispatcher) {
        val s = source("src1")
        val vm = makeViewModel(sourceRepository = FakeMultiSourceRepository(listOf(s)))
        advanceTimeBy(1)
        assertEquals("", vm.authTokenMap["src1"], "missing token must map to empty string")
        vm.viewModelScope.cancel()
    }

    // endregion

    // region Sources

    @Test
    fun sourcesFlowReflectsSourceRepository() = runTest(dispatcher) {
        val source1 = source("s1")
        val source2 = source("s2")
        val sourceRepo = FakeMultiSourceRepository(listOf(source1, source2))
        val vm = makeViewModel(sourceRepository = sourceRepo)
        advanceTimeBy(1)
        val result = vm.sources.first()
        assertEquals(listOf("s1", "s2"), result.map { it.id })
        vm.viewModelScope.cancel()
    }

    // endregion

    // region Reauth

    @Test
    fun reauthSourceNullWhenNoSourceNeedsReauth() = runTest(dispatcher) {
        val vm = makeViewModel(
            sourceRepository = FakeMultiSourceRepository(listOf(source("s1"))),
            sourceAuthState = SourceAuthState(),
        )
        advanceTimeBy(1)
        assertNull(vm.reauthSource.first(), "reauthSource must be null when nothing is marked")
        vm.viewModelScope.cancel()
    }

    @Test
    fun reauthSourceEmitsMarkedSource() = runTest(dispatcher) {
        // ABS 3 invalidated legacy tokens: a 401 marks the source via SourceAuthState, and the
        // library banner must surface exactly that source so the user can re-authenticate.
        val authState = SourceAuthState()
        val vm = makeViewModel(
            sourceRepository = FakeMultiSourceRepository(listOf(source("s1"), source("s2"))),
            sourceAuthState = authState,
        )
        authState.markNeedsReauth("s2")
        advanceTimeBy(1)
        assertEquals("s2", vm.reauthSource.first()?.id, "reauthSource must be the marked source")
        vm.viewModelScope.cancel()
    }

    @Test
    fun reauthSourceClearsWhenMarkCleared() = runTest(dispatcher) {
        val authState = SourceAuthState()
        val vm = makeViewModel(
            sourceRepository = FakeMultiSourceRepository(listOf(source("s1"))),
            sourceAuthState = authState,
        )
        authState.markNeedsReauth("s1")
        advanceTimeBy(1)
        assertEquals("s1", vm.reauthSource.first()?.id)

        authState.clearNeedsReauth("s1")
        advanceTimeBy(1)
        assertNull(vm.reauthSource.first(), "reauthSource must clear once the mark is removed")
        vm.viewModelScope.cancel()
    }

    @Test
    fun reauthSourceIgnoresMarkedIdNotInSourceList() = runTest(dispatcher) {
        val authState = SourceAuthState()
        val vm = makeViewModel(
            sourceRepository = FakeMultiSourceRepository(listOf(source("s1"))),
            sourceAuthState = authState,
        )
        authState.markNeedsReauth("ghost")
        advanceTimeBy(1)
        assertNull(vm.reauthSource.first(), "a marked id with no matching source must not emit")
        vm.viewModelScope.cancel()
    }

    // endregion

    // region Helpers

    private fun makeViewModel(
        libraryObserver: LibraryObserver = fakeObserver(),
        sourceRepository: SourceRepository = FakeMultiSourceRepository(emptyList()),
        tokenStorage: TokenStorage = fakeTokenStorage(),
        toReadRepository: ToReadRepository = FakeToReadRepository(),
        annotationsRepo: AnnotationsLibraryRepository = FakeAllSourcesAnnotationsRepo(emptyList()),
        reachabilityObserver: SourceReachabilityObserver = FakeReachabilityObserver(anyUnreachable = false),
        offlineAvailability: LibraryItemOfflineAvailability = AlwaysUnavailableOfflineAvailability,
        coverGridDensityStore: com.riffle.core.domain.CoverGridDensityStore = fakeCoverGridDensityStore(),
        sourceAuthState: SourceAuthState = SourceAuthState(),
    ) = RiffleViewModel(
        libraryObserver = libraryObserver,
        sourceRepository = sourceRepository,
        tokenStorage = tokenStorage,
        toReadRepository = toReadRepository,
        annotationsLibraryRepository = annotationsRepo,
        reachabilityObserver = reachabilityObserver,
        offlineAvailability = offlineAvailability,
        coverGridDensityStore = coverGridDensityStore,
        sourceAuthState = sourceAuthState,
        tokenDispatcher = dispatcher,
    )

    private fun fakeCoverGridDensityStore() = object : com.riffle.core.domain.CoverGridDensityStore {
        override val scale = kotlinx.coroutines.flow.flowOf(1f)
        override suspend fun setScale(value: Float) {}
        override fun scale(
            sourceId: String, libraryId: String,
            bucket: com.riffle.core.models.ScreenDimensionBucket,
        ) = kotlinx.coroutines.flow.flowOf(1f)
        override suspend fun setScale(
            sourceId: String, libraryId: String,
            bucket: com.riffle.core.models.ScreenDimensionBucket,
            value: Float,
        ) {}
    }

    private fun fakeObserver(
        inProgressAllSources: MutableStateFlow<List<LibraryItem>> = MutableStateFlow(emptyList()),
        continueSeriesAllSources: MutableStateFlow<List<LibraryItem>> = MutableStateFlow(emptyList()),
        allItemsAllSources: MutableStateFlow<List<LibraryItem>> = MutableStateFlow(emptyList()),
        librariesBySourceId: Map<String, List<Library>> = emptyMap(),
        librariesFlowBySourceId: Map<String, Flow<List<Library>>> = emptyMap(),
    ): LibraryObserver = object : LibraryObserver {
        override fun observeLibraries(): Flow<List<Library>> = flowOf(emptyList())
        override fun observeLibraries(sourceId: String): Flow<List<Library>> =
            librariesFlowBySourceId[sourceId] ?: flowOf(librariesBySourceId[sourceId] ?: emptyList())
        override fun observeLibraryItems(libraryId: String): Flow<List<LibraryItem>> = flowOf(emptyList())
        override fun observeUngroupedLibraryItems(libraryId: String): Flow<List<LibraryItem>> = flowOf(emptyList())
        override fun observeInProgressItems(libraryId: String): Flow<List<LibraryItem>> = flowOf(emptyList())
        override fun observeFinishedItems(libraryId: String): Flow<List<LibraryItem>> = flowOf(emptyList())
        override fun observeRecentlyAddedItems(libraryId: String): Flow<List<LibraryItem>> = flowOf(emptyList())
        override fun observeAllBooks(libraryId: String): Flow<List<LibraryItem>> = flowOf(emptyList())
        override fun observeSeries(libraryId: String): Flow<List<Series>> = flowOf(emptyList())
        override fun observeCollections(libraryId: String): Flow<List<Collection>> = flowOf(emptyList())
        override fun observeSeriesItems(seriesId: String): Flow<List<LibraryItem>> = flowOf(emptyList())
        override fun observeContinueSeriesItems(libraryId: String): Flow<List<LibraryItem>> = flowOf(emptyList())
        override fun observeCollectionItems(collectionId: String): Flow<List<LibraryItem>> = flowOf(emptyList())
        override suspend fun getItem(itemId: String): LibraryItem? = null
        override fun observeItem(itemId: String): Flow<LibraryItem?> = flowOf(null)
        override suspend fun getItem(sourceId: String, itemId: String): LibraryItem? = null
        override suspend fun getLibrary(libraryId: String): Library? = null
        override suspend fun getSeriesIdForItem(sourceId: String, itemId: String): String? = null
        override fun observeInProgressItemsAllSources(): Flow<List<LibraryItem>> = inProgressAllSources
        override fun observeAllLibraryItemsAllSources(): Flow<List<LibraryItem>> = allItemsAllSources
        override fun observeContinueSeriesItemsAllSources(): Flow<List<LibraryItem>> = continueSeriesAllSources
    }

    private fun libraryItem(id: String, sourceId: String, readingProgress: Float = 0.5f) = LibraryItem(
        id = id,
        sourceId = sourceId,
        libraryId = "lib-1",
        title = "Title $id",
        author = "Author",
        coverUrl = null,
        readingProgress = readingProgress,
        isCached = false,
        isDownloaded = false,
        ebookFormat = EbookFormat.Epub,
    )

    private fun annotatedBook(sourceId: String, itemId: String, latestUpdatedAt: Long) = AnnotatedBook(
        sourceId = sourceId,
        itemId = itemId,
        title = "Title $itemId",
        author = "Author",
        coverUrl = null,
        highlightCount = 1,
        latestUpdatedAt = latestUpdatedAt,
    )

    private fun source(id: String, type: SourceType = SourceType.ABS) = Source(
        id = id,
        url = SourceUrl.parse("https://$id.example.com")!!,
        isActive = true,
        insecureConnectionAllowed = false,
        username = "",
        type = type,
    )

    private fun fakeTokenStorage(): TokenStorage = object : TokenStorage {
        override suspend fun saveToken(sourceId: String, token: String) {}
        override suspend fun getToken(sourceId: String): String? = null
        override suspend fun deleteToken(sourceId: String) {}
    }

    // endregion
}

private class FakeReachabilityObserver(anyUnreachable: Boolean = false) : SourceReachabilityObserver {
    private val _anyUnreachable = MutableStateFlow(anyUnreachable)
    override val anyUnreachable: StateFlow<Boolean> = _anyUnreachable
    override val reachability: StateFlow<Map<String, Boolean>> = MutableStateFlow(emptyMap())
    override fun isReachable(sourceId: String): StateFlow<Boolean> = MutableStateFlow(!_anyUnreachable.value)
    override fun isReachableNow(sourceId: String): Boolean = !_anyUnreachable.value
}

private class FakeMultiSourceRepository(initial: List<Source>) : SourceRepository {
    private val sources = MutableStateFlow(initial)
    override fun observeAll(): Flow<List<Source>> = sources
    override suspend fun getActive(): Source? = sources.value.firstOrNull { it.isActive }
    override suspend fun commit(pending: PendingSource, hiddenLibraryIds: Set<String>): CommitSourceResult =
        CommitSourceResult.Failure(RuntimeException())
    override suspend fun setActive(sourceId: String) {}
    override suspend fun remove(sourceId: String) {}
    override suspend fun getSourceVersion(sourceId: String): String? = null
}

private class FakeToReadRepository : ToReadRepository {
    override fun observeToReadItemIds(libraryId: String): Flow<Set<String>> = flowOf(emptySet())
    override suspend fun refresh(libraryId: String): Boolean = true
    override suspend fun refreshForSource(sourceId: String, libraryId: String): Boolean = true
    override suspend fun isInToRead(libraryItemId: String, libraryId: String): Boolean = false
    override suspend fun addToToRead(libraryItemId: String, libraryId: String): Boolean = true
    override suspend fun removeFromToRead(libraryItemId: String, libraryId: String): Boolean = true
}

private class TrackingToReadRepository : ToReadRepository {
    val refreshedPairs = mutableListOf<Pair<String, String>>()
    override fun observeToReadItemIds(libraryId: String): Flow<Set<String>> = flowOf(emptySet())
    override suspend fun refresh(libraryId: String): Boolean = true
    override suspend fun refreshForSource(sourceId: String, libraryId: String): Boolean {
        refreshedPairs += sourceId to libraryId
        return true
    }
    override suspend fun isInToRead(libraryItemId: String, libraryId: String): Boolean = false
    override suspend fun addToToRead(libraryItemId: String, libraryId: String): Boolean = true
    override suspend fun removeFromToRead(libraryItemId: String, libraryId: String): Boolean = true
}

private class FakeAllSourcesAnnotationsRepo(
    private val allBooks: List<AnnotatedBook>,
) : AnnotationsLibraryRepository {
    override fun observeAnnotatedBooks(sourceId: String): Flow<List<AnnotatedBook>> = flowOf(emptyList())
    override fun observeAnnotatedBooks(sourceId: String, libraryId: String): Flow<List<AnnotatedBook>> = flowOf(emptyList())
    override fun observeAnnotatedBooksAllSources(): Flow<List<AnnotatedBook>> = flowOf(allBooks)
}

private object AlwaysUnavailableOfflineAvailability : LibraryItemOfflineAvailability {
    override fun isAvailableOffline(item: LibraryItem): Boolean = false
}

private class SelectiveOfflineAvailability(availableIds: Set<String>) : LibraryItemOfflineAvailability {
    private val ids: Set<String> = availableIds
    override fun isAvailableOffline(item: LibraryItem): Boolean = item.id in ids
}
