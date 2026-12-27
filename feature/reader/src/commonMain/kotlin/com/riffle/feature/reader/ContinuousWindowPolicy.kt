package com.riffle.feature.reader

/**
 * Shared, pure policy for the continuous reader's sliding chapter window and its eviction.
 *
 * This is the single `commonMain` surface both hosts drive for *which chapters are live* and *when
 * the window moves*; the host owns only the view mechanics (WebView/stack lifecycle, scroll
 * compensation) and performs the append/evict the policy decides. The companion re-exposes the
 * neighbouring pure decisions so callers reach one surface: [ContinuousMemoryPolicy] memory-pressure
 * eviction/pre-raster gating and [ContinuousPositionTracker] slice materialisation
 * ([computeChapterSlices], [materializedSliceIndices], [sliceVisibleForPaint]). Landing sequencing
 * against a deferred above-slot compensation stays its own stateful primitive,
 * [AboveSlotCompensationGate], which the host drives alongside this policy. The decision logic itself
 * (the `decide` state machine and the radius-window bounds) is derived from Android, the source of
 * truth; iOS consumes the same decisions instead of re-deriving the window geometry in Swift.
 *
 * Two window models coexist, matching how each host already lays content out — behaviour-neutral:
 * - Android's [decide] state machine shifts a narrow, asymmetric window (a few chapters) one step
 *   per scroll, with oscillation guards for short part-title chapters.
 * - iOS's symmetric radius window ([windowBounds]) keeps `centerIndex ± [CONTINUOUS_WINDOW_RADIUS]`
 *   live around the viewport chapter. [shouldEvictSlot] expresses iOS's eviction guard.
 *
 * Stateful (the [decide] path tracks a one-cycle guard); create one instance per reader and call
 * [reset] when the window is rebuilt. The radius-window and composed decisions are stateless and
 * live on the companion.
 */
class ContinuousWindowPolicy(chaptersBehind: Int) {

    /**
     * Number of chapters kept behind the viewport midpoint before a forward shift fires. Also the
     * threshold `viewportChapterIndex − topIndex > chaptersBehind` uses. Mutable so the elided
     * (Highlights-mode) reader can raise it (short synthetic chapters make the "gap≥2 → oscillate"
     * pattern common), while full-book continuous mode keeps the lower value that fits its
     * per-chapter memory budget. Callers must set this BEFORE opening the window — changing it
     * mid-window doesn't resize the loaded slots.
     */
    var chaptersBehind: Int = chaptersBehind

    sealed class Decision {
        data object Hold : Decision()
        data object ShiftForward : Decision()
        data object ShiftBackward : Decision()

        /**
         * Grow the loaded window by appending the next chapter WITHOUT dropping the top. Fires in
         * two situations:
         *
         * 1. **Fits-in-viewport**: every currently-loaded chapter fits inside a single viewport
         *    (several tiny front-matter files). All fit on-screen at once; ShiftForward never
         *    triggers because scrollY is pinned at 0 so the behind budget is a false positive.
         *
         * 2. **At-bottom, window not full**: the viewport bottom already touches or exceeds the
         *    bottom of loaded content, but the window is under [appendOnlyMaxWindow]. Without this
         *    path, ShiftForward fires, drops the top chapter, and scroll compensation resets scrollY
         *    to 0 — which triggers ShiftBackward, prepending the same chapter again and oscillating.
         *    AppendOnly extends forward without losing the opening chapter, breaking the loop.
         *
         * Unlike ShiftForward, this decision doesn't advance `topIndex` so the user can still scroll
         * back to the chapters they opened at. Bounded by [appendOnlyMaxWindow] in [decide] to
         * prevent a pathological all-short-chapters book from loading the whole spine at open.
         */
        data object AppendOnly : Decision()
    }

    /** Inclusive spine-index range `[low, high]` that should be live around the viewport chapter. */
    data class WindowBounds(val low: Int, val high: Int)

    /**
     * Set after a forward shift so the very next [decide] cycle suppresses the backward-shift
     * check. Without this guard, a short first chapter (shorter than the viewport) triggers an
     * immediate backward shift in the next cycle after every forward shift, oscillating. Suppressing
     * for ONE cycle absorbs the compensating scroll without affecting deliberate backward
     * navigation: the very next cycle is triggered by real user input, at which point scrollY has
     * moved past the threshold or the user genuinely scrolled back.
     */
    private var justShiftedForward = false

