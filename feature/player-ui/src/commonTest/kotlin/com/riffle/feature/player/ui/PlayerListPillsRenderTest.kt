package com.riffle.feature.player.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runComposeUiTest
import com.riffle.feature.designsystem.TestTags
import kotlin.test.Test

/**
 * The quiet pill row under the scrubber. The Chapters pill only appears for a multi-chapter book;
 * a single-chapter audiobook has nothing to list, so only the Bookmarks pill remains. Runs for real
 * on `:feature:player-ui:iosSimulatorArm64Test`, so this is the iOS-path assertion too.
 */
class PlayerListPillsRenderTest {

    private val labels = testPlayerChromeLabels

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun chaptersPillShowsWhenThereAreMultipleChapters() = runComposeUiTest {
        setContent {
            PlayerListPills(
                bookmarkCount = 0,
                labels = labels,
                showChapters = true,
                onOpenChapters = {},
                onOpenBookmarks = {},
            )
        }
        onNodeWithTag(TestTags.PLAYER_CHAPTERS_PILL).assertIsDisplayed()
        onNodeWithTag(TestTags.PLAYER_BOOKMARKS_PILL).assertIsDisplayed()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun chaptersPillIsHiddenForASingleChapterBook() = runComposeUiTest {
        setContent {
            PlayerListPills(
                bookmarkCount = 0,
                labels = labels,
                showChapters = false,
                onOpenChapters = {},
                onOpenBookmarks = {},
            )
        }
        onNodeWithTag(TestTags.PLAYER_CHAPTERS_PILL).assertDoesNotExist()
        onNodeWithTag(TestTags.PLAYER_BOOKMARKS_PILL).assertIsDisplayed()
    }
}
