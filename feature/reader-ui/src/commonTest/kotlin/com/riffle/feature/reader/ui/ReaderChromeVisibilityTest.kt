package com.riffle.feature.reader.ui

import com.riffle.core.domain.ReaderOrientation
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReaderChromeVisibilityTest {

    @Test
    fun autoScrollToggleHiddenWhenPrefDisabled() {
        assertFalse(shouldShowAutoScrollToggle(showAutoScroll = false, effectiveOrientation = ReaderOrientation.Vertical))
        assertFalse(shouldShowAutoScrollToggle(showAutoScroll = false, effectiveOrientation = ReaderOrientation.Continuous))
    }

    @Test
    fun autoScrollToggleShownForVerticalAndContinuous() {
        assertTrue(shouldShowAutoScrollToggle(showAutoScroll = true, effectiveOrientation = ReaderOrientation.Vertical))
        assertTrue(shouldShowAutoScrollToggle(showAutoScroll = true, effectiveOrientation = ReaderOrientation.Continuous))
    }

    @Test
    fun autoScrollToggleHiddenForHorizontalEvenWhenEnabled() {
        // The forced-paginated-in-landscape override resolves to Horizontal; the toggle must hide
        // there on both platforms (U-20).
        assertFalse(shouldShowAutoScrollToggle(showAutoScroll = true, effectiveOrientation = ReaderOrientation.Horizontal))
    }
}
