package com.riffle.feature.reader

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Shared coverage for [ContinuousWindowPolicy] on both the JVM (`jvmTest`) and the iOS code path
 * (`iosSimulatorArm64Test`). The shift-decision cases were lifted verbatim from the former
 * Android-only `ChapterWindowManagerTest` when the engine moved to `commonMain` (#1508); the
 * radius-window and composed-surface cases are new. Message strings use kotlin.test's message-LAST
 * convention.
 */
class ContinuousWindowPolicyTest {

    private fun slot(href: String, top: Int, height: Int) =
        ContinuousPositionTracker.ChapterSlot(href, top, height)

    private fun uniformWindow(count: Int, chapterHeight: Int = 3000): List<ContinuousPositionTracker.ChapterSlot> {
        var top = 0
        return List(count) { i ->
            slot("ch$i", top, chapterHeight).also { top += chapterHeight }
        }
    }

    // ── basic decisions ──────────────────────────────────────────────────────

    @Test
    fun `holds when viewport midpoint is within the behind budget`() {
        val mgr = ContinuousWindowPolicy(chaptersBehind = 3)
        val decision = mgr.decide(
            scrollY = 4_500,
            viewportChapterIndex = 1,
            window = uniformWindow(7),
            topIndex = 0,
            totalChapters = 20,
        )
        assertEquals(ContinuousWindowPolicy.Decision.Hold, decision)
    }

    @Test
    fun `shifts forward when viewport chapter gap exceeds budget`() {
        val mgr = ContinuousWindowPolicy(chaptersBehind = 3)
        val decision = mgr.decide(
            scrollY = 13_500,
            viewportChapterIndex = 4,
            window = uniformWindow(7),
            topIndex = 0,
            totalChapters = 20,
        )
        assertEquals(ContinuousWindowPolicy.Decision.ShiftForward, decision)
    }

    @Test
    fun `shifts backward when scrollY is in the first half of the first chapter`() {
        val mgr = ContinuousWindowPolicy(chaptersBehind = 3)
        val decision = mgr.decide(
            scrollY = 400,
            viewportChapterIndex = 3,
            window = uniformWindow(7),
            topIndex = 3,
            totalChapters = 20,
            backwardNavigationIntent = true,
        )
        assertEquals(ContinuousWindowPolicy.Decision.ShiftBackward, decision)
    }

    @Test
    fun `does not shift backward when entire window fits in viewport`() {
        // Regression: book opens at fm02 (topIndex=1). All three chapters are tiny and fit in one
        // viewport. ShiftBackward would wall off; suppressing it lets AppendOnly grow the window.
        val mgr = ContinuousWindowPolicy(chaptersBehind = 1)
        val window = listOf(
            slot("fm01", top = 0, height = 220),
            slot("fm02", top = 220, height = 140),
            slot("title", top = 360, height = 90),
        )
        val d = mgr.decide(
            scrollY = 0,
            viewportChapterIndex = 3,
            window = window,
            topIndex = 1,
            totalChapters = 37,
            viewportHeight = 2_400,
            appendOnlyMaxWindow = 8,
        )
        assertEquals(
            ContinuousWindowPolicy.Decision.AppendOnly, d,
            "ShiftBackward and ShiftForward must not fire when window fits in viewport — AppendOnly grows it",
        )
    }

    // Renamed from `does not shift backward when at the very first chapter (topIndex=0)` on the move
    // to commonTest: Kotlin/Native rejects parentheses in backtick test names. Same assertion.
    @Test
    fun `does not shift backward when at the very first chapter topIndex zero`() {
        val mgr = ContinuousWindowPolicy(chaptersBehind = 3)
        val decision = mgr.decide(
            scrollY = 0,
            viewportChapterIndex = 0,
            window = uniformWindow(5),
            topIndex = 0,
            totalChapters = 10,
        )
        assertEquals(ContinuousWindowPolicy.Decision.Hold, decision)
    }

    @Test
    fun `does not shift forward when no more chapters exist beyond the window`() {
        val mgr = ContinuousWindowPolicy(chaptersBehind = 3)
        val decision = mgr.decide(
            scrollY = 13_500,
            viewportChapterIndex = 9,
            window = uniformWindow(5),
            topIndex = 5,
            totalChapters = 10,
        )
        assertEquals(ContinuousWindowPolicy.Decision.Hold, decision)
    }

    @Test
    fun `holds for empty window`() {
        val mgr = ContinuousWindowPolicy(chaptersBehind = 3)
        assertEquals(ContinuousWindowPolicy.Decision.Hold, mgr.decide(0, 0, emptyList(), 0, 10))
    }

    // ── direction gate on ShiftBackward (regression for short part-title boundaries) ───────────

    @Test
    fun `forward intent suppresses ShiftBackward after compensation at short part title`() {
        val mgr = ContinuousWindowPolicy(chaptersBehind = 1)
        val window = listOf(
            slot("pt02", top = 0, height = 350),
            slot("ch07", top = 350, height = 8_000),
            slot("ch08", top = 8_350, height = 8_000),
        )
        val d = mgr.decide(
            scrollY = 88,
            viewportChapterIndex = 18,
            window = window,
            topIndex = 17,
            totalChapters = 30,
            viewportHeight = 2_400,
            backwardNavigationIntent = false,
        )
        assertEquals(
            ContinuousWindowPolicy.Decision.Hold, d,
            "forward intent must absorb the compensating low scrollY",
        )
    }

    @Test
    fun `backward intent prepends through short part title even while viewport mid remains in ch07`() {
        val mgr = ContinuousWindowPolicy(chaptersBehind = 1)
        val window = listOf(
            slot("pt02", top = 0, height = 350),
            slot("ch07", top = 350, height = 8_000),
            slot("ch08", top = 8_350, height = 8_000),
        )
        val d = mgr.decide(
            scrollY = 0,
            viewportChapterIndex = 18,
            window = window,
            topIndex = 17,
            totalChapters = 30,
            viewportHeight = 2_400,
            backwardNavigationIntent = true,
        )
        assertEquals(
            ContinuousWindowPolicy.Decision.ShiftBackward, d,
            "a backward gesture at the top clamp must load ch06 even though midpoint stays in ch07",
        )
    }

    // Renamed on the move to commonTest to drop parentheses Kotlin/Native rejects in backtick names.
    @Test
    fun `ShiftBackward fires normally when viewport mid is IN the top buffer chapter`() {
        val mgr = ContinuousWindowPolicy(chaptersBehind = 1)
        val window = listOf(
            slot("pt02", top = 0, height = 350),
            slot("ch07", top = 350, height = 8_000),
            slot("ch08", top = 8_350, height = 8_000),
        )
        val d = mgr.decide(
            scrollY = 80,
            viewportChapterIndex = 17,
            window = window,
            topIndex = 17,
            totalChapters = 30,
            viewportHeight = 2_400,
            backwardNavigationIntent = true,
        )
        assertEquals(
            ContinuousWindowPolicy.Decision.ShiftBackward, d,
            "viewport mid in top chapter → 0 behind chapters < chaptersBehind(1) → ShiftBackward fires",
        )
    }

    // ── oscillation guard (regression for PRs #239 and #241) ────────────────

    @Test
    fun `forward shift does not immediately trigger backward on a short first chapter`() {
        val mgr = ContinuousWindowPolicy(chaptersBehind = 3)
        val shortFirstChapter = 200
        val window = listOf(
            slot("ch4", 0, shortFirstChapter),
            slot("ch5", 200, 3_000),
            slot("ch6", 3_200, 3_000),
            slot("ch7", 6_200, 3_000),
            slot("ch8", 9_200, 3_000),
            slot("ch9", 12_200, 3_000),
            slot("ch10", 15_200, 3_000),
        )

        val d1 = mgr.decide(
            scrollY = 500,
            viewportChapterIndex = 4,
            window = window,
            topIndex = 0,
            totalChapters = 20,
        )
        assertEquals(ContinuousWindowPolicy.Decision.ShiftForward, d1, "should shift forward")

        val d2 = mgr.decide(
            scrollY = 50,
            viewportChapterIndex = 4,
            window = window,
            topIndex = 1,
            totalChapters = 20,
            backwardNavigationIntent = true,
        )
        assertEquals(ContinuousWindowPolicy.Decision.Hold, d2, "guard must suppress backward after forward")
    }

    // Renamed on the move to commonTest to drop the comma Kotlin/Native rejects in backtick names.
    @Test
    fun `guard clears after one cycle allowing genuine backward scroll`() {
        val mgr = ContinuousWindowPolicy(chaptersBehind = 3)
        val window = uniformWindow(7)

        mgr.decide(scrollY = 13_500, viewportChapterIndex = 4, window = window, topIndex = 0, totalChapters = 20)
        mgr.decide(scrollY = 50, viewportChapterIndex = 1, window = window, topIndex = 1, totalChapters = 20)

        val d3 = mgr.decide(
            scrollY = 200,
            viewportChapterIndex = 1,
            window = window,
            topIndex = 1,
            totalChapters = 20,
            backwardNavigationIntent = true,
        )
        assertEquals(
            ContinuousWindowPolicy.Decision.ShiftBackward, d3,
            "backward should fire once guard has cleared",
        )
    }

    // ── elided-view backward↔forward oscillation (chaptersBehind ≥ 2 required) ─────

    @Test
    fun `chaptersBehind 1 — backward shift into a short-middle-chapter window no longer oscillates`() {
        val mgr = ContinuousWindowPolicy(chaptersBehind = 1)
        val postBackwardWindow = listOf(
            slot("ch6", top = 0, height = 2_337),
            slot("ch7", top = 2_337, height = 499),
            slot("ch8", top = 2_836, height = 2_809),
        )
        val d = mgr.decide(
            scrollY = 2_448,
            viewportChapterIndex = 8,
            window = postBackwardWindow,
            topIndex = 6,
            totalChapters = 11,
            viewportHeight = 2_400,
        )
        assertEquals(
            ContinuousWindowPolicy.Decision.Hold, d,
            "eviction right after a backward prepend must hold — this was the blank-screen ping-pong",
        )
    }

    @Test
    fun `backward intent prevents forward eviction after prepending across short part title`() {
        val mgr = ContinuousWindowPolicy(chaptersBehind = 1)
        val postBackwardWindow = listOf(
            slot("ch06", top = 0, height = 2_337),
            slot("pt02", top = 2_337, height = 499),
            slot("ch07", top = 2_836, height = 2_809),
        )
        val d = mgr.decide(
            scrollY = 2_448,
            viewportChapterIndex = 18,
            window = postBackwardWindow,
            topIndex = 16,
            totalChapters = 30,
            viewportHeight = 2_400,
            backwardNavigationIntent = true,
        )
        assertEquals(
            ContinuousWindowPolicy.Decision.Hold, d,
            "the prepended ch06 must remain loaded while the user is navigating backward",
        )
    }

    @Test
    fun `forward shift never strands the viewport at the top clamp after a backward prepend`() {
        val mgr = ContinuousWindowPolicy(chaptersBehind = 1)
        val postBackwardWindow = listOf(
            slot("ch06", top = 0, height = 34_372),
            slot("pt02", top = 34_372, height = 352),
            slot("ch07", top = 34_724, height = 34_372),
            slot("ch08", top = 69_096, height = 34_372),
        )
        val d = mgr.decide(
            scrollY = 34_372,
            viewportChapterIndex = 3,
            window = postBackwardWindow,
            topIndex = 1,
            totalChapters = 10,
            viewportHeight = 2_274,
            backwardNavigationIntent = false,
        )
        assertEquals(
            ContinuousWindowPolicy.Decision.Hold, d,
            "evicting ch06 here would clamp scrollY back to 0 and restart the oscillation",
        )
    }

    @Test
    fun `backward shift holds while the previous prepend is still an unmeasured placeholder`() {
        val mgr = ContinuousWindowPolicy(chaptersBehind = 1)
        val window = listOf(
            slot("ch10-placeholder", top = 0, height = 2_400),
            slot("pt03", top = 2_400, height = 352),
            slot("ch11", top = 2_752, height = 34_372),
            slot("ch12", top = 37_124, height = 34_372),
        )
        val held = mgr.decide(
            scrollY = 900,
            viewportChapterIndex = 7,
            window = window,
            topIndex = 7,
            totalChapters = 12,
            viewportHeight = 2_274,
            backwardNavigationIntent = true,
            topChapterStillPlaceholder = true,
        )
        assertEquals(
            ContinuousWindowPolicy.Decision.Hold, held,
            "a second prepend must wait for the pending one to measure",
        )
        val afterMeasure = mgr.decide(
            scrollY = 900,
            viewportChapterIndex = 7,
            window = window,
            topIndex = 7,
            totalChapters = 12,
            viewportHeight = 2_274,
            backwardNavigationIntent = true,
            topChapterStillPlaceholder = false,
        )
        assertEquals(
            ContinuousWindowPolicy.Decision.ShiftBackward, afterMeasure,
            "once the pending prepend measures the next backward shift may fire",
        )
    }

    @Test
    fun `backward shift holds during the layout-pending window after measurement completes`() {
        val mgr = ContinuousWindowPolicy(chaptersBehind = 1)
        val window = listOf(
            slot("ch06", top = 0, height = 42_704),
            slot("ch07", top = 42_704, height = 34_372),
            slot("ch08", top = 77_076, height = 34_372),
        )
        val held = mgr.decide(
            scrollY = 900,
            viewportChapterIndex = 1,
            window = window,
            topIndex = 5,
            totalChapters = 12,
            viewportHeight = 2_337,
            backwardNavigationIntent = true,
            topChapterStillPlaceholder = true,
        )
        assertEquals(
            ContinuousWindowPolicy.Decision.Hold, held,
            "must hold while the layout pass for the measured prepend is still pending",
        )
        val afterLayout = mgr.decide(
            scrollY = 900,
            viewportChapterIndex = 1,
            window = window,
            topIndex = 5,
            totalChapters = 12,
            viewportHeight = 2_337,
            backwardNavigationIntent = true,
            topChapterStillPlaceholder = false,
        )
        assertEquals(
            ContinuousWindowPolicy.Decision.ShiftBackward, afterLayout,
            "once the layout pass completes the next backward shift may fire",
        )
    }

    @Test
    fun `forward shift still fires once the reader has scrolled clear of the top chapter`() {
        val mgr = ContinuousWindowPolicy(chaptersBehind = 1)
        val window = listOf(
            slot("ch06", top = 0, height = 34_372),
            slot("pt02", top = 34_372, height = 352),
            slot("ch07", top = 34_724, height = 34_372),
            slot("ch08", top = 69_096, height = 34_372),
        )
        val d = mgr.decide(
            scrollY = 34_372 + 1_200,
            viewportChapterIndex = 3,
            window = window,
            topIndex = 1,
            totalChapters = 10,
            viewportHeight = 2_274,
        )
        assertEquals(ContinuousWindowPolicy.Decision.ShiftForward, d)
    }

    @Test
    fun `chaptersBehind 3 — backward shift into a short-middle-chapter window sticks`() {
        val mgr = ContinuousWindowPolicy(chaptersBehind = 3)
        val postBackwardWindow = listOf(
            slot("ch6", top = 0, height = 2_337),
            slot("ch7", top = 2_337, height = 499),
            slot("ch8", top = 2_836, height = 2_809),
        )
        val d = mgr.decide(
            scrollY = 2_448,
            viewportChapterIndex = 8,
            window = postBackwardWindow,
            topIndex = 6,
            totalChapters = 11,
            viewportHeight = 2_400,
        )
        assertEquals(
            ContinuousWindowPolicy.Decision.Hold, d,
            "chaptersBehind=3: gap 2 > 3 is false → backward shift sticks, user can scroll back",
        )
    }

    @Test
    fun `chaptersBehind is mutable so the elided reader can raise it before openWindowAt`() {
        val mgr = ContinuousWindowPolicy(chaptersBehind = 1)
        mgr.chaptersBehind = 3
        val d = mgr.decide(
            scrollY = 0,
            viewportChapterIndex = 3,
            window = uniformWindow(5),
            topIndex = 0,
            totalChapters = 20,
            viewportHeight = 2_400,
        )
        assertEquals(
            ContinuousWindowPolicy.Decision.Hold, d,
            "raised chaptersBehind must gate the forward trigger",
        )
    }

    @Test
    fun `reset clears the guard immediately`() {
        val mgr = ContinuousWindowPolicy(chaptersBehind = 3)
        val window = uniformWindow(7)

        mgr.decide(scrollY = 13_500, viewportChapterIndex = 4, window = window, topIndex = 0, totalChapters = 20)
        mgr.reset()

        val d = mgr.decide(
            scrollY = 200,
            viewportChapterIndex = 1,
            window = window,
            topIndex = 1,
            totalChapters = 20,
            backwardNavigationIntent = true,
        )
        assertEquals(ContinuousWindowPolicy.Decision.ShiftBackward, d, "reset must clear guard")
    }

    // ── forward-only boundary ────────────────────────────────────────────────

    @Test
    fun `forward fires when gap is exactly budget+1`() {
        val mgr = ContinuousWindowPolicy(chaptersBehind = 3)
        val d = mgr.decide(
            scrollY = 10_500,
            viewportChapterIndex = 4,
            window = uniformWindow(7),
            topIndex = 0,
            totalChapters = 20,
        )
        assertEquals(ContinuousWindowPolicy.Decision.ShiftForward, d)
    }

    @Test
    fun `forward does not fire when gap equals budget exactly`() {
        val mgr = ContinuousWindowPolicy(chaptersBehind = 3)
        val d = mgr.decide(
            scrollY = 10_500,
            viewportChapterIndex = 3,
            window = uniformWindow(7),
            topIndex = 0,
            totalChapters = 20,
        )
        assertEquals(ContinuousWindowPolicy.Decision.Hold, d)
    }

    // ── bottom-of-window trigger (short trailing chapter wall-off) ───────────

    @Test
    fun `short trailing chapter at bottom of window fires ShiftForward via viewport-height overload`() {
        val mgr = ContinuousWindowPolicy(chaptersBehind = 1)
        val window = listOf(
            slot("ch5", top = 0, height = 3_250),
            slot("ch6", top = 3_250, height = 1_263),
            slot("ch7", top = 4_513, height = 499),
        )
        val d = mgr.decide(
            scrollY = 2_612,
            viewportChapterIndex = 6,
            window = window,
            topIndex = 5,
            totalChapters = 11,
            viewportHeight = 2_400,
        )
        assertEquals(
            ContinuousWindowPolicy.Decision.ShiftForward, d,
            "bottom-of-window trigger must unwedge the wall-off",
        )
    }

    @Test
    fun `bottom-of-window trigger does not fire when loaded window fits inside the viewport`() {
        val mgr = ContinuousWindowPolicy(chaptersBehind = 1)
        val window = listOf(
            slot("ch0", top = 0, height = 500),
            slot("ch1", top = 500, height = 500),
            slot("ch2", top = 1_000, height = 500),
        )
        val d = mgr.decide(
            scrollY = 0,
            viewportChapterIndex = 0,
            window = window,
            topIndex = 0,
            totalChapters = 11,
            viewportHeight = 2_400,
        )
        assertEquals(
            ContinuousWindowPolicy.Decision.Hold, d,
            "loaded window fits in viewport — must not auto-cascade forward",
        )
    }

    // ── AppendOnly (fits-in-viewport wall-off unstick) ───────────────────────

    @Test
    fun `fires AppendOnly when loaded window fits in viewport and more chapters exist`() {
        val mgr = ContinuousWindowPolicy(chaptersBehind = 1)
        val window = listOf(
            slot("cover", top = 0, height = 180),
            slot("fm01", top = 180, height = 220),
            slot("fm02", top = 400, height = 140),
        )
        val d = mgr.decide(
            scrollY = 0,
            viewportChapterIndex = 0,
            window = window,
            topIndex = 0,
            totalChapters = 37,
            viewportHeight = 2_400,
            appendOnlyMaxWindow = 8,
        )
        assertEquals(
            ContinuousWindowPolicy.Decision.AppendOnly, d,
            "fits-in-viewport wall-off must fire AppendOnly to load the next chapter",
        )
    }

    @Test
    fun `AppendOnly continues past appendOnlyMaxWindow when window still fits in viewport`() {
        val mgr = ContinuousWindowPolicy(chaptersBehind = 1)
        val window = (0 until 8).map { i ->
            slot("ch$i", top = i * 100, height = 100)
        }
        val d = mgr.decide(
            scrollY = 0,
            viewportChapterIndex = 1,
            window = window,
            topIndex = 0,
            totalChapters = 50,
            viewportHeight = 2_400,
            appendOnlyMaxWindow = 8,
        )
        assertEquals(
            ContinuousWindowPolicy.Decision.AppendOnly, d,
            "fitsInViewport bypasses the cap — AppendOnly must fire to avoid the deadlock",
        )
    }

    @Test
    fun `AppendOnly cap still applies on atBottomOfLoadedWindow path`() {
        val mgr = ContinuousWindowPolicy(chaptersBehind = 1)
        val window = (0 until 8).map { i ->
            slot("ch$i", top = i * 400, height = 400)
        }
        val d = mgr.decide(
            scrollY = 800,
            viewportChapterIndex = 3,
            window = window,
            topIndex = 0,
            totalChapters = 50,
            viewportHeight = 2_400,
            appendOnlyMaxWindow = 8,
        )
        assertEquals(
            ContinuousWindowPolicy.Decision.ShiftForward, d,
            "cap applies on atBottomOfLoadedWindow path — ShiftForward takes over",
        )
    }

    @Test
    fun `AppendOnly does not fire when no more chapters exist ahead`() {
        val mgr = ContinuousWindowPolicy(chaptersBehind = 1)
        val window = listOf(
            slot("ch0", top = 0, height = 500),
            slot("ch1", top = 500, height = 500),
            slot("ch2", top = 1_000, height = 500),
        )
        val d = mgr.decide(
            scrollY = 0,
            viewportChapterIndex = 1,
            window = window,
            topIndex = 0,
            totalChapters = 3,
            viewportHeight = 2_400,
            appendOnlyMaxWindow = 8,
        )
        assertEquals(ContinuousWindowPolicy.Decision.Hold, d)
    }

    @Test
    fun `AppendOnly does not fire once loaded window exceeds viewport`() {
        val mgr = ContinuousWindowPolicy(chaptersBehind = 1)
        val window = listOf(
            slot("ch0", top = 0, height = 500),
            slot("ch1", top = 500, height = 500),
            slot("ch2", top = 1_000, height = 500),
            slot("ch3", top = 1_500, height = 2_000),
        )
        val d = mgr.decide(
            scrollY = 0,
            viewportChapterIndex = 1,
            window = window,
            topIndex = 0,
            totalChapters = 11,
            viewportHeight = 2_400,
            appendOnlyMaxWindow = 8,
        )
        assertEquals(ContinuousWindowPolicy.Decision.Hold, d)
    }

    @Test
    fun `fires AppendOnly again after appended chapter measures short`() {
        val mgr = ContinuousWindowPolicy(chaptersBehind = 1)
        val window = listOf(
            slot("cover", top = 0, height = 120),
            slot("fm01", top = 120, height = 180),
            slot("fm02", top = 300, height = 130),
            slot("title", top = 430, height = 80),
            slot("copyright", top = 510, height = 120),
        )
        val d = mgr.decide(
            scrollY = 0,
            viewportChapterIndex = 0,
            window = window,
            topIndex = 0,
            totalChapters = 37,
            viewportHeight = 2_400,
            appendOnlyMaxWindow = 8,
        )
        assertEquals(
            ContinuousWindowPolicy.Decision.AppendOnly, d,
            "AppendOnly must continue chaining when appended chapter also measures short",
        )
    }

    @Test
    fun `AppendOnly wins over ShiftForward when window fits in viewport`() {
        val mgr = ContinuousWindowPolicy(chaptersBehind = 1)
        val window = listOf(
            slot("ch0", top = 0, height = 300),
            slot("ch1", top = 300, height = 300),
            slot("ch2", top = 600, height = 300),
        )
        val d = mgr.decide(
            scrollY = 0,
            viewportChapterIndex = 2,
            window = window,
            topIndex = 0,
            totalChapters = 11,
            viewportHeight = 2_400,
            appendOnlyMaxWindow = 8,
        )
        assertEquals(
            ContinuousWindowPolicy.Decision.AppendOnly, d,
            "AppendOnly must fire instead of ShiftForward when window fits in viewport",
        )
    }

    @Test
    fun `does not shift forward past opened position when initial window fits in viewport`() {
        val mgr = ContinuousWindowPolicy(chaptersBehind = 1)
        val window = listOf(
            slot("fm02", top = 0, height = 210),
            slot("title", top = 210, height = 90),
            slot("copyright", top = 300, height = 160),
        )
        val d = mgr.decide(
            scrollY = 210,
            viewportChapterIndex = 4,
            window = window,
            topIndex = 2,
            totalChapters = 24,
            viewportHeight = 2_400,
            appendOnlyMaxWindow = 8,
        )
        assertEquals(
            ContinuousWindowPolicy.Decision.AppendOnly, d,
            "ShiftForward must not fire when window fits in viewport — would cascade past title page",
        )
    }

    @Test
    fun `bottom-of-window trigger holds when no more chapters exist ahead`() {
        val mgr = ContinuousWindowPolicy(chaptersBehind = 1)
        val window = listOf(
            slot("ch8", top = 0, height = 3_250),
            slot("ch9", top = 3_250, height = 1_263),
            slot("ch10", top = 4_513, height = 499),
        )
        val d = mgr.decide(
            scrollY = 2_612,
            viewportChapterIndex = 9,
            window = window,
            topIndex = 8,
            totalChapters = 11,
            viewportHeight = 2_400,
        )
        assertEquals(ContinuousWindowPolicy.Decision.Hold, d)
    }

    @Test
    fun `bottom-of-window trigger inactive when not at maxScroll — midpoint trigger governs`() {
        val mgr = ContinuousWindowPolicy(chaptersBehind = 1)
        val window = listOf(
            slot("ch5", top = 0, height = 3_250),
            slot("ch6", top = 3_250, height = 1_263),
            slot("ch7", top = 4_513, height = 499),
        )
        val d = mgr.decide(
            scrollY = 1_700,
            viewportChapterIndex = 5,
            window = window,
            topIndex = 5,
            totalChapters = 11,
            viewportHeight = 2_400,
        )
        assertEquals(ContinuousWindowPolicy.Decision.Hold, d)
    }

    // ── smooth-tail far-jump blank-screen regression ─────────────────────────

    @Test
    fun `shift forward fires when smooth-tail endpoint puts viewport midpoint past the chapter boundary`() {
        val mgr = ContinuousWindowPolicy(chaptersBehind = 1)
        val viewport = 2400
        val ch20Height = 5000
        val ch21Height = 8000
        val ch22Height = 5000
        val window = listOf(
            slot("ch20", 0, ch20Height),
            slot("ch21", ch20Height, ch21Height),
            slot("ch22", ch20Height + ch21Height, ch22Height),
        )
        val annotationOffsetInCh21 = (ch21Height * 0.9).toInt()
        val scrollY = ch20Height + annotationOffsetInCh21
        val decision = mgr.decide(
            scrollY = scrollY,
            viewportChapterIndex = 21,
            window = window,
            topIndex = 19,
            totalChapters = 25,
            viewportHeight = viewport,
        )
        assertEquals(ContinuousWindowPolicy.Decision.ShiftForward, decision)
    }

    @Test
    fun `holds when annotation at 80 pct of chapter keeps midpoint inside same chapter`() {
        val mgr = ContinuousWindowPolicy(chaptersBehind = 1)
        val viewport = 2400
        val ch20Height = 5000
        val ch21Height = 8000
        val ch22Height = 5000
        val window = listOf(
            slot("ch20", 0, ch20Height),
            slot("ch21", ch20Height, ch21Height),
            slot("ch22", ch20Height + ch21Height, ch22Height),
        )
        val annotationOffsetInCh21 = (ch21Height * 0.8).toInt()
        val scrollY = ch20Height + annotationOffsetInCh21
        val decision = mgr.decide(
            scrollY = scrollY,
            viewportChapterIndex = 20,
            window = window,
            topIndex = 19,
            totalChapters = 25,
            viewportHeight = viewport,
        )
        assertEquals(ContinuousWindowPolicy.Decision.Hold, decision)
    }

    // ── unknown viewport chapter (-1 from indexOfFirst) ──────────────────────

    // Renamed from `unknown viewport chapter index (-1) does not trigger forward shift` on the move
    // to commonTest: Kotlin/Native rejects parentheses in backtick test names. Same assertion.
    @Test
    fun `unknown viewport chapter index minus one does not trigger forward shift`() {
        val mgr = ContinuousWindowPolicy(chaptersBehind = 3)
        val d = mgr.decide(
            scrollY = 0,
            viewportChapterIndex = -1,
            window = uniformWindow(7),
            topIndex = 0,
            totalChapters = 20,
        )
        assertEquals(ContinuousWindowPolicy.Decision.Hold, d)
    }

    @Test
    fun `AppendOnly fires instead of ShiftForward when at bottom of initial window and window can still grow`() {
        val mgr = ContinuousWindowPolicy(chaptersBehind = 1)
        val window = listOf(
            slot("fm02", top = 0, height = 500),
            slot("title", top = 500, height = 1_840),
            slot("copyright", top = 2_340, height = 300),
        )
        val d = mgr.decide(
            scrollY = 500,
            viewportChapterIndex = 3,
            window = window,
            topIndex = 2,
            totalChapters = 24,
            viewportHeight = 2_340,
            appendOnlyMaxWindow = 8,
        )
        assertEquals(
            ContinuousWindowPolicy.Decision.AppendOnly, d,
            "AppendOnly must fire instead of ShiftForward at bottom of initial window — ShiftForward oscillates",
        )
    }

    @Test
    fun `ShiftForward still fires at bottom of window when window is at max size`() {
        val mgr = ContinuousWindowPolicy(chaptersBehind = 1)
        val window = listOf(
            slot("ch0", top = 0, height = 500),
            slot("ch1", top = 500, height = 1_840),
            slot("ch2", top = 2_340, height = 300),
        )
        val d = mgr.decide(
            scrollY = 500,
            viewportChapterIndex = 1,
            window = window,
            topIndex = 0,
            totalChapters = 24,
            viewportHeight = 2_340,
            appendOnlyMaxWindow = 3,
        )
        assertEquals(
            ContinuousWindowPolicy.Decision.ShiftForward, d,
            "AppendOnly blocked at max window — ShiftForward must fire",
        )
    }

    // ── radius window + eviction guard (iOS loadWindow decision, lifted from Swift) ──────────────

    @Test
    fun `windowBounds keeps the viewport chapter plus the radius on each side`() {
        val bounds = ContinuousWindowPolicy.windowBounds(centerIndex = 7, spineCount = 20)
        assertEquals(5, bounds.low)
        assertEquals(9, bounds.high)
    }

    @Test
    fun `windowBounds clamps to the spine edges`() {
        val atStart = ContinuousWindowPolicy.windowBounds(centerIndex = 0, spineCount = 20)
        assertEquals(0, atStart.low)
        assertEquals(2, atStart.high)
        val atEnd = ContinuousWindowPolicy.windowBounds(centerIndex = 19, spineCount = 20)
        assertEquals(17, atEnd.low)
        assertEquals(19, atEnd.high)
    }

    @Test
    fun `windowBounds returns an empty range for an empty spine`() {
        val bounds = ContinuousWindowPolicy.windowBounds(centerIndex = 0, spineCount = 0)
        assertTrue(bounds.low > bounds.high, "empty spine must yield an empty inclusive range")
    }

    @Test
    fun `shouldEvictSlot keeps in-window slots and drops out-of-window slots`() {
        val bounds = ContinuousWindowPolicy.WindowBounds(low = 5, high = 9)
        assertFalse(
            ContinuousWindowPolicy.shouldEvictSlot(7, bounds, pendingInitialIndex = 99, initialScrollApplied = true),
            "a slot inside the window is never evicted",
        )
        assertTrue(
            ContinuousWindowPolicy.shouldEvictSlot(3, bounds, pendingInitialIndex = 99, initialScrollApplied = true),
            "a slot outside the window is evicted",
        )
    }

    @Test
    fun `shouldEvictSlot never evicts the pending initial chapter before its scroll is applied`() {
        // Regression: a transient contentOffset reset to 0 during a layout pass drifts the window to
        // index 0 and would evict the target chapter before its height measures, stranding the
        // reader at the beginning. The pending initial slot must survive until initialScrollApplied.
        val driftedToStart = ContinuousWindowPolicy.WindowBounds(low = 0, high = 2)
        val pending = 12
        assertFalse(
            ContinuousWindowPolicy.shouldEvictSlot(pending, driftedToStart, pendingInitialIndex = pending, initialScrollApplied = false),
            "the pending initial chapter must not be evicted before its initial scroll lands",
        )
        assertTrue(
            ContinuousWindowPolicy.shouldEvictSlot(pending, driftedToStart, pendingInitialIndex = pending, initialScrollApplied = true),
            "once the initial scroll is applied the pending exemption drops",
        )
    }

    // ── composed surface: the window policy re-exposes eviction / slice decisions ────────────────

    @Test
    fun `eviction delegates to the memory policy — keeps only the viewport chapter`() {
        // Pins tile/slice exhaustion relief: shrinking a 3-slot window with the viewport in the
        // middle evicts one above and one below, matching ContinuousMemoryPolicy.
        val e = ContinuousWindowPolicy.eviction(windowSize = 3, viewportWindowIndex = 1)
        assertEquals(1, e.top)
        assertEquals(1, e.bottom)
        assertEquals(ContinuousMemoryPolicy.eviction(3, 1), e)
    }

    @Test
    fun `shouldShrinkOnTrim delegates to the memory policy`() {
        assertTrue(ContinuousWindowPolicy.shouldShrinkOnTrim(ContinuousMemoryPolicy.TRIM_RUNNING_CRITICAL, windowSize = 3))
        assertFalse(ContinuousWindowPolicy.shouldShrinkOnTrim(ContinuousMemoryPolicy.TRIM_RUNNING_CRITICAL, windowSize = 1))
    }

    @Test
    fun `computeChapterSlices delegates to the position tracker`() {
        val offsets = listOf(1_000, 2_000, 3_000)
        assertEquals(
            ContinuousPositionTracker.computeChapterSlices(offsets, contentHeightPx = 3_000, maxRenderableHeightPx = 16_384),
            ContinuousWindowPolicy.computeChapterSlices(offsets, contentHeightPx = 3_000, maxRenderableHeightPx = 16_384),
        )
    }

    @Test
    fun `slice materialization and paint-visibility delegate to the position tracker`() {
        val slices = listOf(
            ContinuousPositionTracker.ChapterSlice(0, 0, 2_000),
            ContinuousPositionTracker.ChapterSlice(1, 1, 2_000),
            ContinuousPositionTracker.ChapterSlice(2, 2, 2_000),
        )
        assertEquals(
            ContinuousPositionTracker.materializedSliceIndices(slices, slotTopPx = 0, scrollY = 0, viewportHeightPx = 2_000),
            ContinuousWindowPolicy.materializedSliceIndices(slices, slotTopPx = 0, scrollY = 0, viewportHeightPx = 2_000),
        )
        assertEquals(
            ContinuousPositionTracker.sliceVisibleForPaint(0, 2_000, 0, 2_000),
            ContinuousWindowPolicy.sliceVisibleForPaint(0, 2_000, 0, 2_000),
        )
    }
}
