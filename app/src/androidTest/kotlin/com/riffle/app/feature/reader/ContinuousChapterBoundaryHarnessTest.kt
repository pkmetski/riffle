package com.riffle.app.feature.reader

import android.graphics.Bitmap
import android.os.Handler
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.Surface
import android.view.Window
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.riffle.app.MainActivity
import com.riffle.app.harness.ReaderSemanticMatchers
import com.riffle.app.harness.ReaderSemanticMatchers.assertNoErrorState
import com.riffle.app.harness.ReaderSemanticMatchers.tapReadInDetailScreen
import com.riffle.app.harness.StubAbsServer
import com.riffle.core.database.RiffleDatabaseAccess
import com.riffle.core.database.clearAllTables
import com.riffle.core.domain.FormattingPreferencesStore
import com.riffle.core.domain.LocalStore
import com.riffle.core.domain.ReaderOrientation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.koin.core.qualifier.named
import org.koin.test.KoinTest
import org.koin.test.inject
import com.riffle.feature.reader.ContinuousPositionTracker

/**
 * Device-level regression for the shape observed in "Taking Charge of ADHD": a long chapter,
 * a tiny part-title resource, then another long chapter. Continuous mode used to oscillate the
 * sliding window at that short middle resource, making the adjacent chapters unreachable by
 * scrolling even though TOC navigation could open them directly.
 */
@RunWith(AndroidJUnit4::class)
class ContinuousChapterBoundaryHarnessTest : KoinTest {

    @get:Rule val composeTestRule = createAndroidComposeRule<MainActivity>()

    val database: RiffleDatabaseAccess by inject()
    val epubCacheStore: LocalStore by inject(named("epubCacheStore"))
    val formattingPreferencesStore: FormattingPreferencesStore by inject()

    private val stubServer = StubAbsServer(epubBytesProvider = ::boundaryEpub)

    @Before
    fun setUp() {
        stubServer.start()
        database.clearAllTables()
        epubCacheStore.clear()
        runBlocking {
            val prefs = formattingPreferencesStore.preferences.first()
            formattingPreferencesStore.update(prefs.copy(orientation = ReaderOrientation.Continuous))
        }
    }

    @After
    fun tearDown() {
        stubServer.shutdown()
        // Let the last Readium WebView composition cycle finish before Activity.onDestroy fires.
        // Without this sleep, Compose's SlotTable gap-buffer can be in a partial state when the
        // lifecycle event triggers composition disposal, causing SlotWriter.moveSlotGapTo to
        // compute a negative index and throw ArrayIndexOutOfBoundsException. waitForIdle() is
        // intentionally avoided: the WebView keeps triggering recompositions and would block it
        // indefinitely. Pattern mirrors NavigationSnapHarnessTest.tearDown().
        Thread.sleep(400)
        composeTestRule.activityRule.scenario.close()
        Runtime.getRuntime().gc()
        Thread.sleep(400)
        database.clearAllTables()
        runBlocking {
            val prefs = formattingPreferencesStore.preferences.first()
            formattingPreferencesStore.update(prefs.copy(orientation = ReaderOrientation.Horizontal))
        }
    }

