package com.riffle.app.feature.reader

import androidx.compose.ui.graphics.toArgb
import com.riffle.core.domain.FormattingPreferences
import com.riffle.core.domain.ReaderFontFamily
import com.riffle.core.domain.ReaderTheme
import com.riffle.feature.reader.AnnotationHighlight
import com.riffle.feature.reader.ContinuousAnnotationJs
import com.riffle.feature.reader.ContinuousAppearance
import com.riffle.feature.reader.ContinuousStyleBuilders
import com.riffle.feature.reader.ContinuousUserStyle
import com.riffle.feature.reader.TYPOGRAPHY_OVERRIDE_STYLE_ELEMENT
import com.riffle.feature.reader.TableFit
import com.riffle.feature.settings.ui.readersettings.DARK_DIM_TEXT

/**
 * Android continuous-mode CSS/JS injector.
 *
 * Continuous mode renders each chapter in its own [ChapterWebView] from the raw EPUB HTML, so it
 * does NOT go through Readium's navigator. To keep Continuous mode pixel-identical to Scroll and
 * Paginated mode, we inject the *exact same ReadiumCSS* Readium itself injects.
 *
 * The pure string *builders* this object used to own — the `--USER__*` attribute, the live-update
 * JS, the bundled `@font-face` block, the chapter-slicing JS and every annotation/search/readaloud
 * highlight JS — now live in `feature:reader` `commonMain` ([ContinuousStyleBuilders] and
 * [ContinuousAnnotationJs]) so iOS consumes the same construction instead of forking it in Swift
 * (epic #1506, slice E4 / #1510). This object maps Android's [FormattingPreferences] onto the
 * shared [ContinuousUserStyle] model and keeps only the byte-level *injection* ([injectInto]) —
 * where in `<head>` the links go — which is genuinely host-specific (ADR 0066).
 */
internal object ContinuousStyleInjector {

    /** Virtual-host base for the bundled ReadiumCSS stylesheets (served from assets). */
    private const val CSS_BASE = "https://readium_package/readium/readium-css"

    /** Virtual-host base for the app's bundled font files (served from assets). */
    private const val FONT_BASE = "https://readium_package/readium/fonts"

    /** ReaderThemePalette.DARK_DIM_TEXT as a ReadiumCSS hex colour (matches FormattingPreferencesMapper). */
    private val DARK_DIM_TEXT_HEX: String = String.format("#%06X", 0xFFFFFF and DARK_DIM_TEXT.toArgb())

