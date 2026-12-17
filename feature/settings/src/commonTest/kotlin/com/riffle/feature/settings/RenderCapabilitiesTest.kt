package com.riffle.feature.settings

import com.riffle.core.domain.ReaderOrientation
import kotlin.test.assertTrue
import kotlin.test.assertFalse
import kotlin.test.Test

class RenderCapabilitiesTest {
    @Test
    fun paginatedColumnCountOnlyShowsForPaginatedModes() {
        assertTrue(ReaderSettingsSections.showsPaginatedColumnCount(ReaderOrientation.Horizontal, false))
        assertFalse(ReaderSettingsSections.showsPaginatedColumnCount(ReaderOrientation.Vertical, false))
        assertFalse(ReaderSettingsSections.showsPaginatedColumnCount(ReaderOrientation.Continuous, false))
        assertTrue(ReaderSettingsSections.showsPaginatedColumnCount(ReaderOrientation.Continuous, true))
    }

    @Test
    fun `epub declares full capabilities`() {
        val caps = RenderCapabilities.EPUB
        assertTrue(caps.supportsFontFamily)
        assertTrue(caps.supportsTextTypography)
        assertTrue(caps.supportsPublisherStyles)
        assertTrue(caps.supportsTheme)
        assertTrue(caps.supportsReadingModeSwitch)
        assertTrue(caps.supportsDoublePage)
        assertTrue(caps.supportsPositionOverlays)
    }

    @Test
    fun `pdf disables font family — publisher styles — mode switch — and double page`() {
        val caps = RenderCapabilities.PDF
        assertFalse(caps.supportsFontFamily)
        assertFalse(caps.supportsTextTypography)
        assertFalse(caps.supportsPublisherStyles)
        assertFalse(caps.supportsTheme)
        assertFalse(caps.supportsReadingModeSwitch)
        assertFalse(caps.supportsDoublePage)
        assertFalse(caps.supportsPositionOverlays)
    }
}
