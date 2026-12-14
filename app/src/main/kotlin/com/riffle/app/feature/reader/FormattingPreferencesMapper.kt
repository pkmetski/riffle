@file:OptIn(org.readium.r2.shared.ExperimentalReadiumApi::class)

package com.riffle.app.feature.reader

import com.riffle.core.domain.FormattingPreferences
import com.riffle.core.domain.ReaderOrientation
import com.riffle.core.domain.effectiveOrientation
import com.riffle.feature.reader.ReadiumThemeName
import com.riffle.feature.reader.readiumColumnCount
import com.riffle.feature.reader.readiumFontFamilyName
import com.riffle.feature.reader.toReadiumTextStyling
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.navigator.epub.EpubPreferences
import org.readium.r2.navigator.html.HtmlDecorationTemplates
import org.readium.r2.navigator.preferences.Color
import org.readium.r2.navigator.preferences.ColumnCount
import org.readium.r2.navigator.preferences.FontFamily
import org.readium.r2.navigator.preferences.Spread
import org.readium.r2.navigator.preferences.TextAlign
import org.readium.r2.navigator.preferences.Theme

/**
 * The decoration template set Riffle registers with the Readium engine: Readium's defaults (used
 * by persisted highlight + search) plus our own [HighlightTintStyle] and [NoteGlyphStyle]. Extracted
 * so both the fragment configuration and the post-polyfill re-registration script (see
 * [readiumDecorationTemplatesRegisterJs]) build the same set — otherwise the CSS injected by our
 * capability wouldn't match the styles the fragment thinks it registered.
 */
internal fun riffleDecorationTemplates(): HtmlDecorationTemplates =
    HtmlDecorationTemplates.defaultTemplates().apply {
        set(HighlightTintStyle::class, highlightTintTemplate())
        set(NoteGlyphStyle::class, noteGlyphTemplate())
        set(EmphasisStrikeStyle::class, emphasisStrikeTemplate())
    }

fun FormattingPreferences.toEpubPreferences(
    isLandscape: Boolean = false,
    isFixedLayout: Boolean = false,
): EpubPreferences {
    val effectiveOrientation = effectiveOrientation(isLandscape)
    val isDoublePage = effectiveOrientation == ReaderOrientation.Horizontal && doublePageSpread && isLandscape
    val styling = toReadiumTextStyling(
        isLandscape = isLandscape,
        isFixedLayout = isFixedLayout,
        isDoublePage = isDoublePage,
    )
    return EpubPreferences(
        fontSize = fontSize.toDouble(),
        // Theme + DarkDim body colour come from the shared mapping so the Readium-Swift navigator
        // on iOS resolves the same three page themes and the same muted-text override; this is a
        // type adapter onto Readium-Kotlin, nothing more.
        theme = when (styling.theme) {
            ReadiumThemeName.LIGHT -> Theme.LIGHT
            ReadiumThemeName.DARK -> Theme.DARK
            ReadiumThemeName.SEPIA -> Theme.SEPIA
        },
        textColor = styling.textColorArgb?.let { Color(it.toInt()) },
        // Null-gating: Original (the default) passes null so Readium leaves --USER__fontFamily
        // unset on :root. The typography-override stylesheet (see TypographyOverride.kt) is
        // gated on the variable's presence, so an unset variable means the publisher's
        // typography is preserved on uncustomised books. Every other choice — including the
        // generic "Serif" — sets the variable and overrides the publisher font.
        fontFamily = fontFamily.readiumFontFamilyName()?.let { FontFamily(it) },
        // null (not TextAlign.START) when justify is off, so --USER__textAlign stays unset and the
        // publisher's text alignment is preserved — the original Paginated/Scroll contract (see
        // FormattingPreferencesMapperTest.justifyTextFalseMapsToNullTextAlign). Continuous mode sets
        // its own text-align in ContinuousStyleInjector and does not depend on this mapper.
        textAlign = if (justifyText) TextAlign.JUSTIFY else null,
        // lineHeight only takes effect when publisherStyles is off
        publisherStyles = styling.publisherStyles,
        lineHeight = lineSpacing.toDouble().takeIf { lineSpacing != FormattingPreferences.DEFAULT_LINE_SPACING },
        pageMargins = margins.toDouble(),
        scroll = effectiveOrientation != ReaderOrientation.Horizontal,
        // Column count must come from the USER layer (--USER__colCount), not the RS layer
        // (--RS__colCount). ReadiumCSS-after.css re-sets :root{--RS__colCount:2} inside its
        // @media(min-width:60em) block, which overrides any --RS__colCount default we pin — so on
        // a viewport >=60em wide (e-ink tablets, large displays) a single-column pin via RsProperties
        // silently lost and rendered two columns. The --USER__colCount override rules carry
        // !important and win at every width.
        columnCount = when (readiumColumnCount(effectiveOrientation, isFixedLayout, isDoublePage)) {
            2 -> ColumnCount.TWO
            1 -> ColumnCount.ONE
            else -> null
        },
        // Fixed-layout: spread controls two-page side-by-side rendering.
        spread = if (isFixedLayout) (if (isDoublePage) Spread.ALWAYS else Spread.NEVER) else null,
    )
}

fun FormattingPreferences.toFragmentConfiguration(
    isLandscape: Boolean = false,
    isFixedLayout: Boolean = false,
): EpubNavigatorFragment.Configuration {
    return EpubNavigatorFragment.Configuration(
        // Make our bundled font assets reachable to the WebView. Without this, the
        // @font-face src URLs registered in registerBundledFonts() 404 and the WebView
        // falls back to the default serif — Literata/Merriweather/OpenDyslexic would all
        // render identically.
        servedAssets = listOf("fonts/.*"),
        // Readium's built-in templates (used by search highlights) plus our shared
        // [HighlightTintStyle] template for annotation + readaloud highlights and the
        // [NoteGlyphStyle] template for the margin note glyph. Opacity comes from the tint's
        // alpha channel, which is baked into [HighlightColor.argb] — one flat value across
        // themes and features; see [riffleDecorationTemplates] for the single source.
        decorationTemplates = riffleDecorationTemplates(),
        // Compose owns all window-inset handling (navigationBarsPadding on the reader Box,
        // status-bar consumed at the AndroidView root). Without this flag, Readium's
        // R2EpubPageFragment reads displayCutout.safeInsetTop directly from decorView and
        // adds it as containerView top-padding — bypassing our inset consumption. On devices
        // with a cutout/punch-hole, this surfaces as a status-bar-height band of page
        // background at the top in scroll mode (paginated mode hides it inside Readium's
        // own vertical content padding).
        shouldApplyInsetsPadding = false,
    )
}

// Registers @font-face declarations for the fonts bundled in assets/fonts/ so Readium's
// WebView can actually load them. Kept out of toFragmentConfiguration() because the
// underlying Url.fromDecodedPath() touches android.net.Uri, which is unmocked in JVM
// unit tests.
fun EpubNavigatorFragment.Configuration.registerBundledFonts() {
    addFontFamilyDeclaration(FontFamily("Literata")) {
        addFontFace { addSource("fonts/Literata-Regular.ttf") }
    }
    addFontFamilyDeclaration(FontFamily("Merriweather")) {
        addFontFace { addSource("fonts/Merriweather-Regular.ttf") }
    }
    addFontFamilyDeclaration(FontFamily("OpenDyslexic")) {
        addFontFace { addSource("fonts/OpenDyslexic-Regular.otf") }
    }
}
