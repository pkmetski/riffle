package com.riffle.feature.reader

/**
 * Shared, pure anchor / boundary / landing decision core for the continuous reader (#1509, the
 * #1506-E3 slice). Android is the source of truth; iOS consumes the same decisions instead of
 * re-deriving the landing geometry in Swift.
 *
 * Only the *decisions* live here — the WebView anchor-measurement and the actual scroll/measure
 * stay host seam calls ([ContinuousNavigatorSeam]). This object owns:
 * - [planNavigation]: the `navigateTo` decision core (target resolution + skip-if-interacted +
 *   in-window vs. rebuild), lifted from `ContinuousWindowController.navigateTo`.
 * - [landingScrollY]: the offset-math selection in `scrollToLoadedChapter` — annotation offset,
 *   fragment anchor, or progression, aligned to top or centred on the viewport. Composes the
 *   already-shared [ContinuousPositionTracker.anchorLandingScrollY] / [scrollYForProgression].
 * - [fullChapterSliceOffset] / [resolvePrimaryThenSibling]: the across-slices offset combine from
 *   `resolveAnchorAcrossSlices` / `resolveAnnotationAcrossSlices` (a block in a later slice is
 *   display:none in the primary; its sibling resolves it, shifted by the sibling's translationY).
 * - [slotIndexForY]: the binary search that maps a scroll Y to the chapter slot under it, lifted
 *   from iOS's `IosContinuousScrollView.slotIndexAt`.
 *
 * The two stateful primitives — [ContinuousLandingHold] (TOC-nav reflow-race reversion) and
 * [ContinuousBackwardFloorGate] (backward-boundary-overshoot floor) — are separate classes so one
 * instance per reader can hold their guard state.
 */
object ContinuousLandingPolicy {

    sealed class NavigationPlan {
        /** Target href is not in the reading order — the caller does nothing. */
        data object NotFound : NavigationPlan()

        /**
         * A re-fired server-resume navigation ([skipIfUserAlreadyInteracted]) arrived after the user
         * already took over: skip entirely, before any state mutation, so no gesture floor, boundary
         * detent, or supersede flag is disturbed.
         */
        data object Skip : NavigationPlan()

        /** Target chapter [targetIndex] is in the loaded window — land with a smooth scroll. */
        data class LandInWindow(val targetIndex: Int) : NavigationPlan()

        /** Target chapter [targetIndex] is outside the window — tear down and rebuild around it. */
        data class RebuildWindow(val targetIndex: Int) : NavigationPlan()
    }

    /**
     * Decide how a `navigateTo([targetHref])` resolves against the current window
     * `[topIndex, topIndex + loadedChapterCount)`. [chapterIndexForHref] resolves the target on the
     * resource path so a `#fragment` on either side is ignored.
     */
    fun planNavigation(
        hrefs: List<String>,
        targetHref: String,
        topIndex: Int,
        loadedChapterCount: Int,
        skipIfUserAlreadyInteracted: Boolean,
        userAlreadyInteracted: Boolean,
    ): NavigationPlan {
        val targetIndex = ContinuousPositionTracker.chapterIndexForHref(hrefs, targetHref)
        if (targetIndex < 0) return NavigationPlan.NotFound
        if (skipIfUserAlreadyInteracted && userAlreadyInteracted) return NavigationPlan.Skip
        val inWindow = targetIndex in topIndex until (topIndex + loadedChapterCount)
        return if (inWindow) NavigationPlan.LandInWindow(targetIndex) else NavigationPlan.RebuildWindow(targetIndex)
    }

