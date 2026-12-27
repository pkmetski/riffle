package com.riffle.feature.reader

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Shared coverage for the continuous reader's anchor / boundary / landing decision core
 * ([ContinuousLandingPolicy], [ContinuousLandingHold], [ContinuousBackwardFloorGate]) on both the
 * JVM (`jvmTest`) and the iOS code path (`iosSimulatorArm64Test`), the #1506-E3 lift (#1509).
 *
 * Android counterparts (same decisions, now routed through this shared core):
 * - navigation plan / landing math → `ContinuousWindowController.navigateTo` / `scrollToLoadedChapter`,
 *   exercised by `ContinuousChapterBoundaryHarnessTest` and `ContinuousWindowControllerScrollGateTest`.
 * - landing-hold reversion (TOC-nav reflow race) → `ContinuousWindowController.tickLandingHold`.
 * - backward-fling floor (backward-boundary overshoot) → `ContinuousWindowController.armBackwardFlingFloor`
 *   / `backwardPrependScrollFloorY`.
 *
 * Message strings use kotlin.test's message-LAST convention.
 */
class ContinuousLandingPolicyTest {

    private val hrefs = listOf("ch0.xhtml", "ch1.xhtml", "ch2.xhtml", "ch3.xhtml", "ch4.xhtml")

    // ── planNavigation (navigateTo decision core; cold-open landing) ─────────────────────────────

    @Test
    fun planNavigationUnknownHrefIsNotFound() {
        val plan = ContinuousLandingPolicy.planNavigation(
            hrefs, "nope.xhtml", topIndex = 0, loadedChapterCount = 3,
            skipIfUserAlreadyInteracted = false, userAlreadyInteracted = false,
        )
        assertEquals(ContinuousLandingPolicy.NavigationPlan.NotFound, plan)
    }

    @Test
    fun planNavigationSkipsResumeRefireAfterUserInteraction() {
        val plan = ContinuousLandingPolicy.planNavigation(
            hrefs, "ch2.xhtml", topIndex = 0, loadedChapterCount = 3,
            skipIfUserAlreadyInteracted = true, userAlreadyInteracted = true,
        )
        assertEquals(ContinuousLandingPolicy.NavigationPlan.Skip, plan)
    }

    @Test
    fun planNavigationDoesNotSkipWhenNotAResumeRefire() {
        // userAlreadyInteracted is true but this is not a skip-if-interacted call: land normally.
        val plan = ContinuousLandingPolicy.planNavigation(
            hrefs, "ch1.xhtml", topIndex = 0, loadedChapterCount = 3,
            skipIfUserAlreadyInteracted = false, userAlreadyInteracted = true,
        )
        assertEquals(ContinuousLandingPolicy.NavigationPlan.LandInWindow(1), plan)
    }

    @Test
    fun planNavigationLandsInWindowWhenTargetLoaded() {
        val plan = ContinuousLandingPolicy.planNavigation(
            hrefs, "ch3.xhtml#frag", topIndex = 2, loadedChapterCount = 3,
            skipIfUserAlreadyInteracted = false, userAlreadyInteracted = false,
        )
        assertEquals(ContinuousLandingPolicy.NavigationPlan.LandInWindow(3), plan)
    }

    @Test
    fun planNavigationRebuildsWhenTargetOutsideWindow() {
        val plan = ContinuousLandingPolicy.planNavigation(
            hrefs, "ch0.xhtml", topIndex = 2, loadedChapterCount = 3,
            skipIfUserAlreadyInteracted = false, userAlreadyInteracted = false,
        )
        assertEquals(ContinuousLandingPolicy.NavigationPlan.RebuildWindow(0), plan)
    }

    @Test
    fun planNavigationTopIndexBoundaryIsInWindow() {
        val plan = ContinuousLandingPolicy.planNavigation(
            hrefs, "ch2.xhtml", topIndex = 2, loadedChapterCount = 3,
            skipIfUserAlreadyInteracted = false, userAlreadyInteracted = false,
        )
        assertEquals(ContinuousLandingPolicy.NavigationPlan.LandInWindow(2), plan)
    }

