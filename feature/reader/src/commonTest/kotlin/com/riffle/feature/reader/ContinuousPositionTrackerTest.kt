package com.riffle.feature.reader

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ContinuousPositionTrackerTest {

    @Test
    fun aboveSlotEntirelyAboveViewportIsCompensatedWithoutLandingFlag() {
        assertTrue(
            ContinuousPositionTracker.aboveGrowthNeedsCompensation(
                slotBottomBefore = 800, scrollY = 2000, landedOverPlaceholderAbove = false,
            ),
        )
    }

    @Test
    fun straddlingPlaceholderIsCompensatedWhenLandingWasComputedOverIt() {
        assertTrue(
            ContinuousPositionTracker.aboveGrowthNeedsCompensation(
                slotBottomBefore = 2520, scrollY = 2327, landedOverPlaceholderAbove = true,
            ),
        )
    }

    @Test
    fun straddlingPlaceholderIsLeftAloneWhenLandingWasNotOverIt() {
        assertFalse(
            ContinuousPositionTracker.aboveGrowthNeedsCompensation(
                slotBottomBefore = 2520, scrollY = 2327, landedOverPlaceholderAbove = false,
            ),
        )
    }

    // Window: chapter A = height 1000, top 0; chapter B = height 500, top 1000
    private val window = listOf(
        ContinuousPositionTracker.ChapterSlot("A.xhtml", top = 0, height = 1000),
        ContinuousPositionTracker.ChapterSlot("B.xhtml", top = 1000, height = 500),
    )

    @Test
    fun scrollY0WithViewport800MidYIsInChapterAProgression0point4() {
        val (href, prog) = ContinuousPositionTracker.locatorAt(
            scrollY = 0, viewportHeight = 800, window = window
        )
        assertEquals("A.xhtml", href)
        assertEquals(0.4f, prog, 0.001f)
    }

    @Test
    fun scrollY1000WithViewport800MidYIsInChapterBProgression0point8() {
        val (href, prog) = ContinuousPositionTracker.locatorAt(
            scrollY = 1000, viewportHeight = 800, window = window
        )
        assertEquals("B.xhtml", href)
        assertEquals(0.8f, prog, 0.001f)
    }

    @Test
    fun `scrollY past all chapters — clamps to last chapter`() {
        val (href, prog) = ContinuousPositionTracker.locatorAt(
            scrollY = 5000, viewportHeight = 800, window = window
        )
        assertEquals("B.xhtml", href)
        assertEquals(1.0f, prog, 0.001f)
    }

    @Test
    fun `scrollOffsetFor returns correct offset for chapter B at progression 0_5`() {
        val offset = ContinuousPositionTracker.scrollOffsetFor(
            href = "B.xhtml", progression = 0.5f, window = window
        )
        // top=1000 + 0.5*500 = 1250
        assertEquals(1250, offset)
    }

    // ── scrollYForProgression (resume round-trip — inverse of locatorAt) ───────

    @Test
    fun `scrollYForProgression round-trips locatorAt so a resumed position does not drift`() {
        val viewport = 800
        // Sweep scroll offsets whose viewport midpoint sits comfortably inside a chapter (not on a
        // boundary, not past the last chapter — those clamp and can't round-trip). Each must survive
        // save (locatorAt) + restore unchanged.
        for (scrollY in listOf(200, 400, 700, 900)) {
            val (href, prog) = ContinuousPositionTracker.locatorAt(scrollY, viewport, window)
            val slot = window.first { it.href == href }
            val restored = ContinuousPositionTracker.scrollYForProgression(
                slot.top, slot.height, prog, viewport,
            )
            // Within rounding (progression is a float, scrollY/2 is integer-divided).
            assertEquals(scrollY.toFloat(), restored.toFloat(), 2f, "scrollY=$scrollY")
        }
    }

    @Test
    fun `top-aligning a midpoint-saved progression drifts forward by half a viewport — do not use for resume`() {
        // Pins the failure mode behind the resume-overshoot bug: the call site that opens at a saved
        // position must invoke scrollYForProgression (midpoint inverse), NOT the slot.top + p*height
        // top-alignment used for TOC/bookmark jumps. Using top-alignment on a locatorAt-derived
        // progression lands the view exactly viewport/2 past the original scrollY on every reopen.
        val viewport = 800
        for (scrollY in listOf(200, 400, 700, 900)) {
            val (href, prog) = ContinuousPositionTracker.locatorAt(scrollY, viewport, window)
            val slot = window.first { it.href == href }
            val topAligned = (slot.top + (prog * slot.height).toInt()).coerceAtLeast(0)
            assertEquals(
                (scrollY + viewport / 2).toFloat(), topAligned.toFloat(), 2f, "scrollY=$scrollY",
            )
        }
    }

    @Test
    fun `scrollYForProgression top-aligns a chapter start and never goes negative`() {
        // progression 0 → top of the chapter (no half-viewport shift up into the previous chapter).
        assertEquals(1000, ContinuousPositionTracker.scrollYForProgression(1000, 500, 0f, 800))
        // a tiny progression near a chapter start would compute negative — clamps to 0.
        assertEquals(0, ContinuousPositionTracker.scrollYForProgression(0, 500, 0.1f, 800))
    }

    @Test
    fun `scrollOffsetFor returns null when chapter not in window`() {
        val offset = ContinuousPositionTracker.scrollOffsetFor(
            href = "C.xhtml", progression = 0.0f, window = window
        )
        assertNull(offset)
    }

    // ── forwardShiftNeeded ────────────────────────────────────────────────────

    // Window of 5: 1 behind + current + 3 ahead (chaptersBehind = 1).

    @Test
    fun `forwardShiftNeeded — midpoint past the behind budget triggers FORWARD`() {
        // window [0..4], chaptersBehind=1; midpoint in ch2 is >1 slot past top → shift
        assertTrue(ContinuousPositionTracker.forwardShiftNeeded(
            viewportChapterIndex = 2, topIndex = 0, loadedChapterCount = 5,
            readingOrderSize = 20, chaptersBehind = 1,
        ))
    }

    @Test
    fun `forwardShiftNeeded — midpoint within the behind budget returns false`() {
        // window [0..4], midpoint in ch1 == topIndex+chaptersBehind → no shift yet
        assertFalse(ContinuousPositionTracker.forwardShiftNeeded(
            viewportChapterIndex = 1, topIndex = 0, loadedChapterCount = 5,
            readingOrderSize = 20, chaptersBehind = 1,
        ))
    }

    @Test
    fun `forwardShiftNeeded — no more chapters beyond window returns false`() {
        // window covers [15..19], readingOrderSize=20 — nothing left to append
        assertFalse(ContinuousPositionTracker.forwardShiftNeeded(
            viewportChapterIndex = 18, topIndex = 15, loadedChapterCount = 5,
            readingOrderSize = 20, chaptersBehind = 1,
        ))
    }

    @Test
    fun `forwardShiftNeeded — after FORWARD shift midpoint sits at behind budget so false`() {
        // After a shift topIndex advances by 1 but the midpoint chapter is unchanged, so the
        // midpoint is back at topIndex+chaptersBehind → condition clears (no oscillation).
        assertFalse(ContinuousPositionTracker.forwardShiftNeeded(
            viewportChapterIndex = 2, topIndex = 1, loadedChapterCount = 5,
            readingOrderSize = 20, chaptersBehind = 1,
        ))
    }

    @Test
    fun forwardShiftNeededFiresWhileSeveralChaptersRemainLoadedAheadLeadTime() {
        // window [0..4], midpoint in ch2 → shift fires even though ch3,ch4 are still loaded
        // ahead. This is the look-ahead lead time that prevents blank gaps at chapter seams.
        assertTrue(ContinuousPositionTracker.forwardShiftNeeded(
            viewportChapterIndex = 2, topIndex = 0, loadedChapterCount = 5,
            readingOrderSize = 20, chaptersBehind = 1,
        ))
    }

    // ── bottom-of-window trigger: unwedge the short-trailing-chapter wall-off ──
    //
    // Regression: elided-view continuous mode walled off at ch7 in an 11-chapter book. Window
    // [ch5,ch6,ch7] measured heights=[3250,1263,499]; viewport 2400. Max scroll = 5012-2400 =
    // 2612. At maxScroll, viewport midpoint (3812) falls in ch6 — ch7 is too short (< viewport/2)
    // for midY to ever enter its slot. So the midpoint-only trigger held forever, even though
    // ch8..ch10 were unloaded. The user couldn't scroll past ch7.
    //
    // Fix: also fire forward shift when the loaded window's bottom is reached (scroll clamped)
    // AND more chapters exist. This complements the midpoint trigger without regressing the
    // divider-page blank-flash guard the midpoint trigger was introduced for.

    @Test
    fun `forwardShiftNeeded — short trailing chapter at bottom of window still fires shift`() {
        // Exact fixture from the observed AVD wall-off: topIndex=5, window of 3, 11 chapters.
        // Midpoint sits at ch6 (topIndex+1) so pastBehindBudget is false. Without the bottom-of-
        // window trigger this returns false forever — reader walls off at ch7.
        assertTrue(
            ContinuousPositionTracker.forwardShiftNeeded(
                viewportChapterIndex = 6, topIndex = 5, loadedChapterCount = 3,
                readingOrderSize = 11, chaptersBehind = 1,
                atBottomOfLoadedWindow = true,
            ),
            "short trailing chapter must not wall off scroll — bottom-of-window trigger fires",
        )
    }

    @Test
    fun `forwardShiftNeeded — bottom of window with no more chapters still holds`() {
        // At the last window: reaching the bottom must NOT trigger a shift because there are
        // no chapters left to append.
        assertFalse(
            ContinuousPositionTracker.forwardShiftNeeded(
                viewportChapterIndex = 10, topIndex = 8, loadedChapterCount = 3,
                readingOrderSize = 11, chaptersBehind = 1,
                atBottomOfLoadedWindow = true,
            ),
        )
    }

    @Test
    fun `forwardShiftNeeded — bottom-of-window default false preserves midpoint-only trigger`() {
        // Default arg (no bottom-of-window signal) MUST preserve existing behavior — midpoint
        // trigger is authoritative when the flag isn't passed.
        assertFalse(
            ContinuousPositionTracker.forwardShiftNeeded(
                viewportChapterIndex = 6, topIndex = 5, loadedChapterCount = 3,
                readingOrderSize = 11, chaptersBehind = 1,
            ),
            "no bottom-of-window info → midpoint trigger is the only path",
        )
    }

    // ── forward→backward oscillation — the "Children of Dune / Introduction" bug ──────────
    //
    // A short chapter (height < viewport) as the new first slot after a forward shift causes the
    // post-shift scrollY to satisfy the backward-shift condition (sY < firstChapterHeight/2),
    // creating an infinite loop. ContinuousReaderView.maybeShift() guards against this with the
    // justShiftedForward flag that suppresses the backward check for exactly one cycle.
    // These tests pin the mathematical invariant that makes that guard necessary.

    @Test
    fun `short new-first chapter — post-forward-shift scrollY always satisfies backward-shift condition`() {
        // Scenario: user scrolls forward through a short "CHILDREN OF DUNE" divider page (ch_N,
        // height H1 = 1050 device-px on a 2048-px screen) into the following "Introduction" chapter.
        // The forward shift removes ch_N-1 (H0) and adjusts scrollY = old_scrollY - H0.
        // The minimum old_scrollY that triggers the forward shift is H0 + H1 - viewport/2,
        // so the post-shift scrollY_min = H1 - viewport/2.
        //
        // Backward-shift condition: scrollY < firstChapterHeight/2.
        // For H1 < viewport: H1 - viewport/2 < H1/2, so the condition is always satisfied —
        // i.e. a backward shift fires in the very next cycle without the justShiftedForward guard.
        val viewport = 2048
        val H0 = 30_000   // large chapter removed by the forward shift
        val H1 = 1_050    // short divider page — height < viewport

        // Post-shift scrollY: after removeTop subtracts H0 from the minimum trigger scrollY.
        val postShiftScrollY = (H0 + H1 - viewport / 2) - H0
        assertEquals(H1 - viewport / 2, postShiftScrollY, "post-shift scrollY = H1 - viewport/2")

        // Backward-shift threshold for the new first chapter (H1):
        val backwardThreshold = H1 / 2
        assertTrue(
            postShiftScrollY < backwardThreshold,
            "Without justShiftedForward, a backward shift fires: scrollY=$postShiftScrollY < threshold=$backwardThreshold",
        )
    }

    @Test
    fun `tall new-first chapter — post-forward-shift scrollY does NOT satisfy backward-shift condition`() {
        // A tall chapter (height >> viewport) as the new first slot is the normal case: the
        // post-shift scrollY lands deep inside it, well above firstChapterHeight/2, so no
        // spurious backward shift fires and no guard is needed for this path.
        val viewport = 2048
        val H0 = 30_000   // large chapter removed by the forward shift
        val H1 = 50_000   // tall new first chapter (normal body chapter)

        val postShiftScrollY = (H0 + H1 - viewport / 2) - H0
        val backwardThreshold = H1 / 2
        assertFalse(
            postShiftScrollY < backwardThreshold,
            "Tall chapter: scrollY=$postShiftScrollY must NOT be < threshold=$backwardThreshold",
        )
    }

    @Test
    fun `oscillation threshold — any chapter shorter than viewport triggers the bug`() {
        // The backward shift fires when: postShiftScrollY = H1 - viewport/2 < H1/2
        // This simplifies to: H1 < viewport. Verify for a range of short-chapter heights.
        val viewport = 2048
        for (H1 in listOf(200, 400, 800, 1000, 1050, 1500, 1999)) {
            val postShiftScrollY = H1 - viewport / 2
            val backwardThreshold = H1 / 2
            assertTrue(
                postShiftScrollY < backwardThreshold,
                "Chapter of $H1 px (< viewport $viewport) must trigger oscillation without guard: " +
                    "postShiftScrollY=$postShiftScrollY, threshold=$backwardThreshold",
            )
        }
    }

    @Test
    fun `oscillation threshold — chapters at least as tall as viewport do not trigger the bug`() {
        val viewport = 2048
        for (H1 in listOf(2048, 3000, 5000, 10_000, 50_000)) {
            val postShiftScrollY = H1 - viewport / 2
            val backwardThreshold = H1 / 2
            assertFalse(
                postShiftScrollY < backwardThreshold,
                "Chapter of $H1 px (>= viewport $viewport) must NOT trigger oscillation: " +
                    "postShiftScrollY=$postShiftScrollY, threshold=$backwardThreshold",
            )
        }
    }

    // ── backward→forward oscillation — the "В Дамаск / В Ерусалим" bug ─────────
    //
    // Short chapters cause an immediate forward shift after every backward shift.
    // Mechanism:
    //  1. topIndex points to ch-X (short, height H0 < viewport/2).
    //  2. User is at sY=0 → backward-shift fires (0 < H0/2).
    //  3. prependChapter(ch-X-1) adds placeholder P=viewport and fires scrollBy(+P). topIndex→X-1.
    //  4. New sY=P. Viewport midpoint = P + viewport/2.
    //  5. forwardShiftNeeded computes gap = viewportMidIndex − newTopIndex (X-1).
    //     If gap > CHAPTERS_BEHIND the forward shift fires, undoing the backward shift → loop.
    //
    // Gap = (number of consecutive short chapters above the viewport midpoint) + 1:
    //   • ch-X short, ch-X+1 tall: midpoint in ch-X+1 → viewportMidIndex=X+1, gap=(X+1)−(X-1)=2
    //   • ch-X and ch-X+1 both short (<viewport/2 combined), ch-X+2 tall:
    //       midpoint overshoots both → viewportMidIndex=X+2, gap=(X+2)−(X-1)=3
    //
    // In this book ch-63 "В Дамаск" (400 px) + ch-64 (tall) → gap=2 → need CHAPTERS_BEHIND ≥ 2.
    // ch-62 "В Ерусалим" (200 px) + ch-63 "В Дамаск" (400 px) + ch-64 (tall) → gap=3 → need ≥ 3.

    @Test
    fun `backward→forward oscillation — one short chapter then tall — gap is 2 — chaptersBehind 2 prevents it`() {
        // ch-X short (e.g. "В Дамаск", 400 px), ch-X+1 tall. Viewport midpoint lands in ch-X+1.
        // After backward shift: topIndex=X-1, viewportMidIndex=X+1, gap=2.
        val viewport = 2048
        val placeholder = viewport
        val H0 = 400                        // ch-X short chapter
        val H1 = 50_000                     // ch-X+1 tall chapter

        val sYAfterPrepend = 0 + placeholder
        val chXPlusOneStart = placeholder + H0
        val viewportMidpoint = sYAfterPrepend + viewport / 2

        // Midpoint does NOT overshoot the tall ch-X+1 (stays inside it).
        assertFalse(
            viewportMidpoint > chXPlusOneStart + H1,
            "Midpoint=$viewportMidpoint must NOT overshoot tall ch-X+1 end=${chXPlusOneStart + H1}",
        )
        // Midpoint IS past the short ch-X (viewport midpoint can never be inside a chapter
        // shorter than viewport/2 when sY is at the chapter's top).
        assertTrue(
            viewportMidpoint > chXPlusOneStart,
            "Midpoint=$viewportMidpoint must be past short ch-X end=$chXPlusOneStart",
        )

        // gap = (X+1) − (X-1) = 2
        val gapAfterBackwardShift = 2
        assertTrue(
            gapAfterBackwardShift > 1,
            "chaptersBehind=1: gap $gapAfterBackwardShift > 1 → forward shift fires → oscillation",
        )
        assertFalse(
            gapAfterBackwardShift > 2,
            "chaptersBehind=2: gap $gapAfterBackwardShift > 2 is FALSE → backward shift sticks",
        )
    }

    @Test
    fun `backward→forward oscillation — two consecutive short chapters then tall — gap is 3 — chaptersBehind 3 prevents it`() {
        // ch-X and ch-X+1 both short (combined < viewport/2), ch-X+2 tall.
        // "В Ерусалим" (200 px) + "В Дамаск" (400 px) in the 1001-Nights book.
        // After backward shift: topIndex=X-1, viewportMidIndex=X+2 (midpoint overshoots both
        // short chapters), gap=3.
        val viewport = 2048
        val placeholder = viewport
        val H0 = 200                        // ch-X short chapter (e.g. "В Ерусалим")
        val H1 = 400                        // ch-X+1 also short (e.g. "В Дамаск")

        val sYAfterPrepend = 0 + placeholder
        val chXPlusOneEnd = placeholder + H0 + H1
        val viewportMidpoint = sYAfterPrepend + viewport / 2

        // Combined height of both short chapters fits before the viewport midpoint.
        assertTrue(
            H0 + H1 < viewport / 2,
            "H0+H1=${H0 + H1} must be < viewport/2=${viewport / 2} for midpoint to overshoot both",
        )
        assertTrue(
            viewportMidpoint > chXPlusOneEnd,
            "Midpoint=$viewportMidpoint must overshoot ch-X+1 end=$chXPlusOneEnd",
        )

        // gap = (X+2) − (X-1) = 3
        val gapAfterBackwardShift = 3
        assertTrue(
            gapAfterBackwardShift > 2,
            "chaptersBehind=2: gap $gapAfterBackwardShift > 2 → forward shift still fires",
        )
        assertFalse(
            gapAfterBackwardShift > 3,
            "chaptersBehind=3: gap $gapAfterBackwardShift > 3 is FALSE → backward shift sticks",
        )
    }

    // ── internalLinkHref ──────────────────────────────────────────────────────

    @Test
    fun `internalLinkHref extracts the resource path for an in-book url`() {
        assertEquals(
            "text/ch5.xhtml",
            ContinuousPositionTracker.internalLinkHref("https://readium_package/text/ch5.xhtml"),
        )
    }

    @Test
    fun `internalLinkHref keeps the fragment`() {
        assertEquals(
            "text/ch5.xhtml#note3",
            ContinuousPositionTracker.internalLinkHref("https://readium_package/text/ch5.xhtml#note3"),
        )
    }

    @Test
    fun `internalLinkHref returns null for an external url`() {
        assertNull(ContinuousPositionTracker.internalLinkHref("https://example.com/page"))
        assertNull(ContinuousPositionTracker.internalLinkHref("mailto:a@b.com"))
    }

    // ── chapterIndexForHref ───────────────────────────────────────────────────

    private val order = listOf("text/ch1.xhtml", "text/ch2.xhtml", "text/ch3.xhtml")

    @Test
    fun `chapterIndexForHref matches exact href`() {
        assertEquals(1, ContinuousPositionTracker.chapterIndexForHref(order, "text/ch2.xhtml"))
    }

    @Test
    fun `chapterIndexForHref matches ignoring a fragment on the target`() {
        assertEquals(2, ContinuousPositionTracker.chapterIndexForHref(order, "text/ch3.xhtml#figure-4-1"))
    }

    @Test
    fun `chapterIndexForHref returns -1 when not found`() {
        assertEquals(-1, ContinuousPositionTracker.chapterIndexForHref(order, "text/missing.xhtml"))
    }

    // ── pageScrollDelta ───────────────────────────────────────────────────────

    @Test
    fun `pageScrollDelta is a viewport minus a small overlap`() {
        assertEquals(900, ContinuousPositionTracker.pageScrollDelta(1000))
    }

    @Test
    fun `pageScrollDelta is zero for a non-positive viewport`() {
        assertEquals(0, ContinuousPositionTracker.pageScrollDelta(0))
        assertEquals(0, ContinuousPositionTracker.pageScrollDelta(-5))
    }

    // ── pageScrollDurationMs ──────────────────────────────────────────────────

    @Test
    fun `pageScrollDurationMs matches vertical mode's perceived glide for a phone-sized page press`() {
        // 0.9 of a 2160 px viewport at density 2.75 ≈ 707 CSS px; Chromium's bare rate is
        // ~16.7 ms/√(CSS px) → ~443 ms. Continuous mode targets a higher rate (device-tuned) for
        // a more deliberate feel; PAGE_SCROLL_MS_PER_SQRT_CSS_PX sets that rate. Verify the result
        // substantially exceeds Chromium's bare 443 ms.
        val delta = ContinuousPositionTracker.pageScrollDelta(2160)
        val duration = ContinuousPositionTracker.pageScrollDurationMs(delta, density = 2.75f)
        val cssPx = delta / 2.75
        val chromiumBaseline = (16.7 * kotlin.math.sqrt(cssPx)).toInt()
        assertEquals(
            (ContinuousPositionTracker.PAGE_SCROLL_MS_PER_SQRT_CSS_PX * kotlin.math.sqrt(cssPx)).toInt()
                .coerceIn(ContinuousPositionTracker.PAGE_SCROLL_MIN_DURATION_MS, ContinuousPositionTracker.PAGE_SCROLL_MAX_DURATION_MS),
            duration,
        )
        assertTrue(duration > chromiumBaseline, "duration must substantially exceed Chromium's bare heuristic of $chromiumBaseline ms")
    }

    @Test
    fun `pageScrollDurationMs is clamped to the min for tiny distances`() {
        assertEquals(
            ContinuousPositionTracker.PAGE_SCROLL_MIN_DURATION_MS,
            ContinuousPositionTracker.pageScrollDurationMs(distancePx = 10, density = 2.75f),
        )
    }

    @Test
    fun `pageScrollDurationMs is clamped to the max for huge distances`() {
        assertEquals(
            ContinuousPositionTracker.PAGE_SCROLL_MAX_DURATION_MS,
            ContinuousPositionTracker.pageScrollDurationMs(distancePx = 100_000, density = 1f),
        )
    }

    // ── pageScrollAnimation ───────────────────────────────────────────────────

    @Test
    fun pageScrollAnimationDurationFollowsActualAnimatedDistanceNotPressDelta() {
        // A press near the bottom boundary: the coalescer clamps the target so only 30 px remain.
        // The duration must come from the 30 px remainder (min-clamped to 200 ms), not the full
        // single-press duration — otherwise the remainder crawls.
        val boundary = ContinuousPositionTracker.pageScrollAnimation(
            currentScrollY = 9_970, targetScrollY = 10_000, density = 2.75f,
        )
        assertEquals(30, boundary?.scrollBy)
        assertEquals(ContinuousPositionTracker.PAGE_SCROLL_MIN_DURATION_MS, boundary?.durationMs)

        // A coalesced press that extended the in-flight target to ~2 presses of distance: the
        // glide gets the longer √distance duration, not the single-press duration.
        val delta = ContinuousPositionTracker.pageScrollDelta(2160)
        val coalesced = ContinuousPositionTracker.pageScrollAnimation(
            currentScrollY = 0, targetScrollY = 2 * delta, density = 2.75f,
        )
        val singlePressMs = ContinuousPositionTracker.pageScrollDurationMs(delta, density = 2.75f)
        assertEquals(2 * delta, coalesced?.scrollBy)
        assertEquals(
            ContinuousPositionTracker.pageScrollDurationMs(2 * delta, density = 2.75f),
            coalesced?.durationMs,
        )
        assertTrue(
            coalesced!!.durationMs > singlePressMs,
            "coalesced glide must be longer than a single press",
        )
    }

    @Test
    fun `pageScrollAnimation preserves direction for backward presses`() {
        val backward = ContinuousPositionTracker.pageScrollAnimation(
            currentScrollY = 5_000, targetScrollY = 3_000, density = 2.75f,
        )
        assertEquals(-2_000, backward?.scrollBy)
        assertEquals(
            ContinuousPositionTracker.pageScrollDurationMs(2_000, density = 2.75f),
            backward?.durationMs,
        )
    }

    @Test
    fun `pageScrollAnimation is null when there is nothing to animate`() {
        assertNull(ContinuousPositionTracker.pageScrollAnimation(500, 500, density = 2.75f))
        assertNull(ContinuousPositionTracker.pageScrollAnimation(0, 100, density = 0f))
    }

    @Test
    fun `pageScrollDurationMs is zero for non-positive distance or density`() {
        assertEquals(0, ContinuousPositionTracker.pageScrollDurationMs(0, 2.75f))
        assertEquals(0, ContinuousPositionTracker.pageScrollDurationMs(-100, 2.75f))
        assertEquals(0, ContinuousPositionTracker.pageScrollDurationMs(1000, 0f))
    }

    // ── Bookmark vs. continuous-resume alignment ──────────────────────────────
    //
    // scrollYForProgression is the midpoint-inverse of locatorAt: it's correct for continuous
    // round-trips (save position → resume) but wrong for external locators (bookmark/CFI) whose
    // progression was measured at content top rather than viewport midpoint. For those,
    // scrollOffsetFor gives the top-aligned scrollY.

    @Test
    fun `scrollOffsetFor gives top-aligned scrollY for a bookmark locator — content at viewport top`() {
        // Bookmark at progression 0·5 through chapter A (height 1000, top 0): content is at offset 500.
        // Top-aligned: scrollY = 0 + 0.5 * 1000 = 500 → bookmarked line at viewport top.
        val offset = ContinuousPositionTracker.scrollOffsetFor("A.xhtml", 0.5f, window)
        assertEquals(500, offset)
    }

    @Test
    fun `scrollYForProgression for the same bookmark progression places content at viewport midpoint`() {
        // scrollYForProgression subtracts viewportHeight/2 (midpoint-inverse of locatorAt).
        // For a progression measured at content top (bookmark), this scrolls viewportHeight/2 too
        // high — the bug that alignToTop = true fixes.
        val viewport = 800
        val midpointAligned = ContinuousPositionTracker.scrollYForProgression(
            slotTop = 0, slotHeight = 1000, progression = 0.5f, viewportHeight = viewport,
        )
        val topAligned = ContinuousPositionTracker.scrollOffsetFor("A.xhtml", 0.5f, window)!!

        // midpoint-aligned = 500 - 400 = 100; top-aligned = 500. Difference = viewportHeight/2.
        assertEquals(topAligned - viewport / 2, midpointAligned)
        assertEquals(viewport / 2, topAligned - midpointAligned)
    }

    @Test
    fun topAlignedBookmarkAtChapterStartLandsAtChapterTopNotBeforeIt() {
        // progression 0 on chapter B (top=1000): both alignments agree — the chapter start is at 1000.
        val topAligned = ContinuousPositionTracker.scrollOffsetFor("B.xhtml", 0f, window)
        assertEquals(1000, topAligned)
    }

    @Test
    fun topAlignedBookmarkAtChapterEndLandsAtLastContentNotPastIt() {
        // progression 1.0 on chapter A (height 1000, top 0): scrollY = 0 + 1000 = 1000
        // (the very bottom of chapter A, which is also where chapter B begins).
        val topAligned = ContinuousPositionTracker.scrollOffsetFor("A.xhtml", 1.0f, window)
        assertEquals(1000, topAligned)
    }

    // ── sentenceIdForSelection (Play from here) ───────────────────────────────

    private val quoteTexts = mapOf(
        "c1-s1" to "It was a bright cold day in April.",
        "c1-s2" to "The clocks were striking thirteen.",
        "c1-s3" to "Winston Smith slipped quickly through the glass doors.",
    )

    @Test
    fun `sentenceIdForSelection finds the sentence containing the full selection`() {
        assertEquals("c1-s2", ContinuousPositionTracker.sentenceIdForSelection("clocks were striking", quoteTexts))
    }

    @Test
    fun `sentenceIdForSelection falls back to the leading chunk of a partial selection`() {
        // Selection runs past the sentence end; the leading chunk still pins it.
        assertEquals(
            "c1-s3",
            ContinuousPositionTracker.sentenceIdForSelection("Winston Smith slipped quickly and then more text", quoteTexts),
        )
    }

    @Test
    fun `sentenceIdForSelection returns null for blank or unmatched selection`() {
        assertNull(ContinuousPositionTracker.sentenceIdForSelection("   ", quoteTexts))
        assertNull(ContinuousPositionTracker.sentenceIdForSelection("nothing like this exists here", quoteTexts))
    }

    @Test
    fun `sentenceIdForSelection returns the first matching sentence even when the word also appears later`() {
        // Text matching always returns the FIRST sentence in the map whose text contains the
        // selected word, regardless of which occurrence the user actually selected. This is the
        // known limitation of the text-match path — why geometry-based resolution (via
        // resolveSelectionSentenceJs) is the preferred primary path in continuous mode.
        val duplicateWordQuotes = mapOf(
            "c1-s1" to "The cat sat on the mat.",
            "c1-s2" to "The cat ran away quickly.",
        )
        assertEquals(
            "c1-s1",
            ContinuousPositionTracker.sentenceIdForSelection("cat", duplicateWordQuotes),
            "text-match picks the first sentence containing the word, not the selected position",
        )
    }

    // ── initial-window load gating / deferred neighbour loads ────────────────
    //
    // Cold-open regression (2026-09-25): with every window chapter loading at once, the three
    // WebViews shared one renderer and the TARGET chapter routinely parsed last — 4.3 s to first
    // paint on a 150–200 KB-per-chapter book, with the 2.5 s initial-scroll fallback firing
    // before the target had even reported page-finished. The gate must wait for the target only;
    // neighbours load one at a time after the reveal.

    @Test
    fun `initial measure gate waits for the target chapter only`() {
        val w = ContinuousPositionTracker.initialWindow(
            targetIndex = 6, allChaptersSize = 20, chaptersBehind = 1, windowSize = 3,
        )
        assertEquals(1, w.targetWindowIndex)
        assertEquals(setOf(1), w.pendingMeasureIndices())
    }

    @Test
    fun `initial measure gate at chapter 0 waits for slot 0 only`() {
        val w = ContinuousPositionTracker.initialWindow(
            targetIndex = 0, allChaptersSize = 20, chaptersBehind = 1, windowSize = 3,
        )
        assertEquals(setOf(0), w.pendingMeasureIndices())
    }

    @Test
    fun deferredLoadsRunAheadFirstThenBehindNearestFirstNeverTheTarget() {
        val w = ContinuousPositionTracker.initialWindow(
            targetIndex = 6, allChaptersSize = 20, chaptersBehind = 1, windowSize = 3,
        )
        assertEquals(listOf(2, 0), w.deferredLoadOrder())
    }

    @Test
    fun `deferred loads for the elided window cover every non-target slot`() {
        // chaptersBehind = 3 (elided view), window 5, target at slot 3.
        val w = ContinuousPositionTracker.initialWindow(
            targetIndex = 10, allChaptersSize = 20, chaptersBehind = 3, windowSize = 5,
        )
        assertEquals(3, w.targetWindowIndex)
        assertEquals(listOf(4, 2, 1, 0), w.deferredLoadOrder())
        assertEquals(setOf(3), w.pendingMeasureIndices())
        assertEquals((0 until 5).toSet(), w.deferredLoadOrder().toSet() + w.pendingMeasureIndices())
    }

    @Test
    fun `deferred loads at book start are all ahead`() {
        val w = ContinuousPositionTracker.initialWindow(
            targetIndex = 0, allChaptersSize = 20, chaptersBehind = 1, windowSize = 3,
        )
        assertEquals(listOf(1, 2), w.deferredLoadOrder())
    }

    @Test
    fun `deferred loads near book end are all behind`() {
        val w = ContinuousPositionTracker.initialWindow(
            targetIndex = 19, allChaptersSize = 20, chaptersBehind = 1, windowSize = 3,
        )
        assertEquals(2, w.totalChapters)
        assertEquals(1, w.targetWindowIndex)
        assertEquals(listOf(0), w.deferredLoadOrder())
    }

    // ── initialWindow ────────────────────────────────────────────────────────
    //
    // Regression coverage for "stuck at chapter N" when opening near the start of the book.
    // With CHAPTERS_BEHIND=3 (raised from 1 in PR #241) the forward-shift trigger requires the
    // viewport midpoint to be at slot index > 3. The old formula `behind + 1 + CHAPTERS_AHEAD`
    // returned only 4 chapters when opening at the start, so slot 4 never existed and the
    // window never shifted — the user walled off at the last loaded chapter.

    @Test
    fun initialWindowAtChapter0LoadsFullWindowAheadNoBehindBufferAvailable() {
        // Opening at the very first chapter: no chapters behind, all spare slots go to ahead.
        val w = ContinuousPositionTracker.initialWindow(
            targetIndex = 0, allChaptersSize = 50, chaptersBehind = 3, windowSize = 7,
        )
        assertEquals(0, w.topIndex)
        assertEquals(7, w.totalChapters)
        assertEquals(0, w.targetWindowIndex)
        // Critical invariant: total > chaptersBehind, so the forward-shift trigger can fire.
        assertTrue(w.totalChapters > 3,
            "must load > chaptersBehind chapters or shift trigger is unreachable")
    }

    @Test
    fun `initialWindow at chapter 1 reallocates 2 unused behind slots to ahead`() {
        val w = ContinuousPositionTracker.initialWindow(
            targetIndex = 1, allChaptersSize = 50, chaptersBehind = 3, windowSize = 7,
        )
        assertEquals(0, w.topIndex)
        assertEquals(7, w.totalChapters)
        assertEquals(1, w.targetWindowIndex)
    }

    @Test
    fun `initialWindow at chapter 2 reallocates 1 unused behind slot to ahead`() {
        val w = ContinuousPositionTracker.initialWindow(
            targetIndex = 2, allChaptersSize = 50, chaptersBehind = 3, windowSize = 7,
        )
        assertEquals(0, w.topIndex)
        assertEquals(7, w.totalChapters)
        assertEquals(2, w.targetWindowIndex)
    }

    @Test
    fun initialWindowMidBookUsesFullBehindPlusFullAheadUnchangedFromPriorBehavior() {
        val w = ContinuousPositionTracker.initialWindow(
            targetIndex = 25, allChaptersSize = 50, chaptersBehind = 3, windowSize = 7,
        )
        assertEquals(22, w.topIndex)
        assertEquals(7, w.totalChapters)
        assertEquals(3, w.targetWindowIndex)
    }

    @Test
    fun `initialWindow near end of book clamps total to remaining chapters`() {
        // 50-chapter book, opening at chapter 48: topIndex=45, only 5 chapters remain.
        val w = ContinuousPositionTracker.initialWindow(
            targetIndex = 48, allChaptersSize = 50, chaptersBehind = 3, windowSize = 7,
        )
        assertEquals(45, w.topIndex)
        assertEquals(5, w.totalChapters)
        assertEquals(3, w.targetWindowIndex)
    }

    @Test
    fun `initialWindow in a tiny book clamps total to allChaptersSize`() {
        // 3-chapter book opened at chapter 1: behind=1, total clamped to 3.
        val w = ContinuousPositionTracker.initialWindow(
            targetIndex = 1, allChaptersSize = 3, chaptersBehind = 3, windowSize = 7,
        )
        assertEquals(0, w.topIndex)
        assertEquals(3, w.totalChapters)
        assertEquals(1, w.targetWindowIndex)
    }

    // ── anchorLandingScrollY ────────────────────────────────────────────────────────────────

    @Test
    fun `anchorLandingScrollY with alignToTop places anchor at viewport top`() {
        // Chapter at scroll y=5000, anchor 300 px into the chapter, 1080-px viewport. A TOC tap
        // or page-bookmark target should put the anchor flush at scrollY=5300 — the anchor at
        // viewport top.
        val y = ContinuousPositionTracker.anchorLandingScrollY(
            slotTop = 5000,
            anchorOffsetWithinSlot = 300,
            viewportHeight = 1080,
            alignToTop = true,
        )
        assertEquals(5300, y)
    }

    @Test
    fun `anchorLandingScrollY without alignToTop centres the anchor in the viewport`() {
        // Same chapter / anchor, but a highlight tap should pull the viewport so the anchor sits
        // at the midpoint: scrollY = anchorAbsoluteY - viewportHeight/2 = 5300 - 540 = 4760.
        val y = ContinuousPositionTracker.anchorLandingScrollY(
            slotTop = 5000,
            anchorOffsetWithinSlot = 300,
            viewportHeight = 1080,
            alignToTop = false,
        )
        assertEquals(4760, y)
    }

    @Test
    fun `anchorLandingScrollY clamps the midpoint target at scrollY=0 when content is too near the start`() {
        // Chapter near the book start (slot.top=100), anchor 50 px in. The midpoint target would
        // be 150 - 540 = -390; the viewport can't scroll above zero, so clamp. The anchor still
        // lands above the midpoint, just as close as the available space allows.
        val y = ContinuousPositionTracker.anchorLandingScrollY(
            slotTop = 100,
            anchorOffsetWithinSlot = 50,
            viewportHeight = 1080,
            alignToTop = false,
        )
        assertEquals(0, y)
    }

    @Test
    fun `anchorLandingScrollY with alignToTop clamps at scrollY=0 when the anchor is above the viewport`() {
        // Defensive: a near-zero anchor with alignToTop should still never produce a negative
        // scrollY. (Both branches share the coerceAtLeast(0) tail; this pins it explicitly.)
        val y = ContinuousPositionTracker.anchorLandingScrollY(
            slotTop = 0,
            anchorOffsetWithinSlot = 0,
            viewportHeight = 1080,
            alignToTop = true,
        )
        assertEquals(0, y)
    }

    // Cross-reference tap on an on-screen target must be a no-op in continuous mode: an anchor
    // whose absolute Y falls anywhere inside [scrollY, scrollY + viewportHeight) is already
    // visible, so the caller must skip both the scroll and the return-to-position capture.
    // Without this, tapping an internal link whose target is already on the page recentres the
    // page AND drops a "Back" card — the regression this pins.

    @Test
    fun `anchorAlreadyInViewport — anchor inside the visible band is true`() {
        assertTrue(
            ContinuousPositionTracker.anchorAlreadyInViewport(
                absoluteY = 1500, currentScrollY = 1000, viewportHeight = 800,
            ),
        )
    }

    @Test
    fun `anchorAlreadyInViewport — anchor exactly at the top edge is true`() {
        assertTrue(
            ContinuousPositionTracker.anchorAlreadyInViewport(
                absoluteY = 1000, currentScrollY = 1000, viewportHeight = 800,
            ),
        )
    }

    @Test
    fun `anchorAlreadyInViewport — anchor above the viewport is false`() {
        assertFalse(
            ContinuousPositionTracker.anchorAlreadyInViewport(
                absoluteY = 500, currentScrollY = 1000, viewportHeight = 800,
            ),
        )
    }

    @Test
    fun `anchorAlreadyInViewport — anchor at or past the bottom edge is false`() {
        // scrollY + viewportHeight is the first Y NOT visible (half-open interval).
        assertFalse(
            ContinuousPositionTracker.anchorAlreadyInViewport(
                absoluteY = 1800, currentScrollY = 1000, viewportHeight = 800,
            ),
        )
        assertFalse(
            ContinuousPositionTracker.anchorAlreadyInViewport(
                absoluteY = 2500, currentScrollY = 1000, viewportHeight = 800,
            ),
        )
    }

    @Test
    fun `anchorAlreadyInViewport — null absoluteY is false so caller still navigates`() {
        assertFalse(
            ContinuousPositionTracker.anchorAlreadyInViewport(
                absoluteY = null, currentScrollY = 1000, viewportHeight = 800,
            ),
        )
    }

    // Reading order: 6 chapters; sliding window loaded is [topIndex=2, topIndex+4) = ch2..ch5.
    private val readingOrder = listOf("ch0.xhtml", "ch1.xhtml", "ch2.xhtml", "ch3.xhtml", "ch4.xhtml", "ch5.xhtml")

    @Test
    fun `isTargetInWindow — chapter inside the window returns true`() {
        assertTrue(
            ContinuousPositionTracker.isTargetInWindow(
                hrefs = readingOrder, targetHref = "ch3.xhtml", topIndex = 2, loadedChapterCount = 4,
            ),
        )
    }

    @Test
    fun `isTargetInWindow — chapter before the window is false so cover shows during rebuild`() {
        assertFalse(
            ContinuousPositionTracker.isTargetInWindow(
                hrefs = readingOrder, targetHref = "ch1.xhtml", topIndex = 2, loadedChapterCount = 4,
            ),
        )
    }

    @Test
    fun `isTargetInWindow — chapter one past the window is false`() {
        // topIndex=2, loadedChapterCount=4 → last in-window index = 5; but if only 3 loaded, ch5 is out.
        assertFalse(
            ContinuousPositionTracker.isTargetInWindow(
                hrefs = readingOrder, targetHref = "ch5.xhtml", topIndex = 2, loadedChapterCount = 3,
            ),
        )
    }

    @Test
    fun `isTargetInWindow — fragment on either side does not prevent match`() {
        assertTrue(
            ContinuousPositionTracker.isTargetInWindow(
                hrefs = readingOrder, targetHref = "ch3.xhtml#fig-4-1", topIndex = 2, loadedChapterCount = 4,
            ),
        )
    }

    @Test
    fun `isTargetInWindow — unknown href is false`() {
        assertFalse(
            ContinuousPositionTracker.isTargetInWindow(
                hrefs = readingOrder, targetHref = "unknown.xhtml", topIndex = 0, loadedChapterCount = 6,
            ),
        )
    }

    @Test
    fun `preLandY — subtracts half a viewport so smoothScrollTo has room to animate on reveal`() {
        // targetY = 4000, viewport = 1200 → preLand = 4000 - 600 = 3400
        assertEquals(3400, ContinuousPositionTracker.preLandY(targetY = 4000, viewportHeight = 1200))
    }

    @Test
    fun `preLandY — clamps at zero when target is within half a viewport of the top`() {
        assertEquals(0, ContinuousPositionTracker.preLandY(targetY = 200, viewportHeight = 1200))
    }

    @Test
    fun `backward fling floor caps a crossing fling one page past the folded boundary`() {
        // Field repro 2026-08-05 (Scenario A, behind-buffer path): window [ch06, pt02, ch07]
        // loaded at open; one backward fling from ch07's top teleported ~4 viewports into
        // unpainted ch06. The floor folds the 476 px part title into the boundary and lands
        // the fling one page (90% of 2400 = 2160) above pt02's top.
        val window = listOf(
            ContinuousPositionTracker.ChapterSlot("ch06", top = 0,      height = 32_727),
            ContinuousPositionTracker.ChapterSlot("pt02", top = 32_727, height = 476),
            ContinuousPositionTracker.ChapterSlot("ch07", top = 33_203, height = 29_127),
        )
        assertEquals(
            32_727 - 2_160,
            ContinuousPositionTracker.backwardFlingFloor(
                scrollYStart = 33_400, // just inside ch07
                window = window,
                viewportHeightPx = 2_400,
            ),
        )
        // Deep inside ch06 the fling's own chapter top is the window's first slot: no constraint.
        assertEquals(
            0,
            ContinuousPositionTracker.backwardFlingFloor(
                scrollYStart = 18_000,
                window = window,
                viewportHeightPx = 2_400,
            ),
        )
        // Viewport TOP still inside ch06's tail while the reader is already looking at ch07
        // (midpoint past pt02) — e.g. a nav smooth-scroll settling. The floor must anchor on the
        // midpoint; anchoring on the top resolved to the window's first slot and returned no
        // floor, letting the fling teleport (second 2026-08-05 repro round).
        assertEquals(
            32_727 - 2_160,
            ContinuousPositionTracker.backwardFlingFloor(
                scrollYStart = 32_600,
                window = window,
                viewportHeightPx = 2_400,
            ),
        )
    }

    @Test
    fun `backward fling floor folds at most half a viewport of tiny back-matter chapters`() {
        // Field repro 2026-08-05 ("Free Excerpt" edition): back matter is a RUN of sub-viewport
        // resources. Unbounded folding treated the whole run as one boundary, so a single pull
        // from the excerpt page skipped about-the-author + publisher pages and landed deep in
        // the index. The fold stops once the folded run exceeds viewport/2 (1200 here): only
        // the 800 px promo page folds; the boundary is ITS top, not the index's bottom.
        val window = listOf(
            ContinuousPositionTracker.ChapterSlot("index",   top = 0,      height = 20_000),
            ContinuousPositionTracker.ChapterSlot("author",  top = 20_000, height = 900),
            ContinuousPositionTracker.ChapterSlot("promo",   top = 20_900, height = 800),
            ContinuousPositionTracker.ChapterSlot("excerpt", top = 21_700, height = 8_000),
        )
        assertEquals(
            20_900 - 2_160,
            ContinuousPositionTracker.backwardFlingFloor(
                scrollYStart = 21_800, // just inside the excerpt page
                window = window,
                viewportHeightPx = 2_400,
            ),
        )
    }

    @Test
    fun `backward fling floor never goes negative near the window top`() {
        val window = listOf(
            ContinuousPositionTracker.ChapterSlot("ch05", top = 0,   height = 800),
            ContinuousPositionTracker.ChapterSlot("ch06", top = 800, height = 30_000),
        )
        assertEquals(
            0,
            ContinuousPositionTracker.backwardFlingFloor(
                scrollYStart = 900,
                window = window,
                viewportHeightPx = 2_400,
            ),
        )
    }

    @Test
    fun `backward prepend scroll floor pins the reader at the boundary while the placeholder loads`() {
        // Field repro 2026-08-05 (ch07 → ch06): pixels dragged through the unmeasured blank
        // placeholder resolve to never-seen content once the real height lands — an abrupt
        // teleport deep into the previous chapter. While the top slot is still a placeholder the
        // floor is its bottom edge (= the chapter boundary); it lifts as soon as it measures.
        assertEquals(
            2_274,
            ContinuousPositionTracker.backwardPrependScrollFloor(
                topSlotStillPlaceholder = true, topSlotHeightPx = 2_274,
            ),
        )
        assertEquals(
            0,
            ContinuousPositionTracker.backwardPrependScrollFloor(
                topSlotStillPlaceholder = false, topSlotHeightPx = 34_372,
            ),
        )
    }

    @Test
    fun `backward prepend scroll floor holds at real chapter height during layout-pending window`() {
        // Regression 2026-08-06: after onHeightMeasured fires, prependAwaitingLayout=true until
        // doOnNextLayout completes the compensating scrollBy. During that window the controller
        // feeds topSlotStillPlaceholder=true (prependAwaitingLayout | …) into backwardPrependScrollFloor.
        // The floor must equal the real measured chapter height — not 0 — to prevent any fling or
        // drag from carrying the user past the boundary before the compensating scroll fires.
        assertEquals(
            42_704,
            ContinuousPositionTracker.backwardPrependScrollFloor(
                topSlotStillPlaceholder = true,  // prependAwaitingLayout=true post-measurement
                topSlotHeightPx = 42_704,        // real height measured by JS (index.html field repro)
            ),
        )
        // Once doOnNextLayout fires and prependAwaitingLayout clears (and boundaryDetentArmed
        // clears on the next touch-down), the floor drops to zero — normal scrolling resumes.
        assertEquals(
            0,
            ContinuousPositionTracker.backwardPrependScrollFloor(
                topSlotStillPlaceholder = false,
                topSlotHeightPx = 42_704,
            ),
        )
    }

    @Test
    fun `backward prepend scroll floor holds at real chapter height when boundary detent is armed after measurement`() {
        // Regression for 2026-08-06: prependChapter must arm boundaryDetentArmed so the floor
        // stays at the chapter's real height even after prependAwaitingMeasure becomes false
        // (measurement complete). Without the detent, topSlotStillPlaceholder=false → floor=0 →
        // a mid-gesture drag or fling after the chapter measures carries the user past the
        // boundary into the newly-revealed chapter (field-reported as "abrupt jump to Index").
        // The detent keeps topSlotStillPlaceholder=true (via boundaryDetentArmed) so the floor
        // equals the real height until the next deliberate ACTION_DOWN.
        assertEquals(
            25_000,
            ContinuousPositionTracker.backwardPrependScrollFloor(
                topSlotStillPlaceholder = true,  // boundaryDetentArmed=true post-measurement
                topSlotHeightPx = 25_000,        // real chapter height after measure completes
            ),
        )
    }

    // ---- chapter WebView window (raster cap) ---------------------------------------------------
    // Regression for the 2026-09-25 blank-screen-on-open bug: a chapter WebView laid out at its
    // full 148 529 px content height renders only its first 16 384 rows (GPU max texture height),
    // so a saved position at 97 % of the chapter showed solid white. If the cap is reverted
    // (height == content height) every assertion in this block fails.

    @Test
    fun `chapterWebViewHeight caps a tall chapter at three viewports`() {
        assertEquals(
            7200,
            ContinuousPositionTracker.chapterWebViewHeight(
                contentHeightPx = 148_529, viewportHeightPx = 2400, maxRenderableHeightPx = 16_384,
            ),
        )
    }

    @Test
    fun `chapterWebViewHeight never exceeds the GPU renderable maximum`() {
        // 3.5x-density phone: three viewports (7 500 px) would exceed a 4 096 px texture limit.
        assertEquals(
            4096,
            ContinuousPositionTracker.chapterWebViewHeight(
                contentHeightPx = 500_000, viewportHeightPx = 2500, maxRenderableHeightPx = 4096,
            ),
        )
    }

    @Test
    fun `chapterWebViewHeight keeps short chapters at their exact content height`() {
        assertEquals(
            1313,
            ContinuousPositionTracker.chapterWebViewHeight(
                contentHeightPx = 1313, viewportHeightPx = 2400, maxRenderableHeightPx = 16_384,
            ),
        )
    }

    @Test
    fun `chapterWebViewHeight is at least one viewport even when the GPU maximum is smaller`() {
        assertEquals(
            2400,
            ContinuousPositionTracker.chapterWebViewHeight(
                contentHeightPx = 50_000, viewportHeightPx = 2400, maxRenderableHeightPx = 2048,
            ),
        )
    }

    @Test
    fun `window offset centres the window on a mid-chapter landing`() {
        // ch01 slot at 38 444, content 148 529, window 7 200; the reader lands at 97 % (viewport
        // top 145 298 px into the chapter). The window parked at 0 renders nothing there.
        val offset = ContinuousPositionTracker.chapterWebViewWindowOffset(
            slotTop = 38_444, contentHeightPx = 148_529, webViewHeightPx = 7200,
            currentOffsetPx = 0, scrollY = 183_742, viewportHeightPx = 2400,
        )
        // band = [145 298, 147 698]; centred window would start at 145 298 − 2 400 = 142 898,
        // clamped to the last window that still ends inside the content: 148 529 − 7 200 = 141 329.
        assertEquals(141_329, offset)
    }

    @Test
    fun `window slides with the outer scroll frame by frame instead of stepping`() {
        // Regression for the 2026-09-25 jitter: a window that only moved once the band left it
        // stepped by ~600 px, and because the View translation lands a frame before Chromium's
        // internal scroll, every step showed the content displaced by that much for one frame.
        // Sliding keeps the displacement equal to one frame's scroll delta on every frame.
        val base = ContinuousPositionTracker.chapterWebViewWindowOffset(
            slotTop = 0, contentHeightPx = 100_000, webViewHeightPx = 7200,
            currentOffsetPx = 0, scrollY = 50_000, viewportHeightPx = 2400,
        )
        assertEquals(50_000 - 2400, base)
        val next = ContinuousPositionTracker.chapterWebViewWindowOffset(
            slotTop = 0, contentHeightPx = 100_000, webViewHeightPx = 7200,
            currentOffsetPx = base!!, scrollY = 50_028, viewportHeightPx = 2400,
        )
        assertEquals(base + 28, next)
    }

    @Test
    fun `window offset is null when the outer scroll did not move`() {
        assertNull(
            ContinuousPositionTracker.chapterWebViewWindowOffset(
                slotTop = 0, contentHeightPx = 100_000, webViewHeightPx = 7200,
                currentOffsetPx = 47_600, scrollY = 50_000, viewportHeightPx = 2400,
            ),
        )
    }

    @Test
    fun `window offset clamps to the start and end of the content`() {
        // Near the chapter start the window parks at 0 (no lag exactly where the previous chapter
        // is on screen next to it)…
        assertEquals(
            0,
            ContinuousPositionTracker.chapterWebViewWindowOffset(
                slotTop = 10_000, contentHeightPx = 100_000, webViewHeightPx = 7200,
                currentOffsetPx = 500, scrollY = 11_000, viewportHeightPx = 2400,
            ),
        )
        // …and near the chapter end it parks at content − window.
        assertEquals(
            5200,
            ContinuousPositionTracker.chapterWebViewWindowOffset(
                slotTop = 0, contentHeightPx = 10_000, webViewHeightPx = 4800,
                currentOffsetPx = 0, scrollY = 7_000, viewportHeightPx = 2400,
            ),
        )
    }

    @Test
    fun `a chapter below the viewport parks its window at its top`() {
        // Slot starts 30 000 px below the current viewport; a stale mid-chapter offset must reset
        // so the first screen of the chapter is rasterised before the reader scrolls into it.
        assertEquals(
            0,
            ContinuousPositionTracker.chapterWebViewWindowOffset(
                slotTop = 40_000, contentHeightPx = 60_000, webViewHeightPx = 4800,
                currentOffsetPx = 20_000, scrollY = 7_600, viewportHeightPx = 2400,
            ),
        )
        assertNull(
            ContinuousPositionTracker.chapterWebViewWindowOffset(
                slotTop = 40_000, contentHeightPx = 60_000, webViewHeightPx = 4800,
                currentOffsetPx = 0, scrollY = 7_600, viewportHeightPx = 2400,
            ),
        )
    }

    @Test
    fun `a chapter above the viewport parks its window at its bottom`() {
        assertEquals(
            55_200,
            ContinuousPositionTracker.chapterWebViewWindowOffset(
                slotTop = 0, contentHeightPx = 60_000, webViewHeightPx = 4800,
                currentOffsetPx = 0, scrollY = 70_000, viewportHeightPx = 2400,
            ),
        )
    }

    @Test
    fun `a chapter shorter than its window never needs an offset`() {
        assertNull(
            ContinuousPositionTracker.chapterWebViewWindowOffset(
                slotTop = 0, contentHeightPx = 1313, webViewHeightPx = 1313,
                currentOffsetPx = 0, scrollY = 500, viewportHeightPx = 2400,
            ),
        )
        // …and a stale offset on a recycled view is reset to 0.
        assertEquals(
            0,
            ContinuousPositionTracker.chapterWebViewWindowOffset(
                slotTop = 0, contentHeightPx = 1313, webViewHeightPx = 1313,
                currentOffsetPx = 900, scrollY = 500, viewportHeightPx = 2400,
            ),
        )
    }

    @Test
    fun `window offset with old WebView height keeps chapter end in view during GPU-max transition`() {
        // Regression for the ch1-end cutoff: when the GPU-renderable cap widens (default 4096 →
        // real 8400 on first hardware draw), applyChapterHeight updates layoutParams.height before
        // the layout pass runs. syncChapterWindows must use the WebView's *actual* measured height
        // (still 4096) — not layoutParams.height (already 8400) — so the window isn't translated
        // past the bottom of the old rendered area, leaving the user looking at a blank gap.
        //
        // Scenario: contentH=50000, viewport=2800, user at the last page (scrollY=47200).
        //   wvH=4096 (old actual) → offset=45904 → renders [45904,50000] → covers [47200,50000] ✓
        //   wvH=8400 (new layoutParams) → offset=41600 → renders [41600,45696] → blank from 45696 ✗
        //
        // The bug: the new-height offset (41600) combined with the old rendering height (4096) puts
        // the WebView's bottom at 45696, BELOW the viewport top at 47200 — zero viewport coverage.
        // The fix: syncChapterWindows uses wv.height (4096, the actual measured height) so the
        // offset stays at 45904, keeping the content visible until the layout pass finishes.
        val viewportH = 2800
        val contentH = 50_000
        val scrollY = contentH - viewportH // 47200 — end of chapter

        // With the actual (old) WebView height 4096 the offset parks at maxOffset=45904.
        // The rendering window [45904, 50000] fully covers the viewport [47200, 50000].
        val oldWvH = 4096
        val oldMaxOffset = contentH - oldWvH // 45904
        val offsetWithOldHeight = ContinuousPositionTracker.chapterWebViewWindowOffset(
            slotTop = 0, contentHeightPx = contentH, webViewHeightPx = oldWvH,
            currentOffsetPx = 0, scrollY = scrollY, viewportHeightPx = viewportH,
        )
        assertEquals(oldMaxOffset, offsetWithOldHeight)
        // window bottom = 45904 + 4096 = 50000 ≥ viewport bottom 50000 → content visible
        assertTrue(
            (offsetWithOldHeight!! + oldWvH) >= scrollY + viewportH,
            "window bottom ${offsetWithOldHeight + oldWvH} must reach viewport bottom ${scrollY + viewportH}",
        )

        // With the new (inflated) layoutParams.height 8400 the offset is 41600.
        // Combined with the old rendering height (4096), the WebView renders [41600, 45696].
        // 45696 < 47200 (viewport top) → the viewport is completely blank: this is the bug.
        val newWvH = 8400
        val newMaxOffset = contentH - newWvH // 41600
        val offsetWithNewHeight = ContinuousPositionTracker.chapterWebViewWindowOffset(
            slotTop = 0, contentHeightPx = contentH, webViewHeightPx = newWvH,
            currentOffsetPx = 0, scrollY = scrollY, viewportHeightPx = viewportH,
        )
        assertEquals(newMaxOffset, offsetWithNewHeight)
        // The rendering bottom when using the new offset but old (still-4096) rendering height:
        // 41600 + 4096 = 45696, which is below the viewport top (47200) — no coverage.
        assertTrue(
            (offsetWithNewHeight!! + oldWvH) < scrollY,
            "sanity: new-height offset ${offsetWithNewHeight} + old render height $oldWvH = " +
                "${offsetWithNewHeight + oldWvH} must be below viewport top $scrollY (blank viewport)",
        )
    }

    @Test
    fun `post-layout re-sync with cap height repairs gap left by placeholder-height offset`() {
        // Regression for the tall-screen ch1-end cutoff: applyChapterHeight fires before the layout
        // pass runs.  At that moment wv.height is still the slot placeholder (e.g. 2520 px, the
        // device's full screen height) even though layoutParams.height has just been set to the
        // renderable cap (e.g. 4096 px).  syncChapterWindows therefore calculates maxOffset as
        // contentH − placeholder instead of contentH − cap.
        //
        // Steps:
        //  1. syncChapterWindows fires immediately — wvH = placeholder (2520).
        //     offset = contentH − 2520 = 146009.  scrollTo(146009) is within the WebView's own
        //     max scroll while the view is still 2520 px, so no clamping yet.
        //  2. Layout runs — wv.height grows to the cap (4096 px).  Chromium re-clamps the
        //     internal scroll from 146009 → 144433 (= contentH − cap).
        //     translationY stays 146009; scrollY is now 144433.
        //     Gap = 4096 − 2520 = 1576 px; the last 1576 px of the chapter are invisible.
        //  3. applyChapterHeight calls port.postAfterLayout { syncChapterWindows() } (= doOnNextLayout
        //     on the outer ContinuousReaderView).  It fires after the layout traversal completes,
        //     sees wv.height = 4096, recalculates offset = 144433, and sets both translationY and
        //     scrollTo to 144433 → gap gone.  A bare port.post would fire BEFORE the layout pass
        //     (Handler queue runs ahead of the Choreographer VSYNC traversal), leaving wv.height at
        //     the placeholder and reproducing the bug — that was the #1134 mistake.
        //
        // This test verifies that the offset recalculated with the cap height (step 3) closes the
        // rendering gap and that the chapter end is reachable.
        val viewportH = 2320   // tall-screen device (portrait, after system bars)
        val placeholder = 2520 // displayMetrics.heightPixels on the repro device
        val cap = 4096         // chapterWebViewHeight with conservativeMax before GPU-max learning
        val contentH = 148_529 // AI Engineering ch01 measured height (px)
        val scrollY = contentH - viewportH  // 146209 — user at the very end of ch01

        // Step 1: offset calculated with wv.height = placeholder (wrong, but harmless at this
        // instant because the WebView is still 2520 px and can accommodate the scroll).
        val offsetWithPlaceholder = ContinuousPositionTracker.chapterWebViewWindowOffset(
            slotTop = 0, contentHeightPx = contentH, webViewHeightPx = placeholder,
            currentOffsetPx = 0, scrollY = scrollY, viewportHeightPx = viewportH,
        )!!
        assertEquals(contentH - placeholder, offsetWithPlaceholder)  // 146009

        // Step 2: after layout the view is cap (4096) px.  Chromium's clamp leaves
        // translationY=offsetWithPlaceholder but scrollY=contentH−cap.
        val clampedScrollY = contentH - cap  // 144433
        // The content visible at the slot's bottom (slot pos = contentH) is now:
        //   clampedScrollY + (contentH − offsetWithPlaceholder) = 144433 + 2520 = 146953
        // which is 1576 px short of contentH — the chapter end is cut off.
        val contentAtSlotBottom = clampedScrollY + (contentH - offsetWithPlaceholder)
        assertTrue(
            contentAtSlotBottom < contentH,
            "gap: content shown at slot bottom ($contentAtSlotBottom) must be < contentH ($contentH) — this is the bug",
        )
        assertEquals(cap - placeholder, contentH - contentAtSlotBottom)  // gap = 1576 px

        // Step 3: postAfterLayout (doOnNextLayout) re-sync uses wv.height = cap (4096).
        val offsetWithCap = ContinuousPositionTracker.chapterWebViewWindowOffset(
            slotTop = 0, contentHeightPx = contentH, webViewHeightPx = cap,
            currentOffsetPx = offsetWithPlaceholder, scrollY = scrollY, viewportHeightPx = viewportH,
        )!!
        assertEquals(contentH - cap, offsetWithCap)  // 144433
        // Window [144433, 148529] covers viewport [146209, 148529] — chapter end is visible.
        assertTrue(
            offsetWithCap + cap >= contentH,
            "post-layout window bottom ${offsetWithCap + cap} must reach chapter end $contentH",
        )
        // translationY = scrollY = offsetWithCap: no gap between translation and internal scroll.
        assertEquals(
            clampedScrollY, offsetWithCap,
            "offset after re-sync must equal Chromium's clamped scroll so translationY matches scrollY",
        )
    }

    // ---- internal scroll correction -----------------------------------------------------------

    @Test
    fun `internal scroll in sync needs no correction`() {
        assertEquals(
            ContinuousPositionTracker.InternalScrollCorrection.NONE,
            ContinuousPositionTracker.internalScrollCorrection(
                reportedPx = 47_600, wantedPx = 47_600, density = 2.625f, maxScrollPx = 141_329,
            ),
        )
    }

    @Test
    fun `internal scroll reported right after a content height change is not folded`() {
        // Field trace 2026-09-29: ch06 above the reader shrank by 8 584 px, the controller
        // compensated with scrollBy(-8584) and re-slid ch06's window; Chromium then reported an
        // offset 4 927 px above the wanted one — its own re-clamp against a renderer height still
        // catching up. Folding it undid most of the compensation and jumped the reader two
        // screens below the annotated figure it had just landed on.
        assertEquals(
            ContinuousPositionTracker.InternalScrollCorrection.NONE,
            ContinuousPositionTracker.internalScrollCorrection(
                reportedPx = 249_085, wantedPx = 244_158, density = 2.625f, maxScrollPx = 300_000,
                msSinceContentHeightChange = 40L,
            ),
        )
    }

    @Test
    fun `internal scroll long after the last height change is a real scroll and is folded`() {
        assertEquals(
            ContinuousPositionTracker.InternalScrollCorrection.FOLD_INTO_OUTER_SCROLL,
            ContinuousPositionTracker.internalScrollCorrection(
                reportedPx = 249_085, wantedPx = 244_158, density = 2.625f, maxScrollPx = 300_000,
                msSinceContentHeightChange = ContinuousPositionTracker.HEIGHT_CHANGE_SETTLE_MS + 1,
            ),
        )
    }

    @Test
    fun `sub-CSS-px rounding right after a height change is still adopted`() {
        assertEquals(
            ContinuousPositionTracker.InternalScrollCorrection.ADOPT,
            ContinuousPositionTracker.internalScrollCorrection(
                reportedPx = 244_156, wantedPx = 244_158, density = 2.625f, maxScrollPx = 300_000,
                msSinceContentHeightChange = 40L,
            ),
        )
    }

    @Test
    fun `sub-CSS-px rounding from Chromium is adopted not fought`() {
        // Chromium reports 47 598 for a wanted 47 600 (one CSS px at 2.625 dpr rounds to 3 px).
        // Re-asserting 47 600 every frame would ping-pong; the translation follows instead.
        assertEquals(
            ContinuousPositionTracker.InternalScrollCorrection.ADOPT,
            ContinuousPositionTracker.internalScrollCorrection(
                reportedPx = 47_598, wantedPx = 47_600, density = 2.625f, maxScrollPx = 141_329,
            ),
        )
        assertEquals(
            ContinuousPositionTracker.InternalScrollCorrection.ADOPT,
            ContinuousPositionTracker.internalScrollCorrection(
                reportedPx = 47_603, wantedPx = 47_600, density = 2.625f, maxScrollPx = 141_329,
            ),
        )
    }

    @Test
    fun `an unmanaged internal scroll is folded into the outer scroll`() {
        // A selection-handle drag past the edge scrolled the WebView 400 px on its own. Snapping
        // it back would fight Chromium every frame; the outer view scrolls by 400 px instead.
        assertEquals(
            ContinuousPositionTracker.InternalScrollCorrection.FOLD_INTO_OUTER_SCROLL,
            ContinuousPositionTracker.internalScrollCorrection(
                reportedPx = 48_000, wantedPx = 47_600, density = 2.625f, maxScrollPx = 141_329,
            ),
        )
    }

    @Test
    fun `a clamp caused by content too short for the managed offset is left alone`() {
        // Mid-reflow (font size change) the renderer can only scroll to 30 000; asserting 47 600
        // would be clamped again every frame. Leave it — the height re-measure re-syncs.
        assertEquals(
            ContinuousPositionTracker.InternalScrollCorrection.NONE,
            ContinuousPositionTracker.internalScrollCorrection(
                reportedPx = 30_000, wantedPx = 47_600, density = 2.625f, maxScrollPx = 30_000,
            ),
        )
    }

    @Test
    fun `JS ceil vs Chromium floor 1-px overshoot with large drift clamps to max without moving translationY`() {
        // Field repro 2026-10-05 on Samsung S23 (density=2.625) reading "AI Engineering" ch01:
        // JS Math.ceil gave contentH=146819, so maxOffset=139259. Chromium's own layout gave
        // scrollRange=146818, so maxSc=139258. The 1-px gap made wanted(139259) > maxSc(139258).
        // Chromium drifted to 136739 (2519 px below maxSc). Previous fix returned ADOPT, which
        // moved translationY to 136739 — the WebView's bottom (136739+7560=144299) then fell at
        // exactly the top of the last viewport, so the entire last screen of ch01 was blank.
        // Correct fix: CLAMP_TO_MAX — the controller calls scrollTo(maxSc) without touching
        // translationY; the resulting onScrollChanged(maxSc) hits the sub-px ADOPT path.
        assertEquals(
            ContinuousPositionTracker.InternalScrollCorrection.CLAMP_TO_MAX,
            ContinuousPositionTracker.internalScrollCorrection(
                reportedPx = 136_739, wantedPx = 139_259, density = 2.625f, maxScrollPx = 139_258,
                msSinceContentHeightChange = ContinuousPositionTracker.HEIGHT_CHANGE_SETTLE_MS + 1,
            ),
        )
    }

    @Test
    fun `JS ceil vs Chromium floor 1-px overshoot during height-change settle is still left alone`() {
        // Same 1-px gap, but content height just changed. Fold-guard still applies.
        assertEquals(
            ContinuousPositionTracker.InternalScrollCorrection.NONE,
            ContinuousPositionTracker.internalScrollCorrection(
                reportedPx = 136_739, wantedPx = 139_259, density = 2.625f, maxScrollPx = 139_258,
                msSinceContentHeightChange = ContinuousPositionTracker.HEIGHT_CHANGE_SETTLE_MS - 1,
            ),
        )
    }

    @Test
    fun `JS ceil vs Chromium floor 1-px overshoot at maxSc is adopted via tolerance path`() {
        // Chromium already at maxSc=139258, wanted=139259 — the 1-px gap is within rounding
        // tolerance (ceil(2.625)=3), so the early ADOPT path fires. ADOPT resets wv.windowOffsetPx
        // so syncChapterWindows re-issues scrollTo on the next frame, then stabilises.
        assertEquals(
            ContinuousPositionTracker.InternalScrollCorrection.ADOPT,
            ContinuousPositionTracker.internalScrollCorrection(
                reportedPx = 139_258, wantedPx = 139_259, density = 2.625f, maxScrollPx = 139_258,
                msSinceContentHeightChange = ContinuousPositionTracker.HEIGHT_CHANGE_SETTLE_MS + 1,
            ),
        )
    }

    @Test
    fun `large overshoot beyond tolerance is genuine reflow lag and left alone`() {
        // wantedPx exceeds maxScrollPx by 10 (>> tolerance=3): Chromium is still reflowing.
        // Leave it alone; the next height measurement re-syncs.
        // Chromium (reportedPx=47_590) is near its max but hasn't reached it — a realistic
        // mid-reflow value where the layout hasn't settled yet.
        assertEquals(
            ContinuousPositionTracker.InternalScrollCorrection.NONE,
            ContinuousPositionTracker.internalScrollCorrection(
                reportedPx = 47_590, wantedPx = 47_610, density = 2.625f, maxScrollPx = 47_600,
                msSinceContentHeightChange = ContinuousPositionTracker.HEIGHT_CHANGE_SETTLE_MS + 1,
            ),
        )
    }

    // ── adjustProgressionAtForwardBoundary ─────────────────────────────────────────────────────

    @Test
    fun `adjustProgressionAtForwardBoundary — short final chapter at maxScrollY overrides to 1f`() {
        // Regression: a short final chapter (height < viewportHeight/2) makes the viewport
        // midpoint fall below the chapter's top at maxScrollY, yielding rawProgression = 0.0 and
        // totalProgression well below the finished threshold — ABS showed 99% instead of 100%.
        assertEquals(
            1f,
            ContinuousPositionTracker.adjustProgressionAtForwardBoundary(
                rawProgression = 0f,
                isLastChapter = true,
                scrollY = 5_000,
                maxScrollY = 5_000,
            ),
        )
    }

    @Test
    fun `adjustProgressionAtForwardBoundary — not at maxScrollY leaves progression unchanged`() {
        val result = ContinuousPositionTracker.adjustProgressionAtForwardBoundary(
            rawProgression = 0.3f,
            isLastChapter = true,
            scrollY = 4_000,
            maxScrollY = 5_000,
        )
        assertEquals(0.3f, result)
    }

    @Test
    fun `adjustProgressionAtForwardBoundary — not last chapter at maxScrollY leaves progression unchanged`() {
        val result = ContinuousPositionTracker.adjustProgressionAtForwardBoundary(
            rawProgression = 0.3f,
            isLastChapter = false,
            scrollY = 5_000,
            maxScrollY = 5_000,
        )
        assertEquals(0.3f, result)
    }

    @Test
    fun `adjustProgressionAtForwardBoundary — already 1f is left unchanged`() {
        val result = ContinuousPositionTracker.adjustProgressionAtForwardBoundary(
            rawProgression = 1f,
            isLastChapter = true,
            scrollY = 5_000,
            maxScrollY = 5_000,
        )
        assertEquals(1f, result)
    }

    @Test
    fun `adjustProgressionAtForwardBoundary — maxScrollY zero leaves progression unchanged`() {
        // When the entire book fits in the viewport (maxScrollY=0), scrollY=0 >= maxScrollY=0
        // would trivially fire for every scroll event on the last chapter. Guard against it to
        // avoid prematurely marking a degenerate short book as finished.
        val result = ContinuousPositionTracker.adjustProgressionAtForwardBoundary(
            rawProgression = 0.3f,
            isLastChapter = true,
            scrollY = 0,
            maxScrollY = 0,
        )
        assertEquals(0.3f, result)
    }
}
