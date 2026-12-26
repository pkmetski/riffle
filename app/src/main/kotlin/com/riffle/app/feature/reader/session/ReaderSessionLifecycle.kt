@file:OptIn(org.readium.r2.shared.ExperimentalReadiumApi::class)

package com.riffle.app.feature.reader.session

import com.riffle.feature.reader.AudiobookFollow
import com.riffle.feature.reader.ReaderSyncCoordinator
import com.riffle.feature.reader.ReaderSyncFactory
import com.riffle.core.sync.OpenReconcileTargets
import com.riffle.core.domain.AnnotationStore
import com.riffle.core.models.AudioIdentity
import com.riffle.core.domain.AudioIdentityResolver
import com.riffle.core.domain.AudioPlaybackPreferencesStore
import com.riffle.core.domain.EpubOpenResult
import com.riffle.core.domain.OpenableEpubRepository
import com.riffle.core.domain.LibraryObserver
import com.riffle.core.domain.ReadingPositionStore
import com.riffle.core.domain.ListeningPreferencesStore
import com.riffle.core.domain.ReadaloudLinkRepository
import com.riffle.core.models.Source
import com.riffle.core.domain.SourceRepository
import com.riffle.core.models.ServerType
import com.riffle.core.logging.LogChannel
import com.riffle.core.logging.Logger
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipFile

/**
 * Owns book-open orchestration, matched-book cross-sync state, and per-session bookkeeping
 * (`Publication`, `epubFile`, `epubZip`, `closeSyncDone`) previously scattered across
 * [com.riffle.app.feature.reader.EpubReaderViewModel].
 *
 * The lifecycle resolves everything the VM needs to bind its per-book collaborators
 * (readaloud, position, bookmarks, annotations) and hands back an [OpenOutcome.Ready] payload.
 * Binding itself stays in the VM — the seam is intentionally Compose-facing-composer + resolver,
 * not a super-orchestrator.
 *
 * MUST NOT import android.webkit.*, ContinuousReaderView, or any Compose types.
 */