    @Test
    fun planNavigationFirstIndexPastWindowRebuilds() {
        // topIndex=2, count=3 → window is [2,4]; index 5 would be out, but there is no ch5, so use 4/edge.
        val plan = ContinuousLandingPolicy.planNavigation(
            hrefs, "ch4.xhtml", topIndex = 2, loadedChapterCount = 2,
            skipIfUserAlreadyInteracted = false, userAlreadyInteracted = false,
        )
        // window [2,3]; ch4 (index 4) is outside → rebuild
        assertEquals(ContinuousLandingPolicy.NavigationPlan.RebuildWindow(4), plan)
    }

    // ── landingScrollY (scrollToLoadedChapter offset math) ───────────────────────────────────────

    @Test
    fun landingScrollYResolvedAnchorCentresWhenNotAlignToTop() {
        // Highlight/search open: anchor at viewport midpoint (absoluteY - vh/2).
        val y = ContinuousLandingPolicy.landingScrollY(
            slotTop = 10_000, slotHeight = 40_000, progression = 0.3f, viewportHeightPx = 2_000,
            alignToTop = false, anchorOffsetWithinSlot = 5_000, hasFragment = false,
        )
        assertEquals(10_000 + 5_000 - 1_000, y)
    }

    @Test
    fun landingScrollYResolvedAnchorAlignsToTop() {
        val y = ContinuousLandingPolicy.landingScrollY(
            slotTop = 10_000, slotHeight = 40_000, progression = 0.3f, viewportHeightPx = 2_000,
            alignToTop = true, anchorOffsetWithinSlot = 5_000, hasFragment = true,
        )
        assertEquals(10_000 + 5_000, y)
    }

    @Test
    fun landingScrollYUnresolvedFragmentFallsBackToProgressionAsAnchor() {
        // Fragment present but element not in DOM: anchor on the progression point, centred.
        val y = ContinuousLandingPolicy.landingScrollY(
            slotTop = 10_000, slotHeight = 40_000, progression = 0.5f, viewportHeightPx = 2_000,
            alignToTop = false, anchorOffsetWithinSlot = null, hasFragment = true,
        )
        // offset = 0.5 * 40000 = 20000; absoluteY = 30000; centred = 30000 - 1000
        assertEquals(10_000 + 20_000 - 1_000, y)
    }

    @Test
    fun landingScrollYNoFragmentAlignToTopIsChapterStart() {
        // TOC tap / page-bookmark / chapter start: progression at the viewport top.
        val y = ContinuousLandingPolicy.landingScrollY(
            slotTop = 10_000, slotHeight = 40_000, progression = 0f, viewportHeightPx = 2_000,
            alignToTop = true, anchorOffsetWithinSlot = null, hasFragment = false,
        )
        assertEquals(10_000, y)
    }

    @Test
    fun landingScrollYNoFragmentResumeCentresMidChapter() {
        // Resume: progression at the viewport midpoint (matches scrollYForProgression).
        val expected = ContinuousPositionTracker.scrollYForProgression(10_000, 40_000, 0.5f, 2_000)
        val y = ContinuousLandingPolicy.landingScrollY(
            slotTop = 10_000, slotHeight = 40_000, progression = 0.5f, viewportHeightPx = 2_000,
            alignToTop = false, anchorOffsetWithinSlot = null, hasFragment = false,
        )
        assertEquals(expected, y)
    }

    @Test
    fun landingScrollYNeverNegative() {
        val y = ContinuousLandingPolicy.landingScrollY(
            slotTop = 0, slotHeight = 100, progression = 0.1f, viewportHeightPx = 4_000,
            alignToTop = false, anchorOffsetWithinSlot = 10, hasFragment = false,
        )
        assertEquals(0, y)
    }

