package com.riffle.feature.reader.session

import com.riffle.core.domain.ReadingPositionStore
import com.riffle.feature.reader.NavigatorPosition
import com.riffle.feature.reader.PositionSaveCoordinator
import com.riffle.feature.reader.computeTotalProgression
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.concurrent.Volatile

/**
 * Owns the canonical reading-position stream — the intake for onPositionChanged and the source of
 * truth for the current position, its href, and the two progression coordinates.
 *
 * Composes two focused collaborators (extracted per #376):
 *   - [serverJump] — remote-win jump channel + suppress latch + pending server timestamp
 *   - [resumeRestorer] — background-return retry watcher + return anchor
 *
 * Lifted to `feature:reader` commonMain (#1410) over the platform-neutral [NavigatorPosition]
 * currency so both hosts share one orchestrator. Android converts its Readium `Locator` at the
 * ViewModel boundary (`Locator.toNavigatorPosition()` / `NavigatorPosition.toLocator()`); iOS
 * already speaks [NavigatorPosition] and routes its navigator emissions straight through.
 */
class PositionOrchestrator constructor(
    private val scope: CoroutineScope,
) {

    fun interface Factory {
        fun create(scope: CoroutineScope): PositionOrchestrator
    }

    val serverJump: ServerJumpCoordinator<NavigatorPosition> = ServerJumpCoordinator()
    val resumeRestorer: ResumeRestorer =
        ResumeRestorer(refire = { serverJump.requestJump(it) })

    /**
     * Serializes local position saves (dispatched from [onPositionChanged] via [scope.launch]) with
     * any read of `localUpdatedAt` that drives a sync-cycle dirty check ([withSaveLock]). Without
     * this, the periodic sync tick could read `localUpdatedAt` from the DB *before* an in-flight
     * save from the just-received scroll had landed, decide `serverLastUpdate > lastSyncedAt`, and
     * yank the reader back to the pre-scroll position via [ServerJumpCoordinator] — the "scroll
     * snaps back" symptom. Kotlinx Mutex is fair (FIFO), so a save queued from `onPositionChanged`
     * always runs before the sync-tick coroutine that was launched afterwards.
     */
    private val saveMutex = Mutex()

    // ---- Per-book state (reset by bindBook) ----

    /** The most-recently-reported position; null before the first onPositionChanged fires. */
    private val _currentLocator = MutableStateFlow<NavigatorPosition?>(null)
    val currentLocator: StateFlow<NavigatorPosition?> = _currentLocator

    private val _currentLocatorHref = MutableStateFlow<String?>(null)
    val currentLocatorHref: StateFlow<String?> = _currentLocatorHref

    private val _currentLocatorProgression = MutableStateFlow<Float?>(null)
    val currentLocatorProgression: StateFlow<Float?> = _currentLocatorProgression

    /**
     * Whole-book progress (0..1) for the reading "% read" label — the same coordinate persisted as
     * ebookProgress and shown in book details. Distinct from railCursorPosition. Updated only when
     * the navigator emits a non-null totalProgression.
     */
    private val _currentLocatorTotalProgression = MutableStateFlow<Float?>(null)
    val currentLocatorTotalProgression: StateFlow<Float?> = _currentLocatorTotalProgression

    /** Facade — see [ServerJumpCoordinator.serverLocatorEvents]. */
    val serverLocatorEvents: Flow<NavigatorPosition> get() = serverJump.serverLocatorEvents

    @Volatile
    private var lastLocator: NavigatorPosition? = null

    /** True after the navigator emits its first position (the restored position on open). */
    private var initialLocatorSeen = false

    // ---- Per-book dependencies (set by bindBook) ----

    private var itemId: String = ""
    private var sourceId: String = ""
    private var positionSaveCoordinator: PositionSaveCoordinator<NavigatorPosition>? = null
    private var readingPositionStore: ReadingPositionStore? = null
    private var spineCountsJob: Job? = null

    /**
     * Bind to a new book. Resets all ephemeral position state and wires the spine-counts backfill.
     * Must be called before [onPositionChanged] fires.
     */
    fun bindBook(
        itemId: String,
        sourceId: String,
        positionSaveCoordinator: PositionSaveCoordinator<NavigatorPosition>,
        readingPositionStore: ReadingPositionStore,
        spinePositionCounts: StateFlow<Pair<List<String>, List<Int>>>,
    ) {
        this.itemId = itemId
        this.sourceId = sourceId
        this.positionSaveCoordinator = positionSaveCoordinator
        this.readingPositionStore = readingPositionStore

        _currentLocator.value = null
        _currentLocatorHref.value = null
        _currentLocatorProgression.value = null
        _currentLocatorTotalProgression.value = null
        lastLocator = null
        initialLocatorSeen = false
        userInteractedSinceResume = false
        serverJumpedSinceResume = false
        serverJump.reset()
        resumeRestorer.reset()

        // Back-fill totalProgression when spine position counts arrive after the first position
        // event. In continuous mode the initial scroll may fire before positions load, leaving
        // _currentLocatorTotalProgression null. When counts become non-empty, recompute from the
        // last known href + within-resource progression so time-remaining and rail cursor update
        // immediately.
        spineCountsJob?.cancel()
        spineCountsJob = scope.launch {
            spinePositionCounts.collect { (spineHrefs, counts) ->
                if (counts.isEmpty() || _currentLocatorTotalProgression.value != null) return@collect
                val href = _currentLocatorHref.value ?: return@collect
                val cp = _currentLocatorProgression.value ?: return@collect
                computeTotalProgression(href, cp, spineHrefs, counts)?.let {
                    _currentLocatorTotalProgression.value = it
                }
            }
        }
    }

    /**
     * Hot path — called by the host's `onPositionChanged` delegate (which first handles readaloud
     * park-state, a Task 8 concern). Semantics are lifted verbatim from the VM; do NOT simplify.
     *
     * The auto-memory `reference_continuous_annotation_focus_reflow_race.md` documents how
     * reflow-race fixes live in this path — all of that logic is preserved as-is.
     */
    fun onPositionChanged(
        position: NavigatorPosition,
        spineHrefs: List<String> = emptyList(),
        spineCounts: List<Int> = emptyList(),
    ) {
        resumeRestorer.onPositionEmitted(position)
        lastLocator = position
        _currentLocator.value = position
        _currentLocatorHref.value = position.href
        val cp = position.progression
        _currentLocatorProgression.value = cp
        // Prefer totalProgression from the position (Readium sets it in paginated/vertical modes).
        // In continuous mode the host derives it from the spine's per-resource position counts; if
        // counts are empty at scroll time the field is absent. Fall back to an inline computation
        // so the value is always populated when position counts are already available.
        val tp = position.totalProgression
            ?: computeTotalProgression(position.href, cp, spineHrefs, spineCounts)
        tp?.let { _currentLocatorTotalProgression.value = it }
        if (!initialLocatorSeen) {
            initialLocatorSeen = true
            return
        }
        // If this emission is the reader settling onto a position the cycle jumped it to (a remote
        // win), persist the position but restore the server timestamp the cycle adopted. A genuine
        // user navigation leaves no pending stamp and we let PositionSaveCoordinator stamp `now`.
        val serverJumpStamp = serverJump.consumePendingStamp()
        scope.launch {
            saveMutex.withLock {
                positionSaveCoordinator?.onChanged(position)
                if (serverJumpStamp != null) {
                    readingPositionStore?.updateLocalTimestamp(sourceId, itemId, serverJumpStamp)
                }
            }
        }
    }

    /**
     * Runs [block] under the same mutex that serializes local saves. Sync-cycle callers must wrap
     * their `loadLocalUpdatedAt` + follow-up work in this so any pending save from a fresh
     * `onPositionChanged` completes before the dirty-check read (see [saveMutex] docstring).
     */
    suspend fun <T> withSaveLock(block: suspend () -> T): T = saveMutex.withLock { block() }

    // ---- Facade delegations preserved so the host's call sites don't churn -------------------

    /** @see ServerJumpCoordinator.requestJump */
    fun requestServerJump(position: NavigatorPosition) {
        resumeRestorer.cancel()
        serverJumpedSinceResume = true
        serverJump.requestJump(position)
    }

    /**
     * @see ServerJumpCoordinator.requestJumpWithSuppressCheck. When the jump is honored, also
     * mirror the position into [lastLocator] so a fast reader-close (before the UI-level
     * navigator.go completes) doesn't cause `onClose` to save the stale pre-jump position and
     * push it back over the fresh server value on the next sync (#528).
     */
    fun requestServerJumpWithSuppressCheck(position: NavigatorPosition, serverStamp: Long? = null) {
        // A touch after resume means the user took over before the server answered: the user wins.
        if (userInteractedSinceResume) return
        if (serverJump.requestJumpWithSuppressCheck(position)) {
            // Otherwise the restore watcher reads the jump as a Readium chapter-top reset and sends
            // the reader back to the pre-background page.
            resumeRestorer.cancel()
            serverJumpedSinceResume = true
            lastLocator = position
            // The reader settling on the jump target must not look like a local move, or the next
            // tick re-encodes the settled page and pushes it over the server's own position.
            serverStamp?.let(serverJump::setPendingStamp)
        }
    }

    /** @see ServerJumpCoordinator.markSuppressNext */
    fun markSuppressNextServerLocator() = serverJump.markSuppressNext()

    /** @see ServerJumpCoordinator.setPendingStamp */
    fun setPendingServerJumpStamp(stamp: Long) = serverJump.setPendingStamp(stamp)

    /** Returns the most-recently-reported position without consuming it. */
    fun snapshotLastLocator(): NavigatorPosition? = lastLocator

    /**
     * Directly updates the in-memory last-position snapshot WITHOUT triggering any persistence or
     * state-update side effects. Used when a sync cycle jumps the reader and needs to update the
     * snapshot so subsequent cycles use the jumped position (not the stale pre-jump position). The
     * actual navigator [onPositionChanged] emission that follows the jump is the one that carries
     * the pending server-jump stamp and triggers persistence.
     */
    fun updateLastLocatorSnapshot(position: NavigatorPosition) {
        lastLocator = position
        _currentLocator.value = position
    }

    /** @see ResumeRestorer.setReturnAnchor */
    fun setReturnAnchor(position: NavigatorPosition?) = resumeRestorer.setReturnAnchor(position)

    /** @see ResumeRestorer.forceSetReturnAnchor */
    fun forceSetReturnAnchor(position: NavigatorPosition?) = resumeRestorer.forceSetReturnAnchor(position)

    /** @see ResumeRestorer.consumeReturnAnchor */
    fun consumeReturnAnchor(): NavigatorPosition? = resumeRestorer.consumeReturnAnchor()

    /** @see ResumeRestorer.peekReturnAnchor */
    fun peekReturnAnchor(): NavigatorPosition? = resumeRestorer.peekReturnAnchor()

    /** @see ResumeRestorer.armReturnRestore. Skipped once a server jump has already won this resume. */
    fun armReturnRestore(origin: NavigatorPosition) {
        if (!serverJumpedSinceResume) resumeRestorer.armReturnRestore(origin)
    }

    /** @see ResumeRestorer.onUserInteracted */
    fun onUserInteracted() {
        userInteractedSinceResume = true
        resumeRestorer.onUserInteracted()
    }

    private var userInteractedSinceResume = false
    private var serverJumpedSinceResume = false

    /**
     * Resets [initialLocatorSeen] — called when the reader is resumed so the first navigator
     * emission (the WebView restoration) is not treated as user progress.
     */
    fun resetInitialLocatorSeen() {
        initialLocatorSeen = false
        userInteractedSinceResume = false
        serverJumpedSinceResume = false
    }
}