class ReaderSessionLifecycle constructor(
    private val openPublication: suspend (File) -> Publication?,
    private val cfiStringToLocator: suspend (String) -> Locator?,
    private val libraryObserver: LibraryObserver,
    private val epubRepository: OpenableEpubRepository,
    private val sourceRepository: SourceRepository,
    private val readaloudLinkRepository: ReadaloudLinkRepository,
    private val audioIdentityResolver: AudioIdentityResolver,
    private val audioPlaybackPreferencesStore: AudioPlaybackPreferencesStore,
    private val listeningPreferencesStore: ListeningPreferencesStore,
    private val openReconcileTargets: OpenReconcileTargets,
    private val readerSyncFactory: ReaderSyncFactory,
    private val annotationStore: AnnotationStore,
    private val logger: Logger,
    private val itemProgressPuller: com.riffle.core.data.ItemProgressPuller,
    private val readingPositionStore: ReadingPositionStore,
    /** Optional hook for sources that build a [Publication] without downloading an EPUB file.
     *  Receives (sourceId, itemId) and returns (publication, lastPositionJson?).
     *  When non-null and returning non-null, the normal [epubRepository.openEpub] path is skipped. */
    private val openLazy: (suspend (String, String) -> Pair<Publication, String?>?)? = null,
) {

    interface Factory {
        fun create(
            openPublication: suspend (File) -> Publication?,
            cfiStringToLocator: suspend (String) -> Locator?,
            openLazy: (suspend (String, String) -> Pair<Publication, String?>?)? = null,
        ): ReaderSessionLifecycle
    }

    private val _publication = MutableStateFlow<Publication?>(null)
    val publication: StateFlow<Publication?> = _publication

    private val _matchedSync = MutableStateFlow<MatchedSync?>(null)
    val matchedSync: StateFlow<MatchedSync?> = _matchedSync

    @Volatile private var epubFile: File? = null
    @Volatile private var epubZip: ZipFile? = null

    // Teardown state — needed to release the openReconcile claims made during open(). Held here
    // rather than derived from matchedSync because matchedSync.sourceId is only set when a match
    // was resolved; a single-peer session still needs to release its own claim.
    @Volatile private var readerServerId: String? = null
    @Volatile private var readerItemId: String? = null

    private val closeSyncDone = AtomicBoolean(false)

    /**
     * Legacy raw-`epubcfi(...)` translation is passed as a suspending lambda so the lifecycle
     * stays free of the CFI-parsing helpers the VM already owns. A follow-up may lift these here.
     */
    suspend fun open(params: OpenParams): OpenOutcome {
        // Hop to IO for the network + Room + zip work below. Callers invoke open() from
        // viewModelScope (Main.immediate); leaving getItem / pullItem / openEpub on main was
        // ~300ms of pre-visible stall on cold open. resolveReady returns to caller context
        // implicitly on return.
        val item = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            params.sourceId?.let { libraryObserver.getItem(it, params.itemId) }
                ?: libraryObserver.getItem(params.itemId)
        } ?: return OpenOutcome.Error("Book not found")

        // Lazy path: source built a Publication directly (e.g. O'Reilly per-chapter streaming).
        // Provides its own lastPositionJson — progress pull not needed.
        val lazyPair = openLazy?.invoke(item.sourceId, item.id)
        if (lazyPair != null) {
            return resolveReadyWithPub(lazyPair.first, lazyPair.second, item.title, params)
        }

        // Run epub open + Readium parse and the progress pull concurrently — they are independent.
        // The epub work (file resolution → Readium ZIP parse) runs in parallel with the puller,
        // so total latency is max(epubWork, puller) instead of epubWork + puller.
        //
        // IMPORTANT: epubResult.lastPosition is captured by openEpub() while the puller runs
        // concurrently and may not reflect the server-fresh position yet. After both complete,
        // we re-read position from the store so the puller's DB update is always honoured.
        //
        // Cancellation note: a plain runCatching around a suspending call swallows
        // CancellationException — re-throw it explicitly inside the puller catch block.
        return kotlinx.coroutines.coroutineScope {
            // Run the EPUB file I/O concurrently with the progress puller. openPublication is kept
            // out of the async(IO) block so it runs on the caller's context (Dispatchers.Main) after
            // await() — Readium's publicationOpener.open() must not be called from an IO thread.
            val epubResultDeferred = async(kotlinx.coroutines.Dispatchers.IO) {
                epubRepository.openEpub(item)
            }
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                kotlinx.coroutines.withTimeoutOrNull(1_500L) {
                    try {
                        itemProgressPuller.pullItem(item.sourceId, item.id)
                    } catch (t: Throwable) {
                        if (t is kotlinx.coroutines.CancellationException) throw t
                        logger.w(LogChannel.ProgressSync) {
                            "ReaderSessionLifecycle: puller failed for source=${item.sourceId} item=${item.id} — " +
                                "${t::class.simpleName}: ${t.message}"
                        }
                    }
                }
            }
            val epubResult = epubResultDeferred.await()
            when {
                epubResult is EpubOpenResult.NetworkError -> OpenOutcome.Error(
                    // Use `toString()` as the fallback: `Throwable.message` is null for exceptions like
                    // NullPointerException / KotlinNullPointerException / IOException that were
                    // thrown with no reason, which surfaced to the user as "Network error: null".
                    // toString() includes the exception class name at minimum ("java.io.IOException")
                    // so the user gets a debuggable string instead of "null".
                    "Network error: ${epubResult.cause.message ?: epubResult.cause.toString()}",
                )
                epubResult is EpubOpenResult.Offline -> OpenOutcome.Error("Book not available offline")
                else -> {
                    epubResult as EpubOpenResult.Success
                    val resolvedFile = File(epubResult.epubFile.toString())
                    val pub = openPublication(resolvedFile)
                    if (pub == null) {
                        OpenOutcome.Error("Failed to open EPUB")
                    } else {
                        epubFile = resolvedFile
                        // Re-read position after puller completes — position captured concurrently
                        // with the puller may be stale (the puller's DB write wins).
                        val lastPosition = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            readingPositionStore.load(item.sourceId, item.id)
                        }
                        resolveReadyWithPub(pub, lastPosition, item.title, params)
                    }
                }
            }
        }
    }

    private suspend fun resolveReadyWithPub(
        pub: Publication,
        lastPosition: String?,
        title: String,
        params: OpenParams,
    ): OpenOutcome {
        _publication.value = pub

        // Prefer the explicit sourceId from navigation (cross-source opens from the Riffle screen)
        // over the currently-active source. Using the active source here was the root cause of
        // annotations, bookmarks, and readaloud links all being looked up under the wrong source
        // when the user opened a book that belongs to a non-active source.
        val bookSource: Source? = if (params.sourceId != null) {
            sourceRepository.getById(params.sourceId) ?: sourceRepository.getActive()
        } else {
            sourceRepository.getActive()
        }
        val effectiveServerId: String? = bookSource?.id
        val isStorytellerService = bookSource?.serverType == ServerType.STORYTELLER_SERVICE

        // Matched ABS book → key the bundle by the linked Storyteller book id (the bundle is
        // stored under that id, not the ABS item id). Storyteller side keeps itemId.
        val link = if (!isStorytellerService && effectiveServerId != null) {
            readaloudLinkRepository.findByAbsItem(effectiveServerId, params.itemId)
        } else {
            null
        }
        val resolvedAudioBookId = link?.storytellerBookId ?: params.itemId
        val resolvedAudioServerId = link?.storytellerSourceId ?: effectiveServerId ?: ""
        val resolvedReaderServerId = effectiveServerId

        // The audiobook to switch to on swipe-up: among this readaloud's ABS targets, the
        // listenable one (in a split library), or this same item if it's a combined ebook+audio.
        val resolvedAudiobookItemId = link?.let { l ->
            readaloudLinkRepository.findByStorytellerBook(l.storytellerSourceId, l.storytellerBookId)
                .firstOrNull { t ->
                    t.absLibraryItemId != params.itemId &&
                        libraryObserver.getItem(t.absSourceId, t.absLibraryItemId)?.isListenable == true
                }
                ?.absLibraryItemId
        }
        logger.d(LogChannel.Handoff) { "RA.audiobookItemId resolved=$resolvedAudiobookItemId (overlay can now mount)" }

        val resolvedAudioSettingsIdentity = if (link != null) {
            audioIdentityResolver.resolveForStorytellerBook(link.storytellerSourceId, link.storytellerBookId)
        } else {
            AudioIdentity(effectiveServerId ?: "", params.itemId)
        }
        val resolvedInitialSpeed = audioPlaybackPreferencesStore.load(resolvedAudioSettingsIdentity)
            ?: listeningPreferencesStore.defaultPlaybackSpeed.first()

        // Record teardown state BEFORE the markOpen so any suspend between here and the return
        // still gets its claim released via onCleared() — else a slow / failing DataStore read on
        // the initial-speed load below would leak an openReconcile claim forever.
        readerServerId = resolvedReaderServerId
        readerItemId = params.itemId
        // Claim this book so the durable sweep leaves it to this reader's own cycle (ADR 0036).
        effectiveServerId?.let { openReconcileTargets.markOpen(it, params.itemId) }

        val openAtCfiNonBlank = params.openAtCfi?.takeIf { it.isNotBlank() }
        // A search-result / annotation-tap open overrides the saved position. Requires `publication`
        // (set above) — cfiStringToLocator resolves against it.
        // openAtCfi accepts two formats:
        //   1. Raw CFI string ("epubcfi(...)") — primary path for annotation and deep-link navigation
        //   2. Readium Locator JSON ("{...}") — fallback for callers that only have locator JSON
        val isLocatorJson = openAtCfiNonBlank?.startsWith("{") == true
        val resolvedOpenAtLocator = openAtCfiNonBlank?.let { cfiOrJson ->
            if (isLocatorJson) {
                runCatching { Locator.fromJSON(JSONObject(cfiOrJson)) }.getOrNull()
            } else {
                cfiStringToLocator(cfiOrJson)
            }
        }
        // openAtCfiNonBlank is non-null whenever resolvedOpenAtLocator is (the locator is derived
        // from it). Fetch the matching row once: its id drives Continuous mark focus, its
        // TextQuote makes highlight locators exact, and its persisted progression restores a
        // bookmark's original live-reader page boundary.
        // CFI lookup only applies when openAtCfi is a raw CFI — a JSON locator carries no
        // standalone CFI to match against, and annotationStore.findByItemAndCfi would return null.
        val openAtAnnotation = if (
            resolvedOpenAtLocator != null &&
            resolvedReaderServerId != null &&
            !isLocatorJson
        ) {
            runCatching {
                annotationStore.findByItemAndCfi(
                    resolvedReaderServerId,
                    params.itemId,
                    openAtCfiNonBlank,
                )
            }.getOrNull()
        } else {
            null
        }
        val openAtLocator = resolvedOpenAtLocator?.withAnnotationNavigationAnchor(openAtAnnotation)
        // New routes carry the stable annotation id directly. Keep the exact-CFI lookup as a
        // compatibility fallback for old deep links and use it independently to enrich TextQuote.
        val initialFocusAnnotationId = params.openAnnotationId ?: openAtAnnotation?.id

        // Stored lastPosition is Readium Locator JSON. Rows written before ADR 0036's translation
        // fix may still hold a raw ABS `epubcfi(...)` — heal those on open so legacy progress
        // isn't lost. A genuinely unusable value falls back to null.
        val storedLocator = lastPosition?.takeIf { it.isNotBlank() }?.let { stored ->
            runCatching { Locator.fromJSON(JSONObject(stored)) }.getOrNull()
                ?: cfiStringToLocator(stored)
        }
        // Effective initial locator — openAtCfi wins over stored. When a TOC entry is requested,
        // pass null so Readium's async restore doesn't race with the VM's navigateToEntry.
        val effectiveInitial = openAtLocator ?: storedLocator
        val initialLocator = if (params.startTocHref == null) effectiveInitial else null
        val effectiveFocusAnnotationId = if (params.startTocHref == null) initialFocusAnnotationId else null

        // Build matched-sync — a matched book runs the reconciliation cycle instead of the
        // single-peer ABS/Storyteller paths. When the full coordinator can't be built (no
        // cross-EPUB index yet), fall back to bundle-SMIL-only follow (ADR 0037).
        val readerSync = runCatching { readerSyncFactory.createIfApplicable(params.itemId) }.getOrNull()
        val audiobookFollow = if (readerSync == null) {
            runCatching { readerSyncFactory.createAudiobookFollowIfApplicable(params.itemId) }.getOrNull()
        } else {
            null
        }
        _matchedSync.value = MatchedSync(
            readerSync = readerSync,
            audiobookFollow = audiobookFollow,
            sourceId = resolvedReaderServerId,
        )
        // A matched book also drives the audiobook ABS record from this reader, so the sweep must
        // skip that (possibly split-library) item too while the reader is open (ADR 0036).
        resolvedReaderServerId?.let { sid ->
            (readerSync?.audioItemId ?: audiobookFollow?.audioItemId)?.let {
                openReconcileTargets.markOpen(sid, it)
            }
        }

        return OpenOutcome.Ready(
            publication = pub,
            title = title,
            initialLocator = initialLocator,
            initialFocusAnnotationId = effectiveFocusAnnotationId,
            effectiveInitialLocator = effectiveInitial,
            openAtLocator = openAtLocator,
            isStorytellerService = isStorytellerService,
            resolvedAudioBookId = resolvedAudioBookId,
            resolvedAudioServerId = resolvedAudioServerId,
            resolvedReaderServerId = resolvedReaderServerId,
            resolvedAudiobookItemId = resolvedAudiobookItemId,
            resolvedAudioSettingsIdentity = resolvedAudioSettingsIdentity,
            resolvedInitialSpeed = resolvedInitialSpeed,
        )
    }

    /**
     * Lazy zip handle for chapter-HTML extraction; cached across calls, closed by [onCleared].
     * Null before [open] succeeds.
     */
    fun zip(): ZipFile? {
        epubZip?.let { return it }
        val file = epubFile ?: return null
        return synchronized(this) {
            epubZip ?: runCatching { ZipFile(file) }.getOrNull()?.also { epubZip = it }
        }
    }

    /**
     * Guard for the ON_STOP / onDispose double-write on close. Returns true the first time it is
     * called within a session; subsequent calls (until [resetCloseSync]) return false so the caller
     * short-circuits its close-sync payload.
     */
    fun tryClaimCloseSync(): Boolean = closeSyncDone.compareAndSet(false, true)

    /** Called from `onReaderResumed` — arms the guard for the next backgrounding. */
    fun resetCloseSync() { closeSyncDone.set(false) }

    /**
     * Terminal teardown — mirrors the field-clearing block in `EpubReaderViewModel.onCleared`.
     * Releases open-reconcile claims, closes the cached zip and publication.
     */
    fun onCleared() {
        val sid = readerServerId
        val iid = readerItemId
        if (sid != null && iid != null) {
            openReconcileTargets.markClosed(sid, iid)
            val ms = _matchedSync.value
            (ms?.readerSync?.audioItemId ?: ms?.audiobookFollow?.audioItemId)?.let {
                openReconcileTargets.markClosed(sid, it)
            }
        }
        epubZip?.close()
        epubZip = null
        _publication.value?.close()
        _publication.value = null
    }

    /**
     * Extracts the current [Publication] and clears the internal reference without closing it.
     * The caller takes ownership and must close it when done (or put it in a warm cache).
     * [onCleared] will find null and skip the close if this is called first.
     */
    fun extractPublicationForWarmCache(): Publication? {
        val pub = _publication.value
        _publication.value = null
        return pub
    }

    data class OpenParams(
        val itemId: String,
        val openAtCfi: String?,
        val startTocHref: String?,
        val openAnnotationId: String? = null,
        val sourceId: String? = null,
    )

    sealed interface OpenOutcome {
        data class Ready(
            val publication: Publication,
            val title: String,
            val initialLocator: Locator?,
            val initialFocusAnnotationId: String?,
            /** The initial locator without the TOC-nav null-out. Used by the initial sync cycle. */
            val effectiveInitialLocator: Locator?,
            val openAtLocator: Locator?,
            val isStorytellerService: Boolean,
            val resolvedAudioBookId: String,
            val resolvedAudioServerId: String,
            val resolvedReaderServerId: String?,
            val resolvedAudiobookItemId: String?,
            val resolvedAudioSettingsIdentity: AudioIdentity,
            val resolvedInitialSpeed: Float,
        ) : OpenOutcome

        data class Error(val message: String) : OpenOutcome
    }

    data class MatchedSync(
        val readerSync: ReaderSyncCoordinator?,
        val audiobookFollow: AudiobookFollow?,
        val sourceId: String?,
    )
}
