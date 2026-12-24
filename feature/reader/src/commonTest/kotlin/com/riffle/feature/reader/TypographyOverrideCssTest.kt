package com.riffle.feature.reader

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class TypographyOverrideCssTest {

    // The override CSS must gate each rule on the variable's presence on :root. Without the
    // gate, the override would apply universally — including to books the user hasn't
    // customised — overriding the publisher's typography unconditionally.
    @Test
    fun every_override_rule_is_gated_on_root_style_variable_presence() {
        val css = typographyOverrideCss()
        TYPOGRAPHY_OVERRIDES.values.forEach { override ->
            val props = override.declarations.joinToString(", ") { it.first }
            assertTrue(
                css.contains(":root[style*=\"${override.userPropertyName}\"]"),
                "Override for $props must be gated on :root[style*=\"${override.userPropertyName}\"]",
            )
        }
    }

    // Without !important, hostile publisher rules like `#sbo-rt-content p { ... }` (0,1,1)
    // would beat our (0,1,1) gate+element selectors on source order alone.
    @Test
    fun every_override_uses_important() {
        val css = typographyOverrideCss()
        TYPOGRAPHY_OVERRIDES.values.forEach { override ->
            override.declarations.forEach { (property, value) ->
                val rule = Regex("${Regex.escape(property)}:\\s*${Regex.escape(value)}\\s*!important")
                assertNotNull(
                    rule.find(css),
                    "Override for $property must use !important",
                )
            }
        }
    }

    // No margins typography override: an injected :root padding lands after first paint and
    // visibly drops the page on every chapter start (the "page falls from above" bug).
    @Test
    fun margins_has_no_post_paint_root_padding_override() {
        assertFalse(TYPOGRAPHY_OVERRIDES.containsKey("margins"))
        assertFalse(typographyOverrideCss().contains("padding-top"))
    }

    // Regression guard: text-align is the one user property where ReadiumCSS's own rule uses
    // `text-align: inherit !important` on `p, li, body` at specificity (0,2,4). With a single
    // `[style*=…]` gate our rule lands at (0,1,2) and loses — so `p` inherits from its nearest
    // div ancestor, and publisher CSS like Safari Books Online's
    // `#sbo-rt-content div { text-align: left }` (1,0,1) wins on that div, leaving paragraphs
    // wrapped in semantic divs left-aligned even when the user has chosen justify. The bumped
    // reps push us to (0,3,2) which beats Readium.
    @Test
    fun justify_text_override_has_enough_specificity_to_beat_readium_inherit_rule() {
        val override = TYPOGRAPHY_OVERRIDES.getValue("justifyText")
        assertTrue(
            override.gateAttrReps >= 3,
            "justifyText must repeat its gate attribute selector at least 3 times to beat " +
                "Readium's (0,2,4) `text-align: inherit !important` rule on p/li/body.",
        )
        val css = typographyOverrideCss()
        assertTrue(
            css.contains(
                ":root" + "[style*=\"--USER__textAlign\"]".repeat(3),
            ),
            "Generated CSS must contain :root[style*=\"--USER__textAlign\"] x3.",
        )
    }

    // ReadiumCSS gates the two-column --USER__colCount override behind @media(min-width:60em),
    // so double-page silently renders one column on sub-60em paginated viewports (high-dpr
    // e-ink tablets). The injected CSS must re-assert the user's column count ungated.
    @Test
    fun column_count_override_is_ungated_by_any_media_query() {
        val css = typographyOverrideCss()
        assertTrue(
            css.contains(":root[style*=\"--USER__colCount\"]"),
            "Injected CSS must re-assert column-count from --USER__colCount so double-page works below 60em.",
        )
        assertTrue(
            Regex("column-count:\\s*var\\(--USER__colCount\\)\\s*!important").containsMatchIn(css),
            "column-count must come from var(--USER__colCount) with !important to beat ReadiumCSS.",
        )
        // Two columns only resolve when column-width is auto; pin it to the colCount:2 case so the
        // single-column path keeps Readium's own column-width / line-length. Match both the spaced
        // and unspaced inline-style serialisations so a Readium serialisation change can't silently
        // drop the rule.
        assertTrue(
            css.contains(":root[style*=\"--USER__colCount: 2\"]") &&
                css.contains(":root[style*=\"--USER__colCount:2\"]"),
            "Two-column override must match both --USER__colCount: 2 and --USER__colCount:2 serialisations.",
        )
        assertTrue(
            Regex("column-width:\\s*auto\\s*!important").containsMatchIn(css),
            "Two-column spread must force column-width:auto so column-count:2 fills below 60em.",
        )
        assertFalse(
            css.contains("@media"),
            "The column-count override must not be wrapped in a media query, or it regresses below 60em.",
        )
    }

    // Injection JS must be idempotent — page-load fires more than once per page during
    // reflow, and naive injection would accumulate <style> tags.
    @Test
    fun install_script_is_idempotent_via_stable_id() {
        val js = TYPOGRAPHY_OVERRIDE_INSTALL_SCRIPT
        assertTrue(js.contains("getElementById"), "Install script must check for an existing element by id before appending")
        assertTrue(js.contains("riffle-typography-override"), "Install script must use a stable id")
    }

    // The pre-paint style element carries the ungated column-count rule so a chapter paints its
    // final column count on first paint (no post-load 1->2 reflow at chapter start, #1463 follow-up).
    @Test
    fun prepaint_column_style_element_carries_ungated_column_rule() {
        assertTrue(
            TYPOGRAPHY_OVERRIDE_STYLE_ELEMENT.contains("id=\"$TYPOGRAPHY_OVERRIDE_STYLE_ID\""),
            "Pre-paint style element must carry the stable column-count id.",
        )
        assertTrue(
            Regex("column-count:\\s*var\\(--USER__colCount\\)\\s*!important")
                .containsMatchIn(TYPOGRAPHY_OVERRIDE_STYLE_ELEMENT),
            "Pre-paint style element must re-assert column-count from var(--USER__colCount) !important.",
        )
        assertFalse(
            TYPOGRAPHY_OVERRIDE_STYLE_ELEMENT.contains("@media"),
            "Pre-paint column rule must stay ungated or it regresses below 60em.",
        )
    }

    // Regression guard for the paginated/vertical open-FOUC: the pre-paint served element must carry
    // EVERY typography override (not just column-count), so the Readium-backed modes paint the user's
    // line-height, justify and font-family on first paint instead of reflowing the text post-page-load.
    // If the served element were narrowed back to column-count only, every TYPOGRAPHY_OVERRIDES rule
    // would again land post-paint and the text would visibly change on open.
    @Test
    fun prepaint_style_element_carries_every_typography_override() {
        TYPOGRAPHY_OVERRIDES.values.forEach { override ->
            assertTrue(
                TYPOGRAPHY_OVERRIDE_STYLE_ELEMENT.contains(":root[style*=\"${override.userPropertyName}\"]"),
                "Pre-paint style element must carry the ${override.userPropertyName} override so it applies before first paint.",
            )
            override.declarations.forEach { (property, value) ->
                assertTrue(
                    Regex("${Regex.escape(property)}:\\s*${Regex.escape(value)}\\s*!important")
                        .containsMatchIn(TYPOGRAPHY_OVERRIDE_STYLE_ELEMENT),
                    "Pre-paint style element must assert $property: $value !important pre-paint.",
                )
            }
        }
    }

    // The injector inserts the pre-paint <style> before </head> so the rule is in the served HTML
    // BEFORE first paint, covering preloaded off-screen chapters that never get a post-load script.
    @Test
    fun inject_places_column_style_before_head_close() {
        val html = "<html><head><title>t</title></head><body><p>hi</p></body></html>"
        val out = injectTypographyOverrideStyleElement(html)
        val styleIdx = out.indexOf("id=\"$TYPOGRAPHY_OVERRIDE_STYLE_ID\"")
        val headCloseIdx = out.indexOf("</head>")
        assertTrue(styleIdx in 0 until headCloseIdx, "Style must be injected before </head>.")
    }

    // Idempotent: a resource already carrying the pre-paint style (e.g. re-served after a mode
    // switch) must not accumulate duplicate <style> tags.
    @Test
    fun inject_is_idempotent() {
        val html = "<html><head></head><body></body></html>"
        val once = injectTypographyOverrideStyleElement(html)
        val twice = injectTypographyOverrideStyleElement(once)
        assertEquals(once, twice)
        assertEquals(
            1,
            Regex("id=\"$TYPOGRAPHY_OVERRIDE_STYLE_ID\"").findAll(twice).count(),
            "Re-injection must not add a second column-count <style>.",
        )
    }

    // Case-insensitive </HEAD> must still match — some publisher XHTML uppercases tags.
    @Test
    fun inject_matches_head_close_case_insensitively() {
        val html = "<html><HEAD></HEAD><body></body></html>"
        val out = injectTypographyOverrideStyleElement(html)
        assertTrue(out.contains("id=\"$TYPOGRAPHY_OVERRIDE_STYLE_ID\""), "Uppercase </HEAD> must still receive the style.")
    }

    // No </head> (malformed fragment) -> unchanged, leaving the post-load install script as fallback.
    @Test
    fun inject_is_noop_without_head_close() {
        val html = "<div>fragment with no head</div>"
        assertEquals(html, injectTypographyOverrideStyleElement(html))
    }

    // Only reflowable content documents receive the pre-paint style: stylesheets, images, fonts and
    // the OPF/NCX must be left untouched so the publication parser still reads them as XML/binary.
    @Test
    fun only_html_content_documents_are_targeted() {
        listOf("OEBPS/ch1.xhtml", "ch2.html", "notes.HTM", "a/b/c.xhtml").forEach {
            assertTrue(isReflowableHtmlPath(it), "$it should be treated as reflowable HTML")
        }
        listOf(
            "OEBPS/content.opf",
            "toc.ncx",
            "styles/main.css",
            "images/cover.jpg",
            "fonts/serif.otf",
            "noextension",
            null,
        ).forEach {
            assertFalse(isReflowableHtmlPath(it), "$it should NOT be treated as reflowable HTML")
        }
    }
}
