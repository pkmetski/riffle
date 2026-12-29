package com.riffle.feature.reader.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import com.riffle.feature.designsystem.TestTags
import kotlin.test.Test
import kotlin.test.assertEquals

class ShareHighlightsActionTest {

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun idleStateShowsClickableButton() = runComposeUiTest {
        var taps = 0
        setContent {
            ShareHighlightsAction(isExporting = false, onShare = { taps++ }, contentDescription = "Share")
        }
        onNodeWithTag(TestTags.READER_SHARE_HIGHLIGHTS).assertIsDisplayed()
        onNodeWithTag(TestTags.READER_SHARE_HIGHLIGHTS_EXPORTING).assertDoesNotExist()
        onNodeWithTag(TestTags.READER_SHARE_HIGHLIGHTS).performClick()
        assertEquals(1, taps)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun exportingStateReplacesButtonWithNonInteractiveSpinner() = runComposeUiTest {
        var taps = 0
        setContent {
            ShareHighlightsAction(isExporting = true, onShare = { taps++ }, contentDescription = "Share")
        }
        // The clickable button is gone while exporting — nothing to re-trigger (U-16).
        onNodeWithTag(TestTags.READER_SHARE_HIGHLIGHTS).assertDoesNotExist()
        onNodeWithTag(TestTags.READER_SHARE_HIGHLIGHTS_EXPORTING).assertIsDisplayed()
        assertEquals(0, taps)
    }
}