    /**
     * ScrollY that lands the requested target within a chapter whose slot is at [slotTop] with
     * height [slotHeight]. Mirrors `ContinuousWindowController.scrollToLoadedChapter` exactly:
     *
     * - [anchorOffsetWithinSlot] resolved (annotation mark or fragment element device-Y within the
     *   slot): anchor it per [alignToTop] via [ContinuousPositionTracker.anchorLandingScrollY].
     * - unresolved but [hasFragment]: fall back to the progression point as the anchor offset (same
     *   anchor rule), so a fragment whose element isn't in the DOM yet still lands in the right band.
     * - no fragment, [alignToTop] (TOC tap / page-bookmark / chapter start): progression at the
     *   viewport top.
     * - no fragment, not [alignToTop] (resume / highlight / search open): progression at the viewport
     *   midpoint via [ContinuousPositionTracker.scrollYForProgression].
     *
     * Never negative.
     */
    fun landingScrollY(
        slotTop: Int,
        slotHeight: Int,
        progression: Float,
        viewportHeightPx: Int,
        alignToTop: Boolean,
        anchorOffsetWithinSlot: Int?,
        hasFragment: Boolean,
    ): Int = when {
        anchorOffsetWithinSlot != null ->
            ContinuousPositionTracker.anchorLandingScrollY(slotTop, anchorOffsetWithinSlot, viewportHeightPx, alignToTop)
        hasFragment ->
            ContinuousPositionTracker.anchorLandingScrollY(
                slotTop, (progression * slotHeight).toInt(), viewportHeightPx, alignToTop,
            )
        alignToTop -> (slotTop + (progression * slotHeight).toInt()).coerceAtLeast(0)
        else -> ContinuousPositionTracker.scrollYForProgression(slotTop, slotHeight, progression, viewportHeightPx)
    }

    /**
     * A slice-local offset [sliceOffset] shifted into full-chapter coordinates by the slice's own
     * [sliceTranslationYPx]. A block that lives in a later slice is `display:none` in the primary
     * WebView and resolves only in the sibling that renders it; that sibling reports an offset from
     * its own top, which this adds back to its translation within the chapter.
     */
    fun fullChapterSliceOffset(sliceOffset: Int, sliceTranslationYPx: Int): Int =
        sliceOffset + sliceTranslationYPx

    /**
     * Across-slices resolution: the [primaryOffset] when the primary WebView resolved the anchor,
     * else the first [siblingOffset] that resolved. Null when neither resolves — the caller then
     * falls back to progression/anchor geometry (close enough that the target slice materialises for
     * the next interaction). Mirrors `resolveAcrossSiblings`' primary-then-first-sibling order.
     */
    fun resolvePrimaryThenSibling(primaryOffset: Int?, siblingOffset: Int?): Int? =
        primaryOffset ?: siblingOffset

    /**
     * Index of the chapter slot whose top is the greatest `<= [yPx]`, i.e. the slot [yPx] falls in.
     * [slotTopsPx] is the ascending list of slot tops in outer-scroll content pixels. Binary search
     * clamped to `[0, size - 1]`; lifted from iOS's `IosContinuousScrollView.slotIndexAt`.
     */
    fun slotIndexForY(slotTopsPx: List<Int>, yPx: Int): Int {
        if (slotTopsPx.isEmpty()) return 0
        var low = 0
        var high = slotTopsPx.size - 1
        while (low < high) {
            val mid = (low + high + 1) / 2
            if (slotTopsPx[mid] <= yPx) low = mid else high = mid - 1
        }
        return low
    }
}

/**
 * Stateful landing-hold reversion machine (continuous reader). When a programmatic navigation lands,
 * it arms a hold at the landed scrollY for [holdMs]; while armed, [tick] asks the host to revert any
 * off-target scroll back to the held target so a reflow (e.g. a late cover-image measure shifting
 * slot tops) cannot drift the viewport off the just-navigated position — the TOC-nav reflow race.
 *
 * Lifted verbatim from `ContinuousWindowController`'s `landingHoldTargetY`/`landingHoldUntilUptimeMs`
 * pair, `tickLandingHold`, `clearLandingHold`, and the `landingHoldTargetY += delta` compensations.
 * One instance per reader; the host drives [tick] every animation frame and performs the returned
 * [Action]. Pure (no clock) so it runs identically on both platforms' code paths.
 */
class ContinuousLandingHold(private val holdMs: Long = DEFAULT_HOLD_MS) {

    private var targetY = NO_TARGET
    private var untilMs = 0L

    val isArmed: Boolean get() = targetY != NO_TARGET

    /** The held target scrollY while armed, or [NO_TARGET] (-1) when inactive. */
    val armedTargetY: Int get() = targetY

