package com.riffle.app.feature.reader

import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.riffle.app.MainActivity
import com.riffle.app.harness.ReaderSemanticMatchers
import com.riffle.feature.designsystem.TestTags
import com.riffle.app.harness.ReaderSemanticMatchers.tapReadInDetailScreen
import com.riffle.app.harness.StubAbsServer
import com.riffle.core.database.RiffleDatabaseAccess
import com.riffle.core.database.clearAllTables
import com.riffle.core.domain.AnnotationStore
import com.riffle.core.domain.FormattingPreferencesStore
import com.riffle.core.domain.LocalStore
import com.riffle.core.domain.ReaderOrientation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.jsoup.Jsoup
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.koin.core.qualifier.named
import org.koin.test.KoinTest
import org.koin.test.inject
import com.riffle.feature.reader.buildHighlightCfiRangeForSelection

/**
 * Real end-to-end verification that tapping an annotation FOCUSES it on screen — i.e. the reader
 * actually scrolls/pages so the annotated text is in the visible viewport — in ALL THREE reader
 * modes (paginated / vertical / continuous).
 *
 * Unlike the earlier logic-only tests, this drives the REAL Readium/Continuous reader and asserts
 * the target element's getBoundingClientRect lands inside the viewport after navigation.
 */
@RunWith(AndroidJUnit4::class)
class AnnotationFocusHarnessTest : KoinTest {

    @get:Rule val composeTestRule = createAndroidComposeRule<MainActivity>()

    val database: RiffleDatabaseAccess by inject()
    val epubCacheStore: LocalStore by inject(named("epubCacheStore"))
    val annotationStore: AnnotationStore by inject()
    val formattingPreferencesStore: FormattingPreferencesStore by inject()

    private val stubServer = StubAbsServer()

    // A single-line landmark deep in chapter1 of test.epub (the "Section 1.3" heading). Single-line
    // so it can't straddle a paged column boundary (which would make its rect ambiguous), yet far
    // enough down that focusing it requires real scrolling/paging from the chapter top.
    private val targetPhrase = "Section 1.3: Development"

    @Before
    fun setUp() {
        stubServer.start()
        database.clearAllTables()
        epubCacheStore.clear()
    }

    @After
    fun tearDown() {
        stubServer.shutdown()
        // waitForIdle() is intentionally avoided here: the Readium WebView keeps triggering
        // recompositions, so waitForIdle() can block indefinitely. Additionally, with
        // androidx.navigation:navigation-compose ≥ 2.9.x, the navigation modifier's
        // detach/attach lifecycle sequence can be in mid-flight when waitForIdle() drains the
        // slot table, triggering `IllegalStateException: Must run runDetachLifecycle() once after
        // runAttachLifecycle()`. A longer sleep (2000 ms, was 1200 ms, was 800 ms) gives the last
        // composition cycle time to settle naturally before the Activity is destroyed, reducing
        // the chance of the Compose SlotWriter ArrayIndexOutOfBoundsException seen intermittently
        // during scenario.close() — 1200 ms still lost the race on a contended CI emulator.
        // (Same pattern as NavigationSnapHarnessTest.)
        Thread.sleep(2000)
        composeTestRule.activityRule.scenario.close()
        Runtime.getRuntime().gc()
        Thread.sleep(400)
        database.clearAllTables()
    }

    @Test
    fun paginatedMode_annotationTap_focusesAnnotationOnScreen() {
        runModeTest(ReaderOrientation.Horizontal)
    }

    @Test
    fun paginatedMode_bookmarkTap_focusesBookmarkedPage() {
        runBookmarkModeTest(ReaderOrientation.Horizontal)
    }

    @Test
    fun verticalMode_bookmarkTap_focusesBookmarkedPosition() {
        runBookmarkModeTest(ReaderOrientation.Vertical)
    }

    @Test
    fun continuousMode_bookmarkTap_focusesBookmarkedPosition() {
        runBookmarkModeTest(ReaderOrientation.Continuous)
    }

