package com.riffle.feature.settings.ui.readersettings

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runComposeUiTest
import com.riffle.core.models.TocEntry
import com.riffle.feature.designsystem.TestTags
import kotlin.test.Test

class TocPanelTest {

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun emptyTocShowsEmptyStateNotList() = runComposeUiTest {
        setContent {
            TocPanel(entries = emptyList(), activeHref = null, onEntryClick = {}, onDismiss = {})
        }
        onNodeWithTag(TestTags.READER_TOC_EMPTY).assertIsDisplayed()
        onNodeWithTag(TestTags.READER_TOC_PANEL).assertDoesNotExist()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun nonEmptyTocShowsListNotEmptyState() = runComposeUiTest {
        setContent {
            TocPanel(
                entries = listOf(TocEntry(title = "Chapter 1", href = "ch1.xhtml")),
                activeHref = null,
                onEntryClick = {},
                onDismiss = {},
            )
        }
        onNodeWithTag(TestTags.READER_TOC_PANEL).assertIsDisplayed()
        onNodeWithTag(TestTags.READER_TOC_EMPTY).assertDoesNotExist()
    }
}
