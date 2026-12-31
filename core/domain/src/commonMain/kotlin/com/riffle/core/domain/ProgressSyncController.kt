package com.riffle.core.domain

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import com.riffle.core.models.ProgressSyncCycleResult
import com.riffle.core.models.ServerProgress
import com.riffle.core.models.SessionPayload

/**
 * The "sync out of the box" seam every reader ViewModel constructs (#528).
 *
 * Binds [itemId] at construction so `sync(payload)` is a one-arg call — the reader can't
 * mis-thread the id, and any per-book behavior added later (retries, telemetry, batching) lives
 * on this one type. Same shape for PDF, EPUB, and CBZ.
 */
class ProgressSyncController(
    private val itemId: String,
    private val repository: ReadingSessionRepository,
    private val scope: CoroutineScope,
    private val onSyncError: () -> Unit = {},
) {
    private val _serverPositionEvents = MutableSharedFlow<ServerProgress>(extraBufferCapacity = 1)
    val serverPositionEvents: SharedFlow<ServerProgress> = _serverPositionEvents.asSharedFlow()

    // An online server outage yields SyncFailed on every ~30s heartbeat (an offline device yields
    // the silent Offline instead). Surface the error only on the transition INTO the failed state
    // so a lasting outage shows one snackbar, not an unbounded run of identical ones.
    private var lastCycleFailed = false

    fun sync(payload: SessionPayload, sourceId: String? = null) {
        scope.launch {
            when (val r = repository.runSyncCycle(itemId, payload, sourceId)) {
                is ProgressSyncCycleResult.ServerWins -> {
                    lastCycleFailed = false
                    _serverPositionEvents.tryEmit(r.serverProgress)
                }
                is ProgressSyncCycleResult.LocalWins -> lastCycleFailed = false
                is ProgressSyncCycleResult.InSync -> lastCycleFailed = false
                is ProgressSyncCycleResult.Offline -> lastCycleFailed = false
                is ProgressSyncCycleResult.SyncFailed -> {
                    if (!lastCycleFailed) onSyncError()
                    lastCycleFailed = true
                }
            }
        }
    }
}
