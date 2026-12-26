package com.riffle.app.feature.reader.session

import com.riffle.feature.reader.ReaderSyncFactory
import com.riffle.core.sync.OpenReconcileTargets
import com.riffle.core.models.Annotation
import com.riffle.core.database.AnnotationEntity
import com.riffle.core.domain.AnnotationStore
import com.riffle.core.models.AudioIdentity
import com.riffle.core.domain.AudioIdentityResolver
import com.riffle.core.domain.AudioPlaybackPreferencesStore
import com.riffle.core.models.AudiobookIdentityResult
import com.riffle.core.models.EbookFormat
import com.riffle.core.domain.EpubOpenResult
import com.riffle.core.domain.EpubRepository
import com.riffle.core.domain.OpenableEpubRepository
import com.riffle.core.models.LibraryItem
import com.riffle.core.domain.LibraryObserver
import com.riffle.core.domain.ListeningPreferencesStore
import com.riffle.core.models.ReadaloudLink
import com.riffle.core.domain.ReadaloudLinkRepository
import com.riffle.core.models.Source
import com.riffle.core.domain.SourceRepository
import com.riffle.core.models.ServerType
import com.riffle.core.models.SourceUrl
import com.riffle.core.domain.ReadingPositionStore
import com.riffle.core.logging.RecordingLogger
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import okio.Path.Companion.toPath

@OptIn(ExperimentalCoroutinesApi::class)
class ReaderSessionLifecycleTest {

