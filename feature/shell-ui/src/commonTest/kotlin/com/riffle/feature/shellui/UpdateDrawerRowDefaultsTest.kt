package com.riffle.feature.shellui

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class UpdateDrawerRowDefaultsTest {
    private val legacyYellow = Color(0xFFFFF9C4)

    @Test
    fun usesTertiaryContainerFromTheme() {
        val tertiary = Color(0xFF112233)
        val scheme = lightColorScheme(tertiaryContainer = tertiary)
        assertEquals(tertiary, updateDrawerRowContainerColor(scheme))
    }

    @Test
    fun doesNotUseHardcodedYellow() {
        val scheme = lightColorScheme(tertiaryContainer = Color(0xFF112233))
        assertNotEquals(legacyYellow, updateDrawerRowContainerColor(scheme))
    }

    @Test
    fun contentColorPairsWithTertiaryContainer() {
        val onTertiary = Color(0xFFEEDDCC)
        val scheme = lightColorScheme(onTertiaryContainer = onTertiary)
        assertEquals(onTertiary, updateDrawerRowContentColor(scheme))
    }
}