    /**
     * Decide whether the window should shift given the current scroll state.
     *
     * [viewportChapterIndex] is the global reading-order index of the chapter at the viewport
     * midpoint — compute it from [ContinuousPositionTracker.locatorAt]. A value of -1 (not found)
     * is safe: it makes the forward-shift check return false.
     *
     * At most one shift per call by design: scroll compensation uses the stored height of the
     * removed chapter, which is only accurate before removal. Chasing multiple shifts in one pass
     * risks removing un-measured chapters and opening a blank gap.
     */
    fun decide(
        scrollY: Int,
        viewportChapterIndex: Int,
        window: List<ContinuousPositionTracker.ChapterSlot>,
        topIndex: Int,
        totalChapters: Int,
        viewportHeight: Int = 0,
        appendOnlyMaxWindow: Int = 0,
        backwardNavigationIntent: Boolean = false,
        topChapterStillPlaceholder: Boolean = false,
    ): Decision {
        if (window.isEmpty()) return Decision.Hold

        val firstChapterHeight = window.first().height

        // Consume the guard before evaluating so it clears regardless of which branch fires.
        val skipBackward = justShiftedForward
        justShiftedForward = false

        // viewportHeight==0 (legacy callers) disables the bottom signal; fitsInViewport pins scrollY at 0 so any bottom/behind-budget trigger would be a false positive (AppendOnly handles that case).
        val loadedContentBottom = window.last().let { it.top + it.height }
        val fitsInViewport = viewportHeight > 0 && loadedContentBottom <= viewportHeight

        // Backward shift needs explicit backwardNavigationIntent: a short first chapter makes scrollY<firstChapterHeight/2 indistinguishable from a forward-shift compensation; the placeholder guard holds so quick backward pulls can't stack blank prepends into an all-white window.
        val shouldShiftBackward = !skipBackward &&
            scrollY < firstChapterHeight / 2 &&
            topIndex > 0 &&
            !fitsInViewport &&
            backwardNavigationIntent &&
            !topChapterStillPlaceholder
        val atBottomOfLoadedWindow = viewportHeight > 0 &&
            loadedContentBottom > viewportHeight &&
            scrollY + viewportHeight >= loadedContentBottom

        // Eviction is legal only when it leaves >=half a viewport of scrollback, else evicting right after a backward prepend clamps scrollY to ~0 and re-arms the backward trigger (prepend/evict ping-pong); the bottom clamp is exempt since eviction is the only way forward there.
        val evictionLeavesScrollback = viewportHeight <= 0 ||
            atBottomOfLoadedWindow ||
            scrollY - firstChapterHeight >= viewportHeight / 2
        val shouldShiftForward = !backwardNavigationIntent && evictionLeavesScrollback &&
            !fitsInViewport && ContinuousPositionTracker.forwardShiftNeeded(
                viewportChapterIndex = viewportChapterIndex,
                topIndex = topIndex,
                loadedChapterCount = window.size,
                readingOrderSize = totalChapters,
                chaptersBehind = chaptersBehind,
                atBottomOfLoadedWindow = atBottomOfLoadedWindow,
            )

        val moreChaptersExist = topIndex + window.size < totalChapters
        // AppendOnly (opt-in via appendOnlyMaxWindow>0) bypasses the cap while fitsInViewport (no scroll events fire to break the deadlock) but respects it at the bottom clamp, where ShiftForward is the correct action once the window is large enough.
        val shouldAppendOnly = moreChaptersExist &&
            appendOnlyMaxWindow > 0 &&
            (fitsInViewport || (atBottomOfLoadedWindow && window.size < appendOnlyMaxWindow))

        // AppendOnly before ShiftForward: grow the window before evicting the top chapter.
        return when {
            shouldShiftBackward -> Decision.ShiftBackward
            shouldAppendOnly -> Decision.AppendOnly
            shouldShiftForward -> {
                justShiftedForward = true
                Decision.ShiftForward
            }
            else -> Decision.Hold
        }
    }

    /**
     * Clear guard state. Call whenever the window is rebuilt from scratch (navigation jump,
     * renderer recovery) so a stale guard does not suppress the first legitimate backward-shift
     * check at the new location.
     */
    fun reset() {
        justShiftedForward = false
    }