    /**
     * Regression for the "stuck title page" bug (book e866cd1d, "Free Excerpt" chapter).
     *
     * Chapters with large images get measured TWICE: once when the page loads (before the image
     * decodes), and again when the image loads and triggers a second layout pass. The second
     * measurement fires `reapplyLandingAfterFallback`, which queues a `port.post { postLandAt }`.
     * If the user has touched between the image load and when that queued message runs,
     * `onTouchDown` has already cleared `reapplyLandingAfterFallback` — but cannot cancel the
     * already-posted message. Without the fix, that queued `postLandAt` re-arms `landingHoldTargetY`
     * for 600 ms, and `tickLandingHold` reverts every scroll tick — the "stuck" symptom.
     *
     * The regression guard is `reapplyLandingSuperseded`: set on the first `onTouchDown` after
     * any `openWindowAt`, checked inside the `port.post { postLandAt }` body. This test pins both
     * transitions:
     *   - false initially (fresh window) → true after a touch → false after next navigation
     *
     * The specific assertion that would fail if the fix were reverted: `isReapplyLandingSuperseded`
     * stays false after a touch because the flag is never set in `onTouchDown`, so the re-apply
     * guard inside `postLandAt` never fires and a late-image height change re-arms the hold.
     */
    @Test
    fun reapplyLandingSupersededSetByTouchClearedByNavigation() {
        addServerAndBrowseLibrary()
        composeTestRule.waitUntil(timeoutMillis = 25_000) {
            composeTestRule.onAllNodesWithContentDescription(StubAbsServer.TEST_CUSTOM_EPUB_ITEM_TITLE)
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithContentDescription(StubAbsServer.TEST_CUSTOM_EPUB_ITEM_TITLE).performClick()
        composeTestRule.tapReadInDetailScreen()
        composeTestRule.waitUntil(timeoutMillis = 20_000) {
            composeTestRule.onAllNodesWithTag(ReaderSemanticMatchers.TAG_READER_READY)
                .fetchSemanticsNodes().isNotEmpty() ||
                composeTestRule.onAllNodesWithTag(ReaderSemanticMatchers.TAG_ERROR_STATE)
                    .fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.assertNoErrorState()
        composeTestRule.waitUntil(timeoutMillis = 15_000) {
            findContinuousReader()?.isFirstLoadComplete?.value == true
        }
        val reader = requireNotNull(findContinuousReader()) { "continuous reader view was not mounted" }
        dismissUpdateDialogIfPresent()

        // 1. Fresh window: reapplyLandingSuperseded must start false so re-applies can fire to
        //    correct the scroll position while the user hasn't yet touched (e.g. late image decode).
        var superseded = true
        composeTestRule.activityRule.scenario.onActivity { superseded = reader.isReapplyLandingSuperseded }
        assertFalse("reapplyLandingSuperseded should be false on fresh window open", superseded)

        // 2. After a touch: must flip to true so any already-queued postLandAt (from a
        //    reapplyLandingAfterFallback triggered just before onTouchDown ran) bails out instead
        //    of re-arming landingHoldTargetY and locking the reader for 600 ms.
        dispatchSwipeUp(reader)
        composeTestRule.waitForIdle()
        composeTestRule.activityRule.scenario.onActivity { superseded = reader.isReapplyLandingSuperseded }
        assertTrue("reapplyLandingSuperseded should be true after onTouchDown", superseded)

        // 3. After cross-chapter navigation (openWindowAt): must reset to false so re-applies work
        //    for the new target position before the user interacts with the new window.
        composeTestRule.activityRule.scenario.onActivity {
            reader.navigateTo("OEBPS/ch07.html", progression = 0f, alignToTop = true)
        }
        composeTestRule.waitUntil(timeoutMillis = 20_000) {
            isReaderInChapter(reader, "ch07.html")
        }
        composeTestRule.activityRule.scenario.onActivity { superseded = reader.isReapplyLandingSuperseded }
        assertFalse("reapplyLandingSuperseded should be false after openWindowAt for cross-chapter nav", superseded)
    }

    /**
     * Regression for 2026-08-06: [ContinuousWindowController.prependChapter] must arm
     * [ContinuousWindowController.boundaryDetentArmed] so the backward-prepend scroll floor stays
     * at the real chapter height even after the chapter measures (prependAwaitingMeasure=false).
     * Without the detent, the floor drops to 0 at measurement time: any in-flight gesture or
     * fling carries the user past the boundary and into the prepended chapter — field-reported as
     * "abrupt jump navigating between specific chapters" (book e866cd1d, 2026-08-06).
     *
     * The specific assertion that fails if `boundaryDetentArmed = true` is removed from
     * [ContinuousWindowController.prependChapter]: `isBoundaryDetentArmed` is `false` immediately
     * after the backward swipe, so the floor is 0 and any residual scroll carries the user past
     * the boundary.
     */
    @Test
    fun boundaryDetentArmedAfterBackwardPrepend() {
        addServerAndBrowseLibrary()
        composeTestRule.waitUntil(timeoutMillis = 25_000) {
            composeTestRule.onAllNodesWithContentDescription(StubAbsServer.TEST_CUSTOM_EPUB_ITEM_TITLE)
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithContentDescription(StubAbsServer.TEST_CUSTOM_EPUB_ITEM_TITLE).performClick()
        composeTestRule.tapReadInDetailScreen()
        composeTestRule.waitUntil(timeoutMillis = 20_000) {
            composeTestRule.onAllNodesWithTag(ReaderSemanticMatchers.TAG_READER_READY)
                .fetchSemanticsNodes().isNotEmpty() ||
                composeTestRule.onAllNodesWithTag(ReaderSemanticMatchers.TAG_ERROR_STATE)
                    .fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.assertNoErrorState()
        composeTestRule.waitUntil(timeoutMillis = 15_000) {
            findContinuousReader()?.isFirstLoadComplete?.value == true
        }
        val reader = requireNotNull(findContinuousReader()) { "continuous reader view was not mounted" }
        dismissUpdateDialogIfPresent()

        // Navigate to start of ch07 — immediately past the pt02 short-title boundary.
        composeTestRule.activityRule.scenario.onActivity {
            reader.navigateTo("OEBPS/ch07.html", progression = 0f, alignToTop = true)
        }
        composeTestRule.waitUntil(timeoutMillis = 20_000) {
            isReaderInChapter(reader, "ch07.html")
        }
        // Cross-window navigateTo rebuilds the window with the container INVISIBLE until the
        // initial landing runs (posted; can lag seconds under WebView measure storms). Touches
        // dispatched before the reveal find no touch target, so backwardNavigationIntent never
        // arms and the gesture is a silent no-op. Wait for the landing's reveal barrier first.
        composeTestRule.waitUntil(timeoutMillis = 20_000) {
            reader.isFirstLoadComplete.value
        }
        composeTestRule.waitForIdle()
        Thread.sleep(2_600) // let fallback flush pendingInitialScroll

        // Dispatch a single backward swipe. The scroll crosses the ch07 top → triggers a backward
        // prepend (either pt02 or ch06). After the gesture completes, boundaryDetentArmed must be
        // true so the floor remains at the real chapter height until the next ACTION_DOWN.
        dispatchSwipe(reader, forward = false)
        composeTestRule.waitForIdle()
        Thread.sleep(500) // give onHeightMeasured time to run and set prependAwaitingMeasure=false

        var detentArmed = false
        composeTestRule.activityRule.scenario.onActivity { detentArmed = reader.isBoundaryDetentArmed }
        assertTrue(
            "isBoundaryDetentArmed must be true after a backward prepend so the scroll floor " +
                "remains at the real chapter height after measurement; without this the floor drops " +
                "to 0 and any in-flight gesture carries the user past the boundary (abrupt jump)",
            detentArmed,
        )
    }

    /**
     * Regression for the blank-area-on-open bug: when the initial landing scrolls to a non-zero
     * position inside a long chapter, Chromium has not yet rasterized tiles at that position.
     * Making the container visible before rasterization completes causes a blank white gap.
     *
     * The fix gates the container reveal on the target chapter's first paint (with a
     * [PAINTED_FALLBACK_MS] safety net). The specific assertion that fails if the fix is reverted:
     * `firstRevealGatedOnPaint` stays false because the old immediate-reveal path never sets it.
     *
     * See also [timedRevealAppliedWhenInitialOpenLandsAtNonZeroCssY] which pins the same
     * timed-reveal guarantee for the non-smooth (saved-position) open path.
     */
    @Test
    fun firstRevealGatedOnPaintCallbackNotAnimationFrame() {
        addServerAndBrowseLibrary()
        composeTestRule.waitUntil(timeoutMillis = 25_000) {
            composeTestRule.onAllNodesWithContentDescription(StubAbsServer.TEST_CUSTOM_EPUB_ITEM_TITLE)
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithContentDescription(StubAbsServer.TEST_CUSTOM_EPUB_ITEM_TITLE).performClick()
        composeTestRule.tapReadInDetailScreen()
        composeTestRule.waitUntil(timeoutMillis = 20_000) {
            composeTestRule.onAllNodesWithTag(ReaderSemanticMatchers.TAG_READER_READY)
                .fetchSemanticsNodes().isNotEmpty() ||
                composeTestRule.onAllNodesWithTag(ReaderSemanticMatchers.TAG_ERROR_STATE)
                    .fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.assertNoErrorState()
        composeTestRule.waitUntil(timeoutMillis = 15_000) {
            findContinuousReader()?.isFirstLoadComplete?.value == true
        }
        val reader = requireNotNull(findContinuousReader()) { "continuous reader view was not mounted" }

        // Navigate to the middle of a long chapter so the initial scroll lands at a non-zero
        // position. This is the scenario where the blank-area bug manifested.
        composeTestRule.activityRule.scenario.onActivity {
            reader.navigateTo("OEBPS/ch06.html", progression = 0.5f, alignToTop = false)
        }
        composeTestRule.waitUntil(timeoutMillis = 20_000) {
            reader.isFirstLoadComplete.value
        }

        var gated = false
        composeTestRule.activityRule.scenario.onActivity { gated = reader.firstRevealGatedOnPaint }
        assertTrue(
            "spinner removal must be gated on the target chapter's first paint, " +
                "not fired on the next animation frame; if false, the reader would appear before " +
                "Chrome has rasterized tiles at the scroll position, producing the blank white gap",
            gated,
        )
    }

    /**
     * Regression for the blank-screen-on-open bug: when the initial non-smooth landing lands at
     * cssY > 0 (a book opened at a saved mid-chapter reading position), the spinner overlay must
     * stay up until the target chapter reports its first paint of the landing rows (or the
     * [ContinuousWindowController.PAINTED_FALLBACK_MS] safety net fires). The
     * [ContinuousWindowController.firstRevealGatedOnPaint] flag is the assertion handle — it is
     * set to true whenever the paint-gated reveal path is taken, regardless of cssY.
     *
     * Assertion that fails if the fix is reverted (immediate reveal replaces the gated path):
     * `firstRevealGatedOnPaint` stays false because the gated branch is never entered.
     *
     * (Earlier versions of this test asserted a View.GONE strategy for non-target WebViews. That
     * strategy addressed a symptom: the real cause of the blank landing was the chapter WebView
     * being laid out at its full content height, which the GPU cannot render past its maximum
     * texture height — see [ContinuousPositionTracker.chapterWebViewHeight].)
     */
    @Test
    fun timedRevealAppliedWhenInitialOpenLandsAtNonZeroCssY() {
        addServerAndBrowseLibrary()
        composeTestRule.waitUntil(timeoutMillis = 25_000) {
            composeTestRule.onAllNodesWithContentDescription(StubAbsServer.TEST_CUSTOM_EPUB_ITEM_TITLE)
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithContentDescription(StubAbsServer.TEST_CUSTOM_EPUB_ITEM_TITLE).performClick()
        composeTestRule.tapReadInDetailScreen()
        composeTestRule.waitUntil(timeoutMillis = 20_000) {
            composeTestRule.onAllNodesWithTag(ReaderSemanticMatchers.TAG_READER_READY)
                .fetchSemanticsNodes().isNotEmpty() ||
                composeTestRule.onAllNodesWithTag(ReaderSemanticMatchers.TAG_ERROR_STATE)
                    .fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.assertNoErrorState()
        composeTestRule.waitUntil(timeoutMillis = 15_000) {
            findContinuousReader()?.isFirstLoadComplete?.value == true
        }
        val reader = requireNotNull(findContinuousReader()) { "continuous reader view was not mounted" }

        // Simulate reopening at a mid-chapter saved position (non-smooth, cssY > 0). This is
        // exactly the path taken when a book is opened from the library with saved reading progress.
        composeTestRule.activityRule.scenario.onActivity {
            reader.openWindowAtNonSmoothForTest("OEBPS/ch06.html", progression = 0.5f)
        }
        // waitForIdle drains the Compose frame that propagates isFirstLoadComplete = false before
        // the waitUntil poll starts, preventing a race where the poll finds the pre-reset true and
        // returns immediately (leaving firstRevealGatedOnPaint unset).
        composeTestRule.waitForIdle()
        composeTestRule.waitUntil(timeoutMillis = 20_000) {
            reader.isFirstLoadComplete.value
        }

        var gated = false
        composeTestRule.activityRule.scenario.onActivity {
            gated = reader.firstRevealGatedOnPaint
        }
        assertTrue(
            "spinner removal must wait for the target chapter's first paint (or the " +
                "PAINTED_FALLBACK_MS safety net) for cssY > 0 landings; if false, the container " +
                "reveal fires before Chrome has rasterised tiles at the reading position",
            gated,
        )

        // The tall target chapter's full content-height measurement (applyChapterHeight) can land a
        // frame or two after isFirstLoadComplete flips true; on a slow CI emulator, sampling the slot
        // immediately sometimes catches it still at ~viewport height, failing the precondition below
        // spuriously. Wait until a loaded chapter slot actually exceeds the renderable cap first.
        composeTestRule.waitUntil(timeoutMillis = 20_000) {
            var tallEnough = false
            composeTestRule.activityRule.scenario.onActivity {
                val tallest = loadedWebViews(reader).maxByOrNull { it.slot.height }
                tallEnough = (tallest?.slot?.height ?: 0) > reader.maxRenderableHeightPxForTest
            }
            tallEnough
        }

        // The actual fix: the tallest loaded chapter's WebView must be capped to a renderable
        // window while its slot carries the full content height. Reverting applyChapterHeight to
        // `wv.layoutParams.height = measuredPx` makes the WebView as tall as the slot and the
        // first assertion fails (the fixture has chapters taller than three viewports — see the
        // `> reader.height * 3` measurement in the backward-fling test).
        var tallestWebViewH = -1
        var tallestSlotH = -1
        var viewportH = 0
        var maxRenderable = 0
        composeTestRule.activityRule.scenario.onActivity {
            val tallest = loadedWebViews(reader).maxByOrNull { it.slot.height }
            tallestWebViewH = tallest?.height ?: -1
            tallestSlotH = tallest?.slot?.height ?: -1
            viewportH = reader.height
            maxRenderable = reader.maxRenderableHeightPxForTest
        }
        assertTrue(
            "the tallest loaded chapter must be taller than one renderable WebView " +
                "(slot=$tallestSlotH, maxRenderable=$maxRenderable) for this assertion to be meaningful",
            tallestSlotH > maxRenderable,
        )
        assertTrue(
            "a chapter WebView (slice 0) must be capped to at most the GPU raster limit " +
                "(wv=$tallestWebViewH, slot=$tallestSlotH, maxRenderable=$maxRenderable); a WebView " +
                "laid out at full content height cannot be drawn past the GPU max texture height and " +
                "the reading position renders blank",
            tallestWebViewH in 1..maxRenderable,
        )
    }

    @Test
    fun scrollsAcrossBothLongChapterShortPartTitleBoundaries() {
        addServerAndBrowseLibrary()
        composeTestRule.waitUntil(timeoutMillis = 25_000) {
            composeTestRule.onAllNodesWithContentDescription(StubAbsServer.TEST_CUSTOM_EPUB_ITEM_TITLE)
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithContentDescription(StubAbsServer.TEST_CUSTOM_EPUB_ITEM_TITLE).performClick()
        composeTestRule.tapReadInDetailScreen()
        composeTestRule.waitUntil(timeoutMillis = 20_000) {
            composeTestRule.onAllNodesWithTag(ReaderSemanticMatchers.TAG_READER_READY)
                .fetchSemanticsNodes().isNotEmpty() ||
                composeTestRule.onAllNodesWithTag(ReaderSemanticMatchers.TAG_ERROR_STATE)
                    .fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.assertNoErrorState()

        // The synthetic publication begins at ch05 so reaching ch07 first forces the sliding
        // window to evict ch06 and leave pt02 as the top buffer — the exact oscillation state.
        // TOC navigation is a separate path and would mask this regression.
        // At scrollY=0 NestedScrollView does not emit an onScrollChanged callback, so the public
        // locator semantics are intentionally still empty here; wait on the real view's initial
        // WebView measurement barrier instead.
        composeTestRule.waitUntil(timeoutMillis = 15_000) {
            findContinuousReader()?.isFirstLoadComplete?.value == true
        }
        val reader = requireNotNull(findContinuousReader()) {
            "continuous reader view was not mounted"
        }

        dismissUpdateDialogIfPresent()
        swipeFromNearEndInto(reader, fromHref = "OEBPS/ch06.html", toHref = "ch07.html")
        swipeBackwardFromStartInto(reader, fromHref = "OEBPS/ch07.html", toHref = "ch06.html")
        assertReaderViewportRendered(reader, "ch06.html")
        flingBackwardLandsAtBoundary(
            reader,
            fromHref = "OEBPS/ch11.html",
            prevHref = "ch10.html",
            boundaryHref = "pt03.html",
        )
        swipeFromNearEndInto(reader, fromHref = "OEBPS/ch10.html", toHref = "ch11.html")
        swipeBackwardFromStartInto(reader, fromHref = "OEBPS/ch11.html", toHref = "ch10.html")
        assertReaderViewportRendered(reader, "ch10.html")
        flingBackwardOverLoadedChapterStopsNearBoundary(reader)
    }

    /**
     * Scenario A of the 2026-08-05 field repro: the previous chapter is ALREADY in the window
     * (behind buffer / earlier crossing) so a backward fling triggers no prepend — none of the
     * prepend gates apply — and an unconstrained ballistic fling teleported the reader ~4
     * viewports deep into it. The backward-fling floor must cap the landing at one page past
     * the folded pt03 boundary.
     */
    private fun flingBackwardOverLoadedChapterStopsNearBoundary(reader: ContinuousReaderView) {
        composeTestRule.activityRule.scenario.onActivity {
            reader.navigateTo("OEBPS/ch11.html", progression = 0f, alignToTop = true)
        }
        composeTestRule.waitUntil(timeoutMillis = 10_000) {
            isReaderInChapter(reader, "ch11.html")
        }
        // Wait for the rebuild's landing reveal — before it the container is INVISIBLE and the
        // fling below would dispatch into a viewless hierarchy (see comment in
        // boundaryDetentArmedAfterBackwardPrepend).
        composeTestRule.waitUntil(timeoutMillis = 20_000) {
            reader.isFirstLoadComplete.value
        }
        // ch10 must already be loaded and measured — that is the premise of this scenario.
        var ch10Height = 0
        composeTestRule.activityRule.scenario.onActivity {
            ch10Height = loadedWebViews(reader)
                .firstOrNull { it.url?.endsWith("ch10.html") == true }?.slot?.height ?: 0
        }
        assertTrue("premise broken: ch10 not loaded/measured before the fling", ch10Height > 10_000)
        dispatchFlingSwipeBackward(reader)
        composeTestRule.waitForIdle()
        Thread.sleep(1_500)
        var boundaryTop = -1
        var scrollYNow = -1
        var viewportH = 0
        composeTestRule.activityRule.scenario.onActivity {
            boundaryTop = loadedWebViews(reader)
                .firstOrNull { it.url?.endsWith("pt03.html") == true }?.slot?.top ?: -1
            scrollYNow = reader.scrollY
            viewportH = reader.height
        }
        assertTrue("pt03 missing from window after fling", boundaryTop >= 0)
        val overshoot = boundaryTop - scrollYNow
        assertTrue(
            "no-prepend backward fling overshot the pt03 boundary by $overshoot px " +
                "(scrollY=$scrollYNow, boundaryTop=$boundaryTop, viewport=$viewportH) — " +
                "the backward-fling floor must cap crossing flings at one page past the boundary",
            overshoot <= viewportH,
        )
    }

    private fun findContinuousReader(): ContinuousReaderView? {
        var result: ContinuousReaderView? = null
        composeTestRule.activityRule.scenario.onActivity { activity ->
            fun walk(view: View) {
                if (view is ContinuousReaderView) result = view
                if (view is ViewGroup) {
                    for (index in 0 until view.childCount) walk(view.getChildAt(index))
                }
            }
            walk(activity.window.decorView)
        }
        return result
    }

    private fun loadedWebViews(reader: ContinuousReaderView): List<WebView> {
        val container = reader.getChildAt(0) as? ViewGroup ?: return emptyList()
        // Each container child is a chapter SLOT (full content height) hosting the capped WebView.
        return (0 until container.childCount).mapNotNull { i ->
            val child = container.getChildAt(i)
            child as? WebView ?: (child as? ViewGroup)?.let { slot ->
                (0 until slot.childCount).map(slot::getChildAt).firstOrNull { it is WebView } as? WebView
            }
        }
    }

    /** The chapter slot that positions [wv] in the container: chapter-level top/height live here,
     *  not on the WebView, which is capped to a renderable window inside it. */
    private val WebView.slot: android.view.View get() = parent as android.view.View

    private fun loadedChapterHrefs(reader: ContinuousReaderView): List<String> {
        var result = emptyList<String>()
        composeTestRule.activityRule.scenario.onActivity {
            result = loadedWebViews(reader).mapNotNull { view ->
                view.url?.substringAfter("https://readium_package/")
            }
        }
        return result
    }

    private fun swipeFromNearEndInto(
        reader: ContinuousReaderView,
        fromHref: String,
        toHref: String,
    ) {
        composeTestRule.activityRule.scenario.onActivity {
            reader.navigateTo(fromHref, progression = 0.9f, alignToTop = true)
        }
        composeTestRule.waitUntil(timeoutMillis = 20_000) {
            loadedChapterHrefs(reader).any { it.endsWith(fromHref) }
        }
        // Out-of-window navigateTo rebuilds the window with the container INVISIBLE until the
        // initial landing reveals it; wait on that barrier so the landing has actually run
        // before we sample positions or dispatch touches (see comment in
        // boundaryDetentArmedAfterBackwardPrepend).
        composeTestRule.waitUntil(timeoutMillis = 20_000) {
            reader.isFirstLoadComplete.value
        }
        // Wait for the navigation itself to LAND before swiping: when the target chapter is
        // already in the window the posted landing can run seconds later (main thread busy with
        // measures), and if the reader incidentally already satisfies the destination check the
        // swipe loop exits instantly — the late nav landing then legitimately moves the reader
        // during the settle assertions and the leg fails as a phantom "yank".
        val landDeadline = android.os.SystemClock.uptimeMillis() + 20_000
        while (!isReaderInChapter(reader, fromHref) && android.os.SystemClock.uptimeMillis() < landDeadline) {
            composeTestRule.waitForIdle()
            Thread.sleep(200)
        }
        if (!isReaderInChapter(reader, fromHref)) {
            var diag = ""
            composeTestRule.activityRule.scenario.onActivity {
                diag = loadedWebViews(reader).joinToString(prefix = "[", postfix = "]") {
                    "${it.url?.substringAfterLast('/')}:h=${it.slot.height}:top=${it.slot.top}"
                } + " scrollY=${reader.scrollY} vh=${reader.height} firstLoad=${reader.isFirstLoadComplete.value}"
            }
            throw AssertionError("swipeFromNearEndInto: nav to $fromHref@0.9 never landed; $diag")
        }
        for (attempt in 0 until 80) {
            if (isReaderInChapter(reader, toHref)) break
            dispatchSwipeUp(reader)
            composeTestRule.waitForIdle()
            Thread.sleep(100)
        }
        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            isReaderInChapter(reader, toHref)
        }
        repeat(8) {
            composeTestRule.waitForIdle()
            Thread.sleep(100)
        }
        if (!isReaderInChapter(reader, toHref)) {
            var diag = ""
            composeTestRule.activityRule.scenario.onActivity {
                diag = loadedWebViews(reader).joinToString(prefix = "[", postfix = "]") {
                    "${it.url?.substringAfterLast('/')}:h=${it.slot.height}:top=${it.slot.top}"
                } + " scrollY=${reader.scrollY} vh=${reader.height}"
            }
            org.junit.Assert.fail("expected $toHref to remain reachable; window=$diag")
        }
    }

    private fun swipeBackwardFromStartInto(
        reader: ContinuousReaderView,
        fromHref: String,
        toHref: String,
    ) {
        composeTestRule.activityRule.scenario.onActivity {
            reader.navigateTo(fromHref, progression = 0f, alignToTop = true)
        }
        composeTestRule.waitUntil(timeoutMillis = 20_000) {
            loadedChapterHrefs(reader).any { it.endsWith(fromHref) }
        }
        // Same landing-reveal barrier as swipeFromNearEndInto — see comment there.
        composeTestRule.waitUntil(timeoutMillis = 20_000) {
            reader.isFirstLoadComplete.value
        }
        composeTestRule.waitUntil(timeoutMillis = 20_000) {
            isReaderInChapter(reader, fromHref)
        }
        for (attempt in 0 until 40) {
            if (isReaderInChapter(reader, toHref)) break
            dispatchSwipe(reader, forward = false)
            composeTestRule.waitForIdle()
            Thread.sleep(100)
        }
        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            isReaderInChapter(reader, toHref)
        }
        composeTestRule.waitForIdle()
        assertFalse(
            "one backward gesture must be consumed by one prepend; leaving it latched lets " +
                "scroll compensation prepend every earlier resource until the screen is blank",
            reader.hasPendingBackwardNavigationIntent,
        )
    }

    /**
     * Regression for the 2026-08-03 field repro (ch07 → ch06 in "Taking Charge of ADHD"): a
     * backward FLING — not a slow drag — from the top of a chapter must land adjacent to the
     * part-title boundary. On a device each MotionEvent is its own main-loop message, so the
     * backward prepend fires MID-drag; NestedScrollView then still starts a ballistic fling from
     * the release velocity at ACTION_UP, whose scroller deltas compose with the prepend's scroll
     * compensation and carry the reader thousands of px past the boundary into the freshly
     * revealed chapter. [ContinuousReaderView.fling] swallows that gesture's release fling.
     * The gesture must be dispatched event-by-event ([dispatchFlingSwipeBackward]) — an atomic
     * one-block dispatch defers the posted prepend until after ACTION_UP and never exercises the
     * mid-gesture interleaving the fix targets.
     */
    private fun flingBackwardLandsAtBoundary(
        reader: ContinuousReaderView,
        fromHref: String,
        prevHref: String,
        boundaryHref: String,
    ) {
        composeTestRule.activityRule.scenario.onActivity {
            reader.navigateTo(fromHref, progression = 0f, alignToTop = true)
        }
        composeTestRule.waitUntil(timeoutMillis = 20_000) {
            loadedChapterHrefs(reader).any { it.endsWith(fromHref) }
        }
        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            isReaderInChapter(reader, fromHref)
        }
        // Wait for the rebuild's landing reveal — before it the container is INVISIBLE and the
        // fling below would dispatch into a viewless hierarchy, never arming
        // backwardNavigationIntent (see comment in boundaryDetentArmedAfterBackwardPrepend).
        composeTestRule.waitUntil(timeoutMillis = 20_000) {
            reader.isFirstLoadComplete.value
        }
        // Wait for the smooth-tail landing animation to settle before dispatching the fling.
        // isFirstLoadComplete fires when smoothScrollTo(ch11.top) starts (scrollY=preLandY=0);
        // on loaded CI the ~250 ms tween can be delayed much longer.  Poll until scrollY is
        // stable at a positive value so the fling's ACTION_DOWN finds the reader at the landing
        // position rather than mid-animation.  If the animation was skipped (non-smooth path),
        // scrollY is already positive and stable within one poll cycle.
        composeTestRule.waitForIdle()
        var lastY = -1
        var stableCount = 0
        val stabilisationDeadline = android.os.SystemClock.uptimeMillis() + 8_000
        while (stableCount < 5 && android.os.SystemClock.uptimeMillis() < stabilisationDeadline) {
            Thread.sleep(100)
            var y = -1
            composeTestRule.activityRule.scenario.onActivity { y = reader.scrollY }
            if (y == lastY && y > 0) stableCount++ else { stableCount = 0; lastY = y }
        }
        // Guard: if the stabilisation deadline expired before scrollY moved above 0 (smooth-scroll
        // animation not yet started on a loaded CI runner), wait explicitly for the animation to
        // produce a positive scrollY before dispatching the fling. Without this, the fling is
        // dispatched from scrollY=0, clamps immediately, never crosses the backward-prepend
        // threshold, and ch10 is never loaded — causing a spurious 20-second timeout failure.
        if (lastY <= 0) {
            composeTestRule.waitUntil(timeoutMillis = 20_000) {
                var y = -1
                composeTestRule.activityRule.scenario.onActivity { y = reader.scrollY }
                y > 0
            }
        }
        // Drain any port.post / postOnAnimation callbacks still queued from the landing sequence
        // (post-measure maybeShift, reapplyLandingAfterFallback triggers) before the fling's
        // ACTION_DOWN clears controller state. Without this, a queued maybeShift can consume
        // shiftPending mid-gesture, preventing the backward-prepend threshold from being crossed.
        // Two back-to-back flushes cover the two-level chain: port.post { … postOnAnimation { } }.
        composeTestRule.activityRule.scenario.onActivity { }
        composeTestRule.activityRule.scenario.onActivity { }
        dispatchFlingSwipeBackward(reader)
        var flingAttempts = 1
        // A weak fling on a loaded CI runner can move scrollY yet still fall short of the
        // backward-prepend threshold, so the crossing never arms backwardNavigationIntent and the
        // previous chapter is never requested — the 30 s measure-poll below then times out on a
        // window that never contained prevHref. Retry until the crossing is actually initiated
        // (intent armed or prevHref requested), not merely until scrollY twitches.
        while (flingAttempts < 5) {
            Thread.sleep(500)
            var crossingInitiated = false
            composeTestRule.activityRule.scenario.onActivity {
                crossingInitiated = reader.hasPendingBackwardNavigationIntent ||
                    loadedChapterHrefs(reader).any { it.endsWith(prevHref) }
            }
            if (crossingInitiated) break
            // No crossing yet — drain callbacks and re-fling from the current resting position.
            composeTestRule.activityRule.scenario.onActivity { }
            composeTestRule.activityRule.scenario.onActivity { }
            dispatchFlingSwipeBackward(reader)
            flingAttempts++
        }
        // The prepended previous chapter must load AND measure past its screen-sized placeholder
        // before the landing position is meaningful. Polled manually so a timeout can report the
        // full window state instead of an opaque ComposeTimeoutException.
        val measureDeadline = android.os.SystemClock.uptimeMillis() + 30_000
        var prevMeasured = false
        while (!prevMeasured && android.os.SystemClock.uptimeMillis() < measureDeadline) {
            composeTestRule.waitForIdle()
            composeTestRule.activityRule.scenario.onActivity {
                // The WebView itself is capped to a renderable window; its parent slot carries the
                // chapter's full measured height (see ContinuousPositionTracker.chapterWebViewHeight).
                prevMeasured = loadedWebViews(reader).any { wv ->
                    wv.url?.endsWith(prevHref) == true && wv.slot.height > reader.height * 3
                }
            }
            if (!prevMeasured) Thread.sleep(200)
        }
        if (!prevMeasured) {
            var diag = ""
            composeTestRule.activityRule.scenario.onActivity {
                diag = loadedWebViews(reader).joinToString(prefix = "[", postfix = "]") {
                    "${it.url?.substringAfterLast('/')}:h=${it.slot.height}:top=${it.slot.top}"
                } + " scrollY=${reader.scrollY} vh=${reader.height} " +
                    "intent=${reader.hasPendingBackwardNavigationIntent}"
            }
            org.junit.Assert.fail("prepended $prevHref never measured after backward fling; window=$diag")
        }
        composeTestRule.waitForIdle()
        Thread.sleep(1_000) // let any surviving scroller frames play out — that IS the regression
        var boundaryTop = -1
        var scrollYNow = -1
        var viewportH = 0
        composeTestRule.activityRule.scenario.onActivity {
            boundaryTop = loadedWebViews(reader)
                .firstOrNull { it.url?.endsWith(boundaryHref) == true }?.slot?.top ?: -1
            scrollYNow = reader.scrollY
            viewportH = reader.height
        }
        assertTrue("boundary resource $boundaryHref not in window after backward fling", boundaryTop >= 0)
        val overshoot = boundaryTop - scrollYNow
        assertTrue(
            "backward fling overshot the $boundaryHref boundary by $overshoot px " +
                "(scrollY=$scrollYNow, boundaryTop=$boundaryTop, viewport=$viewportH) — " +
                "a crossing fling must land at most one page past the boundary (swallowed " +
                "release fling after a mid-gesture prepend, or the backward-fling floor)",
            overshoot <= viewportH,
        )
    }

    private fun isReaderInChapter(reader: ContinuousReaderView, href: String): Boolean {
        var currentHref: String? = null
        composeTestRule.activityRule.scenario.onActivity {
            val midpoint = reader.scrollY + reader.height / 2
            currentHref = loadedWebViews(reader)
                .firstOrNull { midpoint >= it.slot.top && midpoint < it.slot.bottom }
                ?.url
                ?.substringAfter("https://readium_package/")
        }
        return currentHref?.endsWith(href) == true
    }

    private fun assertReaderViewportRendered(reader: ContinuousReaderView, href: String) {
        composeTestRule.waitForIdle()
        Thread.sleep(1_500)
        val screen = captureWindowToBitmap(composeTestRule.activity.window)
        val location = IntArray(2)
        composeTestRule.activityRule.scenario.onActivity { reader.getLocationOnScreen(location) }
        val xStart = location[0].coerceAtLeast(0)
        val xEnd = (location[0] + reader.width).coerceAtMost(screen.width)
        val yStart = (location[1] + reader.height * 0.1f).toInt().coerceAtLeast(0)
        val yEnd = (location[1] + reader.height * 0.85f).toInt().coerceAtMost(screen.height)
        var inkPixels = 0
        for (y in yStart until yEnd step 2) {
            for (x in xStart until xEnd step 2) {
                val pixel = screen.getPixel(x, y)
                val red = (pixel shr 16) and 0xFF
                val green = (pixel shr 8) and 0xFF
                val blue = pixel and 0xFF
                if (red + green + blue < 540) inkPixels++
            }
        }
        assertTrue(
            "expected rendered text after navigating backward into $href; " +
                "only $inkPixels sampled ink pixels were visible",
            inkPixels >= 500,
        )
    }

    private fun captureWindowToBitmap(window: Window): Bitmap {
        val decor = window.decorView
        val viewRoot = decor.parent
        val surfaceField = viewRoot.javaClass.getDeclaredField("mSurface").apply { isAccessible = true }
        val surface = surfaceField.get(viewRoot) as Surface
        val bitmap = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
        val latch = CountDownLatch(1)
        val result = intArrayOf(-1)
        val handlerThread = android.os.HandlerThread("ContinuousBoundaryPixelCopy").apply { start() }
        try {
            PixelCopy.request(
                surface,
                bitmap,
                { code ->
                    result[0] = code
                    latch.countDown()
                },
                Handler(handlerThread.looper),
            )
            assertTrue("PixelCopy timed out", latch.await(5, TimeUnit.SECONDS))
            assertEquals("PixelCopy result was not SUCCESS", PixelCopy.SUCCESS, result[0])
        } finally {
            handlerThread.quitSafely()
        }
        return bitmap
    }

    private fun dispatchSwipeUp(reader: ContinuousReaderView) =
        dispatchSwipe(reader, forward = true)

    private fun dispatchSwipe(reader: ContinuousReaderView, forward: Boolean) {
        composeTestRule.activityRule.scenario.onActivity {
            val downTime = android.os.SystemClock.uptimeMillis()
            val x = reader.width / 2f
            val startY = reader.height * if (forward) 0.8f else 0.2f
            // A slow pull is enough to reveal a previous chapter at the scrollY=0 clamp and
            // avoids turning the regression assertion into a high-velocity fling test.
            val endY = reader.height * if (forward) 0.2f else 0.4f
            val stepMs = if (forward) 16L else 50L
            fun dispatch(action: Int, y: Float, offsetMs: Long) {
                MotionEvent.obtain(downTime, downTime + offsetMs, action, x, y, 0).also { event ->
                    reader.dispatchTouchEvent(event)
                    event.recycle()
                }
            }
            dispatch(MotionEvent.ACTION_DOWN, startY, 0)
            repeat(8) { index ->
                val fraction = (index + 1) / 8f
                dispatch(
                    MotionEvent.ACTION_MOVE,
                    startY + (endY - startY) * fraction,
                    (index + 1) * stepMs,
                )
            }
            dispatch(MotionEvent.ACTION_UP, endY, 10 * stepMs)
        }
    }

    /**
     * Dispatch a fast backward swipe with each MotionEvent in its own main-thread message,
     * mirroring real device input: posted work (the window-shift decision) interleaves with the
     * gesture, so the backward prepend fires MID-drag and ACTION_UP's release fling exercises
     * [ContinuousReaderView.fling]'s swallow path. Timestamps advance 8 ms per move for a
     * high release velocity regardless of wall-clock sleeps.
     */
    private fun dispatchFlingSwipeBackward(reader: ContinuousReaderView) {
        var width = 0
        var height = 0
        composeTestRule.activityRule.scenario.onActivity {
            width = reader.width
            height = reader.height
        }
        val downTime = android.os.SystemClock.uptimeMillis()
        val x = width / 2f
        val startY = height * 0.2f
        val endY = height * 0.85f
        fun send(action: Int, y: Float, offsetMs: Long) {
            composeTestRule.activityRule.scenario.onActivity {
                MotionEvent.obtain(downTime, downTime + offsetMs, action, x, y, 0).also { event ->
                    reader.dispatchTouchEvent(event)
                    event.recycle()
                }
            }
        }
        send(MotionEvent.ACTION_DOWN, startY, 0)
        repeat(8) { index ->
            Thread.sleep(8)
            send(MotionEvent.ACTION_MOVE, startY + (endY - startY) * (index + 1) / 8f, (index + 1) * 8L)
        }
        Thread.sleep(8)
        send(MotionEvent.ACTION_UP, endY, 9 * 8L)
    }

    private fun dismissUpdateDialogIfPresent() {
        val later = composeTestRule.onAllNodesWithText("Later")
        if (later.fetchSemanticsNodes().isNotEmpty()) {
            composeTestRule.onNodeWithText("Later").performClick()
            composeTestRule.waitForIdle()
        }
    }

    private fun addServerAndBrowseLibrary() {
        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            composeTestRule.onAllNodesWithText("Audiobookshelf").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithText("Audiobookshelf").performClick()
        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            composeTestRule.onAllNodesWithText("Connect").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNode(hasSetTextAction() and hasText("Source URL"))
            .performTextReplacement(stubServer.baseUrl)
        composeTestRule.onNode(hasSetTextAction() and hasText("Username"))
            .performTextReplacement("testuser")
        composeTestRule.onNode(hasSetTextAction() and hasText("Password"))
            .performTextReplacement("testpass")
        composeTestRule.onNodeWithText("Connect").performClick()
        composeTestRule.waitUntil(timeoutMillis = 15_000) {
            composeTestRule.onAllNodesWithText("Connect anyway").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithText("Connect anyway").performClick()
        composeTestRule.waitUntil(timeoutMillis = 10_000) {
            composeTestRule.onAllNodesWithContentDescription("All Books")
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithContentDescription("All Books").performClick()
    }

    private fun boundaryEpub(): ByteArray {
        val spine = listOf(
            "ch05.html",
            "ch06.html",
            "pt02.html",
            "ch07.html",
            "ch08.html",
            "ch09.html",
            "ch10.html",
            "pt03.html",
            "ch11.html",
            "ch12.html",
        )
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            val mimeBytes = "application/epub+zip".toByteArray()
            val mimeCrc = CRC32().apply { update(mimeBytes) }
            zip.putNextEntry(
                ZipEntry("mimetype").apply {
                    method = ZipEntry.STORED
                    size = mimeBytes.size.toLong()
                    compressedSize = mimeBytes.size.toLong()
                    crc = mimeCrc.value
                },
            )
            zip.write(mimeBytes)
            zip.closeEntry()

            zip.writeEntry(
                "META-INF/container.xml",
                """
                <?xml version="1.0" encoding="UTF-8"?>
                <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                  <rootfiles>
                    <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
                  </rootfiles>
                </container>
                """.trimIndent(),
            )
            zip.writeEntry(
                "OEBPS/content.opf",
                """
                <?xml version="1.0" encoding="UTF-8"?>
                <package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="uid">
                  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                    <dc:identifier id="uid">continuous-short-divider-regression</dc:identifier>
                    <dc:title>Continuous Boundary Regression</dc:title>
                    <dc:creator>Riffle Tests</dc:creator>
                    <dc:language>en</dc:language>
                    <meta property="dcterms:modified">2026-07-29T00:00:00Z</meta>
                  </metadata>
                  <manifest>
                    <item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
                    ${spine.mapIndexed { index, href ->
                        """<item id="s$index" href="$href" media-type="application/xhtml+xml"/>"""
                    }.joinToString("\n    ")}
                  </manifest>
                  <spine>
                    ${spine.indices.joinToString("\n    ") { """<itemref idref="s$it"/>""" }}
                  </spine>
                </package>
                """.trimIndent(),
            )
            zip.writeEntry(
                "OEBPS/nav.xhtml",
                """
                <?xml version="1.0" encoding="UTF-8"?>
                <html xmlns="http://www.w3.org/1999/xhtml">
                  <head><title>Contents</title></head>
                  <body><nav epub:type="toc" xmlns:epub="http://www.idpf.org/2007/ops">
                    <ol>
                      ${spine.joinToString("\n      ") { """<li><a href="$it">$it</a></li>""" }}
                    </ol>
                  </nav></body>
                </html>
                """.trimIndent(),
            )
            spine.forEach { href ->
                val isPartTitle = href.startsWith("pt")
                val number = href.substring(2, 4).toInt()
                val title = if (isPartTitle) "Part $number" else "Chapter $number"
                val body = if (isPartTitle) {
                    "<h1>$title</h1>"
                } else {
                    buildString {
                        append("<h1>$title</h1>")
                        repeat(180) { paragraph ->
                            append("<p>$title regression paragraph $paragraph. ")
                            append(
                                "Long chapter content keeps the neighbouring part title far " +
                                    "shorter than one viewport.</p>",
                            )
                        }
                    }
                }
                zip.writeEntry(
                    "OEBPS/$href",
                    """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <html xmlns="http://www.w3.org/1999/xhtml">
                      <head><title>$title</title></head>
                      <body>$body</body>
                    </html>
                    """.trimIndent(),
                )
            }
        }
        return output.toByteArray()
    }

    private fun ZipOutputStream.writeEntry(path: String, contents: String) {
        putNextEntry(ZipEntry(path))
        write(contents.trimStart().toByteArray())
        closeEntry()
    }
}
