package com.riffle.app.harness

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performTouchInput
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.riffle.app.MainActivity
import com.riffle.app.harness.ReaderSemanticMatchers.assertContentDescriptionPresent
import com.riffle.app.harness.ReaderSemanticMatchers.assertInChapter
import com.riffle.app.harness.ReaderSemanticMatchers.assertNoErrorState
import com.riffle.app.harness.ReaderSemanticMatchers.assertRailActiveSegment
import com.riffle.app.harness.ReaderSemanticMatchers.assertTextVisible
import com.riffle.app.harness.ReaderSemanticMatchers.tapReadInDetailScreen
import com.riffle.app.harness.ReaderSemanticMatchers.waitUntilInChapter
import com.riffle.app.harness.ReaderSemanticMatchers.waitUntilRailActiveSegment
import com.riffle.core.database.RiffleDatabaseAccess
import com.riffle.core.database.clearAllTables
import com.riffle.core.domain.LocalStore
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.qualifier.named
import org.koin.test.KoinTest
import org.koin.test.inject

@RunWith(AndroidJUnit4::class)
class EpubHarnessTest : KoinTest {

    @get:Rule val composeTestRule = createAndroidComposeRule<MainActivity>()

    val database: RiffleDatabaseAccess by inject()
    val epubCacheStore: LocalStore by inject(named("epubCacheStore"))

    private val stubServer = StubAbsServer()

    @Before
    fun setUp() {
        stubServer.start()
        database.clearAllTables()
        epubCacheStore.clear()
    }

    @After
    fun tearDown() {
        stubServer.shutdown()
        // Let Readium's last composition/layout cycle settle before destroying the Activity.
        // scenario.close() disposes the composition on the lifecycle backward pass; if a Readium
        // WebView recomposition is still mid-flight the LayoutNode detach races and crashes the run
        // with "Cannot detach node that is already detached!" (flaked progressSyncSendsBookWideFraction
        // on CI). Same settle-before-close guard AnnotationFocusHarnessTest already uses.
        Thread.sleep(2000)
        // Close the Activity explicitly so Fragment.onDestroy() fires before the next test
        // launches a new Activity, letting Readium's DataStore coroutine scope cancel and
        // deregister from the DataStore registry (async cancellation).
        composeTestRule.activityRule.scenario.close()
        // Suggest GC after closing the activity to help reclaim WebView memory before the
        // next test's Activity starts. Without this, 6 back-to-back E2E reader tests
        // accumulate enough Java heap to OOM on the 512MB-capped emulator.
        Runtime.getRuntime().gc()
        Thread.sleep(400)
        // Clear DB after closing the activity so the next test's activity starts with an
        // empty DB. Without this, HomeScreen.LaunchedEffect can read stale server data
        // before setUp()'s clearAllTables() runs and navigate to the wrong screen.
        database.clearAllTables()
    }

