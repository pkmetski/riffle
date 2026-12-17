package com.riffle.feature.library

import com.riffle.core.domain.AnnotationStore
import com.riffle.core.domain.AudiobookBookmarkStore
import com.riffle.core.domain.AudiobookDownloadRepository
import com.riffle.core.domain.AudiobookDownloadResult
import com.riffle.core.domain.AudiobookSession
import com.riffle.core.domain.CbzDownloadResult
import com.riffle.core.domain.CbzLocalSource
import com.riffle.core.domain.CbzOpenResult
import com.riffle.core.domain.CbzRepository
import com.riffle.core.domain.EpubDownloadResult
import com.riffle.core.domain.EpubRepository
import com.riffle.core.domain.LibraryItemOfflineAvailability
import com.riffle.core.domain.LibraryObserver
import com.riffle.core.domain.PdfDownloadResult
import com.riffle.core.domain.PdfRepository
import com.riffle.core.models.Collection
import com.riffle.core.models.EbookFormat
import com.riffle.core.models.Library
import com.riffle.core.models.LibraryItem
import com.riffle.core.models.Series
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryFilterEngineTest {

    private val seriesFlow = MutableStateFlow<List<Series>>(emptyList())
    private val collectionsFlow = MutableStateFlow<List<Collection>>(emptyList())
    private val ungroupedFlow = MutableStateFlow<List<LibraryItem>>(emptyList())
    private val allItemsFlow = MutableStateFlow<List<LibraryItem>>(emptyList())
    private val inProgressFlow = MutableStateFlow<List<LibraryItem>>(emptyList())
    private val finishedFlow = MutableStateFlow<List<LibraryItem>>(emptyList())
    private val recentlyAddedFlow = MutableStateFlow<List<LibraryItem>>(emptyList())
    private val continueSeriesFlow = MutableStateFlow<List<LibraryItem>>(emptyList())
    private val allBooksFlow = MutableStateFlow<List<LibraryItem>>(emptyList())
    private val seriesItemsBySeriesId = mutableMapOf<String, MutableStateFlow<List<LibraryItem>>>()
    private val collectionItemsByCollectionId = mutableMapOf<String, MutableStateFlow<List<LibraryItem>>>()
    private val annotationsFlow = MutableStateFlow<List<com.riffle.core.models.Annotation>>(emptyList())
    private val bookmarksFlow = MutableStateFlow<List<com.riffle.core.models.AudiobookBookmark>>(emptyList())

    private val isOfflineFlow = MutableStateFlow(false)
    private val searchQueryFlow = MutableStateFlow("")
    private val notStartedFilterFlow = MutableStateFlow(false)
    private val librarySortModeFlow = MutableStateFlow(LibrarySortMode.ADDED_DESC)
    private val toReadIdsFlow = MutableStateFlow<Set<String>>(emptySet())

    private fun fakeRepo(): LibraryObserver = object : LibraryObserver {
        override fun observeLibraries(): Flow<List<Library>> = MutableStateFlow(emptyList())
        override fun observeLibraries(sourceId: String): Flow<List<Library>> = observeLibraries()
        override fun observeLibraryItems(libraryId: String): Flow<List<LibraryItem>> = allItemsFlow
        override fun observeUngroupedLibraryItems(libraryId: String): Flow<List<LibraryItem>> = ungroupedFlow
        override fun observeInProgressItems(libraryId: String): Flow<List<LibraryItem>> = inProgressFlow
        override fun observeFinishedItems(libraryId: String): Flow<List<LibraryItem>> = finishedFlow
        override fun observeRecentlyAddedItems(libraryId: String): Flow<List<LibraryItem>> = recentlyAddedFlow
        override fun observeContinueSeriesItems(libraryId: String): Flow<List<LibraryItem>> = continueSeriesFlow
        override fun observeAllBooks(libraryId: String): Flow<List<LibraryItem>> = allBooksFlow
        override fun observeSeries(libraryId: String): Flow<List<Series>> = seriesFlow
        override fun observeCollections(libraryId: String): Flow<List<Collection>> = collectionsFlow
        override fun observeSeriesItems(seriesId: String): Flow<List<LibraryItem>> =
            seriesItemsBySeriesId.getOrPut(seriesId) { MutableStateFlow(emptyList()) }
        override fun observeCollectionItems(collectionId: String): Flow<List<LibraryItem>> =
            collectionItemsByCollectionId.getOrPut(collectionId) { MutableStateFlow(emptyList()) }
        override suspend fun getItem(itemId: String): LibraryItem? = null
        override fun observeItem(itemId: String): Flow<LibraryItem?> = MutableStateFlow<LibraryItem?>(null)
        override suspend fun getItem(sourceId: String, itemId: String): LibraryItem? = null
        override suspend fun getLibrary(libraryId: String): Library? = null
        override suspend fun getSeriesIdForItem(sourceId: String, itemId: String): String? = null
    }

    private fun fakeAnnotationStore(): AnnotationStore = object : AnnotationStore {
        override fun observeHighlights(sourceId: String, itemId: String) = MutableStateFlow(emptyList<com.riffle.core.models.Annotation>())
        override fun observeBookmarks(sourceId: String, itemId: String) = MutableStateFlow(emptyList<com.riffle.core.models.Annotation>())
        override fun observeAnnotations(sourceId: String, itemId: String) = MutableStateFlow(emptyList<com.riffle.core.models.Annotation>())
        override fun observeAnnotationsForSource(sourceId: String) =
            annotationsFlow.map { all -> all.filter { it.sourceId == sourceId } }
        override suspend fun createHighlight(sourceId: String, itemId: String, cfi: String, textSnippet: String, chapterHref: String, textBefore: String, textAfter: String, color: String, spineIndex: Int, progression: Double, embeddedFigures: List<com.riffle.core.models.EmbeddedFigure>?, originFontFamily: String, textSnippetHtml: String?) = error("unused")
        override suspend fun createBookmark(sourceId: String, itemId: String, cfi: String, textSnippet: String, chapterHref: String, spineIndex: Int, progression: Double, bookmarkTitle: String, originFontFamily: String, fragmentAnchor: String?) = error("unused")
        override suspend fun createImageAnnotation(sourceId: String, itemId: String, cfi: String, textSnippet: String, chapterHref: String, spineIndex: Int, progression: Double, imageHref: String?, imageSvg: String?, imageBytes: String?, color: String) = error("unused")
        override suspend fun upgradeImageToCaptionHighlight(
            id: String, cfi: String, textSnippet: String, textBefore: String, textAfter: String,
            figure: com.riffle.core.models.EmbeddedFigure,
        ): com.riffle.core.models.Annotation? = null
        override suspend fun mergeFiguresIntoHighlight(
            id: String, newFigures: List<com.riffle.core.models.EmbeddedFigure>,
        ): com.riffle.core.models.Annotation? = null
        override suspend fun delete(id: String) = error("unused")
        override suspend fun recolor(id: String, color: String) = error("unused")
        override suspend fun updateNote(id: String, note: String?) = error("unused")
        override suspend fun renameBookmark(id: String, title: String) = error("unused")
        override suspend fun findByItemAndCfi(sourceId: String, itemId: String, cfi: String): com.riffle.core.models.Annotation? = null
        override suspend fun findImageAnnotationForFigure(
            sourceId: String, itemId: String, chapterHref: String, imageHref: String?, imageSvg: String?,
        ): com.riffle.core.models.Annotation? = null
        override suspend fun backfillNullOriginFontFamily(sourceId: String, itemId: String, fontFamily: String) = error("unused")
        override suspend fun healSentinelOriginFontFamily(sourceId: String, itemId: String, sentinel: String, fontFamily: String) = error("unused")
    }

    private fun fakeBookmarkStore(): AudiobookBookmarkStore = object : AudiobookBookmarkStore {
        override fun observe(sourceId: String, itemId: String) = MutableStateFlow(emptyList<com.riffle.core.models.AudiobookBookmark>())
        override fun observeForSource(sourceId: String) = bookmarksFlow.map { all -> all.filter { it.sourceId == sourceId } }
        override fun observeHasUnsynced(sourceId: String, itemId: String) = MutableStateFlow(false)
        override suspend fun add(sourceId: String, itemId: String, positionSec: Double, title: String, now: Long) = error("unused")
        override suspend fun rename(id: String, title: String, now: Long) = error("unused")
        override suspend fun delete(id: String, now: Long) = error("unused")
    }

    private fun epubRepoWithDownloads(downloadedIds: Set<String>): EpubRepository = object : EpubRepository {
        override suspend fun downloadEpub(item: LibraryItem, onProgress: (Long, Long) -> Unit) = EpubDownloadResult.Success
        override suspend fun removeDownload(sourceId: String, itemId: String) {}
        override fun isDownloaded(sourceId: String, itemId: String): Boolean = itemId in downloadedIds
        override fun isCached(sourceId: String, itemId: String): Boolean = false
        override suspend fun saveReadingPosition(sourceId: String, itemId: String, cfi: String) {}
    }

    private fun fakePdfRepo(): PdfRepository = object : PdfRepository {
        override suspend fun downloadPdf(item: LibraryItem, onProgress: (Long, Long) -> Unit) = PdfDownloadResult.Success
        override suspend fun removeDownload(sourceId: String, itemId: String) {}
        override fun isDownloaded(sourceId: String, itemId: String): Boolean = false
        override fun isCached(sourceId: String, itemId: String): Boolean = false
        override suspend fun saveReadingPosition(sourceId: String, itemId: String, locatorJson: String) {}
    }

    private fun fakeAudiobookDownloadRepo(): AudiobookDownloadRepository = object : AudiobookDownloadRepository {
        override fun isDownloaded(sourceId: String, itemId: String): Boolean = false
        override fun localSession(sourceId: String, itemId: String): AudiobookSession? = null
        override suspend fun download(sourceId: String, itemId: String, onProgress: (Long, Long) -> Unit) = AudiobookDownloadResult.Success
        override suspend fun remove(sourceId: String, itemId: String): Long = 0L
    }

    private fun fakeCbzRepo(): CbzRepository = object : CbzRepository {
        override suspend fun openCbz(item: LibraryItem): CbzOpenResult = CbzOpenResult.Offline
        override suspend fun downloadCbz(item: LibraryItem, onProgress: (Long, Long) -> Unit): CbzDownloadResult = CbzDownloadResult.Success
        override suspend fun removeDownload(sourceId: String, itemId: String) {}
        override fun isDownloaded(sourceId: String, itemId: String): Boolean = false
        override fun isCached(sourceId: String, itemId: String): Boolean = false
        override suspend fun saveReadingPosition(sourceId: String, itemId: String, locatorJson: String) {}
        override suspend fun supportsStreaming(sourceId: String): Boolean = false
        override suspend fun fetchStreamingPageImage(sourceId: String, itemId: String, pageIndex: Int, maxWidth: Int?): ByteArray = error("unused in test")
        override suspend fun awaitCachedSource(item: LibraryItem): CbzLocalSource? = null
    }

    private fun makeEngine(
        epubRepository: EpubRepository = epubRepoWithDownloads(emptySet()),
        toReadIds: Set<String> = emptySet(),
        annotationStore: AnnotationStore = fakeAnnotationStore(),
        audiobookBookmarkStore: AudiobookBookmarkStore = fakeBookmarkStore(),
    ): LibraryFilterEngine {
        toReadIdsFlow.value = toReadIds
        return LibraryFilterEngine(
            libraryObserver = fakeRepo(),
            annotationStore = annotationStore,
            audiobookBookmarkStore = audiobookBookmarkStore,
            offlineAvailability = object : LibraryItemOfflineAvailability {
                override fun isAvailableOffline(item: LibraryItem) =
                    epubRepository.isDownloaded(item.sourceId, item.id)
            },
            seriesSource = seriesFlow,
            collectionsSource = collectionsFlow,
            ungroupedSource = ungroupedFlow,
            inProgressSource = inProgressFlow,
            finishedSource = finishedFlow,
            recentlyAddedSource = recentlyAddedFlow,
            continueSeriesSource = continueSeriesFlow,
            allBooksSource = allBooksFlow,
            allItemsSource = allItemsFlow,
            toReadIdsSource = toReadIdsFlow,
            isOffline = isOfflineFlow,
            searchQuery = searchQueryFlow,
            notStartedFilterActive = notStartedFilterFlow,
            librarySortMode = librarySortModeFlow,
            computeDispatcher = kotlinx.coroutines.Dispatchers.Default,
        )
    }

    private fun series(name: String) = Series("id-$name", "lib-1", name, null, 1)
    private fun collection(name: String) = Collection("id-$name", "lib-1", name, 1)
    private fun item(title: String, author: String = "Author") = LibraryItem(
        "id-$title", "lib-1", title, author, null, 0f, false, false, EbookFormat.Epub,
    )

    private fun itemWithServerId(id: String, title: String, sourceId: String) = LibraryItem(
        id = id, libraryId = "lib-1", title = title, author = "A", coverUrl = null,
        readingProgress = 0f, isCached = false, isDownloaded = false,
        ebookFormat = EbookFormat.Epub, sourceId = sourceId,
    )

    private fun annotation(id: String, sourceId: String, itemId: String, snippet: String) =
        com.riffle.core.models.Annotation(
            id = id, sourceId = sourceId, itemId = itemId, type = "highlight",
            cfi = "", color = "yellow", note = null, textSnippet = snippet,
            textBefore = "", textAfter = "", chapterHref = "", spineIndex = 0,
            progression = 0.0, bookmarkTitle = "", createdAt = 0L, updatedAt = 0L,
        )

    private fun bookmark(id: String, sourceId: String, itemId: String, title: String) =
        com.riffle.core.models.AudiobookBookmark(
            id = id, sourceId = sourceId, itemId = itemId, positionSec = 0.0,
            title = title, createdAt = 0L,
        )

    // --- series ---

    @Test
    fun `series passes through when no query and online`() = runTest {
        val engine = makeEngine()
        seriesFlow.value = listOf(series("Mistborn"), series("Stormlight"))
        val p = engine.projection.first { it.series.isNotEmpty() }
        assertEquals(listOf(series("Mistborn"), series("Stormlight")), p.series)
    }

    @Test
    fun `series query-filters by name case-insensitive`() = runTest {
        val engine = makeEngine()
        seriesFlow.value = listOf(series("Mistborn"), series("Stormlight"))
        searchQueryFlow.value = "STORM"
        val p = engine.projection.first { it.series.isNotEmpty() }
        assertEquals(listOf(series("Stormlight")), p.series)
    }

    @Test
    fun `series offline-filter drops groups with no offline items`() = runTest {
        val engine = makeEngine(epubRepository = epubRepoWithDownloads(emptySet()))
        seriesFlow.value = listOf(series("Mistborn"))
        seriesItemsBySeriesId.getOrPut("id-Mistborn") { MutableStateFlow(emptyList()) }.value =
            listOf(item("Final Empire"))
        isOfflineFlow.value = true
        val p = engine.projection.first()
        assertEquals(emptyList<Series>(), p.series)
    }

    // --- collections ---

    @Test
    fun `collections query-filters by name`() = runTest {
        val engine = makeEngine()
        collectionsFlow.value = listOf(collection("Fantasy"), collection("Sci-Fi"))
        searchQueryFlow.value = "sci"
        val p = engine.projection.first { it.collections.isNotEmpty() }
        assertEquals(listOf(collection("Sci-Fi")), p.collections)
    }

    @Test
    fun `collections offline-filter drops empties`() = runTest {
        val engine = makeEngine(epubRepository = epubRepoWithDownloads(setOf("id-Mistborn")))
        collectionsFlow.value = listOf(collection("Fantasy"), collection("Sci-Fi"))
        collectionItemsByCollectionId.getOrPut("id-Fantasy") { MutableStateFlow(emptyList()) }.value =
            listOf(item("Mistborn"))
        collectionItemsByCollectionId.getOrPut("id-Sci-Fi") { MutableStateFlow(emptyList()) }.value =
            listOf(item("Dune"))
        isOfflineFlow.value = true
        val p = engine.projection.first { it.collections.isNotEmpty() }
        assertEquals(listOf(collection("Fantasy")), p.collections)
    }

    // --- ungrouped ---

    @Test
    fun `ungrouped uses ungrouped source when query blank`() = runTest {
        val engine = makeEngine()
        ungroupedFlow.value = listOf(item("Dune"))
        allItemsFlow.value = listOf(item("Dune"), item("Foundation"))
        val p = engine.projection.first { it.ungrouped.isNotEmpty() }
        assertEquals(listOf(item("Dune")), p.ungrouped)
    }

    @Test
    fun `ungrouped searches allItems by title or author when query active`() = runTest {
        val engine = makeEngine()
        allItemsFlow.value = listOf(item("Dune", "Herbert"), item("Mistborn", "Sanderson"))
        searchQueryFlow.value = "sand"
        val p = engine.projection.first { it.ungrouped.isNotEmpty() }
        assertEquals(listOf(item("Mistborn", "Sanderson")), p.ungrouped)
    }

    @Test
    fun `ungrouped search requires all query words to match`() = runTest {
        val engine = makeEngine()
        val match = LibraryItem("id-hp", "lib-1", "Harry J. Potter and the Thing", "Rowling", null, 0f, false, false, EbookFormat.Epub)
        val onlyOneWord = LibraryItem("id-hh", "lib-1", "Harry and the Hendersons", "Nobody", null, 0f, false, false, EbookFormat.Epub)
        allItemsFlow.value = listOf(match, onlyOneWord)
        searchQueryFlow.value = "harry potter"
        val p = engine.projection.first { it.ungrouped.isNotEmpty() }
        assertEquals(listOf(match), p.ungrouped)
    }

    @Test
    fun `ungrouped search matches a word in series or description`() = runTest {
        val engine = makeEngine()
        val bySeries = LibraryItem("id-s", "lib-1", "The Caves of Steel", "Asimov", null, 0f, false, false, EbookFormat.Epub, seriesName = "Robot")
        val byDescription = LibraryItem("id-d", "lib-1", "Unrelated Title", "Someone", null, 0f, false, false, EbookFormat.Epub, description = "a tale of a lonely robot")
        val noMatch = LibraryItem("id-n", "lib-1", "Dune", "Herbert", null, 0f, false, false, EbookFormat.Epub)
        allItemsFlow.value = listOf(bySeries, byDescription, noMatch)
        searchQueryFlow.value = "robot"
        val p = engine.projection.first { it.ungrouped.isNotEmpty() }
        assertEquals(listOf(bySeries, byDescription), p.ungrouped)
    }

    @Test
    fun `ungrouped offline-filter drops unavailable`() = runTest {
        val engine = makeEngine(epubRepository = epubRepoWithDownloads(setOf("id-Dune")))
        ungroupedFlow.value = listOf(item("Dune"), item("Foundation"))
        isOfflineFlow.value = true
        val p = engine.projection.first { it.ungrouped.isNotEmpty() }
        assertEquals(listOf(item("Dune")), p.ungrouped)
    }

    // --- inProgress / finished ---

    @Test
    fun `inProgress offline-filter`() = runTest {
        val engine = makeEngine(epubRepository = epubRepoWithDownloads(setOf("id-Dune")))
        inProgressFlow.value = listOf(item("Dune"), item("Foundation"))
        isOfflineFlow.value = true
        val p = engine.projection.first { it.inProgress.isNotEmpty() }
        assertEquals(listOf(item("Dune")), p.inProgress)
    }

    @Test
    fun `finished offline-filter`() = runTest {
        val engine = makeEngine(epubRepository = epubRepoWithDownloads(setOf("id-Dune")))
        finishedFlow.value = listOf(item("Dune"), item("Foundation"))
        isOfflineFlow.value = true
        val p = engine.projection.first { it.finished.isNotEmpty() }
        assertEquals(listOf(item("Dune")), p.finished)
    }

    // --- recentlyAdded ---

    @Test
    fun `recentlyAdded caps at 50`() = runTest {
        val engine = makeEngine()
        recentlyAddedFlow.value = (1..60).map { item("Book $it") }
        val p = engine.projection.first { it.recentlyAdded.isNotEmpty() }
        assertEquals(50, p.recentlyAdded.size)
    }

    // --- continueSeries ---

    @Test
    fun `continueSeries caps at 20`() = runTest {
        val engine = makeEngine()
        continueSeriesFlow.value = (1..30).map { item("B$it") }
        val p = engine.projection.first { it.continueSeries.isNotEmpty() }
        assertEquals(20, p.continueSeries.size)
    }

    // --- allBooks ---

    @Test
    fun `allBooks notStartedFilter composes with offline`() = runTest {
        val engine = makeEngine(epubRepository = epubRepoWithDownloads(setOf("id-Dune")))
        allBooksFlow.value = listOf(
            LibraryItem("id-Dune", "lib-1", "Dune", "H", null, 0f, false, false, EbookFormat.Epub),
            LibraryItem("id-Foundation", "lib-1", "Foundation", "A", null, 0f, false, false, EbookFormat.Epub),
            LibraryItem("id-Martian", "lib-1", "Martian", "W", null, 0.5f, false, false, EbookFormat.Epub),
        )
        isOfflineFlow.value = true
        notStartedFilterFlow.value = true
        val p = engine.projection.first { it.allBooks.isNotEmpty() }
        assertEquals(
            listOf(LibraryItem("id-Dune", "lib-1", "Dune", "H", null, 0f, false, false, EbookFormat.Epub)),
            p.allBooks,
        )
    }

    @Test
    fun `allBooks default sort is addedAt descending newest first`() = runTest {
        val engine = makeEngine()
        val older = LibraryItem("id-A", "lib-1", "Alpha", "X", null, 0f, false, false, EbookFormat.Epub, addedAt = 100L)
        val middle = LibraryItem("id-B", "lib-1", "Beta", "X", null, 0f, false, false, EbookFormat.Epub, addedAt = 200L)
        val newest = LibraryItem("id-C", "lib-1", "Gamma", "X", null, 0f, false, false, EbookFormat.Epub, addedAt = 300L)
        allBooksFlow.value = listOf(older, middle, newest)
        val p = engine.projection.first { it.allBooks.isNotEmpty() }
        assertEquals(listOf(newest, middle, older), p.allBooks)
    }

    @Test
    fun `allBooks sort demotes null and sentinel-0 addedAt to the end`() = runTest {
        val engine = makeEngine()
        val unknownNull = LibraryItem("id-N", "lib-1", "Ada", "X", null, 0f, false, false, EbookFormat.Epub, addedAt = null)
        val unknownZero = LibraryItem("id-Z", "lib-1", "Bea", "X", null, 0f, false, false, EbookFormat.Epub, addedAt = 0L)
        val real = LibraryItem("id-R", "lib-1", "Zed", "X", null, 0f, false, false, EbookFormat.Epub, addedAt = 1L)
        allBooksFlow.value = listOf(unknownNull, real, unknownZero)
        val p = engine.projection.first { it.allBooks.isNotEmpty() }
        assertEquals("id-R", p.allBooks.first().id, "real timestamp comes first")
        assertEquals(setOf("id-N", "id-Z"), p.allBooks.drop(1).map { it.id }.toSet())
    }

    @Test
    fun `allBooks TITLE_ASC sort mode orders alphabetically`() = runTest {
        val engine = makeEngine()
        val gamma = LibraryItem("id-C", "lib-1", "gamma", "X", null, 0f, false, false, EbookFormat.Epub, addedAt = 300L)
        val alpha = LibraryItem("id-A", "lib-1", "Alpha", "X", null, 0f, false, false, EbookFormat.Epub, addedAt = 100L)
        val beta = LibraryItem("id-B", "lib-1", "beta", "X", null, 0f, false, false, EbookFormat.Epub, addedAt = 200L)
        allBooksFlow.value = listOf(gamma, alpha, beta)
        librarySortModeFlow.value = LibrarySortMode.TITLE_ASC
        val p = engine.projection.first { it.allBooks.isNotEmpty() && it.allBooks.first().id == "id-A" }
        assertEquals(listOf(alpha, beta, gamma), p.allBooks)
    }

    @Test
    fun `allBooks TITLE_DESC sort mode reverses alphabetical order`() = runTest {
        val engine = makeEngine()
        val a = LibraryItem("id-A", "lib-1", "Alpha", "X", null, 0f, false, false, EbookFormat.Epub)
        val b = LibraryItem("id-B", "lib-1", "Beta", "X", null, 0f, false, false, EbookFormat.Epub)
        val c = LibraryItem("id-C", "lib-1", "Gamma", "X", null, 0f, false, false, EbookFormat.Epub)
        allBooksFlow.value = listOf(a, b, c)
        librarySortModeFlow.value = LibrarySortMode.TITLE_DESC
        val p = engine.projection.first { it.allBooks.isNotEmpty() && it.allBooks.first().id == "id-C" }
        assertEquals(listOf(c, b, a), p.allBooks)
    }

    @Test
    fun `allBooks AUTHOR_ASC sort mode orders by author with title tiebreak`() = runTest {
        val engine = makeEngine()
        val abbyA = LibraryItem("id-1", "lib-1", "Aardvark", "Abbot", null, 0f, false, false, EbookFormat.Epub)
        val abbyB = LibraryItem("id-2", "lib-1", "Zebras", "Abbot", null, 0f, false, false, EbookFormat.Epub)
        val zed = LibraryItem("id-3", "lib-1", "Middle", "Zed", null, 0f, false, false, EbookFormat.Epub)
        allBooksFlow.value = listOf(zed, abbyB, abbyA)
        librarySortModeFlow.value = LibrarySortMode.AUTHOR_ASC
        val p = engine.projection.first { it.allBooks.isNotEmpty() && it.allBooks.first().id == "id-1" }
        assertEquals(listOf(abbyA, abbyB, zed), p.allBooks)
    }

    @Test
    fun `allBooks RECENTLY_OPENED sort demotes never-opened items to the tail`() = runTest {
        val engine = makeEngine()
        val old = LibraryItem("id-A", "lib-1", "Alpha", "X", null, 0f, false, false, EbookFormat.Epub, lastOpenedAt = 100L)
        val fresh = LibraryItem("id-B", "lib-1", "Beta", "X", null, 0f, false, false, EbookFormat.Epub, lastOpenedAt = 500L)
        val never = LibraryItem("id-C", "lib-1", "Gamma", "X", null, 0f, false, false, EbookFormat.Epub, lastOpenedAt = null)
        allBooksFlow.value = listOf(never, old, fresh)
        librarySortModeFlow.value = LibrarySortMode.RECENTLY_OPENED
        val p = engine.projection.first { it.allBooks.isNotEmpty() && it.allBooks.first().id == "id-B" }
        assertEquals(listOf(fresh, old, never), p.allBooks)
    }

    @Test
    fun `allBooks ADDED_ASC sort orders oldest first unknown timestamps last`() = runTest {
        val engine = makeEngine()
        val oldest = LibraryItem("id-A", "lib-1", "Alpha", "X", null, 0f, false, false, EbookFormat.Epub, addedAt = 100L)
        val newer = LibraryItem("id-B", "lib-1", "Beta", "X", null, 0f, false, false, EbookFormat.Epub, addedAt = 500L)
        val unknown = LibraryItem("id-C", "lib-1", "Gamma", "X", null, 0f, false, false, EbookFormat.Epub, addedAt = 0L)
        allBooksFlow.value = listOf(unknown, newer, oldest)
        librarySortModeFlow.value = LibrarySortMode.ADDED_ASC
        val p = engine.projection.first { it.allBooks.isNotEmpty() && it.allBooks.first().id == "id-A" }
        assertEquals(listOf(oldest, newer, unknown), p.allBooks)
    }

    // --- toRead ---

    @Test
    fun `toRead intersects ids with allBooks then offline-filters`() = runTest {
        val engine = makeEngine(
            epubRepository = epubRepoWithDownloads(setOf("id-Dune")),
            toReadIds = setOf("id-Dune", "id-Foundation"),
        )
        allBooksFlow.value = listOf(item("Dune"), item("Foundation"), item("Other"))
        isOfflineFlow.value = true
        val p = engine.projection.first { it.toRead.isNotEmpty() }
        assertEquals(listOf(item("Dune")), p.toRead)
    }

    @Test
    fun `toRead LENGTH_ASC sorts audiobooks shortest first unknown length to tail`() = runTest {
        val engine = makeEngine(toReadIds = setOf("id-Long", "id-Short", "id-NoLength"))
        val long = LibraryItem("id-Long", "lib-1", "Long", "A", null, 0f, false, false, EbookFormat.Unsupported, hasAudio = true, audioDurationSec = 36000.0)
        val short = LibraryItem("id-Short", "lib-1", "Short", "A", null, 0f, false, false, EbookFormat.Unsupported, hasAudio = true, audioDurationSec = 3600.0)
        val noLength = LibraryItem("id-NoLength", "lib-1", "NoLength", "A", null, 0f, false, false, EbookFormat.Epub)
        allBooksFlow.value = listOf(long, short, noLength)
        librarySortModeFlow.value = LibrarySortMode.LENGTH_ASC
        val p = engine.projection.first { it.toRead.isNotEmpty() && it.toRead.first().id == "id-Short" }
        assertEquals(listOf(short, long, noLength), p.toRead)
    }

    @Test
    fun `toRead LENGTH_DESC sorts audiobooks longest first unknown length to tail`() = runTest {
        val engine = makeEngine(toReadIds = setOf("id-Long", "id-Short", "id-NoLength"))
        val long = LibraryItem("id-Long", "lib-1", "Long", "A", null, 0f, false, false, EbookFormat.Unsupported, hasAudio = true, audioDurationSec = 36000.0)
        val short = LibraryItem("id-Short", "lib-1", "Short", "A", null, 0f, false, false, EbookFormat.Unsupported, hasAudio = true, audioDurationSec = 3600.0)
        val noLength = LibraryItem("id-NoLength", "lib-1", "NoLength", "A", null, 0f, false, false, EbookFormat.Epub)
        allBooksFlow.value = listOf(short, long, noLength)
        librarySortModeFlow.value = LibrarySortMode.LENGTH_DESC
        val p = engine.projection.first { it.toRead.isNotEmpty() && it.toRead.first().id == "id-Long" }
        assertEquals(listOf(long, short, noLength), p.toRead)
    }

    // --- allBooks LENGTH sort ---

    @Test
    fun `allBooks LENGTH_ASC sorts audiobook-only items by duration shortest first`() = runTest {
        val engine = makeEngine()
        val long = LibraryItem("id-AL", "lib-1", "AudioLong", "A", null, 0f, false, false, EbookFormat.Unsupported, hasAudio = true, audioDurationSec = 36000.0)
        val short = LibraryItem("id-AS", "lib-1", "AudioShort", "A", null, 0f, false, false, EbookFormat.Unsupported, hasAudio = true, audioDurationSec = 1800.0)
        val noLength = LibraryItem("id-NL", "lib-1", "NoLength", "A", null, 0f, false, false, EbookFormat.Epub)
        allBooksFlow.value = listOf(long, noLength, short)
        librarySortModeFlow.value = LibrarySortMode.LENGTH_ASC
        val p = engine.projection.first { it.allBooks.isNotEmpty() && it.allBooks.first().id == "id-AS" }
        assertEquals(listOf(short, long, noLength), p.allBooks)
    }

    @Test
    fun `allBooks LENGTH_DESC sorts audiobook-only items by duration longest first`() = runTest {
        val engine = makeEngine()
        val long = LibraryItem("id-AL", "lib-1", "AudioLong", "A", null, 0f, false, false, EbookFormat.Unsupported, hasAudio = true, audioDurationSec = 36000.0)
        val short = LibraryItem("id-AS", "lib-1", "AudioShort", "A", null, 0f, false, false, EbookFormat.Unsupported, hasAudio = true, audioDurationSec = 1800.0)
        val comic = LibraryItem("id-CB", "lib-1", "Comic", "A", null, 0f, false, false, EbookFormat.Cbz, pageCount = 200)
        allBooksFlow.value = listOf(short, comic, long)
        librarySortModeFlow.value = LibrarySortMode.LENGTH_DESC
        val p = engine.projection.first { it.allBooks.isNotEmpty() && it.allBooks.first().id == "id-AL" }
        assertEquals(listOf(long, short, comic), p.allBooks)
    }

    @Test
    fun `allBooks LENGTH_ASC combined epub-audio item sorts by pageCount not audioDuration`() = runTest {
        // A combined item (hasAudio=true AND EbookFormat.Epub) is NOT audiobook-only, so it sorts
        // by pageCount. This prevents unit mixing when a Books library contains both EPUBs and
        // combined items whose audioDuration would dwarf EPUB position counts.
        val engine = makeEngine()
        val combinedShort = LibraryItem("id-CS", "lib-1", "CombinedShort", "A", null, 0f, false, false, EbookFormat.Epub, hasAudio = true, audioDurationSec = 36000.0, pageCount = 2000)
        val combinedLong = LibraryItem("id-CL", "lib-1", "CombinedLong", "A", null, 0f, false, false, EbookFormat.Epub, hasAudio = true, audioDurationSec = 1800.0, pageCount = 8000)
        allBooksFlow.value = listOf(combinedLong, combinedShort)
        librarySortModeFlow.value = LibrarySortMode.LENGTH_ASC
        val p = engine.projection.first { it.allBooks.isNotEmpty() && it.allBooks.first().id == "id-CS" }
        assertEquals(listOf(combinedShort, combinedLong), p.allBooks)
    }

    // --- annotations ---

    @Test
    fun `annotations are empty when query blank`() = runTest {
        val engine = makeEngine()
        allItemsFlow.value = listOf(itemWithServerId("b1", "Dune", "srv1"))
        annotationsFlow.value = listOf(annotation("a1", "srv1", "b1", "spice"))
        val p = engine.projection.first()
        assertEquals(emptyList<AnnotationSearchResult>(), p.annotations)
    }

    @Test
    fun `annotations match query scoped to library items`() = runTest {
        val engine = makeEngine()
        allItemsFlow.value = listOf(itemWithServerId("b1", "Dune", "srv1"))
        annotationsFlow.value = listOf(
            annotation("a1", "srv1", "b1", "conscience matters"),
            annotation("a2", "srv1", "b1", "irrelevant"),
            annotation("aX", "srv1", "NOT_IN_LIB", "conscience"),
        )
        searchQueryFlow.value = "conscience"
        val results = engine.projection.first { it.annotations.isNotEmpty() }.annotations
        assertEquals(listOf("a1"), results.map { it.annotation.id })
    }

    // --- audiobook bookmarks ---

    @Test
    fun `audiobookBookmarks empty when query blank`() = runTest {
        val engine = makeEngine()
        allItemsFlow.value = listOf(itemWithServerId("b1", "Dune", "srv1"))
        bookmarksFlow.value = listOf(bookmark("bm1", "srv1", "b1", "great line"))
        val p = engine.projection.first()
        assertEquals(emptyList<AudiobookBookmarkSearchResult>(), p.audiobookBookmarks)
    }

    @Test
    fun `audiobookBookmarks match query by title`() = runTest {
        val engine = makeEngine()
        allItemsFlow.value = listOf(itemWithServerId("b1", "Dune", "srv1"))
        bookmarksFlow.value = listOf(
            bookmark("bm1", "srv1", "b1", "great line"),
            bookmark("bm2", "srv1", "b1", "irrelevant"),
        )
        searchQueryFlow.value = "great"
        val results = engine.projection.first { it.audiobookBookmarks.isNotEmpty() }.audiobookBookmarks
        assertEquals(listOf("bm1"), results.map { it.bookmark.id })
    }
}
