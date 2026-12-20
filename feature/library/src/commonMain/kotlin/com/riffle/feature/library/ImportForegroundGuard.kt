package com.riffle.feature.library

// Keeps the host process at foreground importance for the whole import (upload + reconcile/enrich) so
// Android's cached-app freezer cannot suspend the metadata patch; no-op where there is nothing to hold.
interface ImportForegroundGuard {
    fun acquire()
    fun release()
}

object NoopImportForegroundGuard : ImportForegroundGuard {
    override fun acquire() {}
    override fun release() {}
}
