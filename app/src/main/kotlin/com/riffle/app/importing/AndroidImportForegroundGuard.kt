package com.riffle.app.importing

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.riffle.feature.library.ImportForegroundGuard

// Ref-counted so concurrent imports share one service; acquire() runs on the UI dispatcher and
// release() on the import's IO job, so the counter is guarded by the monitor.
class AndroidImportForegroundGuard(
    private val context: Context,
) : ImportForegroundGuard {
    private var activeCount = 0

    @Synchronized
    override fun acquire() {
        if (activeCount++ == 0) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, ImportForegroundService::class.java),
            )
        }
    }

    @Synchronized
    override fun release() {
        if (--activeCount <= 0) {
            activeCount = 0
            // Deliver the stop as an ordered onStartCommand rather than stopService(): a bare stop can
            // race ahead of the service's first startForeground() and crash the app when an upload
            // fails or finishes almost instantly. See ImportForegroundService.onStartCommand.
            ContextCompat.startForegroundService(
                context,
                Intent(context, ImportForegroundService::class.java).apply {
                    action = ImportForegroundService.ACTION_STOP
                },
            )
        }
    }
}