    @Test
    fun landingScrollYMatchesIosTopAlignedScrollTo() {
        // iOS scrollTo computes slotOffsets[i] + progression*height, clamped >=0 — exactly the
        // no-fragment alignToTop branch the iOS host now consumes.
        val slotTop = 7_000
        val slotHeight = 12_345
        val progression = 0.42f
        val iosEquivalent = (slotTop + (progression * slotHeight).toInt()).coerceAtLeast(0)
        val y = ContinuousLandingPolicy.landingScrollY(
            slotTop = slotTop, slotHeight = slotHeight, progression = progression, viewportHeightPx = 1_800,
            alignToTop = true, anchorOffsetWithinSlot = null, hasFragment = false,
        )
        assertEquals(iosEquivalent, y)
    }

    // ── across-slices combine (resolveAnchor/AnnotationAcrossSlices; annotation deep in tall chapter) ─

    @Test
    fun fullChapterSliceOffsetShiftsByTranslation() {
        // A mark in a sibling slice reports an offset from the sibling's own top; add the sibling's
        // translationY to land it in full-chapter coordinates (annotation-focus deep in a tall chapter).
        assertEquals(26_384, ContinuousLandingPolicy.fullChapterSliceOffset(10_000, 16_384))
    }

    @Test
    fun resolvePrimaryThenSiblingPrefersPrimary() {
        assertEquals(42, ContinuousLandingPolicy.resolvePrimaryThenSibling(42, 99))
    }

    @Test
    fun resolvePrimaryThenSiblingFallsBackToSibling() {
        assertEquals(99, ContinuousLandingPolicy.resolvePrimaryThenSibling(null, 99))
    }

    @Test
    fun resolvePrimaryThenSiblingNullWhenNeitherResolves() {
        assertNull(ContinuousLandingPolicy.resolvePrimaryThenSibling(null, null))
    }

    // ── slotIndexForY (iOS slotIndexAt) ──────────────────────────────────────────────────────────

    @Test
    fun slotIndexForYFindsContainingSlot() {
        val tops = listOf(0, 3_000, 5_000, 12_000)
        assertEquals(0, ContinuousLandingPolicy.slotIndexForY(tops, 0))
        assertEquals(0, ContinuousLandingPolicy.slotIndexForY(tops, 2_999))
        assertEquals(1, ContinuousLandingPolicy.slotIndexForY(tops, 3_000))
        assertEquals(1, ContinuousLandingPolicy.slotIndexForY(tops, 4_999))
        assertEquals(2, ContinuousLandingPolicy.slotIndexForY(tops, 5_000))
        assertEquals(3, ContinuousLandingPolicy.slotIndexForY(tops, 99_999))
    }

    @Test
    fun slotIndexForYClampsBelowFirstTop() {
        val tops = listOf(0, 3_000)
        assertEquals(0, ContinuousLandingPolicy.slotIndexForY(tops, -500))
    }

    @Test
    fun slotIndexForYEmptyIsZero() {
        assertEquals(0, ContinuousLandingPolicy.slotIndexForY(emptyList(), 100))
    }

    // ── ContinuousLandingHold (TOC-nav reflow race) ──────────────────────────────────────────────

    @Test
    fun landingHoldRevertsOffTargetScrollWhileArmed() {
        val hold = ContinuousLandingHold(holdMs = 600)
        hold.arm(targetY = 5_000, nowMs = 0)
        assertTrue(hold.isArmed)
        assertEquals(ContinuousLandingHold.Action.RevertTo(5_000), hold.tick(nowMs = 100, currentScrollY = 4_200))
        // On target → idle, still armed.
        assertEquals(ContinuousLandingHold.Action.Idle, hold.tick(nowMs = 200, currentScrollY = 5_000))
        assertTrue(hold.isArmed)
    }

