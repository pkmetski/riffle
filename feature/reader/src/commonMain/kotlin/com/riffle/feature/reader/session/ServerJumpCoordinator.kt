package com.riffle.feature.reader.session

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlin.concurrent.Volatile

/**
 * Owns the server-win jump seam: the channel that carries remote-win locators to the navigator,
 * the [suppressNextServerLocator] latch that lets an explicit openAtCfi survive the first sync
 * round, and the [pendingServerJumpStamp] that lets a resulting onPositionChanged persist the
 * adopted server timestamp instead of `now`.
 *
 * Split out of `PositionOrchestrator` as part of #376 to separate remote-win jump policy from the
 * canonical position stream and from the resume-restore watcher. Lifted to commonMain (#1410) over
 * a type parameter [T] for the locator currency, so each host carries its own navigator position
 * type (Android `Locator`, iOS `LocatorJson`) through this coordinator with no platform type leaking
 * into commonMain and no lossy serialisation round-trip.
 */
class ServerJumpCoordinator<T> {

    /**
     * Carries server-win jumps (sync cycle + Storyteller loop + background-return restore) to the
     * navigator. A conflated channel so a request survives until the screen's collector receives
     * it — a reopen can emit before the collector re-subscribes after a config change.
     */
    private val channel = Channel<T>(Channel.CONFLATED)
    val serverLocatorEvents: Flow<T> = channel.receiveAsFlow()

    /**
     * True when this reader was opened with an explicit openAtCfi (e.g. a library annotation tap or
     * a search-result jump). Consumed (and cleared) by [requestJumpWithSuppressCheck].
     */
    @Volatile
    private var suppressNextServerLocator: Boolean = false

    /**
     * Set to the winning server timestamp when the cycle drives a remote-win jump; consumed by the
     * jump's resulting onPositionChanged. That emission persists the CFI but keeps this server
     * timestamp instead of stamping `now`.
     */
    @Volatile
    private var pendingServerJumpStamp: Long? = null

    /**
     * Send [locator] through the server-locator channel unconditionally. Used by sync cycles that
     * want to jump the reader to a remote-win position.
     */
    fun requestJump(locator: T) {
        channel.trySend(locator)
    }

    /**
     * Variant used by the progressSyncController observer: honours [suppressNextServerLocator]
     * and clears it once consumed, so an explicit openAtCfi navigation is not overridden.
     * Returns `true` when the jump was actually sent through the channel (caller can mirror the
     * locator into in-memory state so a fast reader-close doesn't save the stale pre-jump
     * position — #528); `false` when the jump was suppressed.
     */
    fun requestJumpWithSuppressCheck(locator: T): Boolean {
        if (suppressNextServerLocator) {
            suppressNextServerLocator = false
            return false
        }
        channel.trySend(locator)
        return true
    }

    /**
     * Mark that the next server-locator event should be suppressed. Called from openBook when
     * openAtCfi is resolved, before the sync starts.
     */
    fun markSuppressNext() {
        suppressNextServerLocator = true
    }

    /** Called when [pendingServerJumpStamp] should be set from a sync cycle result. */
    fun setPendingStamp(stamp: Long) {
        pendingServerJumpStamp = stamp
    }

    /**
     * Consume and clear [pendingServerJumpStamp]. Called from the position intake right before it
     * persists a settled locator, so a remote-win jump adopts the server timestamp.
     */
    fun consumePendingStamp(): Long? {
        val stamp = pendingServerJumpStamp
        pendingServerJumpStamp = null
        return stamp
    }

    /** Reset all per-book state. Called from [PositionOrchestrator.bindBook]. */
    fun reset() {
        suppressNextServerLocator = false
        pendingServerJumpStamp = null
    }
}