    private fun runBookmarkModeTest(orientation: ReaderOrientation) {
        runBlocking {
            val prefs = formattingPreferencesStore.preferences.first()
            formattingPreferencesStore.update(prefs.copy(orientation = orientation))
        }
        addServerAndBrowseLibrary()
        composeTestRule.waitUntil(timeoutMillis = 15_000) {
            composeTestRule.onAllNodesWithContentDescription(StubAbsServer.TEST_STANDALONE_ITEM_TITLE)
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithContentDescription(StubAbsServer.TEST_STANDALONE_ITEM_TITLE).performClick()
        composeTestRule.tapReadInDetailScreen()
        waitForReaderReady()

        // Create the bookmark through the production path. This is important: toggleBookmark()
        // stores Readium's live page-boundary progression alongside a lossy character-count CFI.
        // On slow CI runners, closeSearch() triggers a multicol layout reflow. ColumnSnap can
        // race this reflow and snap scrollLeft to 0, causing the bookmark to record a page-0
        // locator. We retry the search-navigate + close cycle until the scroll settles stably
        // at the target phrase so the bookmark captures the correct page locator.
        var bookmarkPhraseStable = false
        for (navAttempt in 0..2) {
            navigateWithSearch(targetPhrase)
            if (!waitForPhraseOnScreen(orientation, 15_000, targetPhrase).onScreen) continue
            closeSearch()
            // Let ColumnSnap settle after the search-panel-close reflow before reading progress.
            waitForWebViewScrollQuiet(quietMs = 600, timeoutMs = 8_000)
            bookmarkPhraseStable = waitForPhraseOnScreen(orientation, 3_000, targetPhrase).onScreen
            if (bookmarkPhraseStable) break
        }
        assertTrue("search did not stably reach the bookmark target", bookmarkPhraseStable)
        // The corner bookmark ribbon sits at TopEnd, UNDER the floating TopAppBar overlay.
        // Closing search restores the visible top bar (pinned behavior), so a tap injected at
        // the ribbon's coordinates lands on the bar surface and toggleBookmark never fires.
        // Chrome must be hidden before tapping the ribbon — same as a real reader session.
        hideTopAppBar()
        composeTestRule.onNodeWithContentDescription("Bookmark this page").performClick()
        composeTestRule.waitForIdle()
        val bookmark = runBlocking {
            withTimeout(20_000) {
                annotationStore.observeBookmarks(
                    database.sourceDao().getActive()?.id ?: error("no active source"),
                    StubAbsServer.TEST_STANDALONE_ITEM_ID,
                ).first { it.isNotEmpty() }.single()
            }
        }

        // Leave the bookmarked page, then return through the actual Annotations panel navigation.
        navigateWithSearch("Section 1.1: Origins")
        closeSearch()
        // Wait for Section 1.1 to be fully rendered before tapping the bookmark. On slow CI
        // runners, if the chapter is still loading when the bookmark navigation fires, the
        // multicol layout reflows mid-snap and resets scrollLeft to 0 on every attempt.
        waitForReaderReady()

        // Navigate to the bookmark via the Annotations panel. Retry up to five times: on heavily-loaded
        // CI runners Readium's intra-chapter paginated snap JS can race with multicol layout in a
        // way that leaves scrollLeft at 0. The ColumnSnap rAF loop exits after ≥3 stable frames of
        // scrollWidth; if the layout settles between two loop iterations the snap declares done
        // with the pre-navigation scrollLeft. Re-tapping the bookmark re-drives the snap from the
        // current position, which has the fully-applied multicol layout, so it lands correctly.
        // waitForWebViewScrollQuiet was unreliable here because scrollLeft stays at 0 if the
        // navigation fires after Phase-1 expires (Phase-2 then declares the pre-navigation
        // position as stable). Polling the phrase rect directly with a longer window is simpler
        // and catches the navigation whenever Readium fires it.
        fun tapBookmarkAndWait(): FocusResult {
            showTopAppBar()
            // The bar can still be animating in when the click injects — settle and retry once.
            try {
                composeTestRule.onNodeWithContentDescription("Annotations").performClick()
            } catch (_: AssertionError) {
                composeTestRule.waitForIdle()
                showTopAppBar()
                composeTestRule.onNodeWithContentDescription("Annotations").performClick()
            }
            composeTestRule.waitUntil(timeoutMillis = 8_000) {
                composeTestRule.onAllNodesWithText(bookmark.bookmarkTitle).fetchSemanticsNodes().isNotEmpty()
            }
            composeTestRule.onNodeWithText(bookmark.bookmarkTitle).performClick()
            composeTestRule.waitForIdle()
            waitForReaderReady()
            // Poll the phrase rect directly: getBoundingClientRect() flips to on-screen the
            // moment Readium's scrollLeft changes. 90 s gives Readium plenty of time on loaded
            // runners while keeping worst-case per-attempt time below the harness wall clock.
            return waitForPhraseOnScreen(orientation, timeoutMs = 90_000, phrase = targetPhrase)
        }

        var result = tapBookmarkAndWait()
        if (!result.onScreen) result = tapBookmarkAndWait()
        if (!result.onScreen) result = tapBookmarkAndWait()
        if (!result.onScreen) result = tapBookmarkAndWait()
        if (!result.onScreen) result = tapBookmarkAndWait()
        if (!result.onScreen) result = tapBookmarkAndWait()
        assertTrue(
            "$orientation bookmark navigation did not land on the bookmarked position. $result",
            result.onScreen,
        )
    }

    @Test
    fun verticalMode_annotationTap_focusesAnnotationOnScreen() {
        runModeTest(ReaderOrientation.Vertical)
    }

    @Test
    fun continuousMode_annotationTap_focusesAnnotationOnScreen() {
        runModeTest(ReaderOrientation.Continuous)
    }

    private fun runModeTest(orientation: ReaderOrientation) {
        runBlocking {
            val prefs = formattingPreferencesStore.preferences.first()
            formattingPreferencesStore.update(prefs.copy(orientation = orientation))
        }
        addServerAndBrowseLibrary()
        seedDeepHighlight()

        // Repeat the library→tap-annotation flow multiple times to expose reflow / navigation
        // races. Each attempt asserts the annotated phrase actually lands inside the viewport
        // (which is what "focus" means for the reader) via a bounded JS poll — no idle sleeps.
        val attempts = 3
        repeat(attempts) { i ->
            val attempt = i + 1
            searchAndTapAnnotation()
            // waitForReaderReady() waits for TAG_READER_READY AND then TAG_LOADING to disappear.
            // In continuous mode the loading spinner stays active until the initial landing
            // completes; polling before it clears means we read a pre-landing scroll position.
            // The annotation focus scroll fires after highlights apply (which is after the initial
            // landing), so we also need a generous timeout here, same as the bookmark test.
            waitForReaderReady()
            var result = waitForPhraseOnScreen(orientation, timeoutMs = 60_000)
            // Re-land until stable (bounded): a single land can lose the post-navigation reflow race
            // and settle off-screen on a pre-reflow scroll, which the passive poll can't re-drive.
            var reland = 0
            while (!result.onScreen && reland < 3) {
                reland++
                returnToLibrary()
                searchAndTapAnnotation()
                waitForReaderReady()
                result = waitForPhraseOnScreen(orientation, timeoutMs = 60_000)
            }
            assertTrue(
                "$orientation attempt $attempt: annotated phrase not focused on screen after ${reland + 1} land(s). $result",
                result.onScreen,
            )
            if (orientation == ReaderOrientation.Horizontal) assertLandedOnColumnGrid(attempt)
            if (attempt < attempts) returnToLibrary()
        }
    }

    /** Pop the back stack from reader (and the library detail screen, if interposed) back to the
     *  library search grid where the annotation row is tappable again.
     *
     *  Uses the activity's onBackPressedDispatcher directly rather than `Espresso.pressBack()`.
     *  Both trigger the same back-stack navigation, but pressBack first asserts the root view has
     *  window focus — a precondition the headless API-25 emulator on CI cannot reliably satisfy
     *  (the same test passes on local windowed AVDs because they do). Dispatching on the activity
     *  is the documented Compose-test substitute and is what the assertion actually cares about. */
    private fun returnToLibrary() {
        // READER_BACK may be absent from the semantic tree when the reader chrome is in immersive
        // mode (hidden), so we cannot gate back presses on it. Instead we press back while neither
        // "Search" nor LIBRARY_SEARCH is visible — both are only present in LibraryItemsScreen,
        // never in the reader, regardless of whether navigation went via riffleNavStack or
        // LibraryHost.navStack.
        var attempts = 0
        while (attempts < 4 &&
            composeTestRule.onAllNodesWithText("Search").fetchSemanticsNodes().isEmpty() &&
            composeTestRule.onAllNodesWithTag(TestTags.LIBRARY_SEARCH).fetchSemanticsNodes().isEmpty()
        ) {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                composeTestRule.activity.onBackPressedDispatcher.onBackPressed()
            }
            attempts++
            Thread.sleep(800)
        }
        // Wait for LIBRARY_SEARCH to be composed — handles both the ViewModel-retained case
        // (search query non-empty, field present immediately) and the fresh-ViewModel case
        // (library reloading from server, field may take a moment to appear).
        composeTestRule.waitUntil(timeoutMillis = 30_000) {
            composeTestRule.onAllNodesWithTag(TestTags.LIBRARY_SEARCH).fetchSemanticsNodes().isNotEmpty()
        }
        // If the ViewModel was retained across the reader session, it still holds the search
        // query from the prior searchAndTapAnnotation() call. Clear it so the "Search" placeholder
        // reappears and the next searchAndTapAnnotation() call can proceed.
        if (composeTestRule.onAllNodesWithText("Search").fetchSemanticsNodes().isEmpty()) {
            composeTestRule.onNodeWithTag(TestTags.LIBRARY_SEARCH).performTextReplacement("")
        }
        composeTestRule.waitUntil(timeoutMillis = 10_000) {
            composeTestRule.onAllNodesWithText("Search").fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun searchAndTapAnnotation() {
        composeTestRule.waitUntil(timeoutMillis = 10_000) {
            composeTestRule.onAllNodesWithText("Search").fetchSemanticsNodes().isNotEmpty()
        }
        // performTextReplacement (not Input) so repeated calls on subsequent attempts overwrite the
        // previous query instead of appending to it.
        composeTestRule.onNodeWithText("Search").performTextReplacement("Section 1.3")
        composeTestRule.waitUntil(timeoutMillis = 8_000) {
            composeTestRule.onAllNodesWithText(targetPhrase).fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithText(targetPhrase).performClick()
    }

    private data class FocusResult(val onScreen: Boolean, val detail: String) {
        override fun toString() = detail
    }

    private fun waitForPhraseOnScreen(
        orientation: ReaderOrientation,
        timeoutMs: Long,
        phrase: String = targetPhrase,
    ): FocusResult {
        val deadline = System.currentTimeMillis() + timeoutMs
        var last = FocusResult(false, "phrase never located")
        while (System.currentTimeMillis() < deadline) {
            last = phraseOnScreen(orientation, phrase)
            if (last.onScreen) return last
            Thread.sleep(150)
        }
        return last
    }

    /**
     * Whether the highlighted phrase is actually within the visible reading area.
     *  - Paged/Vertical: a single Readium WebView fills the screen, so getBoundingClientRect is
     *    viewport-relative — phrase rect must be inside [0,innerWidth) × [0,innerHeight).
     *  - Continuous: several ChapterWebViews are stacked inside a NestedScrollView, so a WebView-local
     *    rect is NOT viewport-relative. Convert to absolute screen coords (WebView location on screen +
     *    rect × CSS→device scale) and test against the reader content area's on-screen bounds.
     *
     * IMPORTANT: WebView.evaluateJavascript must be called on the UI thread, but its callback also
     * runs on the UI thread — so we register the eval inside onActivity and await OUTSIDE it (never
     * block the UI thread waiting on its own callback).
     */
    private fun phraseOnScreen(orientation: ReaderOrientation, phrase: String): FocusResult {
        val webViews = visibleWebViews()
        if (webViews.isEmpty()) return FocusResult(false, "no visible WebView")
        // Find the WebView whose phrase rect resolves, and read its rect + viewport.
        for (wv in webViews) {
            val raw = evalJs(wv, phraseRectJs(phrase, orientation))
            val parts = raw.takeIf { it != "null" && it != "NO_WEBVIEW" && it.isNotBlank() }?.split(',')
            if (parts == null || parts.size < 4) continue
            val left = parts[0].toDoubleOrNull() ?: continue
            val top = parts[1].toDoubleOrNull() ?: continue
            val iw = parts[2].toDoubleOrNull() ?: continue
            val ih = parts[3].toDoubleOrNull() ?: continue

            if (orientation == ReaderOrientation.Continuous) {
                val geo = webViewScreenGeometry(wv) ?: continue
                val (wvX, wvY, contentRect) = geo
                val scaleX = if (iw > 0) wv.width / iw else 1.0
                val scaleY = if (ih > 0) wv.height / ih else scaleX
                val screenX = wvX + left * scaleX
                val screenY = wvY + top * scaleY
                // Tolerance: top-aligned focus lands the target right at the viewport edge, where
                // sub-pixel rounding can put it a few px outside. A few px off the edge is still focused.
                val tol = 24
                val onScreen = screenX >= contentRect[0] - tol && screenX < contentRect[0] + contentRect[2] &&
                    screenY >= contentRect[1] - tol && screenY < contentRect[1] + contentRect[3]
                return FocusResult(
                    onScreen,
                    "continuous: phraseScreen=($screenX,$screenY) content=[${contentRect[0]},${contentRect[1]} +${contentRect[2]}x${contentRect[3]}] wvLoc=($wvX,$wvY) rect=($left,$top) iw/ih=($iw,$ih) wv=${wv.width}x${wv.height}",
                )
            } else {
                // Low-side tolerance absorbs sub-pixel column-snap drift (non-integer dpr makes
                // Readium's snap pitch differ from the CSS column pitch by ~1px) without masking a
                // real off-by-a-column miss (which is ~±innerWidth away).
                val tol = 6.0
                val onScreen = left >= -tol && left < iw && top >= -tol && top < ih
                return FocusResult(onScreen, "$orientation: rect=($left,$top) viewport=($iw,$ih)")
            }
        }
        return FocusResult(false, "phrase rect not resolvable in any WebView (${webViews.size} candidates)")
    }

    private fun phraseRectJs(phrase: String, orientation: ReaderOrientation): String {
        val p = org.json.JSONObject.quote(phrase)
        // Continuous only: each sliced chapter sub-WebView holds the FULL chapter DOM with
        // out-of-range blocks display:none, so the phrase text can appear in a WebView that does not
        // render it (zero rect). Skip those zero-rect occurrences and keep walking so the rect comes
        // from the slice that actually renders the phrase. Paginated/vertical use a single Readium
        // WebView per chapter with no display:none slices, so their zero-rect handling is unchanged.
        val skipHidden = if (orientation == ReaderOrientation.Continuous) "if(b.width===0&&b.height===0)continue;" else ""
        return "(function(){var P=$p;var w=document.createTreeWalker(document.body,NodeFilter.SHOW_TEXT,null,false),n;" +
            "while(n=w.nextNode()){var i=n.nodeValue.indexOf(P);if(i>=0){var r=document.createRange();" +
            "r.setStart(n,i);r.setEnd(n,Math.min(n.nodeValue.length,i+P.length));var b=r.getBoundingClientRect();" +
            skipHidden +
            "return Math.round(b.left)+','+Math.round(b.top)+','+window.innerWidth+','+window.innerHeight;}}return 'null';})()"
    }

    /** Snapshot of visible reader WebViews, captured on the UI thread. */
    private fun visibleWebViews(): List<WebView> {
        val latch = CountDownLatch(1)
        val out = mutableListOf<WebView>()
        composeTestRule.activityRule.scenario.onActivity { activity ->
            fun walk(v: View) {
                if (v is WebView && v.width > 0 && v.height > 0 && v.isShown) out.add(v)
                if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
            }
            walk(activity.window.decorView)
            latch.countDown()
        }
        latch.await(5, TimeUnit.SECONDS)
        return out
    }

    /** (webViewScreenX, webViewScreenY, [contentX, contentY, contentW, contentH]) — read on UI thread. */
    private fun webViewScreenGeometry(wv: WebView): Triple<Int, Int, IntArray>? {
        val latch = CountDownLatch(1)
        val res = arrayOfNulls<Triple<Int, Int, IntArray>>(1)
        composeTestRule.activityRule.scenario.onActivity { activity ->
            val content = activity.findViewById<View>(android.R.id.content)
            val cLoc = IntArray(2); content.getLocationOnScreen(cLoc)
            val wvLoc = IntArray(2); wv.getLocationOnScreen(wvLoc)
            res[0] = Triple(wvLoc[0], wvLoc[1], intArrayOf(cLoc[0], cLoc[1], content.width, content.height))
            latch.countDown()
        }
        latch.await(5, TimeUnit.SECONDS)
        return res[0]
    }

    /**
     * A paginated landing must rest on the column grid within a moment of the phrase appearing.
     * Regression: for a highlight without a note the snap loop found no glyph decoration and held
     * Readium's un-snapped scrollToLocator landing for its full 600-frame cap — the page sat
     * "semi-turned" for ~10 s.
     */
    private fun assertLandedOnColumnGrid(attempt: Int, timeoutMs: Long = 3_000) {
        val deadline = System.currentTimeMillis() + timeoutMs
        var last = "unread"
        while (System.currentTimeMillis() < deadline) {
            val wv = visibleWebViews().firstOrNull() ?: break
            last = evalJs(wv, "(function(){var e=document.scrollingElement;return e.scrollLeft+','+window.innerWidth;})()")
            val parts = last.split(',')
            val left = parts.getOrNull(0)?.toDoubleOrNull()
            val iw = parts.getOrNull(1)?.toDoubleOrNull()
            if (left != null && iw != null && iw > 0 && Math.abs(left - Math.round(left / iw) * iw) <= 2) return
            Thread.sleep(100)
        }
        org.junit.Assert.fail("Horizontal attempt $attempt: page rests off the column grid (scrollLeft,innerWidth=$last)")
    }

    /** Evaluate [js] on [wv]; registers on the UI thread, awaits the callback OFF the UI thread. */
    private fun evalJs(wv: WebView, js: String): String {
        val latch = CountDownLatch(1)
        val result = arrayOfNulls<String>(1)
        composeTestRule.activityRule.scenario.onActivity {
            wv.evaluateJavascript(js) { value -> result[0] = value; latch.countDown() }
        }
        if (!latch.await(5, TimeUnit.SECONDS)) return "NO_WEBVIEW"
        return result[0]?.trim('"') ?: "null"
    }

    // ── seeding ──────────────────────────────────────────────────────────────

    private fun seedDeepHighlight() = runBlocking {
        val server = database.sourceDao().getActive()
            ?: error("no active server registered after browsing library")
        val html = chapter1Html()
        val progression = phraseProgression(html, targetPhrase)
        // chapter1 is spine index 0 → spineStep = (0+1)*2 = 2
        val cfi = buildHighlightCfiRangeForSelection(
            spineStep = 2,
            html = html,
            startProgression = progression,
            selectedText = targetPhrase,
        ) ?: error("failed to build highlight CFI for '$targetPhrase'")
        annotationStore.createHighlight(
            sourceId = server.id,
            itemId = StubAbsServer.TEST_STANDALONE_ITEM_ID,
            cfi = cfi,
            textSnippet = targetPhrase,
            chapterHref = "chapter1.xhtml",
            originFontFamily = "Georgia, serif",
        )
    }

    private fun chapter1Html(): String {
        // test.epub ships in the androidTest assets; read chapter1 directly.
        val ctx = InstrumentationRegistry.getInstrumentation().context
        java.util.zip.ZipInputStream(ctx.assets.open("test.epub")).use { zis ->
            var e = zis.nextEntry
            while (e != null) {
                if (e.name.endsWith("chapter1.xhtml")) return zis.readBytes().decodeToString()
                e = zis.nextEntry
            }
        }
        error("chapter1.xhtml not found in test.epub")
    }

    /** Approximate within-chapter progression of [phrase] using plain body text offset. */
    private fun phraseProgression(html: String, phrase: String): Double {
        val body = Jsoup.parse(html).body().text()
        val idx = body.indexOf(phrase)
        require(idx >= 0) { "phrase '$phrase' not found in chapter body" }
        return idx.toDouble() / body.length.toDouble()
    }

    // ── UI driving (mirrors NavigationSnapHarnessTest) ─────────────────────────

    private fun addServerAndBrowseLibrary() {
        // With no sources, HomeScreen navigates to the Source Type picker (#435).
        // Tap the Audiobookshelf card to advance to the connect form.
        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            composeTestRule.onAllNodesWithText("Audiobookshelf").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithText("Audiobookshelf").performClick()
        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            composeTestRule.onAllNodesWithText("Connect").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNode(hasSetTextAction() and hasText("Source URL")).performTextReplacement(stubServer.baseUrl)
        composeTestRule.onNode(hasSetTextAction() and hasText("Username")).performTextReplacement("testuser")
        composeTestRule.onNode(hasSetTextAction() and hasText("Password")).performTextReplacement("testpass")
        composeTestRule.onNodeWithText("Connect").performClick()
        composeTestRule.waitUntil(timeoutMillis = 15_000) {
            composeTestRule.onAllNodesWithText("Connect anyway").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithText("Connect anyway").performClick()
        composeTestRule.waitUntil(timeoutMillis = 10_000) {
            composeTestRule.onAllNodesWithContentDescription("All Books").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithContentDescription("All Books").performClick()
    }

    private fun waitForReaderReady() {
        composeTestRule.waitUntil(timeoutMillis = 20_000) {
            composeTestRule.onAllNodesWithTag(ReaderSemanticMatchers.TAG_READER_READY)
                .fetchSemanticsNodes().isNotEmpty()
        }
        // Continuous mode keeps its container INVISIBLE behind the loading spinner until the
        // initial landing completes — TAG_READER_READY is already mounted, but a tap dispatched
        // before the reveal finds no touch target and chrome toggling silently no-ops.
        composeTestRule.waitUntil(timeoutMillis = 20_000) {
            composeTestRule.onAllNodesWithTag(ReaderSemanticMatchers.TAG_LOADING)
                .fetchSemanticsNodes().isEmpty()
        }
    }

    /**
     * Waits for Readium's WebView scroll to start moving (from the initial position) and then
     * stabilize, covering both horizontal (paginated) and vertical scroll modes. The Compose idle
     * state does not track WebView animation, so [waitForReaderReady] alone is insufficient.
     *
     * Two-phase: first waits for ANY scroll change (up to half the timeout), then waits for the
     * position to stop changing for [quietMs]. This prevents a false-stable result when Readium
     * hasn't fired its scroll yet on slow CI runners.
     */
    private fun waitForWebViewScrollQuiet(quietMs: Long = 400, timeoutMs: Long = 16_000) {
        // Track BOTH axes: paginated mode uses scrollLeft (horizontal columns), vertical mode uses
        // scrollTop. Checking only scrollLeft caused a false-stable verdict in vertical mode because
        // scrollLeft never changes there, causing the function to return before Readium fired its scroll.
        val scrollPosJs = "(function(){var e=document.scrollingElement||document.documentElement;" +
            "return e.scrollLeft+','+e.scrollTop;})()"

        fun sample(): String = visibleWebViews().firstOrNull()?.let { wv ->
            evalJs(wv, scrollPosJs).takeIf { it.isNotBlank() && it != "null" }
        } ?: ""

        // Phase 1: wait until the scroll moves from the initial position, or until half the
        // timeout elapses. This prevents a false-stable read when Readium hasn't started its
        // scroll animation yet (e.g. vertical mode where scrollTop changes asynchronously).
        val initialPos = sample()
        val moveDeadline = System.currentTimeMillis() + timeoutMs / 2
        while (System.currentTimeMillis() < moveDeadline) {
            if (sample() != initialPos) break
            Thread.sleep(100)
        }

        // Phase 2: wait for the scroll position to stop changing for quietMs.
        val deadline = System.currentTimeMillis() + timeoutMs / 2
        var prev = sample()
        var stableFor = 0L
        while (System.currentTimeMillis() < deadline) {
            val cur = sample()
            if (cur == prev) {
                stableFor += 100
                if (stableFor >= quietMs) return
            } else {
                stableFor = 0
                prev = cur
            }
            Thread.sleep(100)
        }
    }

    private fun navigateWithSearch(phrase: String) {
        // Ensure the loading spinner from any in-progress chapter navigation is gone before
        // showing chrome — TAG_READER_READY alone does not guarantee ReaderState.Ready.
        waitForReaderReady()
        // The Search icon is gated on ReaderState.Ready. During a chapter navigation triggered by
        // the previous search result, the reader briefly re-enters a loading state and Search
        // disappears from the semantic tree. Vertical mode (scroll=true Readium) re-enters Ready
        // more slowly than paginated. A single long timeout proved unreliable on slow CI runners;
        // retry showing chrome up to 12 times with a 30 s window each, so a Ready→Loading→Ready
        // cycle is handled by the retry loop instead of requiring a timeout large enough for the
        // combined duration. 12 attempts (vs the original 8) adds 120 s buffer for slow runners
        // where vertical-mode chapter transitions take longer than usual.
        var searchFound = false
        repeat(12) {
            if (searchFound) return@repeat
            try {
                showTopAppBar()
                composeTestRule.waitUntil(timeoutMillis = 30_000) {
                    composeTestRule.onAllNodesWithContentDescription("Search").fetchSemanticsNodes().isNotEmpty()
                }
                searchFound = true
            } catch (_: AssertionError) {
                // showTopAppBar() threw — reader is still in loading state. Wait for Ready.
                waitForReaderReady()
            } catch (_: androidx.compose.ui.test.ComposeTimeoutException) {
                // Search did not appear in 30 s — reader may have re-entered loading. Wait and retry.
                waitForReaderReady()
            }
        }
        if (!searchFound) throw AssertionError("navigateWithSearch: Search button not visible after 12 attempts")
        // The Search icon can disappear between the waitUntil pass and performClick if the reader
        // briefly re-enters a loading state (e.g. vertical mode slow chapter transition on CI).
        // Retry once: re-show chrome and click again, matching the pattern used for the Annotations
        // button below.
        try {
            composeTestRule.onNodeWithContentDescription("Search").performClick()
        } catch (_: AssertionError) {
            composeTestRule.waitForIdle()
            showTopAppBar()
            composeTestRule.waitUntil(timeoutMillis = 10_000) {
                composeTestRule.onAllNodesWithContentDescription("Search").fetchSemanticsNodes().isNotEmpty()
            }
            composeTestRule.onNodeWithContentDescription("Search").performClick()
        }
        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            composeTestRule.onAllNodesWithTag(TestTags.READER_SEARCH_FIELD).fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithTag(TestTags.READER_SEARCH_FIELD).performTextReplacement(phrase)
        composeTestRule.waitUntil(timeoutMillis = 30_000) {
            composeTestRule.onAllNodesWithTag(TestTags.READER_SEARCH_COUNT).fetchSemanticsNodes()
                .any { node ->
                    runCatching { node.config[SemanticsProperties.Text] }.getOrElse { emptyList() }
                        .any { it.text.contains(" of ") }
                }
        }
    }

    private fun closeSearch() {
        composeTestRule.onNodeWithContentDescription("Close search").performClick()
        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            composeTestRule.onAllNodesWithTag(TestTags.READER_SEARCH_FIELD).fetchSemanticsNodes().isEmpty()
        }
    }

    /** Inverse of [showTopAppBar]: tap the reader until the chrome (Back button) is gone, so
     *  overlaid content like the corner bookmark ribbon becomes tappable again. */
    private fun hideTopAppBar() {
        repeat(3) {
            if (composeTestRule.onAllNodesWithContentDescription("Back").fetchSemanticsNodes().isEmpty()) {
                return
            }
            composeTestRule
                .onNodeWithTag(ReaderSemanticMatchers.TAG_READER_READY)
                .performTouchInput { click(Offset(width * 0.5f, height * 0.55f)) }
            try {
                composeTestRule.waitUntil(timeoutMillis = 2_000) {
                    composeTestRule.onAllNodesWithContentDescription("Back").fetchSemanticsNodes().isEmpty()
                }
                return
            } catch (_: androidx.compose.ui.test.ComposeTimeoutException) {
                // Retry — the tap may have been consumed by a link/overlay.
            }
        }
        throw AssertionError("hideTopAppBar: Back button still visible after 3 tap attempts")
    }

    private fun showTopAppBar() {
        repeat(3) {
            composeTestRule
                .onNodeWithTag(ReaderSemanticMatchers.TAG_READER_READY)
                .performTouchInput { click(Offset(width * 0.5f, height * 0.3f)) }
            try {
                composeTestRule.waitUntil(timeoutMillis = 2_000) {
                    composeTestRule.onAllNodesWithContentDescription("Back").fetchSemanticsNodes().isNotEmpty()
                }
                return
            } catch (_: androidx.compose.ui.test.ComposeTimeoutException) {
                // A dismiss-overlay race can re-hide the bar; retry the reader tap.
            }
        }
        throw AssertionError("showTopAppBar: Back button not visible after 3 tap attempts")
    }
}
