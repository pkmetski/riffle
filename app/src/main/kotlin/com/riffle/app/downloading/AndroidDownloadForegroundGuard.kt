package com.riffle.app.downloading

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.riffle.feature.library.DownloadForegroundGuard

// Ref-counted so concurrent downloads share one service; acquire() runs on the caller's foreground
// thread and release() on the download's IO job, so the counter is guarded by the monitor.
class AndroidDownloadForegroundGuard(
    private val context: Context,
) : DownloadForegroundGuard {
    private var activeCount = 0

    @Synchronized
    override fun acquire() {
        if (activeCount++ == 0) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, DownloadForegroundService::class.java),
            )
        }
    }

    @Synchronized
    override fun release() {
        if (--activeCount <= 0) {
            activeCount = 0
            // Deliver the stop as an ordered onStartCommand rather than stopService(): a bare stop can
            // race ahead of the service's first startForeground() and crash the app when a download
            // fails or finishes almost instantly. See DownloadForegroundService.onStartCommand.
            ContextCompat.startForegroundService(
                context,
                Intent(context, DownloadForegroundService::class.java).apply {
                    action = DownloadForegroundService.ACTION_STOP
                },
            )
        }
    }
}
