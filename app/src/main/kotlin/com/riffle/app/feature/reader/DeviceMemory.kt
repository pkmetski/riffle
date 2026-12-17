package com.riffle.app.feature.reader

import android.app.ActivityManager
import android.content.Context
import android.os.Build

private fun Context.activityManager(): ActivityManager? =
    applicationContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager

internal fun deviceIsEmulator(): Boolean =
    Build.FINGERPRINT.startsWith("generic") ||
        Build.FINGERPRINT.startsWith("unknown") ||
        Build.FINGERPRINT.contains("emulator", ignoreCase = true) ||
        Build.FINGERPRINT.contains("vbox", ignoreCase = true) ||
        Build.MODEL.contains("google_sdk", ignoreCase = true) ||
        Build.MODEL.contains("Emulator", ignoreCase = true) ||
        Build.MODEL.contains("Android SDK built for", ignoreCase = true) ||
        Build.MANUFACTURER.contains("Genymotion", ignoreCase = true) ||
        Build.PRODUCT.contains("sdk", ignoreCase = true) ||
        Build.PRODUCT.contains("emulator", ignoreCase = true) ||
        Build.HARDWARE.contains("goldfish", ignoreCase = true) ||
        Build.HARDWARE.contains("ranchu", ignoreCase = true)

internal fun deviceTotalMemoryBytes(context: Context): Long {
    val am = context.activityManager() ?: return Long.MAX_VALUE
    return ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }.totalMem
}

internal fun deviceIsLowRam(context: Context): Boolean =
    context.activityManager()?.isLowRamDevice ?: false
