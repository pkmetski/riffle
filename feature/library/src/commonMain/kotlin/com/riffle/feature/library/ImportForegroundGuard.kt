package com.riffle.feature.library

/**
 * Keeps the host process alive for the whole duration of an import, including the post-upload
 * reconcile/enrich continuation. On Android a backgrounded process is suspended by the cached-app
 * freezer ~90s after it leaves the foreground; without this guard the reconcile/enrich coroutine is
 * frozen mid-flight and the metadata patch only resumes when the app is reopened. The Android
 * binding ref-counts acquisitions and runs a dataSync foreground service while any import is active.
 */
interface ImportForegroundGuard {
    fun acquire()
    fun release()
}

object NoopImportForegroundGuard : ImportForegroundGuard {
    override fun acquire() {}
    override fun release() {}
}
