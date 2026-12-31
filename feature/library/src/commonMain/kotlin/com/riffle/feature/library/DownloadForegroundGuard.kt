package com.riffle.feature.library

// Keeps the host process at foreground importance while a download is transferring so Android's cached-app freezer cannot suspend the coroutine after the user backgrounds the app; no-op where there is nothing to hold (e.g. iOS, which has no such freezer).
interface DownloadForegroundGuard {
    fun acquire()
    fun release()
}

object NoopDownloadForegroundGuard : DownloadForegroundGuard {
    override fun acquire() {}
    override fun release() {}
}
