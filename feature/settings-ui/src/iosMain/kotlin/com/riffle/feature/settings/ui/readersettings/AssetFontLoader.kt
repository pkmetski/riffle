package com.riffle.feature.settings.ui.readersettings

import androidx.compose.runtime.Composable
import androidx.compose.ui.text.font.FontFamily
import org.jetbrains.compose.resources.Font

/**
 * iOS loads the bundled reader fonts from the shared Compose font resources (see
 * [bundledFontResource]) so the Aa-sheet font chips render in their real typeface rather than the
 * system font (U-30). Generic families return null and fall back to the platform generic.
 */
@Composable
internal actual fun rememberAssetFontFamily(familyPrefix: String): FontFamily? {
    val resource = bundledFontResource(familyPrefix) ?: return null
    return FontFamily(Font(resource))
}
