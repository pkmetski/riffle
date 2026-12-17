package com.riffle.app.harness

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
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
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.riffle.app.MainActivity
import com.riffle.feature.designsystem.TestTags
import com.riffle.app.harness.ReaderSemanticMatchers.assertNoErrorState
import com.riffle.app.harness.ReaderSemanticMatchers.tapReadInDetailScreen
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
class SearchHarnessTest : KoinTest {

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
        // Settle Readium's last composition before Activity destroy, else scenario.close() can crash
        // the run with "Cannot detach node that is already detached!" (same guard as AnnotationFocusHarnessTest).
        Thread.sleep(2000)
        composeTestRule.activityRule.scenario.close()
        Thread.sleep(400)
        database.clearAllTables()
    }

    @Test
    fun searchOpensThenShowsResultsWithWorkingPrevNextNavigation() {
        addServerAndBrowseLibrary()

        composeTestRule.waitUntil(timeoutMillis = 15_000) {
            composeTestRule.onAllNodesWithContentDescription(StubAbsServer.TEST_STANDALONE_ITEM_TITLE).fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithContentDescription(StubAbsServer.TEST_STANDALONE_ITEM_TITLE).performClick()
        assertReaderReady()

        showTopAppBar()
        // The Search icon can disappear between the waitUntil pass and performClick if the reader
        // chrome re-hides on a slow runner. Retry: re-show the chrome, re-find, and click again —
        // same resilience as AnnotationFocusHarnessTest.navigateWithSearch.
        var searchClicked = false
        repeat(4) {
            if (searchClicked) return@repeat
            try {
                composeTestRule.waitUntil(timeoutMillis = 5_000) {
                    composeTestRule.onAllNodesWithContentDescription("Search").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithContentDescription("Search").performClick()
                searchClicked = true
            } catch (_: androidx.compose.ui.test.ComposeTimeoutException) {
                showTopAppBar()
            } catch (_: AssertionError) {
                composeTestRule.waitForIdle()
                showTopAppBar()
            }
        }
        if (!searchClicked) throw AssertionError("Search button not clickable after 4 attempts")

        // Search field must appear
        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            composeTestRule.onAllNodesWithTag(TestTags.READER_SEARCH_FIELD).fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithTag(TestTags.READER_SEARCH_FIELD).assertIsDisplayed()

        // Type a term that appears multiple times across all chapters ("Section" → 9 occurrences)
        composeTestRule.onNodeWithTag(TestTags.READER_SEARCH_FIELD).performTextInput("Section")

        // Wait until results appear — count text changes from "" to "1 of N"
        composeTestRule.waitUntil(timeoutMillis = 30_000) {
            val nodes = composeTestRule.onAllNodesWithTag(TestTags.READER_SEARCH_COUNT).fetchSemanticsNodes()
            nodes.isNotEmpty() && nodes.any { node ->
                runCatching { node.config[SemanticsProperties.Text] }.getOrElse { emptyList() }
                    .any { it.text.contains(" of ") }
            }
        }

        // At the first result: prev is disabled, next is enabled
        composeTestRule.onNodeWithTag(TestTags.READER_SEARCH_PREV).assertIsNotEnabled()
        composeTestRule.onNodeWithTag(TestTags.READER_SEARCH_NEXT).assertIsEnabled()

        // Navigate to the next result
        composeTestRule.onNodeWithTag(TestTags.READER_SEARCH_NEXT).performClick()

        // Count must now show "2 of N"
        composeTestRule.waitUntil(timeoutMillis = 10_000) {
            composeTestRule.onAllNodesWithTag(TestTags.READER_SEARCH_COUNT).fetchSemanticsNodes()
                .any { node ->
                    runCatching { node.config[SemanticsProperties.Text] }.getOrElse { emptyList() }
                        .any { it.text.startsWith("2 of ") }
                }
        }

        // Both prev and next are now enabled
        composeTestRule.onNodeWithTag(TestTags.READER_SEARCH_PREV).assertIsEnabled()
        composeTestRule.onNodeWithTag(TestTags.READER_SEARCH_NEXT).assertIsEnabled()

        // Navigate back to the first result
        composeTestRule.onNodeWithTag(TestTags.READER_SEARCH_PREV).performClick()

        composeTestRule.waitUntil(timeoutMillis = 10_000) {
            composeTestRule.onAllNodesWithTag(TestTags.READER_SEARCH_COUNT).fetchSemanticsNodes()
                .any { node ->
                    runCatching { node.config[SemanticsProperties.Text] }.getOrElse { emptyList() }
                        .any { it.text.startsWith("1 of ") }
                }
        }

        composeTestRule.assertNoErrorState()
    }

    @Test
    fun closingSearchRestoresNormalTopAppBar() {
        addServerAndBrowseLibrary()

        composeTestRule.waitUntil(timeoutMillis = 15_000) {
            composeTestRule.onAllNodesWithContentDescription(StubAbsServer.TEST_STANDALONE_ITEM_TITLE).fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithContentDescription(StubAbsServer.TEST_STANDALONE_ITEM_TITLE).performClick()
        assertReaderReady()

        tapTopBarAction("Search")

        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            composeTestRule.onAllNodesWithTag(TestTags.READER_SEARCH_FIELD).fetchSemanticsNodes().isNotEmpty()
        }

        composeTestRule.onNodeWithContentDescription("Close search").performClick()

        // SearchTopBar field disappears, normal Back button returns
        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            composeTestRule.onAllNodesWithTag(TestTags.READER_SEARCH_FIELD).fetchSemanticsNodes().isEmpty()
        }
        composeTestRule.assertNoErrorState()
    }

    @Test
    fun searchWithNoMatchesShowsNoResults() {
        addServerAndBrowseLibrary()

        composeTestRule.waitUntil(timeoutMillis = 15_000) {
            composeTestRule.onAllNodesWithContentDescription(StubAbsServer.TEST_STANDALONE_ITEM_TITLE).fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithContentDescription(StubAbsServer.TEST_STANDALONE_ITEM_TITLE).performClick()
        assertReaderReady()

        tapTopBarAction("Search")

        composeTestRule.waitUntil(timeoutMillis = 10_000) {
            composeTestRule.onAllNodesWithTag(TestTags.READER_SEARCH_FIELD).fetchSemanticsNodes().isNotEmpty()
        }

        composeTestRule.onNodeWithTag(TestTags.READER_SEARCH_FIELD).performTextInput("xyzzy_no_match_term")

        // Wait for search to complete — count must say "No results"
        composeTestRule.waitUntil(timeoutMillis = 30_000) {
            composeTestRule.onAllNodesWithTag(TestTags.READER_SEARCH_COUNT).fetchSemanticsNodes()
                .any { node ->
                    runCatching { node.config[SemanticsProperties.Text] }.getOrElse { emptyList() }
                        .any { it.text == "No results" }
                }
        }

        // Both prev and next are disabled when there are no results
        composeTestRule.onNodeWithTag(TestTags.READER_SEARCH_PREV).assertIsNotEnabled()
        composeTestRule.onNodeWithTag(TestTags.READER_SEARCH_NEXT).assertIsNotEnabled()
        composeTestRule.assertNoErrorState()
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
        composeTestRule.onNode(hasSetTextAction() and hasText("Source URL")).performTextReplacement(stubServer.baseUrl)
        composeTestRule.onNode(hasSetTextAction() and hasText("Username")).performTextReplacement("testuser")
        composeTestRule.onNode(hasSetTextAction() and hasText("Password")).performTextReplacement("testpass")
        composeTestRule.onNodeWithText("Connect").performClick()
        composeTestRule.waitUntil(timeoutMillis = 15_000) {
            composeTestRule.onAllNodesWithText("Connect anyway").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithText("Connect anyway").performClick()
        // Single-library servers skip SelectLibrariesScreen: commit happens automatically.
        composeTestRule.waitUntil(timeoutMillis = 10_000) {
            composeTestRule.onAllNodesWithContentDescription("All Books").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithContentDescription("All Books").performClick()
    }

    private fun assertReaderReady() {
        composeTestRule.tapReadInDetailScreen()
        composeTestRule.waitUntil(timeoutMillis = 20_000) {
            composeTestRule.onAllNodesWithTag(ReaderSemanticMatchers.TAG_READER_READY).fetchSemanticsNodes().isNotEmpty() ||
                composeTestRule.onAllNodesWithTag(ReaderSemanticMatchers.TAG_ERROR_STATE).fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.assertNoErrorState()
        composeTestRule.onNodeWithTag(ReaderSemanticMatchers.TAG_READER_READY).assertExists()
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
                // dismissOverlay() race may have re-hidden the bar — retry tap
            }
        }
        throw AssertionError("showTopAppBar: Back button not visible after 3 tap attempts")
    }

    private fun tapTopBarAction(contentDescription: String) {
        // The immersive top app bar auto-hides on a timer, so an action icon can vanish between a
        // waitUntil that sees it and the click that resolves it; re-reveal and click in one loop.
        repeat(3) {
            showTopAppBar()
            try {
                composeTestRule.onNodeWithContentDescription(contentDescription).performClick()
                return
            } catch (_: AssertionError) {
                // Bar re-hid before the click landed — re-reveal and retry.
            }
        }
        throw AssertionError("tapTopBarAction: '$contentDescription' not clickable after 3 attempts")
    }
}
