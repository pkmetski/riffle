package com.riffle.feature.reader

/**
 * Targeted typography overrides for EPUBs whose publisher CSS uses high-specificity selectors
 * (e.g. Safari Books Online's `#sbo-rt-content p { line-height: 125% }`) that beat Readium's
 * own `body`-level user-property rules.
 *
 * Strategy: inject a stylesheet that, for each user-controlled CSS property, asserts the
 * `--USER__*` variable with `!important` on the elements where the publisher is likely to
 * win the cascade. The rule is gated on `:root[style*="--USER__name"]` so it only fires
 * when the user has actually customised the property — keeping publisher typography intact
 * on uncustomised books.
 *
 * Specificity caveat: this beats publisher rules that lack `!important`. A hostile EPUB that
 * combines high-specificity selectors *with* `!important` would still win.
 */
data class TypographyOverride(
    val userPropertyName: String,
    // Each (property, value) pair becomes one CSS declaration with !important. List of pairs
    // (not Map) because order matters in CSS and a property could appear twice if ever needed.
    val declarations: List<Pair<String, String>>,
    val elements: String,
    // Number of times to repeat the `[style*="…"]` attribute selector on the `:root` gate.
    // Each repetition adds (0,1,0) to specificity. Bump above 1 when Readium's own ReadiumCSS
    // rule for the same property targets the element with higher specificity AND `!important`
    // — in which case matching specificity is the only way to win the cascade.
    val gateAttrReps: Int = 1,
)

/**
 * Maps a [com.riffle.core.domain.FormattingPreferences] field name to the targeted override
 * that enforces it.
 *
 * The contract test in `TypographyOverrideTest` verifies every field of
 * [com.riffle.core.domain.FormattingPreferences] is either present here or in
 * [EXCLUDED_FROM_TYPOGRAPHY_OVERRIDES] (the documentation of why each field has no CSS override).
 */
val TYPOGRAPHY_OVERRIDES: Map<String, TypographyOverride> = mapOf(
    "lineSpacing" to TypographyOverride(
        userPropertyName = "--USER__lineHeight",
        declarations = listOf("line-height" to "var(--USER__lineHeight)"),
        // Headings deliberately excluded — books style heading line-height tightly (often 1.0)
        // and forcing the body line-height onto them looks wrong.
        elements = "p, li, blockquote, dd, dt, figcaption",
    ),
    "justifyText" to TypographyOverride(
        userPropertyName = "--USER__textAlign",
        declarations = listOf("text-align" to "var(--USER__textAlign)"),
        elements = "p, li, blockquote, dd",
        // Readium's after.css forces `text-align: inherit !important` on `p, li, body` with
        // selector `:root[a][b] :not(blockquote):not(figcaption) p` (specificity 0,2,4). With
        // a single `[style*=…]` we'd land at (0,1,2) and lose, leaving `p` inheriting from
        // its nearest div ancestor — which for publisher CSS like Safari Books Online's
        // `#sbo-rt-content div { text-align: left }` (1,0,1, non-important) breaks justify
        // on everything wrapped in a semantic div (blockquotes, sidebars, list items,
        // callouts). 3 attribute reps → (0,3,2), beating Readium on the second component.
        gateAttrReps = 3,
    ),
    "fontFamily" to TypographyOverride(
        userPropertyName = "--USER__fontFamily",
        declarations = listOf("font-family" to "var(--USER__fontFamily)"),
        // `pre`/`code`/`kbd`/`samp` deliberately excluded so monospace code keeps its font.
        // Headings included so picking a reading font feels consistent across body and titles.
        elements = "body, p, li, blockquote, dd, dt, h1, h2, h3, h4, h5, h6, figcaption",
    ),
)

/**
 * Fields of [com.riffle.core.domain.FormattingPreferences] that have no targeted typography
 * override, with the reason. The contract test asserts every excluded field has a documented
 * reason so future maintainers don't accidentally add a field to this list as a way of silencing
 * the test.
 */
