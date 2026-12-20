package com.riffle.app.importing

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.riffle.feature.library.ImportForegroundGuard
import java.util.concurrent.atomic.AtomicInteger

/**
 * Runs [ImportForegroundService] while at least one import is active. Ref-counted because several
 * uploads can run concurrently; the service starts on the first [acquire] and stops on the last
 * [release]. acquire() is called from the UI dispatcher and release() from the import's IO job, so
 * the counter is atomic.
 */
class AndroidImportForegroundGuard(
    private val context: Context,
) : ImportForegroundGuard {
    private val activeCount = AtomicInteger(0)

    override fun acquire() {
        if (activeCount.getAndIncrement() == 0) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, ImportForegroundService::class.java),
            )
        }
    }

    override fun release() {
        if (activeCount.decrementAndGet() <= 0) {
            activeCount.set(0)
            context.stopService(Intent(context, ImportForegroundService::class.java))
        }
    }
}
