package com.riffle.app.feature.reader

import android.app.ActivityManager
import android.content.Context

private fun Context.activityManager(): ActivityManager? =
    applicationContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager

internal fun deviceTotalMemoryBytes(context: Context): Long {
    val am = context.activityManager() ?: return Long.MAX_VALUE
    return ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }.totalMem
}

internal fun deviceIsLowRam(context: Context): Boolean =
    context.activityManager()?.isLowRamDevice ?: false