val EXCLUDED_FROM_TYPOGRAPHY_OVERRIDES: Map<String, String> = mapOf(
    "margins" to "Page margins: left/right come from Readium's built-in body padding (scales with " +
        "--USER__pageMargins). Top/bottom in PAGINATED mode come from static padding on our fragment " +
        "container (applied before any WebView paints, so no reflow). In SCROLL mode no container " +
        "padding is applied — container padding would create a permanent white strip because the WebView " +
        "sits below topPx and content scrolls inside it (the gap never closes). We do NOT inject a " +
        ":root override for top/bottom: in paginated mode that injected AFTER first paint, causing the " +
        "'page falls from above' bug.",
    "fontSize" to "Applied via root-em multiplier; a per-element override would flatten the publisher's size hierarchy.",
    "theme" to "Multi-property (background, text colour, link colour, image filters) — handled by Readium's theme stylesheet, not a single override.",
    "orientation" to "Layout/scroll mode, not a CSS property.",
    "doublePageSpread" to "Column-count layout mode, driven by the EpubPreferences.columnCount preference (--USER__colCount).",
    "paginatedColumnCount" to "Paginated column layout, driven by the EpubPreferences.columnCount preference (--USER__colCount).",
    "forcePaginatedInLandscape" to "Layout behaviour override (forces Horizontal orientation in landscape); resolved in the mapper before CSS generation, not a CSS property.",
    "showChapterMap" to "UI affordance outside the reader content; no CSS implication.",
    "coloredChapterMap" to "Chapter-map rendering style outside the reader content; no CSS implication.",
    "showReadingProgressLabels" to "UI affordance outside the reader content; no CSS implication.",
    "showCurrentChapterLabel" to "UI affordance outside the reader content; no CSS implication.",
    "showReadingTimeEstimate" to "UI affordance outside the reader content; no CSS implication.",
    "themeSchedule" to "Schedule metadata used to derive the resolved theme at runtime; has no direct CSS implication.",
    "autoReaderThemeMode" to "Auto-theme resolution mode metadata; the resolved concrete theme is applied through Readium's theme stylesheet, not a targeted CSS override.",
    "appThemeReaderThemes" to "Light-app/dark-app Auto-theme mapping metadata; the resolved concrete theme is applied through Readium's theme stylesheet, not a targeted CSS override.",
    "autoScrollWpm" to "Auto-Scroll pace (words-per-minute); a kinetics setting consumed by AutoScrollController, not a CSS property.",
    "showAutoScroll" to "Settings toggle gating the reader top-bar Auto-Scroll icon; UI affordance, not a CSS property.",
    "cadenceWpm" to "Cadence pace (words-per-minute); a timing setting consumed by CadenceController/WpmTicker, not a CSS property.",
    "showCadence" to "Settings toggle gating the reader top-bar Cadence icon; UI affordance, not a CSS property.",
    "cadenceHighlightColor" to "Cadence sentence-highlight colour; applied via the highlight decoration renderer (same palette as annotations/readaloud), not a per-element CSS override.",
    "cadencePlatformSupported" to "Device WebView capability flag (Intl.Segmenter feature-detect); hides the Cadence Settings entry on unsupported WebViews, not a CSS property.",
)

/**
 * Produces the CSS injected into every reflowable EPUB resource. Idempotent and pure — the
 * caller is responsible for inserting it as a `<style>` element with a stable id so repeated
 * injections don't accumulate.
 *
 * Note: `:where()` would keep selector specificity tidy but is unsupported on Chromium <88
 * (Jan 2021), which means it fails on the WebView shipped with the Android 7.1.1 harness
 * AVD — the whole rule gets rejected as invalid and the override silently does nothing. We
 * emit a plain comma-expanded selector list instead; specificity ends up at (0,1,1) per
 * selector which is enough to beat hostile publisher rules paired with `!important`.
 */
// ReadiumCSS gates two-column `--USER__colCount` behind `@media (min-width: 60em)`, so a paginated viewport below 60em (high-dpr e-ink tablets land ~55em) silently falls back to one column — re-assert the user's column count ungated at every width.
private val COLUMN_COUNT_OVERRIDE_CSS: String =
    """
    :root[style*="--USER__colCount"] {
      column-count: var(--USER__colCount) !important;
    }
    :root[style*="--USER__colCount: 2"],
    :root[style*="--USER__colCount:2"] {
      column-width: auto !important;
    }
    """.trimIndent()

// Excludes stylesheets/images/fonts/OPF/NCX so the transform never rewrites XML or binary resources.
fun isReflowableHtmlPath(path: String?): Boolean {
    val ext = (path ?: return false).substringAfterLast('.', "").lowercase()
    return ext == "xhtml" || ext == "html" || ext == "htm"
}

