@file:OptIn(org.readium.r2.shared.ExperimentalReadiumApi::class)

package com.riffle.app.feature.reader

import com.riffle.core.domain.FormattingPreferences
import org.junit.Assert.assertEquals
import org.junit.Test

class FragmentConfigurationMapperTest {

    // Regression: cutout/punch-hole devices in scroll mode used to show a status-bar-height
    // band of page background at the top because R2EpubPageFragment reads displayCutout
    // insets directly from decorView, bypassing our inset consumption at the AndroidView root.
    // Compose owns inset handling for the reader, so Readium must not add its own padding.
    @Test
    fun fragmentConfigurationDisablesReadiumInsetsPadding() {
        val result = FormattingPreferences().toFragmentConfiguration(
            isLandscape = false,
            isFixedLayout = false,
        )
        assertEquals(false, result.shouldApplyInsetsPadding)
    }
}
