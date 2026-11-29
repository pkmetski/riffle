package com.riffle.core.domain

import kotlinx.coroutines.flow.Flow

/**
 * Self-updates the app from its GitHub releases. Riffle is sideloaded (direct APK / F-Droid), so
 * there is no store to push updates: the user checks manually from Settings, and when the installed
 * build is behind the latest release we download its signed APK and hand it to the system installer.
 * On platforms where self-updating is not applicable (e.g. iOS), a no-op implementation is used.
 */
interface AppUpdateRepository {
    /** Compares the installed [currentVersionName] against the latest GitHub release. */
    suspend fun checkForUpdate(currentVersionName: String): UpdateCheckResult

    /**
     * Downloads [update]'s APK into the update cache, emitting download progress, then launches the
     * system installer. Returns a never-completing flow on platforms that do not support self-update.
     */
    fun downloadAndInstall(update: AvailableUpdate): Flow<UpdateDownloadState>

    /** Deletes any APKs left in the update cache by a previous download. No-op on non-Android. */
    fun sweepStaleApks()

    /**
     * Returns every release strictly newer than [sinceVersionName] by semver precedence, newest
     * first. Pass a blank string (or "0.0.0") to retrieve the full recent history.
     * Releases with unrecognisable tags are silently skipped. Returns an empty list on network error.
     */
    suspend fun listReleasesSince(sinceVersionName: String): List<ReleaseInfo>
}

/** Outcome of an [AppUpdateRepository.checkForUpdate] call. */
sealed interface UpdateCheckResult {
    /** The installed build is the latest — or newer, e.g. a local dev build. */
    data object UpToDate : UpdateCheckResult

    data class UpdateAvailable(val update: AvailableUpdate) : UpdateCheckResult

    data class Failed(val message: String) : UpdateCheckResult
}

/** A newer release available for download. */
data class AvailableUpdate(
    val versionName: String,
    val versionCode: Int,
    val downloadUrl: String,
    val sizeBytes: Long,
    val prerelease: Boolean = false,
)

/** Progress of [AppUpdateRepository.downloadAndInstall]. */
sealed interface UpdateDownloadState {
    data class Downloading(val percent: Int) : UpdateDownloadState

    /** The APK finished downloading and the system installer has been launched. */
    data object Installing : UpdateDownloadState

    data class Failed(val message: String) : UpdateDownloadState
}