    @Test
    fun landingHoldExpiresAfterWindow() {
        val hold = ContinuousLandingHold(holdMs = 600)
        hold.arm(targetY = 5_000, nowMs = 0)
        assertEquals(ContinuousLandingHold.Action.Expire, hold.tick(nowMs = 601, currentScrollY = 4_000))
        assertFalse(hold.isArmed)
        assertEquals(ContinuousLandingHold.Action.Idle, hold.tick(nowMs = 602, currentScrollY = 4_000))
    }

    @Test
    fun landingHoldShiftFollowsCompensation() {
        // An above-slot growth compensates scroll by +d; the hold must pin the same CONTENT, not scrollY.
        val hold = ContinuousLandingHold(holdMs = 600)
        hold.arm(targetY = 5_000, nowMs = 0)
        hold.shift(1_200)
        assertEquals(6_200, hold.armedTargetY)
        assertEquals(ContinuousLandingHold.Action.RevertTo(6_200), hold.tick(nowMs = 10, currentScrollY = 5_000))
    }

    @Test
    fun landingHoldShiftNoOpWhenInactive() {
        val hold = ContinuousLandingHold()
        hold.shift(500)
        assertFalse(hold.isArmed)
        assertEquals(ContinuousLandingHold.NO_TARGET, hold.armedTargetY)
    }

    @Test
    fun landingHoldClearDisarms() {
        val hold = ContinuousLandingHold()
        hold.arm(targetY = 10, nowMs = 0)
        hold.clear()
        assertFalse(hold.isArmed)
        assertEquals(ContinuousLandingHold.Action.Idle, hold.tick(nowMs = 1, currentScrollY = 0))
    }

    @Test
    fun landingHoldTargetZeroIsArmed() {
        // Scroll-to-top landing: target 0 is a real armed target, not the inactive sentinel (-1).
        val hold = ContinuousLandingHold()
        hold.arm(targetY = 0, nowMs = 0)
        assertTrue(hold.isArmed)
        assertEquals(ContinuousLandingHold.Action.RevertTo(0), hold.tick(nowMs = 1, currentScrollY = 300))
    }

    // ── ContinuousBackwardFloorGate (backward-boundary overshoot) ────────────────────────────────

    @Test
    fun backwardFloorGateLatchesGestureStartOnArm() {
        val gate = ContinuousBackwardFloorGate()
        gate.captureGestureStart(8_100)
        assertEquals(0, gate.activeFloorY)
        assertEquals(8_100, gate.arm())
        assertEquals(8_100, gate.activeFloorY)
    }

    @Test
    fun backwardFloorGateCombinedFloorIsMaxOfAllThree() {
        val gate = ContinuousBackwardFloorGate()
        gate.captureGestureStart(5_000)
        gate.arm()
        // prepend floor wins
        assertEquals(9_000, gate.combinedFloor(prependFloorY = 9_000, deferredAboveFloorY = 2_000))
        // deferred-above floor wins
        assertEquals(7_000, gate.combinedFloor(prependFloorY = 1_000, deferredAboveFloorY = 7_000))
        // active fling floor wins
        assertEquals(5_000, gate.combinedFloor(prependFloorY = 1_000, deferredAboveFloorY = 2_000))
    }

    @Test
    fun backwardFloorGateClearActiveKeepsGestureStart() {
        val gate = ContinuousBackwardFloorGate()
        gate.captureGestureStart(6_000)
        gate.arm()
        gate.clearActive()
        assertEquals(0, gate.activeFloorY)
        // The next fling re-arms from the still-captured gesture-start candidate.
        assertEquals(6_000, gate.arm())
    }

    @Test
    fun backwardFloorGateResetClearsBoth() {
        val gate = ContinuousBackwardFloorGate()
        gate.captureGestureStart(6_000)
        gate.arm()
        gate.reset()
        assertEquals(0, gate.activeFloorY)
        // A programmatic navigation reset drops the candidate too — a stale fling floor can't clamp
        // the landing scroll.
        assertEquals(0, gate.arm())
    }
}
