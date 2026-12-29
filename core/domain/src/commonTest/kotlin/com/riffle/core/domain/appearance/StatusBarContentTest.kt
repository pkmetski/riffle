package com.riffle.core.domain.appearance

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StatusBarContentTest {

    @Test
    fun darkChromeUsesLightStatusBarContent() {
        assertTrue(statusBarUsesLightContent(ChromeTheme.Dark))
    }

    @Test
    fun lightChromeUsesDarkStatusBarContent() {
        assertFalse(statusBarUsesLightContent(ChromeTheme.Light))
    }
}
