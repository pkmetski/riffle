package com.riffle.core.models

data class SessionPayload(
    val ebookLocation: String,
    val ebookProgress: Float,
)

sealed class SyncSessionResult {
    data object Success : SyncSessionResult()
    data class NetworkError(val cause: Throwable) : SyncSessionResult()
}

data class ServerProgress(
    val ebookLocation: String,
    val ebookProgress: Float = 0f,
    val lastUpdate: Long,
)

sealed class ProgressSyncCycleResult {
    data class ServerWins(val serverProgress: ServerProgress) : ProgressSyncCycleResult()
    data object LocalWins : ProgressSyncCycleResult()
    data object InSync : ProgressSyncCycleResult()
    data object Offline : ProgressSyncCycleResult()

    // A configured peer was reached for but the network call failed (distinct from Offline, which
    // means no source/peer is configured at all). Callers surface this to the user as a transient
    // "could not sync" message; Offline stays silent (local-only reading).
    data object SyncFailed : ProgressSyncCycleResult()
}