    // Regex patterns used in injectInto() — hoisted so they are compiled once rather than on
    // every chapter load (shouldInterceptRequest is on the WebCore hot path).
    private val REGEX_STYLE_TAG = Regex("<style", RegexOption.IGNORE_CASE)
    private val REGEX_HEAD_OPEN = Regex("<head[^>]*>", RegexOption.IGNORE_CASE)
    private val REGEX_HTML_OPEN = Regex("<html[^>]*", RegexOption.IGNORE_CASE)
    private val REGEX_IMG_TAG = Regex("<img\\b[^>]*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    // Numeric pixel values only: `width="100%"` / `height="auto"` give the browser no aspect
    // ratio and the reservation script no size, so such images must keep the load-event path.
    private val REGEX_IMG_WIDTH = Regex("\\swidth\\s*=\\s*[\"']?\\s*\\d+\\s*(px)?\\s*[\"']?(?=[\\s/>])", RegexOption.IGNORE_CASE)
    private val REGEX_IMG_HEIGHT = Regex("\\sheight\\s*=\\s*[\"']?\\s*\\d+\\s*(px)?\\s*[\"']?(?=[\\s/>])", RegexOption.IGNORE_CASE)

    /**
     * True when every `<img>` in [html] declares numeric `width` and `height` attributes, so the
     * layout height is final at DOMContentLoaded and it is safe to reveal before the `load` event.
     */
    internal fun allImagesSized(html: String): Boolean =
        REGEX_IMG_TAG.findAll(html).all { m ->
            REGEX_IMG_WIDTH.containsMatchIn(m.value) && REGEX_IMG_HEIGHT.containsMatchIn(m.value)
        }

    /** DOM-ready reveal script; gated on [sized] on Android (see [ContinuousStyleBuilders.domReadyScript]). */
    internal fun domReadyScript(sized: Boolean): String =
        ContinuousStyleBuilders.domReadyScript(sized = sized, gateOnSized = true)

    /** Maps Android's [FormattingPreferences] onto the shared [ContinuousUserStyle] model. */
    private fun continuousUserStyle(prefs: FormattingPreferences): ContinuousUserStyle =
        ContinuousUserStyle(
            pageMarginsCss = prefs.margins.toDouble().toString(),
            appearance = when (prefs.theme) {
                ReaderTheme.Dark, ReaderTheme.DarkDim -> ContinuousAppearance.Night
                ReaderTheme.Sepia -> ContinuousAppearance.Sepia
                ReaderTheme.Light, ReaderTheme.Auto -> ContinuousAppearance.None
            },
            textColorHex = if (prefs.theme == ReaderTheme.DarkDim) DARK_DIM_TEXT_HEX else null,
            fontFamilyCss = fontFamilyStack(prefs.fontFamily)?.joinToString(", ") { "\"$it\"" },
            fontSizePercentCss = percentCss(prefs.fontSize),
            justify = prefs.justifyText,
            lineHeightCss = if (prefs.lineSpacing != FormattingPreferences.DEFAULT_LINE_SPACING) {
                prefs.lineSpacing.toDouble().toString()
            } else {
                null
            },
        )

    /**
     * Builds the value of the `--USER__*` style attribute injected onto `<html>`. Chromium honours
     * `!important` on custom properties set via an HTML attribute, so Android emits it.
     */
    fun buildHtmlStyleAttr(prefs: FormattingPreferences): String =
        ContinuousStyleBuilders.buildUserStyleAttr(continuousUserStyle(prefs), emitImportant = true)

    /**
     * The font stack for [family], or null when no override should be emitted (Original →
     * publisher font). Mirrors Readium's `resolveFontStack`.
     */
    private fun fontFamilyStack(family: ReaderFontFamily): List<String>? = when (family) {
        ReaderFontFamily.Original -> null
        ReaderFontFamily.Serif -> listOf("serif")
        ReaderFontFamily.SansSerif -> listOf("sans-serif")
        ReaderFontFamily.Monospace -> listOf("monospace")
        ReaderFontFamily.Literata -> listOf("Literata")
        ReaderFontFamily.Merriweather -> listOf("Merriweather")
        ReaderFontFamily.OpenDyslexic -> listOf("OpenDyslexic")
    }

    /** Formats [value] (e.g. 1.0, 1.5) as a ReadiumCSS percentage ("100%", "150%"). */
    private fun percentCss(value: Float): String {
        val pct = value * 100.0
        val rounded = Math.round(pct * 100.0) / 100.0
        return if (rounded % 1.0 == 0.0) "${rounded.toInt()}%" else "$rounded%"
    }

    // ── Chapter-slicing JS (shared builders) ───────────────────────────────────────────────────

    fun measureBlockOffsetsJs(maxRenderableHeightPx: Int): String =
        ContinuousStyleBuilders.measureBlockOffsetsJs(maxRenderableHeightPx)

    fun sliceHideJs(
        firstChildIndex: Int,
        lastChildIndex: Int,
        pixelTopPx: Int = 0,
        bandHeightPx: Int = 0,
    ): String = ContinuousStyleBuilders.sliceHideJs(firstChildIndex, lastChildIndex, pixelTopPx, bandHeightPx)

    fun stampFlatBlocksJs(paths: List<String>): String = ContinuousStyleBuilders.stampFlatBlocksJs(paths)

    fun sliceShowAllJs(): String = ContinuousStyleBuilders.sliceShowAllJs()

    /**
     * Injects ReadiumCSS + the user-settings `style` attribute into a raw EPUB chapter [html],
     * returning the styled HTML. Mirrors Readium's `ReadiumCss.injectHtml`. This byte-level
     * placement is host-specific (ADR 0066); it calls the shared builders for every string it inserts.
     */
    fun injectInto(html: String, prefs: FormattingPreferences): String {
        var out = html

        // 1. Before-CSS (+ default-CSS when the chapter has no author styles) at <head> start.
        val hasAuthorStyles = html.contains("<link ", ignoreCase = true) ||
            html.contains(" style=", ignoreCase = true) ||
            REGEX_STYLE_TAG.containsMatchIn(html)
        val headOpen = REGEX_HEAD_OPEN.find(out)
        val beforeBlock = buildString {
            append("\n<link rel=\"stylesheet\" type=\"text/css\" href=\"$CSS_BASE/ReadiumCSS-before.css\"/>\n")
            // Match Readium's overflow fix and break the vh feedback loop that collapses images
            // in continuous mode (the ChapterWebView is capped to 3× the viewport height).
            append("<style>:root[style], :root { overflow: visible !important; }")
            append(":root[style] > body, :root > body { overflow: visible !important; }")
            append(":root { --RS__maxMediaHeight: none; }</style>\n")
            if (!hasAuthorStyles) {
                append("<link rel=\"stylesheet\" type=\"text/css\" href=\"$CSS_BASE/ReadiumCSS-default.css\"/>\n")
            }
        }
        out = if (headOpen != null) {
            out.substring(0, headOpen.range.last + 1) + beforeBlock + out.substring(headOpen.range.last + 1)
        } else {
            beforeBlock + out
        }

        // 2. After-CSS + bundled @font-face + typography overrides before </head>.
        val afterBlock = buildString {
            append("\n<link rel=\"stylesheet\" type=\"text/css\" href=\"$CSS_BASE/ReadiumCSS-after.css\"/>\n")
            append("<style type=\"text/css\">\n")
            append(ContinuousStyleBuilders.bundledFontFaces(FONT_BASE))
            append("</style>\n")
            append(TYPOGRAPHY_OVERRIDE_STYLE_ELEMENT)
            append("\n")
            append("<style type=\"text/css\" id=\"riffle-table-fit\">\n")
            append(TableFit.CSS)
            append("</style>\n")
            append(domReadyScript(sized = allImagesSized(html)))
        }
        val headCloseIdx = out.indexOf("</head>", ignoreCase = true)
        out = if (headCloseIdx >= 0) {
            out.substring(0, headCloseIdx) + afterBlock + out.substring(headCloseIdx)
        } else {
            out + afterBlock
        }

        // 3. The --USER__ style attribute on <html>.
        val styleAttr = buildHtmlStyleAttr(prefs).replace("\"", "&quot;")
        val htmlTag = REGEX_HTML_OPEN.find(out)
        if (htmlTag != null) {
            val insertAt = htmlTag.range.last + 1
            out = out.substring(0, insertAt) + " style=\"$styleAttr\"" + out.substring(insertAt)
        }
        return out
    }

    /**
     * JS that sets the `--USER__*` style attribute on `<html>` for live non-theme preference
     * changes (margins, font size, …) without toggling visibility.
     */
    fun buildStyleSetJs(prefs: FormattingPreferences): String =
        ContinuousStyleBuilders.buildStyleSetAttributeJs(continuousUserStyle(prefs))

    /**
     * Picks between [buildStyleSetJs] and [buildStyleInjectionJs] for a live preference change.
     * Theme changes require tile-cache invalidation; all other changes use the no-toggle path.
     */
    fun buildLiveUpdateJs(oldPrefs: FormattingPreferences, newPrefs: FormattingPreferences): String =
        if (oldPrefs.theme != newPrefs.theme) buildStyleInjectionJs(newPrefs) else buildStyleSetJs(newPrefs)

    /**
     * Theme-switch JS that re-sets the `style` attribute and toggles visibility so Chromium
     * invalidates the composited raster tiles the off-screen pre-raster cache holds.
     */
    fun buildStyleInjectionJs(prefs: FormattingPreferences): String =
        ContinuousStyleBuilders.buildStyleInjectionJs(continuousUserStyle(prefs))

    // ── Decoration JS (shared builders) ────────────────────────────────────────────────────────

    val CLEAR_HIGHLIGHT_JS: String get() = ContinuousAnnotationJs.CLEAR_HIGHLIGHT_JS

    val CLEAR_SEARCH_HIGHLIGHTS_JS: String get() = ContinuousAnnotationJs.CLEAR_SEARCH_HIGHLIGHTS_JS

    val CLEAR_ANNOTATION_HIGHLIGHTS_JS: String get() = ContinuousAnnotationJs.CLEAR_ANNOTATION_HIGHLIGHTS_JS

    fun applySearchHighlightsJs(
        inactiveTexts: List<String>,
        inactiveCssColor: String,
        activeText: String?,
        activeProgression: Float,
        activeCssColor: String,
    ): String = ContinuousAnnotationJs.applySearchHighlightsJs(
        inactiveTexts, inactiveCssColor, activeText, activeProgression, activeCssColor,
    )

    fun applyAnnotationHighlightsJs(annotations: List<AnnotationHighlight>): String =
        ContinuousAnnotationJs.applyAnnotationHighlightsJs(annotations)

    fun highlightIdJs(fragmentId: String, cssColor: String): String =
        ContinuousAnnotationJs.highlightIdJs(fragmentId, cssColor)

    fun highlightTextJs(text: String, cssColor: String): String =
        ContinuousAnnotationJs.highlightTextJs(text, cssColor)
}
