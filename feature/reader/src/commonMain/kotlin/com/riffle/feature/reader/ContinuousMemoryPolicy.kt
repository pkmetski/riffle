package com.riffle.feature.reader

/**
 * Pure policy for shedding off-screen chapters under framework memory pressure.
 *
 * The continuous reader holds a sliding window of up to three chapter WebViews, each capped at
 * three viewports tall with off-screen pre-raster, so the window's resident renderer memory is
 * large. On a RAM-constrained device the OS can escalate from a RUNNING_CRITICAL trim callback to a
 * system-wide low-memory kill that takes down even the foreground reader (field: Boox Note Air 4C,
 * ~19s between the critical signal and the TOP-app kill). Dropping the off-screen neighbours down to
 * the chapter under the viewport on that signal frees the memory while the visible chapter stays.
 */
object ContinuousMemoryPolicy {

    const val TRIM_RUNNING_CRITICAL = 15

    /**
     * Devices at or below this total-RAM class keep offscreen pre-raster off. 7 GiB separates the
     * 8 GB-class (and larger) phones/tablets that have GPU headroom to spare from the 6 GB-class and
     * e-ink devices (field: Boox Note Air 4C reports ~5.5 GB and its launcher holds ~3 GB resident)
     * where the full-height tile pyramid tips the system into a low-memory kill.
     */
    const val MIN_PRERASTER_TOTAL_MEM_BYTES = 7L * 1024 * 1024 * 1024

    // Shrink only at foreground RUNNING_CRITICAL, never at the backgrounding levels above it (UI_HIDDEN=20 and up): the window carries live scroll/position state, so shrinking it on an ordinary app switch would reload neighbours on return for no foreground-survival benefit.
    fun shouldShrinkOnTrim(level: Int, windowSize: Int): Boolean =
        level == TRIM_RUNNING_CRITICAL && windowSize > 1

    /**
     * Offscreen pre-raster keeps a chapter WebView's full height rasterized even off-screen, which
     * multiplies GPU tile memory across the window but makes flinging smooth (no re-raster when
     * scrolling into off-screen content). It is gated on the device's stable memory class — not on a
     * one-time pressure signal — so a high-RAM device always scrolls smoothly and a constrained
     * device stays under the kill threshold, with neither state latching across sessions.
     */
    // Emulators always keep it on: the memory gate guards real constrained devices against the OS low-memory kill, which an emulator (controlled test content, no real pressure) cannot suffer, while leaving it off on an emulator's software GL causes an unbounded off-screen re-raster loop that never settles.
    fun shouldEnableOffscreenPreRaster(
        totalMemoryBytes: Long,
        isLowRamDevice: Boolean,
        isEmulator: Boolean,
    ): Boolean =
        isEmulator || (!isLowRamDevice && totalMemoryBytes >= MIN_PRERASTER_TOTAL_MEM_BYTES)

    fun eviction(windowSize: Int, viewportWindowIndex: Int): Eviction {
        if (windowSize <= 1 || viewportWindowIndex !in 0 until windowSize) return Eviction(0, 0)
        return Eviction(top = viewportWindowIndex, bottom = windowSize - 1 - viewportWindowIndex)
    }

    data class Eviction(val top: Int, val bottom: Int)
}
