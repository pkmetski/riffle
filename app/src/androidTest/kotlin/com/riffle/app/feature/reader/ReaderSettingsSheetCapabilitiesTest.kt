package com.riffle.app.feature.reader

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.riffle.feature.settings.ui.readersettings.ReaderSettingsSheet
import com.riffle.feature.settings.ui.readersettings.formatting.RenderCapabilities
import com.riffle.core.domain.FormattingPreferences
import com.riffle.core.domain.ReaderOrientation
import com.riffle.feature.designsystem.TestTags
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Phone-form-factor (no @TabletLayout): runs on the Harness Medium Phone AVD via `make harness-test`.
 */
@RunWith(AndroidJUnit4::class)
class ReaderSettingsSheetCapabilitiesTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun pdfCaps_hideFontFamilyAndReadingModeAndDoublePage() {
        composeTestRule.setContent {
            ReaderSettingsSheet(
                prefs = FormattingPreferences(),
                capabilities = RenderCapabilities.PDF,
                hasBookOverrides = false,
                onPrefsChange = {}, onReset = {}, onDismiss = {},
            )
        }
        // "Font" is the section label that heads the font-family picker chip row (FormattingSection.kt).
        composeTestRule.onNodeWithText("Font").assertDoesNotExist()
        // "Text" and "Page" section headers should be hidden when their content is fully gated away.
        composeTestRule.onNodeWithText("Text").assertDoesNotExist()
        composeTestRule.onNodeWithText("Page").assertDoesNotExist()
        // "Font size", "Justify text", "Line spacing" are gated on supportsTextTypography.
        composeTestRule.onNodeWithText("Font size").assertDoesNotExist()
        composeTestRule.onNodeWithText("Justify text").assertDoesNotExist()
        composeTestRule.onNodeWithText("Line spacing").assertDoesNotExist()
        // "Margins" (the sole surviving Formatting-tab control) should still show.
        composeTestRule.onNodeWithText("Margins").assertIsDisplayed()
        composeTestRule.onNodeWithText("Display").performClick()
        composeTestRule.onNodeWithText("Reading mode").assertDoesNotExist()
        composeTestRule.onNodeWithText("Double page in landscape").assertDoesNotExist()
        composeTestRule.onNodeWithText("Theme").assertDoesNotExist()
        composeTestRule.onNodeWithText("View").assertDoesNotExist()
        // supportsPositionOverlays gates all three EPUB-only overlay toggles as a group.
        composeTestRule.onNodeWithText("Current chapter label").assertDoesNotExist()
        composeTestRule.onNodeWithText("Reading progress labels").assertDoesNotExist()
        composeTestRule.onNodeWithText("Time remaining").assertDoesNotExist()
        // Chapter map toggle stays visible: its underlying feature is wired for PDF.
        composeTestRule.onNodeWithText("Chapter map").assertIsDisplayed()
    }

    @Test
    fun epubCaps_showFontFamilyAndReadingModeAndDoublePage() {
        composeTestRule.setContent {
            ReaderSettingsSheet(
                prefs = FormattingPreferences(),
                capabilities = RenderCapabilities.EPUB,
                hasBookOverrides = false,
                onPrefsChange = {}, onReset = {}, onDismiss = {},
            )
        }
        composeTestRule.onNodeWithText("Font").assertIsDisplayed()
        composeTestRule.onNodeWithText("Text").assertIsDisplayed()
        composeTestRule.onNodeWithText("Page").assertIsDisplayed()
        composeTestRule.onNodeWithText("Display").performClick()
        composeTestRule.onNodeWithText("Reading mode").assertIsDisplayed()
        composeTestRule.onNodeWithText("Double page in landscape").assertIsDisplayed()
        composeTestRule.onNodeWithText("Theme").assertIsDisplayed()
        composeTestRule.onNodeWithText("Current chapter label").assertIsDisplayed()
        composeTestRule.onNodeWithText("Time remaining").assertIsDisplayed()
    }

    @Test
    fun paginatedColumnCount_isEditableOnlyForPaginatedModes() {
        var prefs by mutableStateOf(FormattingPreferences())
        composeTestRule.setContent {
            ReaderSettingsSheet(
                prefs = prefs,
                capabilities = RenderCapabilities.EPUB,
                hasBookOverrides = false,
                onPrefsChange = { prefs = it }, onReset = {}, onDismiss = {},
            )
        }
        composeTestRule.onNodeWithText("Display").performClick()
        // Settle on a stable top anchor so the Formatting->Display nav transition completes.
        composeTestRule.onNodeWithText("Reading mode").assertIsDisplayed()
        // Paginated (default Horizontal): both column-count chips are present in the tree.
        // assertExists, not assertIsDisplayed — the FilterChip carries a merged contentDescription
        // semantics node whose display bounds are unreliable in a scrolling sheet; presence vs.
        // absence across modes is the gating behaviour this test pins (mirrored in RenderCapabilitiesTest
        // and ReaderSettingsTests.swift). The 1->2 column render effect is covered by ReadiumFormattingMappingTest.
        composeTestRule.onNodeWithTag(TestTags.readerSettingsPaginatedColumnCount(1)).assertExists()
        composeTestRule.onNodeWithTag(TestTags.readerSettingsPaginatedColumnCount(2)).assertExists()

        // Scroll modes gate the chips away entirely.
        composeTestRule.runOnIdle { prefs = prefs.copy(orientation = ReaderOrientation.Vertical) }
        composeTestRule.onNodeWithTag(TestTags.readerSettingsPaginatedColumnCount(1)).assertDoesNotExist()
        composeTestRule.runOnIdle { prefs = prefs.copy(orientation = ReaderOrientation.Continuous) }
        composeTestRule.onNodeWithTag(TestTags.readerSettingsPaginatedColumnCount(1)).assertDoesNotExist()
    }

    @Test
    fun backPress_invokesOnDismiss_insteadOfPoppingReader() {
        var dismissed = false
        composeTestRule.setContent {
            ReaderSettingsSheet(
                prefs = FormattingPreferences(),
                capabilities = RenderCapabilities.EPUB,
                hasBookOverrides = false,
                onPrefsChange = {}, onReset = {}, onDismiss = { dismissed = true },
            )
        }
        composeTestRule.activity.onBackPressedDispatcher.onBackPressed()
        composeTestRule.waitForIdle()
        assertTrue("Back press while sheet is open must invoke onDismiss", dismissed)
    }
}