    @Test
    fun opensEpubViaSeriesNavigationAndShowsReaderWithoutError() {
        addServerAndBrowseLibrary()

        // Wait for All Books items to appear before switching to Series. The initial-sync DB
        // write and the series fetch both use Room's single-writer; waiting here ensures the
        // write lock is free before the series request lands, eliminating the contention that
        // caused 60s–90s timeouts on loaded CI runners.
        composeTestRule.waitUntil(timeoutMillis = 30_000) {
            composeTestRule.onAllNodesWithContentDescription(StubAbsServer.TEST_ITEM_TITLE).fetchSemanticsNodes().isNotEmpty()
        }

        // Navigate to the Series tab. The library keeps recomposing as items stream in, which
        // can detach the tab's semantics node between resolution and injection ("Failed to
        // inject touch input" on slow emulators) — wait for it and retry once after settling.
        composeTestRule.waitUntil(timeoutMillis = 10_000) {
            composeTestRule.onAllNodesWithContentDescription("Series").fetchSemanticsNodes().isNotEmpty()
        }
        try {
            composeTestRule.onNodeWithContentDescription("Series").performClick()
        } catch (_: AssertionError) {
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithContentDescription("Series").performClick()
        }

        // Library items screen shows the series — tap into it.
        // SeriesGridTile sets contentDescription on the tile and clears text semantics to avoid
        // iOS double-labeling (see comment in LibraryItemsScreen.kt). Use contentDescription.
        composeTestRule.waitUntil(timeoutMillis = 30_000) {
            composeTestRule.onAllNodesWithContentDescription(StubAbsServer.TEST_SERIES_NAME).fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithContentDescription(StubAbsServer.TEST_SERIES_NAME).performClick()

        // Series detail loads — tap the item.
        // 60s: matches the series-list wait above; slow CI runners take >30s to stream and render.
        composeTestRule.waitUntil(timeoutMillis = 60_000) {
            composeTestRule.onAllNodesWithContentDescription(StubAbsServer.TEST_ITEM_TITLE).fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithContentDescription(StubAbsServer.TEST_ITEM_TITLE).performClick()

        assertReaderReady()
    }

    @Test
    fun progressSyncUsesCorrectEndpoint() {
        // Regression: previously synced to /api/session (wrong endpoint); must use PATCH /api/me/progress/:itemId
        addServerAndBrowseLibrary()

        composeTestRule.waitUntil(timeoutMillis = 15_000) {
            composeTestRule.onAllNodesWithContentDescription(StubAbsServer.TEST_STANDALONE_ITEM_TITLE).fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithContentDescription(StubAbsServer.TEST_STANDALONE_ITEM_TITLE).performClick()
        assertReaderReady(StubAbsServer.TEST_STANDALONE_ITEM_TITLE)

        composeTestRule.waitUntil(timeoutMillis = 40_000) {
            stubServer.sessionSyncCount > 0
        }

        val path = stubServer.lastProgressPath
        assert(path == "/api/me/progress/${StubAbsServer.TEST_STANDALONE_ITEM_ID}") {
            "Expected PATCH /api/me/progress/:itemId but got: $path"
        }
    }

    @Test
    fun progressSyncSendsEpubCfiNotJson() {
        // Regression: previously sent Readium Locator JSON as ebookLocation; must send epubcfi(...)
        addServerAndBrowseLibrary()

        composeTestRule.waitUntil(timeoutMillis = 15_000) {
            composeTestRule.onAllNodesWithContentDescription(StubAbsServer.TEST_STANDALONE_ITEM_TITLE).fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithContentDescription(StubAbsServer.TEST_STANDALONE_ITEM_TITLE).performClick()
        assertReaderReady(StubAbsServer.TEST_STANDALONE_ITEM_TITLE)

        // Wait for a sync that carries a real CFI — the immediate sync in openBook() may fire
        // first with an empty location before the Readium navigator emits its first locator.
        composeTestRule.waitUntil(timeoutMillis = 40_000) {
            stubServer.lastProgressBody?.contains("epubcfi(") == true
        }

        val body = stubServer.lastProgressBody
        assert(body != null) { "No progress sync body captured" }
        assert(body!!.contains("\"ebookLocation\":\"epubcfi(")) {
            "Expected ebookLocation to be an epub.js CFI (epubcfi(...)) but body was: $body"
        }
        // CFI must include a content-document path after the indirection operator (!).
        // e.g. epubcfi(/6/2!/4/2) — without it epub.js shows a black screen and can't navigate.
        val cfiMatch = Regex("""epubcfi\(/6/\d+!/\d""").containsMatchIn(body)
        assert(cfiMatch) {
            "epubcfi must have a content-document path after ! (e.g. epubcfi(/6/2!/4/2)) but body was: $body"
        }
        assert(!body.contains("\"href\"")) {
            "ebookLocation must not be a Readium Locator JSON object but body was: $body"
        }
    }

    @Test
    fun progressSyncSendsBookWideFraction() {
        // Regression: previously sent per-chapter progression instead of total book progress.
        // Opening to chapter 1 of the test EPUB, ebookProgress must be in [0, 0.5) — not a large
        // per-chapter fraction that would imply we're near the end of the book.
        addServerAndBrowseLibrary()

        composeTestRule.waitUntil(timeoutMillis = 15_000) {
            composeTestRule.onAllNodesWithContentDescription(StubAbsServer.TEST_STANDALONE_ITEM_TITLE).fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithContentDescription(StubAbsServer.TEST_STANDALONE_ITEM_TITLE).performClick()
        assertReaderReady(StubAbsServer.TEST_STANDALONE_ITEM_TITLE)

        composeTestRule.waitUntil(timeoutMillis = 40_000) {
            stubServer.sessionSyncCount > 0
        }

        val body = stubServer.lastProgressBody
        assert(body != null) { "No progress sync body captured" }
        val progressMatch = Regex(""""ebookProgress":([\d.E+\-]+)""").find(body!!)
        assert(progressMatch != null) { "ebookProgress field not found in body: $body" }
        val progress = progressMatch!!.groupValues[1].toFloat()
        assert(progress in 0f..0.5f) {
            "ebookProgress should be a book-wide fraction near 0 when opening at chapter 1, but was $progress (body: $body)"
        }
    }


    // Reads the navigation-bar inset from the activity's decor view. Returns 0 if the bar
    // is hidden, a positive pixel value otherwise.
    private fun navigationBarInsetPx(): Int {
        var inset = -1
        composeTestRule.activityRule.scenario.onActivity { activity ->
            val raw = activity.window.decorView.rootWindowInsets ?: return@onActivity
            inset = WindowInsetsCompat.toWindowInsetsCompat(raw)
                .getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
        }
        return inset.coerceAtLeast(0)
    }

    // ── Helpers ─────────────────────────────────────────────────────────────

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
        // Use replaceText to overwrite any pre-filled dev credentials from BuildConfig.
        composeTestRule.onNode(hasSetTextAction() and hasText("Source URL")).performTextReplacement(stubServer.baseUrl)
        composeTestRule.onNode(hasSetTextAction() and hasText("Username")).performTextReplacement("testuser")
        composeTestRule.onNode(hasSetTextAction() and hasText("Password")).performTextReplacement("testpass")
        composeTestRule.onNodeWithText("Connect").performClick()
        composeTestRule.waitUntil(timeoutMillis = 15_000) {
            composeTestRule.onAllNodesWithText("Connect anyway").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithText("Connect anyway").performClick()
        // Single-library servers skip SelectLibrariesScreen: commit happens automatically and
        // HomeScreen navigates directly to LibraryItemsScreen. Switch to All Books tab so items are visible.
        composeTestRule.waitUntil(timeoutMillis = 10_000) {
            composeTestRule.onAllNodesWithContentDescription("All Books").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithContentDescription("All Books").performClick()
    }

    private fun assertReaderReady(title: String = StubAbsServer.TEST_ITEM_TITLE) {
        composeTestRule.tapReadInDetailScreen()
        composeTestRule.waitUntil(timeoutMillis = 20_000) {
            composeTestRule.onAllNodesWithTag(ReaderSemanticMatchers.TAG_READER_READY).fetchSemanticsNodes().isNotEmpty() ||
                composeTestRule.onAllNodesWithTag(ReaderSemanticMatchers.TAG_ERROR_STATE).fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.assertNoErrorState()
        composeTestRule.onNodeWithTag(ReaderSemanticMatchers.TAG_READER_READY).assertExists()
    }

    // Taps the reader content to exit immersive mode and reveal the floating TopAppBar,
    // then waits for the Back button to appear. Call this before interacting with toolbar items.
    private fun showTopAppBar() {
        composeTestRule
            .onNodeWithTag(ReaderSemanticMatchers.TAG_READER_READY)
            .performTouchInput { click(Offset(width * 0.5f, height * 0.3f)) }
        composeTestRule.waitUntil(timeoutMillis = 2_000) {
            composeTestRule.onAllNodesWithContentDescription("Back").fetchSemanticsNodes().isNotEmpty()
        }
    }
}