    companion object {

        /**
         * Symmetric radius (each side of the viewport chapter) the continuous reader keeps live.
         * Lifted from iOS's `IosContinuousScrollView.windowRadius`: ±2 chapters kills the 1–2 s
         * blank flash that a ±1 window showed when the user scrolled into an unloaded neighbour.
         */
        const val CONTINUOUS_WINDOW_RADIUS = 2

        /**
         * The live window `centerIndex ± [CONTINUOUS_WINDOW_RADIUS]`. Convenience over the explicit
         * overload for the common case; this is the form the iOS host calls (Swift cannot pass a
         * Kotlin default argument).
         */
        fun windowBounds(centerIndex: Int, spineCount: Int): WindowBounds =
            windowBounds(centerIndex, spineCount, CONTINUOUS_WINDOW_RADIUS)

        /**
         * The live window `centerIndex ± [radius]`, clamped to `[0, spineCount - 1]`. The symmetric
         * window model the iOS continuous reader lays content out with; the center is supplied by
         * the host (iOS biases it forward past 60 % progression before calling in, which stays host
         * scroll logic — the policy only decides the bounds). An empty spine yields an empty range
         * (`low > high`).
         */
        fun windowBounds(centerIndex: Int, spineCount: Int, radius: Int): WindowBounds {
            if (spineCount <= 0) return WindowBounds(0, -1)
            val low = (centerIndex - radius).coerceAtLeast(0)
            val high = (centerIndex + radius).coerceAtMost(spineCount - 1)
            return WindowBounds(low, high)
        }

        /**
         * Whether a loaded slot [index] should be evicted for the given [bounds]. A slot outside the
         * window is evicted UNLESS it is the pending initial chapter whose initial scroll hasn't
         * been applied yet: a transient contentOffset reset to 0 during a layout pass would
         * otherwise evict the target chapter before its height measures, stranding the reader at the
         * beginning. Once [initialScrollApplied] is true that exemption drops.
         */
        fun shouldEvictSlot(
            index: Int,
            bounds: WindowBounds,
            pendingInitialIndex: Int,
            initialScrollApplied: Boolean,
        ): Boolean {
            if (index in bounds.low..bounds.high) return false
            return initialScrollApplied || index != pendingInitialIndex
        }

        // ── Composed window/eviction decisions (one shared surface) ─────────────────────────────

        /** Memory-pressure shrink gate — see [ContinuousMemoryPolicy.shouldShrinkOnTrim]. */
        fun shouldShrinkOnTrim(level: Int, windowSize: Int): Boolean =
            ContinuousMemoryPolicy.shouldShrinkOnTrim(level, windowSize)

        /** Reactive memory-relief eviction counts — see [ContinuousMemoryPolicy.eviction]. */
        fun eviction(windowSize: Int, viewportWindowIndex: Int): ContinuousMemoryPolicy.Eviction =
            ContinuousMemoryPolicy.eviction(windowSize, viewportWindowIndex)

        /** Device-class offscreen pre-raster gate — see [ContinuousMemoryPolicy.shouldEnableOffscreenPreRaster]. */
        fun shouldEnableOffscreenPreRaster(
            totalMemoryBytes: Long,
            isLowRamDevice: Boolean,
            isEmulator: Boolean,
        ): Boolean =
            ContinuousMemoryPolicy.shouldEnableOffscreenPreRaster(totalMemoryBytes, isLowRamDevice, isEmulator)

        /** Per-chapter pre-raster decision — see [ContinuousMemoryPolicy.shouldPreRasterChapter]. */
        fun shouldPreRasterChapter(
            globalPreRasterEnabled: Boolean,
            intersectsViewport: Boolean,
            chapterHeightPx: Int,
            viewportHeightPx: Int,
        ): Boolean =
            ContinuousMemoryPolicy.shouldPreRasterChapter(
                globalPreRasterEnabled, intersectsViewport, chapterHeightPx, viewportHeightPx,
            )

        /** Split a chapter into render slices — see [ContinuousPositionTracker.computeChapterSlices]. */
        fun computeChapterSlices(
            blockBottomOffsetsPx: List<Int>,
            contentHeightPx: Int,
            maxRenderableHeightPx: Int,
        ): List<ContinuousPositionTracker.ChapterSlice> =
            ContinuousPositionTracker.computeChapterSlices(blockBottomOffsetsPx, contentHeightPx, maxRenderableHeightPx)

        /** Slice indices to keep rastered for the given scroll — see [ContinuousPositionTracker.materializedSliceIndices]. */
        fun materializedSliceIndices(
            slices: List<ContinuousPositionTracker.ChapterSlice>,
            slotTopPx: Int,
            scrollY: Int,
            viewportHeightPx: Int,
        ): Set<Int> =
            ContinuousPositionTracker.materializedSliceIndices(slices, slotTopPx, scrollY, viewportHeightPx)

        /** Whether a slice is within the paint window — see [ContinuousPositionTracker.sliceVisibleForPaint]. */
        fun sliceVisibleForPaint(
            sliceTopPx: Int,
            sliceHeightPx: Int,
            scrollY: Int,
            viewportHeightPx: Int,
        ): Boolean =
            ContinuousPositionTracker.sliceVisibleForPaint(sliceTopPx, sliceHeightPx, scrollY, viewportHeightPx)
    }
}
