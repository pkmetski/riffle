package com.riffle.feature.reader

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ContinuousMemoryPolicyTest {

    @Test
    fun shrinksAtRunningCriticalWithNeighboursLoaded() {
        assertTrue(ContinuousMemoryPolicy.shouldShrinkOnTrim(level = 15, windowSize = 3))
    }

    // Backgrounding levels (UI_HIDDEN=20 and up) must NOT shrink the window — that would reload
    // neighbours on return for no foreground-survival benefit. Only foreground RUNNING_CRITICAL does.
    @Test
    fun doesNotShrinkOnBackgroundingLevels() {
        assertFalse(ContinuousMemoryPolicy.shouldShrinkOnTrim(level = 20, windowSize = 2))
        assertFalse(ContinuousMemoryPolicy.shouldShrinkOnTrim(level = 40, windowSize = 2))
        assertFalse(ContinuousMemoryPolicy.shouldShrinkOnTrim(level = 80, windowSize = 2))
    }

    @Test
    fun doesNotShrinkBelowRunningCritical() {
        assertFalse(ContinuousMemoryPolicy.shouldShrinkOnTrim(level = 10, windowSize = 3))
        assertFalse(ContinuousMemoryPolicy.shouldShrinkOnTrim(level = 5, windowSize = 3))
    }

    @Test
    fun doesNotShrinkWhenOnlyTheViewportChapterIsLoaded() {
        assertFalse(ContinuousMemoryPolicy.shouldShrinkOnTrim(level = 15, windowSize = 1))
    }

    @Test
    fun evictsNeighboursOnBothSidesWhenViewportIsInTheMiddle() {
        assertEquals(
            ContinuousMemoryPolicy.Eviction(top = 1, bottom = 1),
            ContinuousMemoryPolicy.eviction(windowSize = 3, viewportWindowIndex = 1),
        )
    }

    @Test
    fun evictsOnlyBelowWhenViewportIsTheTopChapter() {
        assertEquals(
            ContinuousMemoryPolicy.Eviction(top = 0, bottom = 2),
            ContinuousMemoryPolicy.eviction(windowSize = 3, viewportWindowIndex = 0),
        )
    }

    @Test
    fun evictsOnlyAboveWhenViewportIsTheBottomChapter() {
        assertEquals(
            ContinuousMemoryPolicy.Eviction(top = 2, bottom = 0),
            ContinuousMemoryPolicy.eviction(windowSize = 3, viewportWindowIndex = 2),
        )
    }

    @Test
    fun evictionSumAlwaysLeavesExactlyTheViewportChapter() {
        for (size in 1..5) {
            for (index in 0 until size) {
                val eviction = ContinuousMemoryPolicy.eviction(size, index)
                assertEquals(size - 1, eviction.top + eviction.bottom)
            }
        }
    }

    @Test
    fun offscreenPreRasterStaysOnForHighMemoryDevices() {
        val eightGb = 8L * 1024 * 1024 * 1024
        assertTrue(
            ContinuousMemoryPolicy.shouldEnableOffscreenPreRaster(
                totalMemoryBytes = eightGb,
                isLowRamDevice = false,
                isEmulator = false,
            ),
        )
    }

    @Test
    fun offscreenPreRasterIsOffForConstrainedDevices() {
        // Boox Note Air 4C reports ~5.5 GB total — below the 7 GiB pre-raster floor.
        val fiveAndAHalfGb = (5.5 * 1024 * 1024 * 1024).toLong()
        assertFalse(
            ContinuousMemoryPolicy.shouldEnableOffscreenPreRaster(
                totalMemoryBytes = fiveAndAHalfGb,
                isLowRamDevice = false,
                isEmulator = false,
            ),
        )
    }

    @Test
    fun offscreenPreRasterIsOffForLowRamDevicesRegardlessOfTotal() {
        val sixteenGb = 16L * 1024 * 1024 * 1024
        assertFalse(
            ContinuousMemoryPolicy.shouldEnableOffscreenPreRaster(
                totalMemoryBytes = sixteenGb,
                isLowRamDevice = true,
                isEmulator = false,
            ),
        )
    }

    @Test
    fun offscreenPreRasterThresholdIsInclusive() {
        assertTrue(
            ContinuousMemoryPolicy.shouldEnableOffscreenPreRaster(
                totalMemoryBytes = ContinuousMemoryPolicy.MIN_PRERASTER_TOTAL_MEM_BYTES,
                isLowRamDevice = false,
                isEmulator = false,
            ),
        )
        assertFalse(
            ContinuousMemoryPolicy.shouldEnableOffscreenPreRaster(
                totalMemoryBytes = ContinuousMemoryPolicy.MIN_PRERASTER_TOTAL_MEM_BYTES - 1,
                isLowRamDevice = false,
                isEmulator = false,
            ),
        )
    }

    // An emulator is a controlled test environment with no real memory pressure. Leaving pre-raster
    // off on its software GL causes an unbounded off-screen re-raster loop that never settles, so it
    // always keeps pre-raster on even below the memory floor and even when flagged low-RAM.
    @Test
    fun offscreenPreRasterStaysOnForEmulatorsBelowTheMemoryFloor() {
        val oneAndAHalfGb = (1.5 * 1024 * 1024 * 1024).toLong()
        assertTrue(
            ContinuousMemoryPolicy.shouldEnableOffscreenPreRaster(
                totalMemoryBytes = oneAndAHalfGb,
                isLowRamDevice = false,
                isEmulator = true,
            ),
        )
    }

    @Test
    fun offscreenPreRasterStaysOnForEmulatorsEvenWhenLowRam() {
        val oneAndAHalfGb = (1.5 * 1024 * 1024 * 1024).toLong()
        assertTrue(
            ContinuousMemoryPolicy.shouldEnableOffscreenPreRaster(
                totalMemoryBytes = oneAndAHalfGb,
                isLowRamDevice = true,
                isEmulator = true,
            ),
        )
    }

    // Per-chapter pre-raster on a constrained device (global off): a short boundary chapter keeps
    // pre-raster so its trailing text stays painted as it scrolls out, but tall / off-screen chapters
    // stay off so the tile pyramid #1444 guards against never returns.

    @Test
    fun everyChapterPreRastersWhenGloballyOn() {
        assertTrue(
            ContinuousMemoryPolicy.shouldPreRasterChapter(
                globalPreRasterEnabled = true,
                intersectsViewport = false,
                chapterHeightPx = 999_999,
                viewportHeightPx = 2600,
            ),
            "global-on keeps every chapter pre-rastered regardless of size or position",
        )
    }

    @Test
    fun shortBoundaryChapterPreRastersWhenGloballyOff() {
        // Intersects the viewport and is 1.5 viewports tall (within the 2-viewport short cap).
        assertTrue(
            ContinuousMemoryPolicy.shouldPreRasterChapter(
                globalPreRasterEnabled = false,
                intersectsViewport = true,
                chapterHeightPx = 3900,
                viewportHeightPx = 2600,
            ),
        )
    }

    @Test
    fun tallChapterStaysOffEvenAtTheBoundaryWhenGloballyOff() {
        // 10 viewports tall: pre-rastering its full off-screen height is exactly the pyramid #1444
        // disabled, so it stays off even though it intersects the viewport.
        assertFalse(
            ContinuousMemoryPolicy.shouldPreRasterChapter(
                globalPreRasterEnabled = false,
                intersectsViewport = true,
                chapterHeightPx = 26_000,
                viewportHeightPx = 2600,
            ),
        )
    }

    @Test
    fun offScreenShortChapterStaysOffWhenGloballyOff() {
        assertFalse(
            ContinuousMemoryPolicy.shouldPreRasterChapter(
                globalPreRasterEnabled = false,
                intersectsViewport = false,
                chapterHeightPx = 2000,
                viewportHeightPx = 2600,
            ),
        )
    }

    @Test
    fun outOfRangeViewportIndexIsASafeNoOp() {
        assertEquals(
            ContinuousMemoryPolicy.Eviction(top = 0, bottom = 0),
            ContinuousMemoryPolicy.eviction(windowSize = 3, viewportWindowIndex = -1),
        )
        assertEquals(
            ContinuousMemoryPolicy.Eviction(top = 0, bottom = 0),
            ContinuousMemoryPolicy.eviction(windowSize = 3, viewportWindowIndex = 3),
        )
    }
}
