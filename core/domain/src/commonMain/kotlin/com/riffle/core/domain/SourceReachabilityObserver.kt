package com.riffle.core.domain

import kotlinx.coroutines.flow.StateFlow

/**
 * Per-source server reachability — "can we actually reach *this* source's server", not merely "does
 * a radio claim internet". A captive-portal / login-portal WiFi sets `NET_CAPABILITY_INTERNET` the
 * instant the device associates, long before any traffic routes, so [ConnectivityObserver.isOnline]
 * alone reports online while nothing is reachable. This observer probes each configured source's
 * `Catalog.connectivityCheck()` on an always-on timer (gated only by device transport being up) and
 * folds in device transport, so every source knows independently whether it is offline — and so the
 * synchronous [isReachableNow] snapshot is authoritative without needing a live collector.
 *
 * New source types inherit probing automatically: the observer enumerates
 * [SourceRepository.observeAll] and probes whatever catalog resolves for each, with no per-type
 * wiring.
 */
interface SourceReachabilityObserver {
    /**
     * sourceId → last probe result. A source absent from the map has not been probed yet and is
     * treated as reachable by [isReachable] (optimistic — no offline flash on cold start).
     */
    val reachability: StateFlow<Map<String, Boolean>>

    /**
     * Whether [sourceId] is reachable right now: device transport up AND the source's last probe
     * said reachable (optimistic `true` until the first probe completes). Device transport down ⇒
     * `false` regardless of any stale probe result.
     */
    fun isReachable(sourceId: String): StateFlow<Boolean>

    /** Device offline, or any configured source probed unreachable. Drives aggregate screens. */
    val anyUnreachable: StateFlow<Boolean>

    /**
     * Synchronous snapshot of [isReachable] for imperative call sites that read a value once
     * (e.g. building a one-shot UI state). Device transport down ⇒ `false`; otherwise the last
     * probe result, optimistic `true` when the source has not been probed yet.
     */
    fun isReachableNow(sourceId: String): Boolean
}
