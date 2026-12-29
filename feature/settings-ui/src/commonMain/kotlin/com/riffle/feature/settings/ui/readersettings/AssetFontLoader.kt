package com.riffle.feature.settings.ui.readersettings

import androidx.compose.runtime.Composable
import androidx.compose.ui.text.font.FontFamily

/**
 * Loads a [FontFamily] for a bundled reader font by [familyPrefix], or null for the generic
 * families (the caller then falls back to a platform generic).
 * Android: reads from the APK's `assets/fonts/` directory via AssetManager.
 * iOS: loads the shared Compose font resources (see [bundledFontResource]).
 */
@Composable
internal expect fun rememberAssetFontFamily(familyPrefix: String): FontFamily?