    /** Arm (or re-arm) the hold at [targetY], expiring [holdMs] after [nowMs]. */
    fun arm(targetY: Int, nowMs: Long) {
        this.targetY = targetY
        this.untilMs = nowMs + holdMs
    }

    fun clear() {
        targetY = NO_TARGET
        untilMs = 0L
    }

    /**
     * Follow a scroll compensation of [deltaY] px so the hold pins the same CONTENT rather than the
     * same scrollY — otherwise [tick] would revert an above-slot growth compensation. No-op when
     * not armed.
     */
    fun shift(deltaY: Int) {
        if (targetY != NO_TARGET) targetY += deltaY
    }

    /**
     * Per-frame decision given [nowMs] and the container's [currentScrollY].
     * - [Action.Expire]: the hold window elapsed; this call cleared the hold.
     * - [Action.RevertTo]: scroll has drifted off target; the host aborts any fling and scrolls back.
     * - [Action.Idle]: nothing to do (inactive, or already on target).
     */
    fun tick(nowMs: Long, currentScrollY: Int): Action {
        if (targetY == NO_TARGET) return Action.Idle
        if (nowMs > untilMs) {
            clear()
            return Action.Expire
        }
        return if (currentScrollY != targetY) Action.RevertTo(targetY) else Action.Idle
    }

    sealed class Action {
        data object Idle : Action()
        data object Expire : Action()
        data class RevertTo(val targetY: Int) : Action()
    }

    companion object {
        const val NO_TARGET = -1

        /** Default hold window — long enough to absorb a late reflow, short enough not to fight a deliberate scroll. */
        const val DEFAULT_HOLD_MS = 600L
    }
}

/**
 * Stateful backward-fling-floor gate (continuous reader): caps a ballistic backward fling at one
 * page past the chapter boundary above its starting chapter, covering the behind-buffer path where
 * no prepend (and therefore no prepend floor/detent) exists — the backward-boundary overshoot.
 *
 * The floor candidate is captured at ACTION_DOWN ([captureGestureStart]); the fling only starts at
 * ACTION_UP, by which time the drag may have already carried the viewport across the boundary, so
 * the floor must be the one above where the GESTURE began. [arm] latches that candidate as the
 * active floor the scroll clamp enforces. Lifted from `ContinuousWindowController`'s
 * `gestureStartFlingFloorY` / `backwardFlingFloorY` fields, `armBackwardFlingFloor`, and the
 * `backwardPrependScrollFloorY` combine. The floor arithmetic itself stays in
 * [ContinuousPositionTracker.backwardFlingFloor]. One instance per reader.
 */
class ContinuousBackwardFloorGate {

    private var gestureStartFloorY = 0
    private var activeFlingFloorY = 0

    /** The currently-enforced fling floor (0 = no constraint). */
    val activeFloorY: Int get() = activeFlingFloorY

    /** Capture the floor candidate for the gesture starting now (computed by [ContinuousPositionTracker.backwardFlingFloor]). */
    fun captureGestureStart(floorY: Int) {
        gestureStartFloorY = floorY
    }

    /** Latch the captured gesture-start candidate as the active fling floor; returns it. */
    fun arm(): Int {
        activeFlingFloorY = gestureStartFloorY
        return activeFlingFloorY
    }

    /** Clear only the active fling floor (next ACTION_DOWN re-captures its own candidate). */
    fun clearActive() {
        activeFlingFloorY = 0
    }

    /**
     * Clear both the active floor and the captured candidate. A programmatic navigation
     * (TOC/bookmark/annotation jump) overrides any gesture-scoped floor so a leftover fling floor
     * can't clamp the landing scroll.
     */
    fun reset() {
        gestureStartFloorY = 0
        activeFlingFloorY = 0
    }

    /**
     * Lowest scrollY the user may reach now: the max of the unmeasured-prepend placeholder floor
     * [prependFloorY], the deferred-above-compensation floor [deferredAboveFloorY], and the active
     * fling floor.
     */
    fun combinedFloor(prependFloorY: Int, deferredAboveFloorY: Int): Int =
        maxOf(prependFloorY, deferredAboveFloorY, activeFlingFloorY)
}
