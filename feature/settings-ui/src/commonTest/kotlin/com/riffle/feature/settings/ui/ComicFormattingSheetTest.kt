package com.riffle.feature.settings.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runComposeUiTest
import com.riffle.core.domain.comic.BookComicFormattingOverrides
import com.riffle.core.domain.comic.ComicEffectIntensity
import com.riffle.core.domain.comic.ComicFormattingPreferences
import com.riffle.core.domain.comic.ComicLook
import com.riffle.feature.designsystem.TestTags
import com.riffle.feature.settings.ui.panels.ComicFormattingSheet
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Drives the shared [ComicFormattingSheet] on both platforms.
 *
 * Pins the delta-update contract: every control emits exactly one [BookComicFormattingOverrides]
 * with only its own field set, leaving all others null. This is what [CbzReaderViewModel]
 * relies on to merge book-level overrides on top of global defaults.
 *
 * Replaces the Android-only `comicDisplaySection_backgroundThemeIncludesAutoThemeChip` harness
 * test, which tested a now-deleted private [ComicDisplaySection] component. The equivalent
 * background-theme behavior is also covered by [ComicDisplaySettingsPanelTest].
 */
@OptIn(ExperimentalTestApi::class)
class ComicFormattingSheetTest {

    @Test
    fun sheetShowsAllSections() = runComposeUiTest {
        setContent {
            ComicFormattingSheet(
                formatting = ComicFormattingPreferences(),
                hasBookOverrides = false,
                onUpdate = {},
                onReset = {},
                onDismiss = {},
            )
        }
        onNodeWithText("Background").assertExists()
        onNodeWithText("Comic look").assertExists()
        onNodeWithText("Panel View").assertExists()
        onNodeWithText("Panel Overflow").assertExists()
        onNodeWithText("On-screen info").assertExists()
    }

    @Test
    fun selectingIntensityEmitsLookAndIntensity() = runComposeUiTest {
        val updates = mutableListOf<BookComicFormattingOverrides>()
        setContent {
            ComicFormattingSheet(
                formatting = ComicFormattingPreferences(comicLook = ComicLook.OFF, comicEffectIntensity = ComicEffectIntensity.OFF),
                hasBookOverrides = false,
                onUpdate = { updates += it },
                onReset = {},
                onDismiss = {},
            )
        }
        onNodeWithTag(TestTags.comicEffectIntensityOption(ComicEffectIntensity.MEDIUM.name)).performScrollTo().performClick()
        assertEquals(1, updates.size)
        assertEquals(ComicEffectIntensity.MEDIUM, updates[0].comicEffectIntensity)
        assertEquals(ComicLook.HALFTONE, updates[0].comicLook, "picking an intensity must enable the look")
        assertNull(updates[0].panelViewOn, "panelViewOn must not be set")
        assertNull(updates[0].backgroundTheme, "backgroundTheme must not be set")
    }

    @Test
    fun selectingOffEmitsLookOffAndIntensityOff() = runComposeUiTest {
        val updates = mutableListOf<BookComicFormattingOverrides>()
        setContent {
            ComicFormattingSheet(
                formatting = ComicFormattingPreferences(comicLook = ComicLook.HALFTONE, comicEffectIntensity = ComicEffectIntensity.MEDIUM),
                hasBookOverrides = false,
                onUpdate = { updates += it },
                onReset = {},
                onDismiss = {},
            )
        }
        onNodeWithTag(TestTags.comicEffectIntensityOption(ComicEffectIntensity.OFF.name)).performScrollTo().performClick()
        assertEquals(1, updates.size)
        assertEquals(ComicEffectIntensity.OFF, updates[0].comicEffectIntensity)
        assertEquals(ComicLook.OFF, updates[0].comicLook, "picking Off must disable the look")
        assertNull(updates[0].panelViewOn, "panelViewOn must not be set")
    }

    @Test
    fun panelViewSwitchEmitsOnlyPanelViewOn() = runComposeUiTest {
        val updates = mutableListOf<BookComicFormattingOverrides>()
        setContent {
            ComicFormattingSheet(
                formatting = ComicFormattingPreferences(panelViewOn = false),
                hasBookOverrides = false,
                onUpdate = { updates += it },
                onReset = {},
                onDismiss = {},
            )
        }
        onNodeWithTag(TestTags.SETTINGS_COMIC_DISPLAY_PANEL_VIEW).performScrollTo().performClick()
        assertEquals(1, updates.size)
        assertTrue(updates[0].panelViewOn == true, "panelViewOn must be true")
        assertNull(updates[0].backgroundTheme, "backgroundTheme must not be set")
        assertNull(updates[0].panelOverflow, "panelOverflow must not be set")
        assertNull(updates[0].showChapterMap, "showChapterMap must not be set")
    }

    @Test
    fun readingProgressSwitchEmitsOnlyShowChapterMap() = runComposeUiTest {
        val updates = mutableListOf<BookComicFormattingOverrides>()
        setContent {
            ComicFormattingSheet(
                formatting = ComicFormattingPreferences(showChapterMap = false),
                hasBookOverrides = false,
                onUpdate = { updates += it },
                onReset = {},
                onDismiss = {},
            )
        }
        onNodeWithTag(TestTags.SETTINGS_COMIC_DISPLAY_READING_PROGRESS).performScrollTo().performClick()
        assertEquals(1, updates.size)
        assertTrue(updates[0].showChapterMap == true, "showChapterMap must be true")
        assertNull(updates[0].panelViewOn, "panelViewOn must not be set")
    }

    @Test
    fun pageNumbersSwitchIsInertWhileReadingProgressIsOff() = runComposeUiTest {
        val updates = mutableListOf<BookComicFormattingOverrides>()
        setContent {
            ComicFormattingSheet(
                formatting = ComicFormattingPreferences(showChapterMap = false, showPageProgress = false),
                hasBookOverrides = false,
                onUpdate = { updates += it },
                onReset = {},
                onDismiss = {},
            )
        }
        onNodeWithTag(TestTags.SETTINGS_COMIC_DISPLAY_PAGE_NUMBERS).performScrollTo().assertIsNotEnabled()
        assertTrue(updates.isEmpty(), "no update must fire while switch is disabled")
    }

    @Test
    fun resetButtonIsInertWithoutBookOverrides() = runComposeUiTest {
        var resetCalled = false
        setContent {
            ComicFormattingSheet(
                formatting = ComicFormattingPreferences(),
                hasBookOverrides = false,
                onUpdate = {},
                onReset = { resetCalled = true },
                onDismiss = {},
            )
        }
        onNodeWithText("Reset to global defaults").performScrollTo().assertIsNotEnabled()
        assertFalse(resetCalled, "onReset must not fire when button is disabled")
    }

    @Test
    fun resetButtonIsEnabledWithBookOverrides() = runComposeUiTest {
        var resetCalled = false
        setContent {
            ComicFormattingSheet(
                formatting = ComicFormattingPreferences(),
                hasBookOverrides = true,
                onUpdate = {},
                onReset = { resetCalled = true },
                onDismiss = {},
            )
        }
        onNodeWithText("Reset to global defaults").performScrollTo().performClick()
        assertTrue(resetCalled, "onReset must fire when button is enabled and clicked")
    }
}
