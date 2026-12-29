package com.riffle.feature.settings.ui.readersettings

import com.riffle.feature.settings.ui.generated.resources.Res
import com.riffle.feature.settings.ui.generated.resources.literata_regular
import com.riffle.feature.settings.ui.generated.resources.merriweather_regular
import com.riffle.feature.settings.ui.generated.resources.opendyslexic_regular
import org.jetbrains.compose.resources.FontResource

/**
 * The bundled reader fonts, exposed as Compose [FontResource]s so both platforms can render the
 * Aa-sheet font chips in their real typeface. Android historically loaded these from `assets/fonts`
 * via AssetManager; iOS uses this shared mapping so the chip previews no longer fall back to the
 * system font (U-30). The generic families (Serif/SansSerif/Monospace/Original) are not bundled and
 * return null — the caller falls back to the platform generic family.
 */
internal fun bundledFontResource(familyPrefix: String): FontResource? = when (familyPrefix) {
    "Literata" -> Res.font.literata_regular
    "Merriweather" -> Res.font.merriweather_regular
    "OpenDyslexic" -> Res.font.opendyslexic_regular
    else -> null
}