private val HEAD_CLOSE_REGEX = Regex("</head>", RegexOption.IGNORE_CASE)

fun typographyOverrideCss(): String =
    (
        TYPOGRAPHY_OVERRIDES.values.joinToString("\n") { override ->
        val gate = """:root""" +
            """[style*="${override.userPropertyName}"]""".repeat(override.gateAttrReps)
        // Empty `elements` means the rule targets `:root` itself.
        val selectorList = if (override.elements.isBlank()) {
            gate
        } else {
            override.elements
                .split(",")
                .joinToString(",\n") { "$gate ${it.trim()}" }
        }
        val declarations = override.declarations
            .joinToString("\n          ") { (prop, value) -> "$prop: $value !important;" }
        """
        $selectorList {
          $declarations
        }
        """.trimIndent()
        } + "\n" + COLUMN_COUNT_OVERRIDE_CSS
        )

// Cached because the output is fully determined by the compile-time TYPOGRAPHY_OVERRIDES
// constant. Called on every chapter load, so recomputing joinToString and string splits on
// each call wastes allocations on the WebCore/UI thread hot paths.
val TYPOGRAPHY_OVERRIDE_CSS: String = typographyOverrideCss()

// Shared by the pre-paint served element and the post-load install-script fallback so both address the same `<style>`.
const val TYPOGRAPHY_OVERRIDE_STYLE_ID: String = "riffle-typography-override"

// Value-agnostic (reads the inline `--USER__*` variables) so it survives live typography/column toggles with no re-injection.
val TYPOGRAPHY_OVERRIDE_STYLE_ELEMENT: String =
    "<style type=\"text/css\" id=\"$TYPOGRAPHY_OVERRIDE_STYLE_ID\">\n$TYPOGRAPHY_OVERRIDE_CSS\n</style>"

/**
 * Inserts [TYPOGRAPHY_OVERRIDE_STYLE_ELEMENT] before `</head>` so every served reflowable resource
 * carries the full typography override (line-height, justify, font-family, column-count) **pre-paint**
 * — the Readium-backed paginated/vertical modes would otherwise apply it post-page-load and the text
 * visibly reflows on open. Idempotent via [TYPOGRAPHY_OVERRIDE_STYLE_ID]; a no-op without `</head>`
 * (the [TYPOGRAPHY_OVERRIDE_INSTALL_SCRIPT] post-load path stays the fallback for lazy resources that
 * are not served through this transform, e.g. the O'Reilly `length()`-without-read lazy container).
 */
fun injectTypographyOverrideStyleElement(html: String): String {
    if (html.contains("id=\"$TYPOGRAPHY_OVERRIDE_STYLE_ID\"")) return html
    val match = HEAD_CLOSE_REGEX.find(html) ?: return html
    return buildString(html.length + TYPOGRAPHY_OVERRIDE_STYLE_ELEMENT.length + 1) {
        append(html, 0, match.range.first)
        append(TYPOGRAPHY_OVERRIDE_STYLE_ELEMENT)
        append('\n')
        append(html, match.range.first, html.length)
    }
}

private val INSTALL_JS: String = run {
    val css = TYPOGRAPHY_OVERRIDE_CSS
        .replace("\\", "\\\\")
        .replace("`", "\\`")
        .replace("$", "\\\$")
    """
        (function() {
          var id = '$TYPOGRAPHY_OVERRIDE_STYLE_ID';
          if (document.getElementById(id)) return;
          var style = document.createElement('style');
          style.id = id;
          style.textContent = `$css`;
          document.head.appendChild(style);
        })();
    """.trimIndent()
}

/**
 * Post-load fallback that idempotently injects [typographyOverrideCss] into `document.head`. The
 * primary path is the pre-paint [injectTypographyOverrideStyleElement] served element; this script
 * only takes effect (same [TYPOGRAPHY_OVERRIDE_STYLE_ID]) on resources that never went through that
 * transform (lazy O'Reilly resources). Safe to evaluate multiple times — the stable id prevents
 * duplicate `<style>` elements, so it is a no-op whenever the served element is already present.
 */
val TYPOGRAPHY_OVERRIDE_INSTALL_SCRIPT: String = INSTALL_JS
