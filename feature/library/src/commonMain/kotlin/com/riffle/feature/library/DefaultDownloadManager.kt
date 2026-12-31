package com.riffle.feature.library

import com.riffle.core.domain.DispatcherProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Owns in-flight downloads on an application-scoped [CoroutineScope] so they survive navigation
 * away from the screen that started them — the detail screen's ViewModel (and its `viewModelScope`)
 * is cleared on back, which previously cancelled the download mid-transfer. State is keyed by an
 * opaque string so the originating screen, or a freshly recreated one, can observe progress and
 * completion.
 *
 * Shared by both platforms: Android's `app`-module `DownloadManager` and iOS's
 * `IosDownloadManagerImpl` are thin delegating shells over this class. Before it existed the iOS
 * port had drifted — its `startWithoutProgress` only rejected a duplicate when the visible state
 * happened to be [DownloadState.InProgress], so a second call with a `stateWhileRunning` of
 * [DownloadState.Cached] re-ran the work while the first run was still going.
 *
 * Mutation of the two bookkeeping maps goes through [MutableStateFlow.getAndUpdate] /
 * [MutableStateFlow.update], whose compare-and-set loop gives the same atomicity a `synchronized`
 * block used to, without a JVM-only primitive.
 */
class DefaultDownloadManager(
    private val scope: CoroutineScope,
    private val foregroundGuard: DownloadForegroundGuard = NoopDownloadForegroundGuard,
) : DownloadManager {

    /**
     * Convenience for hosts that have no application scope to hand (the iOS XCTest suite builds
     * one of these directly). Downloads started through it live as long as the manager does.
     *
     * Takes the [DispatcherProvider] rather than touching `Dispatchers.Default`, per the seam
     * this codebase routes every dispatcher through.
     */
    constructor(dispatchers: DispatcherProvider) :
        this(CoroutineScope(SupervisorJob() + dispatchers.default))

    private val _states = MutableStateFlow<Map<String, DownloadState>>(emptyMap())
    override val states: StateFlow<Map<String, DownloadState>> = _states

    /** Keys with a silent (progress-less) run in flight — their visible state is not InProgress. */
    private val silentKeys = MutableStateFlow<Set<String>>(emptySet())
    private val jobs = MutableStateFlow<Map<String, Job>>(emptyMap())

    /**
     * Starts [work] for [key] on the application scope unless a download for [key] is already in
     * progress (idempotent — a duplicate tap is a no-op). [work] receives a progress callback and
     * returns the terminal [DownloadState].
     */
    override fun start(key: String, work: suspend (onProgress: (Long, Long) -> Unit) -> DownloadState) {
        // getAndUpdate is a CAS loop: only the caller that observed `key` not-InProgress claims it,
        // so two concurrent starts for the same key (e.g. background prefetch coroutines on the
        // multi-threaded default dispatcher) cannot both pass the guard and launch duplicate work.
        val prior = _states.getAndUpdate { current ->
            if (current[key] is DownloadState.InProgress) current else current + (key to DownloadState.InProgress())
        }
        if (prior[key] is DownloadState.InProgress) return
        // Acquired on the caller's foreground thread so Android's foreground-service start restriction is satisfied before the app can be backgrounded; released when the job ends.
        foregroundGuard.acquire()
        val job = scope.launch {
            val terminal = try {
                work { downloaded, total ->
                    set(key, DownloadState.InProgress(if (total > 0L) ((downloaded * 100L) / total).toInt().coerceIn(0, 100) else null))
                }
            } catch (e: Throwable) {
                // A repo that lets something escape must not leave the key stuck on a spinner.
                // Catches Error subclasses (e.g. OutOfMemoryError) that Exception misses.
                if (e is CancellationException) throw e
                DownloadState.NotDownloaded
            } finally {
                foregroundGuard.release()
            }
            jobs.update { it - key }
            set(key, terminal)
        }
        jobs.update { it + (key to job) }
    }

    /**
     * Runs local promotion work in the same app scope as network downloads, but keeps the visible
     * state stable until the terminal state arrives. Cached-to-downloaded promotion should not look
     * like a fresh download.
     */
    override fun startWithoutProgress(
        key: String,
        stateWhileRunning: DownloadState,
        work: suspend () -> DownloadState,
    ) {
        if (_states.value[key] is DownloadState.InProgress) return
        // getAndUpdate is a CAS loop: only the caller that observed `key` absent proceeds.
        if (key in silentKeys.getAndUpdate { it + key }) return
        set(key, stateWhileRunning)
        // A cache→durable promotion is usually a local move, but an evicted cache falls through to a network transfer, so hold the foreground guard here too.
        foregroundGuard.acquire()
        scope.launch {
            val terminal = try {
                work()
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                DownloadState.NotDownloaded
            } finally {
                silentKeys.update { it - key }
                foregroundGuard.release()
            }
            set(key, terminal)
        }
    }

    /** Cancels an in-flight download for [key] and clears its state. */
    override fun cancel(key: String) {
        val job = jobs.value[key]
        jobs.update { it - key }
        job?.cancel()
        _states.update { it - key }
    }

    /** Drops any tracked state for [key], e.g. after the user removes the download. */
    override fun clear(key: String) {
        _states.update { it - key }
    }

    private fun set(key: String, state: DownloadState) {
        _states.update { it + (key to state) }
    }
}