    private val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher())

    @After
    fun tearDown() {
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
    }

    // ── Fakes ────────────────────────────────────────────────────────────────────────────

    private class FakeLibraryObserver(
        private val items: Map<Pair<String, String>, LibraryItem>,
        private val activeItems: Map<String, LibraryItem>,
    ) : LibraryObserver {
        override fun observeLibraries(): Flow<List<com.riffle.core.models.Library>> = flowOf(emptyList())
        override fun observeLibraries(sourceId: String): Flow<List<com.riffle.core.models.Library>> = flowOf(emptyList())
        override fun observeLibraryItems(libraryId: String): Flow<List<LibraryItem>> = flowOf(emptyList())
        override fun observeUngroupedLibraryItems(libraryId: String): Flow<List<LibraryItem>> = flowOf(emptyList())
        override fun observeInProgressItems(libraryId: String): Flow<List<LibraryItem>> = flowOf(emptyList())
        override fun observeFinishedItems(libraryId: String): Flow<List<LibraryItem>> = flowOf(emptyList())
        override fun observeRecentlyAddedItems(libraryId: String): Flow<List<LibraryItem>> = flowOf(emptyList())
        override fun observeAllBooks(libraryId: String): Flow<List<LibraryItem>> = flowOf(emptyList())
        override fun observeSeries(libraryId: String): Flow<List<com.riffle.core.models.Series>> = flowOf(emptyList())
        override fun observeCollections(libraryId: String): Flow<List<com.riffle.core.models.Collection>> = flowOf(emptyList())
        override fun observeSeriesItems(seriesId: String): Flow<List<LibraryItem>> = flowOf(emptyList())
        override fun observeContinueSeriesItems(libraryId: String): Flow<List<LibraryItem>> = flowOf(emptyList())
        override fun observeCollectionItems(collectionId: String): Flow<List<LibraryItem>> = flowOf(emptyList())
        override suspend fun getItem(itemId: String): LibraryItem? = activeItems[itemId]
        override fun observeItem(itemId: String): Flow<LibraryItem?> = MutableStateFlow(activeItems[itemId])
        override suspend fun getItem(sourceId: String, itemId: String): LibraryItem? = items[sourceId to itemId]
        override suspend fun getLibrary(libraryId: String): com.riffle.core.models.Library? = null
        override suspend fun getSeriesIdForItem(sourceId: String, itemId: String): String? = null
    }

    private class FakeEpubRepository(
        private val outcome: EpubOpenResult,
    ) : OpenableEpubRepository {
        override suspend fun openEpub(item: LibraryItem): EpubOpenResult = outcome
        override suspend fun downloadEpub(item: LibraryItem, onProgress: (Long, Long) -> Unit) =
            error("not needed")
        override suspend fun removeDownload(sourceId: String, itemId: String) {}
        override fun isDownloaded(sourceId: String, itemId: String) = false
        override fun isCached(sourceId: String, itemId: String) = false
        override suspend fun cacheEpub(sourceId: String, itemId: String, bytes: ByteArray) {}
        override suspend fun saveReadingPosition(sourceId: String, itemId: String, cfi: String) {}
    }

    private class FakeServerRepository(
        private val active: Source?,
        private val extra: List<Source> = emptyList(),
    ) : SourceRepository {
        private val all: List<Source> get() = listOfNotNull(active) + extra
        override fun observeAll(): Flow<List<Source>> = flowOf(all)
        override suspend fun getActive(): Source? = active
        override suspend fun getById(sourceId: String): Source? = all.firstOrNull { it.id == sourceId }
        override suspend fun commit(
            pending: com.riffle.core.domain.PendingSource, hiddenLibraryIds: Set<String>,
        ) = com.riffle.core.domain.CommitSourceResult.Failure(RuntimeException("not needed"))
        override suspend fun setActive(sourceId: String) {}
        override suspend fun remove(sourceId: String) {}
        override suspend fun getSourceVersion(sourceId: String): String? = null
        override suspend fun ensureSyncNamespace(sourceId: String): com.riffle.core.domain.SyncNamespace =
            com.riffle.core.domain.SyncNamespace.Configured("abs-user")
    }

    private class FakeReadaloudLinkRepository(
        private val absLookup: Map<Pair<String, String>, ReadaloudLink> = emptyMap(),
        private val storytellerLookup: Map<Pair<String, String>, List<ReadaloudLink>> = emptyMap(),
    ) : ReadaloudLinkRepository {
        override fun observeAll(): Flow<List<ReadaloudLink>> = flowOf(absLookup.values.toList())
        override fun observeLinkedAbsItemIds(): Flow<Set<String>> = flowOf(emptySet())
        override suspend fun findByAbsItem(absSourceId: String, absLibraryItemId: String): ReadaloudLink? =
            absLookup[absSourceId to absLibraryItemId]
        override suspend fun findByStorytellerBook(storytellerSourceId: String, storytellerBookId: String): List<ReadaloudLink> =
            storytellerLookup[storytellerSourceId to storytellerBookId] ?: emptyList()
        override suspend fun unlinkAbsItem(absSourceId: String, absLibraryItemId: String) {}
        override suspend fun countForSource(sourceId: String): Int = 0
    }

    private class FakeAudioIdentityResolver(
        private val identity: AudioIdentity = AudioIdentity("srv", "audio-id"),
    ) : AudioIdentityResolver {
        override suspend fun resolveForStorytellerBook(storytellerSourceId: String, storytellerBookId: String) = identity
    }

    private class FakeAudioPlaybackPreferencesStore(private val speed: Float? = null) : AudioPlaybackPreferencesStore {
        override suspend fun load(identity: AudioIdentity): Float? = speed
        override suspend fun save(identity: AudioIdentity, speed: Float) {}
        override suspend fun clear(identity: AudioIdentity) {}
        override suspend fun rekey(old: AudioIdentity, new: AudioIdentity) {}
    }

    private class FakeListeningPreferencesStore(
        private val defaultSpeed: Float = 1.0f,
    ) : ListeningPreferencesStore {
        override val defaultPlaybackSpeed: Flow<Float> = flowOf(defaultSpeed)
        override val skipIntervalSeconds: Flow<Int> = flowOf(30)
        override val rewindIntervalSeconds: Flow<Int> = flowOf(15)
        override val rewindOnResumeSeconds: Flow<Int> = flowOf(0)
        override suspend fun setDefaultPlaybackSpeed(speed: Float) {}
        override suspend fun setSkipIntervalSeconds(seconds: Int) {}
        override suspend fun setRewindIntervalSeconds(seconds: Int) {}
        override suspend fun setRewindOnResumeSeconds(seconds: Int) {}
    }

    private class FakeAnnotationStore(
        private val byCfi: Map<Triple<String, String, String>, Annotation> = emptyMap(),
    ) : AnnotationStore {
        override fun observeHighlights(sourceId: String, itemId: String): Flow<List<Annotation>> = flowOf(emptyList())
        override fun observeBookmarks(sourceId: String, itemId: String): Flow<List<Annotation>> = flowOf(emptyList())
        override fun observeAnnotations(sourceId: String, itemId: String): Flow<List<Annotation>> = flowOf(emptyList())
        override fun observeAnnotationsForSource(sourceId: String): Flow<List<Annotation>> = flowOf(emptyList())
        override suspend fun createHighlight(
            sourceId: String, itemId: String, cfi: String, textSnippet: String, chapterHref: String,
            textBefore: String, textAfter: String, color: String, spineIndex: Int, progression: Double,
            embeddedFigures: List<com.riffle.core.models.EmbeddedFigure>?,
            originFontFamily: String,
            textSnippetHtml: String?,
        ): Annotation = error("not needed")
        override suspend fun createBookmark(
            sourceId: String, itemId: String, cfi: String, textSnippet: String, chapterHref: String,
            spineIndex: Int, progression: Double, bookmarkTitle: String,
            originFontFamily: String, fragmentAnchor: String?,
        ): Annotation = error("not needed")
        override suspend fun createImageAnnotation(
            sourceId: String, itemId: String, cfi: String, textSnippet: String, chapterHref: String,
            spineIndex: Int, progression: Double, imageHref: String?, imageSvg: String?, imageBytes: String?, color: String,
        ): Annotation = error("not needed")
        override suspend fun upgradeImageToCaptionHighlight(
            id: String, cfi: String, textSnippet: String, textBefore: String, textAfter: String,
            figure: com.riffle.core.models.EmbeddedFigure,
        ): Annotation? = null
        override suspend fun mergeFiguresIntoHighlight(
            id: String, newFigures: List<com.riffle.core.models.EmbeddedFigure>,
        ): Annotation? = null
        override suspend fun delete(id: String) {}
        override suspend fun recolor(id: String, color: String) {}
        override suspend fun updateNote(id: String, note: String?) {}
        override suspend fun renameBookmark(id: String, title: String) {}
        override suspend fun findByItemAndCfi(sourceId: String, itemId: String, cfi: String): Annotation? =
            byCfi[Triple(sourceId, itemId, cfi)]
        override suspend fun findImageAnnotationForFigure(
            sourceId: String, itemId: String, chapterHref: String, imageHref: String?, imageSvg: String?,
        ): Annotation? = null
        override suspend fun backfillNullOriginFontFamily(
            sourceId: String,
            itemId: String,
            fontFamily: String,
        ): Int = 0

        override suspend fun healSentinelOriginFontFamily(
            sourceId: String,
            itemId: String,
            sentinel: String,
            fontFamily: String,
        ): Int = 0

    }

    private class FakeReadingPositionStore(var position: String? = null) : ReadingPositionStore {
        override suspend fun load(sourceId: String, itemId: String): String? = position
        override suspend fun save(sourceId: String, itemId: String, payload: String) { position = payload }
        override suspend fun loadLocalUpdatedAt(sourceId: String, itemId: String): Long = 0L
        override suspend fun loadLastSyncedAt(sourceId: String, itemId: String): Long = 0L
        override suspend fun updateLocalTimestamp(sourceId: String, itemId: String, millis: Long) {}
        override suspend fun acceptServer(sourceId: String, itemId: String, payload: String, serverStamp: Long) {}
        override suspend fun markSyncedAt(sourceId: String, itemId: String, stamp: Long) {}
    }

    // ── Helpers ──────────────────────────────────────────────────────────────────────────

    private val activeServer = Source(
        id = "srv-abs",
        url = SourceUrl.parse("https://example.test")!!,
        isActive = true,
        insecureConnectionAllowed = false,
        username = "u",
        serverType = ServerType.AUDIOBOOKSHELF,
    )

    private val storytellerServer = activeServer.copy(id = "srv-st", serverType = ServerType.STORYTELLER_SERVICE)

    private val ebookItem = LibraryItem(
        id = "item-1",
        libraryId = "lib-1",
        title = "Book Title",
        author = "Author",
        coverUrl = null,
        readingProgress = 0f,
        isCached = true,
        isDownloaded = true,
        ebookFormat = EbookFormat.Epub,
        sourceId = "srv-abs",
    )

    /** Records call order so tests can pin that reconcile-then-open sequencing invariant. */
    private class RecordingItemProgressPuller(
        private val onPull: suspend () -> Unit = {},
    ) : com.riffle.core.data.ItemProgressPuller {
        val calls = mutableListOf<Pair<String, String>>()
        override suspend fun pullItem(sourceId: String, itemId: String) {
            calls += sourceId to itemId
            onPull()
        }
    }

    private class RecordingEpubRepository(
        private val outcome: EpubOpenResult,
        private val onOpen: (() -> Unit)? = null,
    ) : OpenableEpubRepository {
        var openCalls = 0
        override suspend fun openEpub(item: LibraryItem): EpubOpenResult {
            openCalls++
            onOpen?.invoke()
            return outcome
        }
        override suspend fun downloadEpub(item: LibraryItem, onProgress: (Long, Long) -> Unit) =
            error("not needed")
        override suspend fun removeDownload(sourceId: String, itemId: String) {}
        override fun isDownloaded(sourceId: String, itemId: String) = false
        override fun isCached(sourceId: String, itemId: String) = false
        override suspend fun cacheEpub(sourceId: String, itemId: String, bytes: ByteArray) {}
        override suspend fun saveReadingPosition(sourceId: String, itemId: String, cfi: String) {}
    }

    private fun makeLifecycle(
        openReconcileTargets: OpenReconcileTargets = OpenReconcileTargets(),
        libraryObserver: LibraryObserver = FakeLibraryObserver(
            items = mapOf(("srv-abs" to "item-1") to ebookItem),
            activeItems = mapOf("item-1" to ebookItem),
        ),
        epubRepository: OpenableEpubRepository = FakeEpubRepository(
            EpubOpenResult.Success(epubFile = "/tmp/dummy.epub".toPath(), lastPosition = null),
        ),
        sourceRepository: SourceRepository = FakeServerRepository(activeServer),
        readaloudLinkRepository: ReadaloudLinkRepository = FakeReadaloudLinkRepository(),
        audioPlaybackPreferencesStore: AudioPlaybackPreferencesStore = FakeAudioPlaybackPreferencesStore(speed = 1.25f),
        annotationStore: AnnotationStore = FakeAnnotationStore(),
        pub: Publication? = mockk(relaxed = true),
        cfiResolver: suspend (String) -> Locator? = { null },
        itemProgressPuller: com.riffle.core.data.ItemProgressPuller = com.riffle.core.data.NoopItemProgressPuller,
        readingPositionStore: ReadingPositionStore = FakeReadingPositionStore(),
    ): Pair<ReaderSessionLifecycle, OpenReconcileTargets> {
        val readerSyncFactory = mockk<com.riffle.feature.reader.ReaderSyncFactory>(relaxed = true).also {
            io.mockk.coEvery { it.createIfApplicable(any()) } returns null
            io.mockk.coEvery { it.createAudiobookFollowIfApplicable(any()) } returns null
        }
        val lifecycle = ReaderSessionLifecycle(
            openPublication = { pub },
            cfiStringToLocator = cfiResolver,
            libraryObserver = libraryObserver,
            epubRepository = epubRepository,
            sourceRepository = sourceRepository,
            readaloudLinkRepository = readaloudLinkRepository,
            audioIdentityResolver = FakeAudioIdentityResolver(),
            audioPlaybackPreferencesStore = audioPlaybackPreferencesStore,
            listeningPreferencesStore = FakeListeningPreferencesStore(defaultSpeed = 1.0f),
            openReconcileTargets = openReconcileTargets,
            readerSyncFactory = readerSyncFactory,
            annotationStore = annotationStore,
            logger = RecordingLogger(),
            itemProgressPuller = itemProgressPuller,
            readingPositionStore = readingPositionStore,
        )
        return lifecycle to openReconcileTargets
    }

    private fun params(
        itemId: String = "item-1",
        openAtCfi: String? = null,
        openAnnotationId: String? = null,
        startTocHref: String? = null,
        sourceId: String? = null,
    ) = ReaderSessionLifecycle.OpenParams(
        itemId = itemId,
        openAtCfi = openAtCfi,
        openAnnotationId = openAnnotationId,
        startTocHref = startTocHref,
        sourceId = sourceId,
    )

    // ── Tests ────────────────────────────────────────────────────────────────────────────

    /**
     * Load-bearing invariant for the "reader opens at old cfi then visibly jumps" fix: the puller
     * MUST complete BEFORE resolveReady reads the initial locator from DB. The epub open and puller
     * now run concurrently (open() was changed to overlap the ZIP parse with the network round-trip),
     * so the strict "puller before openEpub START" ordering no longer holds — but the behavioral
     * invariant does: both are called, and the outcome is Ready (resolveReady only runs after the
     * puller's withContext block returns).
     */
    @Test
    fun `open invokes both itemProgressPuller and epubRepository before resolveReady`() = runTest {
        val puller = RecordingItemProgressPuller {}
        val repo = RecordingEpubRepository(
            EpubOpenResult.Success(epubFile = "/tmp/dummy.epub".toPath(), lastPosition = null),
        )
        val (lifecycle, _) = makeLifecycle(epubRepository = repo, itemProgressPuller = puller)

        val outcome = lifecycle.open(params())

        assertEquals(listOf("srv-abs" to "item-1"), puller.calls)
        assertEquals(1, repo.openCalls)
        assertTrue("open should succeed after puller + epub open", outcome is ReaderSessionLifecycle.OpenOutcome.Ready)
    }

    /**
     * A slow/hung puller must not wedge the reader indefinitely — the lifecycle bounds the
     * pre-open reconcile so the reader still opens (at the local locator) if the server never
     * responds. Regression pin for the 1.5s timeout in `open()`.
     */
    @Test
    fun `open proceeds after puller timeout instead of hanging the reader`() = runTest {
        val slowPuller = RecordingItemProgressPuller {
            kotlinx.coroutines.delay(60_000L)
        }
        val repo = RecordingEpubRepository(
            EpubOpenResult.Success(epubFile = "/tmp/dummy.epub".toPath(), lastPosition = null),
        )
        val (lifecycle, _) = makeLifecycle(epubRepository = repo, itemProgressPuller = slowPuller)

        val outcome = lifecycle.open(params())

        assertTrue(outcome is ReaderSessionLifecycle.OpenOutcome.Ready)
        assertEquals(1, repo.openCalls)
    }

    /**
     * Regression: the puller runs concurrently with epubRepository.openEpub(), so openEpub's
     * lastPosition was captured before the puller wrote the server-fresh position to the DB.
     * The lifecycle must re-read position from the store after both complete, so the initial
     * locator reflects the puller's DB update rather than the stale local value.
     */
    @Test
    fun `open uses puller-updated position as initial locator, not stale openEpub snapshot`() = runTest {
        val positionStore = FakeReadingPositionStore(position = null)
        // A locator JSON that the lifecycle will store after the puller writes it. We verify via the
        // cfiResolver path so the test stays independent of Readium's URL-validation quirks.
        val serverLocatorCfi = "epubcfi(/6/4!/4/2[body01]/1:0)"
        val puller = RecordingItemProgressPuller {
            positionStore.position = serverLocatorCfi
        }
        val capturedCfi = mutableListOf<String>()
        val capturedLocator = mockk<Locator>(relaxed = true)
        val (lifecycle, _) = makeLifecycle(
            epubRepository = FakeEpubRepository(
                EpubOpenResult.Success(epubFile = "/tmp/dummy.epub".toPath(), lastPosition = null),
            ),
            itemProgressPuller = puller,
            readingPositionStore = positionStore,
            cfiResolver = { cfi ->
                capturedCfi += cfi
                capturedLocator
            },
        )

        val outcome = lifecycle.open(params()) as ReaderSessionLifecycle.OpenOutcome.Ready

        // The puller wrote a position to the store; the lifecycle must re-read it after the puller
        // completes. Before this fix, the initial locator was null (openEpub snapshot was null).
        assertEquals(listOf(serverLocatorCfi), capturedCfi)
        assertSame(capturedLocator, outcome.effectiveInitialLocator)
    }

    /**
     * A non-cancellation exception from the puller (network failure, DB glitch) must NOT abort
     * reader-open — the whole point of the puller is a best-effort pre-sync. Regression pin: prior
     * `withTimeoutOrNull { runCatching { ... } }` swallowed exceptions but also swallowed
     * CancellationException; the current try/catch inside the timeout block catches ordinary
     * failures and lets the reader still open at the local locator.
     */
    @Test
    fun `open still opens the reader when puller throws a non-cancellation exception`() = runTest {
        val throwingPuller = object : com.riffle.core.data.ItemProgressPuller {
            override suspend fun pullItem(sourceId: String, itemId: String) {
                throw RuntimeException("simulated network failure")
            }
        }
        val repo = RecordingEpubRepository(
            EpubOpenResult.Success(epubFile = "/tmp/dummy.epub".toPath(), lastPosition = null),
        )
        val (lifecycle, _) = makeLifecycle(epubRepository = repo, itemProgressPuller = throwingPuller)

        val outcome = lifecycle.open(params())

        assertTrue(outcome is ReaderSessionLifecycle.OpenOutcome.Ready)
        assertEquals(1, repo.openCalls)
    }

    @Test
    fun `open returns Error when item is missing`() = runTest {
        val (lifecycle, _) = makeLifecycle(
            libraryObserver = FakeLibraryObserver(items = emptyMap(), activeItems = emptyMap()),
        )
        val outcome = lifecycle.open(params())
        assertTrue(outcome is ReaderSessionLifecycle.OpenOutcome.Error)
        assertEquals("Book not found", (outcome as ReaderSessionLifecycle.OpenOutcome.Error).message)
        assertNull(lifecycle.publication.value)
    }

    @Test
    fun `open succeeds when sourceId in params resolves item not in active source`() = runTest {
        // Regression: items from non-active sources (e.g. Chitanka downloaded books) must be
        // found via getItem(sourceId, itemId), not just getItem(itemId) which checks active server.
        val nonActiveSourceId = "src-chitanka"
        val chitankaItem = ebookItem.copy(sourceId = nonActiveSourceId)
        val (lifecycle, _) = makeLifecycle(
            libraryObserver = FakeLibraryObserver(
                items = mapOf((nonActiveSourceId to "item-1") to chitankaItem),
                activeItems = emptyMap(), // item NOT in active (ABS) server
            ),
        )
        val outcome = lifecycle.open(params(sourceId = nonActiveSourceId))
        assertTrue("Expected Ready, got $outcome", outcome is ReaderSessionLifecycle.OpenOutcome.Ready)
    }

    @Test
    fun `open with cross-source params sets resolvedReaderServerId to book source not active source`() = runTest {
        // Regression for annotation loading bug: when a book from source B is opened while
        // source A is active (e.g. from the Riffle cross-source screen), resolvedReaderServerId
        // must equal source B's id so annotations are fetched from the correct (sourceId, itemId)
        // key and not from source A where they don't exist.
        val absSource = activeServer               // active source: srv-abs
        val secondSource = activeServer.copy(id = "srv-abs-2", isActive = false)
        val secondSourceItem = ebookItem.copy(sourceId = secondSource.id)
        val (lifecycle, _) = makeLifecycle(
            libraryObserver = FakeLibraryObserver(
                items = mapOf((secondSource.id to "item-1") to secondSourceItem),
                activeItems = mapOf("item-1" to ebookItem), // active source has a DIFFERENT item
            ),
            sourceRepository = FakeServerRepository(active = absSource, extra = listOf(secondSource)),
        )
        val outcome = lifecycle.open(params(sourceId = secondSource.id))
            as ReaderSessionLifecycle.OpenOutcome.Ready

        assertEquals(secondSource.id, outcome.resolvedReaderServerId)
    }

    @Test
    fun `open returns Error when EPUB open fails`() = runTest {
        val (lifecycle, _) = makeLifecycle(
            epubRepository = FakeEpubRepository(EpubOpenResult.Offline),
        )
        val outcome = lifecycle.open(params())
        assertTrue(outcome is ReaderSessionLifecycle.OpenOutcome.Error)
        assertEquals("Book not available offline", (outcome as ReaderSessionLifecycle.OpenOutcome.Error).message)
    }

    @Test
    fun `open returns Error when publication cannot be opened`() = runTest {
        val (lifecycle, _) = makeLifecycle(pub = null)
        val outcome = lifecycle.open(params())
        assertTrue(outcome is ReaderSessionLifecycle.OpenOutcome.Error)
        assertEquals("Failed to open EPUB", (outcome as ReaderSessionLifecycle.OpenOutcome.Error).message)
        assertNull(lifecycle.publication.value)
    }

    @Test
    fun `open on ABS server without match uses itemId as audio ids and marks reconcile open`() = runTest {
        val reconcile = OpenReconcileTargets()
        val (lifecycle, _) = makeLifecycle(openReconcileTargets = reconcile)
        val outcome = lifecycle.open(params()) as ReaderSessionLifecycle.OpenOutcome.Ready

        assertFalse(outcome.isStorytellerService)
        assertEquals("item-1", outcome.resolvedAudioBookId)
        assertEquals("srv-abs", outcome.resolvedAudioServerId)
        assertEquals("srv-abs", outcome.resolvedReaderServerId)
        assertNull(outcome.resolvedAudiobookItemId)
        assertEquals(1.25f, outcome.resolvedInitialSpeed, 0.0001f)
        assertTrue(reconcile.isOpen("srv-abs", "item-1"))
        assertNotNull(lifecycle.publication.value)
    }

    @Test
    fun `open with matched link resolves audiobook id and identity from link`() = runTest {
        val link = ReadaloudLink(
            storytellerSourceId = "srv-st",
            storytellerBookId = "st-book-1",
            absSourceId = "srv-abs",
            absLibraryItemId = "item-1",
            userConfirmed = true,
            identityResult = AudiobookIdentityResult.UNKNOWN,
        )
        val audiobookItem = ebookItem.copy(id = "item-2", hasAudio = true)
        val siblingLinks = listOf(
            link,
            link.copy(absLibraryItemId = "item-2"),
        )
        val (lifecycle, _) = makeLifecycle(
            libraryObserver = FakeLibraryObserver(
                items = mapOf(
                    ("srv-abs" to "item-1") to ebookItem,
                    ("srv-abs" to "item-2") to audiobookItem,
                ),
                activeItems = mapOf("item-1" to ebookItem, "item-2" to audiobookItem),
            ),
            readaloudLinkRepository = FakeReadaloudLinkRepository(
                absLookup = mapOf(("srv-abs" to "item-1") to link),
                storytellerLookup = mapOf(("srv-st" to "st-book-1") to siblingLinks),
            ),
        )
        val outcome = lifecycle.open(params()) as ReaderSessionLifecycle.OpenOutcome.Ready

        assertEquals("st-book-1", outcome.resolvedAudioBookId)
        assertEquals("srv-st", outcome.resolvedAudioServerId)
        assertEquals("item-2", outcome.resolvedAudiobookItemId)
    }

    @Test
    fun `open on Storyteller service keeps itemId as audio ids`() = runTest {
        val (lifecycle, _) = makeLifecycle(
            sourceRepository = FakeServerRepository(storytellerServer),
        )
        val outcome = lifecycle.open(params()) as ReaderSessionLifecycle.OpenOutcome.Ready

        assertTrue(outcome.isStorytellerService)
        assertEquals("item-1", outcome.resolvedAudioBookId)
        assertEquals("srv-st", outcome.resolvedAudioServerId)
    }

    @Test
    fun `open with openAtCfi resolves openAtLocator and initialFocusAnnotationId`() = runTest {
        val cfi = "epubcfi(/6/2!/4/2)"
        val resolvedLocator = Locator(
            href = mockk(relaxed = true),
            mediaType = org.readium.r2.shared.util.mediatype.MediaType.XHTML,
            locations = Locator.Locations(progression = 0.7),
        )
        val annotation = makeAnnotation(id = "ann-99", cfi = cfi)
        val (lifecycle, _) = makeLifecycle(
            annotationStore = FakeAnnotationStore(
                byCfi = mapOf(Triple("srv-abs", "item-1", cfi) to annotation),
            ),
            cfiResolver = { c -> if (c == cfi) resolvedLocator else null },
        )
        val outcome = lifecycle.open(params(openAtCfi = cfi)) as ReaderSessionLifecycle.OpenOutcome.Ready

        assertEquals(resolvedLocator.href, outcome.openAtLocator?.href)
        assertEquals(resolvedLocator.mediaType, outcome.openAtLocator?.mediaType)
        assertEquals(resolvedLocator.locations, outcome.openAtLocator?.locations)
        assertEquals(annotation.textSnippet, outcome.openAtLocator?.text?.highlight)
        assertEquals(annotation.textBefore, outcome.openAtLocator?.text?.before)
        assertEquals(annotation.textAfter, outcome.openAtLocator?.text?.after)
        assertEquals("ann-99", outcome.initialFocusAnnotationId)
        assertSame(outcome.openAtLocator, outcome.initialLocator)
        assertSame(outcome.openAtLocator, outcome.effectiveInitialLocator)
    }

    @Test
    fun `open at bookmark restores persisted live-reader progression instead of translated CFI approximation`() = runTest {
        val cfi = "epubcfi(/6/2!/4/2)"
        val cfiApproximation = Locator(
            href = mockk(relaxed = true),
            mediaType = org.readium.r2.shared.util.mediatype.MediaType.XHTML,
            locations = Locator.Locations(progression = 0.7),
        )
        val bookmark = makeAnnotation(
            id = "bookmark-99",
            type = AnnotationEntity.TYPE_BOOKMARK,
            cfi = cfi,
        )
        val (lifecycle, _) = makeLifecycle(
            annotationStore = FakeAnnotationStore(
                byCfi = mapOf(Triple("srv-abs", "item-1", cfi) to bookmark),
            ),
            cfiResolver = { c -> if (c == cfi) cfiApproximation else null },
        )

        val outcome = lifecycle.open(params(openAtCfi = cfi)) as ReaderSessionLifecycle.OpenOutcome.Ready

        assertEquals(
            "cold-open bookmark navigation must use the original page boundary saved on the row",
            bookmark.progression,
            outcome.openAtLocator!!.locations.progression!!,
            0.000001,
        )
        assertNull(outcome.openAtLocator!!.text.highlight)
        assertSame(outcome.openAtLocator, outcome.initialLocator)
    }

    @Test
    fun `open at new-style bookmark puts fragmentAnchor in locations fragments`() = runTest {
        val cfi = "epubcfi(/6/2!/4/2)"
        val cfiApproximation = Locator(
            href = mockk(relaxed = true),
            mediaType = org.readium.r2.shared.util.mediatype.MediaType.XHTML,
            locations = Locator.Locations(progression = 0.43),
        )
        val bookmark = makeAnnotation(
            id = "bm-new",
            type = AnnotationEntity.TYPE_BOOKMARK,
            cfi = cfi,
        ).copy(fragmentAnchor = "para-ch03")
        val (lifecycle, _) = makeLifecycle(
            annotationStore = FakeAnnotationStore(
                byCfi = mapOf(Triple("srv-abs", "item-1", cfi) to bookmark),
            ),
            cfiResolver = { c -> if (c == cfi) cfiApproximation else null },
        )

        val outcome = lifecycle.open(params(openAtCfi = cfi)) as ReaderSessionLifecycle.OpenOutcome.Ready

        assertEquals(
            "cold-open new-style bookmark must put fragmentAnchor into locations.fragments",
            listOf("para-ch03"),
            outcome.openAtLocator!!.locations.fragments,
        )
        assertNull(outcome.openAtLocator!!.text.highlight)
    }

    @Test
    fun `open carries route annotation id when exact CFI lookup misses`() = runTest {
        val cfi = "epubcfi(/6/2!/4/2)"
        val resolvedLocator = Locator(
            href = mockk(relaxed = true),
            mediaType = org.readium.r2.shared.util.mediatype.MediaType.XHTML,
            locations = Locator.Locations(progression = 0.7),
        )
        val (lifecycle, _) = makeLifecycle(
            cfiResolver = { candidate -> if (candidate == cfi) resolvedLocator else null },
        )

        val outcome = lifecycle.open(
            params(openAtCfi = cfi, openAnnotationId = "ann-from-route"),
        ) as ReaderSessionLifecycle.OpenOutcome.Ready

        assertEquals("ann-from-route", outcome.initialFocusAnnotationId)
        assertSame(outcome.openAtLocator, outcome.initialLocator)
    }

    @Test
    fun `open with TOC nav nulls initialLocator but retains effectiveInitialLocator`() = runTest {
        val cfi = "epubcfi(/6/2!/4/2)"
        val resolved = mockk<Locator>(relaxed = true)
        val (lifecycle, _) = makeLifecycle(
            cfiResolver = { resolved },
        )
        val outcome = lifecycle.open(params(openAtCfi = cfi, startTocHref = "chapter-2.xhtml"))
            as ReaderSessionLifecycle.OpenOutcome.Ready

        assertNull(outcome.initialLocator)
        assertNull(outcome.initialFocusAnnotationId)
        assertSame(resolved, outcome.effectiveInitialLocator)
        assertSame(resolved, outcome.openAtLocator)
    }

    @Test
    fun `open builds matchedSync from readerSyncFactory`() = runTest {
        val (lifecycle, _) = makeLifecycle()
        val outcome = lifecycle.open(params())
        assertTrue(outcome is ReaderSessionLifecycle.OpenOutcome.Ready)
        val ms = lifecycle.matchedSync.value
        assertNotNull(ms)
        assertNull(ms!!.readerSync)
        assertNull(ms.audiobookFollow)
        assertEquals("srv-abs", ms.sourceId)
    }

    @Test
    fun `tryClaimCloseSync is idempotent until resetCloseSync`() = runTest {
        val (lifecycle, _) = makeLifecycle()
        lifecycle.open(params())
        assertTrue(lifecycle.tryClaimCloseSync())
        assertFalse(lifecycle.tryClaimCloseSync())
        lifecycle.resetCloseSync()
        assertTrue(lifecycle.tryClaimCloseSync())
    }

    @Test
    fun `onCleared releases openReconcile claim`() = runTest {
        val reconcile = OpenReconcileTargets()
        val (lifecycle, _) = makeLifecycle(openReconcileTargets = reconcile)
        lifecycle.open(params())
        assertTrue(reconcile.isOpen("srv-abs", "item-1"))
        lifecycle.onCleared()
        assertFalse(reconcile.isOpen("srv-abs", "item-1"))
        assertNull(lifecycle.publication.value)
    }

    /**
     * Warm-cache handoff: extractPublicationForWarmCache() must return the current publication
     * and null out the internal reference so onCleared() does not double-close it.
     */
    @Test
    fun `extractPublicationForWarmCache returns publication and prevents onCleared from closing it`() = runTest {
        val pub = mockk<Publication>(relaxed = true)
        val (lifecycle, _) = makeLifecycle(pub = pub)
        lifecycle.open(params())
        assertSame(pub, lifecycle.publication.value)

        val extracted = lifecycle.extractPublicationForWarmCache()
        assertSame(pub, extracted)
        assertNull(lifecycle.publication.value)

        // onCleared should not close pub since the reference is already null.
        lifecycle.onCleared()
        verify(exactly = 0) { pub.close() }
    }

    @Test
    fun `extractPublicationForWarmCache returns null before open`() = runTest {
        val (lifecycle, _) = makeLifecycle()
        assertNull(lifecycle.extractPublicationForWarmCache())
    }

    /**
     * Parallelism invariant: when openPublication is provided by a warm-cache hit (instant),
     * the reader still pulls progress before resolving — the puller runs concurrently and both
     * complete before resolveReadyWithPub is called.
     */
    @Test
    fun `open with instant openPublication still invokes puller and returns Ready`() = runTest {
        val puller = RecordingItemProgressPuller {}
        val pub = mockk<Publication>(relaxed = true)
        val (lifecycle, _) = makeLifecycle(pub = pub, itemProgressPuller = puller)

        val outcome = lifecycle.open(params())

        assertTrue(outcome is ReaderSessionLifecycle.OpenOutcome.Ready)
        assertEquals(listOf("srv-abs" to "item-1"), puller.calls)
    }
}
