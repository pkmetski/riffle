package com.riffle.core.domain

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FormattingPreferencesPaceTest {

    @Test
    fun cadenceSpeedNudgeIsPaceOnlyChange() {
        val before = FormattingPreferences(cadenceWpm = 250)
        val nudged = before.copy(cadenceWpm = 300)
        assertTrue(nudged.isPaceOnlyChangeFrom(before))
    }

    @Test
    fun autoScrollSpeedNudgeIsPaceOnlyChange() {
        val before = FormattingPreferences(autoScrollWpm = 250)
        assertTrue(before.copy(autoScrollWpm = 200).isPaceOnlyChangeFrom(before))
    }

    @Test
    fun layoutChangeIsNotPaceOnlyChange() {
        val before = FormattingPreferences(fontSize = 1.0f)
        assertFalse(before.copy(fontSize = 1.2f).isPaceOnlyChangeFrom(before))
    }

    @Test
    fun paceNudgeTogetherWithLayoutChangeIsNotPaceOnlyChange() {
        val before = FormattingPreferences(margins = 1.0f)
        assertFalse(before.copy(margins = 1.5f, cadenceWpm = 300).isPaceOnlyChangeFrom(before))
    }

    @Test
    fun withoutPaceSettingsResetsBothPacesToDefaults() {
        val nudged = FormattingPreferences(cadenceWpm = 400, autoScrollWpm = 350)
        val stripped = nudged.withoutPaceSettings()
        assertTrue(stripped.cadenceWpm == FormattingPreferences.DEFAULT_CADENCE_WPM)
        assertTrue(stripped.autoScrollWpm == FormattingPreferences.DEFAULT_AUTO_SCROLL_WPM)
    }
}
