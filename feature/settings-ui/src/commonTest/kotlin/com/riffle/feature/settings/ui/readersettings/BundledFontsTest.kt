package com.riffle.feature.settings.ui.readersettings

import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class BundledFontsTest {

    @Test
    fun bundledFamiliesResolveToAFontResource() {
        // These three ship with the app; on iOS this mapping is what makes the Aa-sheet chips
        // render in their real typeface instead of the system font (U-30).
        assertNotNull(bundledFontResource("Literata"))
        assertNotNull(bundledFontResource("Merriweather"))
        assertNotNull(bundledFontResource("OpenDyslexic"))
    }

    @Test
    fun genericFamiliesHaveNoBundledResource() {
        assertNull(bundledFontResource("Serif"))
        assertNull(bundledFontResource("SansSerif"))
        assertNull(bundledFontResource("Monospace"))
        assertNull(bundledFontResource("Original"))
    }
}
