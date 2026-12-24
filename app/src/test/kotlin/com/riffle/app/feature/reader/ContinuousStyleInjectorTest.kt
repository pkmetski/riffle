package com.riffle.app.feature.reader

import com.riffle.core.domain.FormattingPreferences
import com.riffle.core.domain.ReaderFontFamily
import com.riffle.core.domain.ReaderTheme
import com.riffle.core.models.EmphasisStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.riffle.feature.reader.AnnotationHighlight

/**
 * Continuous mode injects the SAME ReadiumCSS Scroll/Paginated mode uses, driven by the
 * `--USER__*` settings attribute on `<html>`. These tests pin the attribute that
 * [FormattingPreferencesMapper] -> Readium's UserProperties would produce for the same prefs, plus
 * the stylesheet-link injection structure.
 */
class ContinuousStyleInjectorTest {

    private fun attr(prefs: FormattingPreferences): String =
        ContinuousStyleInjector.buildHtmlStyleAttr(prefs)

    // ── html style attribute (--USER__*) ────────────────────────────────────────

    @Test
    fun `always scrolled and advanced (publisher styles off)`() {
        val s = attr(FormattingPreferences())
        assertTrue(s.contains("--USER__view: readium-scroll-on !important;"))
        assertTrue(s.contains("--USER__advancedSettings: readium-advanced-on !important;"))
    }

    @Test
    fun `default font size is 100 percent`() {
        assertTrue(attr(FormattingPreferences()).contains("--USER__fontSize: 100% !important;"))
    }

    @Test
    fun `non-default font size in percent`() {
        assertTrue(attr(FormattingPreferences(fontSize = 1.5f)).contains("--USER__fontSize: 150% !important;"))
    }

    @Test
    fun `default page margins emitted as readium double`() {
        assertTrue(attr(FormattingPreferences()).contains("--USER__pageMargins: 1.0 !important;"))
    }

    @Test
    fun `justify on maps to textAlign justify`() {
        val s = attr(FormattingPreferences(justifyText = true))
        assertTrue(s.contains("--USER__textAlign: justify !important;"))
    }

    @Test
    fun `justify off omits textAlign — publisher alignment preserved (mirrors Readium null contract)`() {
        val s = attr(FormattingPreferences(justifyText = false))
        assertFalse("--USER__textAlign must not be set when justifyText=false", s.contains("--USER__textAlign"))
    }

    @Test
    fun `default line height is omitted (null-gated like the mapper)`() {
        assertFalse(attr(FormattingPreferences()).contains("--USER__lineHeight"))
    }

    @Test
    fun `non-default line height emitted`() {
        // Float→Double widening (1.6f.toDouble()) yields 1.6000000238…, exactly as Readium's
        // Scroll mode emits it (same mapper path), so match on the 1.6 prefix.
        assertTrue(attr(FormattingPreferences(lineSpacing = 1.6f)).contains("--USER__lineHeight: 1.6"))
    }

    // ── font family ──────────────────────────────────────────────────────────────

    @Test
    fun `Original (default) emits no font override — publisher font, matching Readium null mapping`() {
        val s = attr(FormattingPreferences(fontFamily = ReaderFontFamily.Original))
        assertFalse("no font override", s.contains("--USER__fontOverride"))
        assertFalse("no font family", s.contains("--USER__fontFamily"))
    }

    // Regression: the generic "Serif" chip must emit a real serif override, not passthrough.
    @Test
    fun `Serif sets fontOverride and quoted CSS serif family`() {
        val s = attr(FormattingPreferences(fontFamily = ReaderFontFamily.Serif))
        assertTrue(s.contains("--USER__fontOverride: readium-font-on !important;"))
        assertTrue(s.contains("--USER__fontFamily: \"serif\" !important;"))
    }

    @Test
    fun `SansSerif sets fontOverride and quoted family`() {
        val s = attr(FormattingPreferences(fontFamily = ReaderFontFamily.SansSerif))
        assertTrue(s.contains("--USER__fontOverride: readium-font-on !important;"))
        assertTrue(s.contains("--USER__fontFamily: \"sans-serif\" !important;"))
    }

    @Test
    fun `Monospace sets quoted family`() {
        assertTrue(attr(FormattingPreferences(fontFamily = ReaderFontFamily.Monospace))
            .contains("--USER__fontFamily: \"monospace\" !important;"))
    }

    @Test
    fun `Literata sets quoted family`() {
        assertTrue(attr(FormattingPreferences(fontFamily = ReaderFontFamily.Literata))
            .contains("--USER__fontFamily: \"Literata\" !important;"))
    }

    // ── theme / appearance ─────────────────────────────────────────────────────────

    @Test
    fun `Light theme — no appearance flag`() {
        assertFalse(attr(FormattingPreferences(theme = ReaderTheme.Light)).contains("--USER__appearance"))
    }

    @Test
    fun `Dark theme — night appearance, no explicit text colour`() {
        val s = attr(FormattingPreferences(theme = ReaderTheme.Dark))
        assertTrue(s.contains("--USER__appearance: readium-night-on !important;"))
        assertFalse(s.contains("--USER__textColor"))
    }

    @Test
    fun `DarkDim theme — night appearance plus dim grey text colour`() {
        val s = attr(FormattingPreferences(theme = ReaderTheme.DarkDim))
        assertTrue(s.contains("--USER__appearance: readium-night-on !important;"))
        assertTrue(s.contains("--USER__textColor: #AAAAAA !important;"))
    }

    @Test
    fun `Sepia theme — sepia appearance`() {
        assertTrue(attr(FormattingPreferences(theme = ReaderTheme.Sepia))
            .contains("--USER__appearance: readium-sepia-on !important;"))
    }

    // ── HTML injection structure ────────────────────────────────────────────────

    private val sampleHtml =
        "<html xmlns=\"http://www.w3.org/1999/xhtml\"><head><title>t</title></head><body><p>hi</p></body></html>"

    // ── DOM-ready reveal (cold-open latency, 2026-09-25) ────────────────────
    //
    // Chapter load time is dominated by image decode between DOMContentLoaded and `load`. The
    // injected script lets the parent measure + reveal at DOM-ready — but ONLY when every image
    // declares width/height, otherwise decode would reflow an already-revealed viewport.

    @Test
    fun `allImagesSized true when every img declares width and height`() {
        val html = "<html><body><p>x</p><img src=\"a.png\" width=\"10\" height=\"2\"/>" +
            "<IMG SRC=\"b.png\"\n  HEIGHT=\"3\" WIDTH=\"4\" /></body></html>"
        assertTrue(ContinuousStyleInjector.allImagesSized(html))
    }

    @Test
    fun `allImagesSized false when any img lacks a dimension`() {
        val html = "<html><body><img src=\"a.png\" width=\"10\" height=\"2\"/>" +
            "<img src=\"b.png\" width=\"10\"/></body></html>"
        assertFalse(ContinuousStyleInjector.allImagesSized(html))
    }

    @Test
    fun `allImagesSized false for percentage or auto dimensions`() {
        assertFalse(ContinuousStyleInjector.allImagesSized("<img src=\"a.png\" width=\"100%\" height=\"auto\"/>"))
        assertFalse(ContinuousStyleInjector.allImagesSized("<img src=\"a.png\" width=\"50%\" height=\"20\"/>"))
    }

    @Test
    fun `allImagesSized accepts px-suffixed numeric dimensions`() {
        assertTrue(ContinuousStyleInjector.allImagesSized("<img src=\"a.png\" width=\"120px\" height=\"40px\"/>"))
    }

    @Test
    fun `allImagesSized true for a chapter without images`() {
        assertTrue(ContinuousStyleInjector.allImagesSized("<html><body><p>text only</p></body></html>"))
    }

    @Test
    fun `injectInto emits the DOM-ready bridge script armed when images are sized`() {
        val html = "<html><head><title>t</title></head><body><img src=\"a.png\" width=\"1\" height=\"1\"/></body></html>"
        val out = ContinuousStyleInjector.injectInto(html, FormattingPreferences())
        assertTrue(out.contains("var s=true;"))
        assertTrue(out.contains("window.RiffleChapter.onDomReady()"))
        assertTrue(out.indexOf("var s=true;") < out.indexOf("</head>"))
    }

    @Test
    fun `injectInto emits the DOM-ready bridge script disarmed when an image is unsized`() {
        val html = "<html><head></head><body><img src=\"a.png\"/></body></html>"
        val out = ContinuousStyleInjector.injectInto(html, FormattingPreferences())
        assertTrue(out.contains("var s=false;"))
    }

    @Test
    fun `injectInto adds before and after ReadiumCSS links`() {
        val out = ContinuousStyleInjector.injectInto(sampleHtml, FormattingPreferences())
        assertTrue(out.contains("readium/readium-css/ReadiumCSS-before.css"))
        assertTrue(out.contains("readium/readium-css/ReadiumCSS-after.css"))
    }

    @Test
    fun `injectInto puts before-css after head open and after-css before head close`() {
        val out = ContinuousStyleInjector.injectInto(sampleHtml, FormattingPreferences())
        val before = out.indexOf("ReadiumCSS-before.css")
        val after = out.indexOf("ReadiumCSS-after.css")
        val headClose = out.indexOf("</head>")
        assertTrue("before precedes after", before < after)
        assertTrue("after precedes </head>", after < headClose)
    }

    @Test
    fun `injectInto adds the user style attribute onto html`() {
        val out = ContinuousStyleInjector.injectInto(sampleHtml, FormattingPreferences(fontSize = 1.5f))
        assertTrue(out.contains("<html"))
        assertTrue(out.contains("style="))
        assertTrue(out.contains("--USER__fontSize: 150% !important;"))
    }

    @Test
    fun `injectInto includes bundled font-face declarations`() {
        val out = ContinuousStyleInjector.injectInto(sampleHtml, FormattingPreferences())
        assertTrue(out.contains("@font-face"))
        assertTrue(out.contains("Literata-Regular.ttf"))
        assertTrue(out.contains("OpenDyslexic-Regular.otf"))
    }

    @Test
    fun `injectInto embeds typography override CSS after ReadiumCSS-after to beat its text-align inherit rule`() {
        val out = ContinuousStyleInjector.injectInto(sampleHtml, FormattingPreferences())
        val afterIdx = out.indexOf("ReadiumCSS-after.css")
        val overrideIdx = out.indexOf("riffle-typography-override")
        val headCloseIdx = out.indexOf("</head>")
        assertTrue("override style block present", overrideIdx >= 0)
        assertTrue("override after ReadiumCSS-after", overrideIdx > afterIdx)
        assertTrue("override before </head>", overrideIdx < headCloseIdx)
        // Verify the justify gate uses 3 attribute-selector repetitions (specificity 0,3,2) to
        // beat ReadiumCSS-after.css's text-align: inherit !important rule (specificity 0,2,4).
        assertTrue("3x gate attr reps present", out.contains("[style*=\"--USER__textAlign\"][style*=\"--USER__textAlign\"][style*=\"--USER__textAlign\"]"))
    }

    @Test
    fun `injectInto overrides RS maxMediaHeight to none to prevent vh feedback loop`() {
        // ReadiumCSS-before.css caps images at max-height: 95vh !important. In continuous
        // mode each ChapterWebView height = full chapter content height, so window.innerHeight
        // = chapter height (not the visible screen). This creates a feedback loop where image
        // height → chapter height → vh → image height collapses toward zero each iteration.
        // Overriding --RS__maxMediaHeight to none breaks the loop; max-width: 100% still applies.
        val out = ContinuousStyleInjector.injectInto(sampleHtml, FormattingPreferences())
        assertTrue(
            "--RS__maxMediaHeight must be overridden to none to prevent the vh feedback loop",
            out.contains("--RS__maxMediaHeight: none"),
        )
        // The override must appear after ReadiumCSS-before.css (to win the cascade at equal
        // specificity via document order) and before ReadiumCSS-after.css.
        val beforeCssIdx = out.indexOf("ReadiumCSS-before.css")
        val overrideIdx = out.indexOf("--RS__maxMediaHeight: none")
        val afterCssIdx = out.indexOf("ReadiumCSS-after.css")
        assertTrue("override after ReadiumCSS-before.css in document order", overrideIdx > beforeCssIdx)
        assertTrue("override before ReadiumCSS-after.css", overrideIdx < afterCssIdx)
    }

    @Test
    fun `injectInto embeds table-fit CSS so publisher fixed-pixel-width tables reflow within the page`() {
        // Regression: O'Reilly "AI Engineering" tables overflow horizontally. The root cause is
        // that epub.css sets min-width: 96px on td/th (5 columns × 96px = 480px > ~368px page),
        // so table-layout: fixed alone cannot squeeze below that floor. All three rules are needed:
        // width: 100% !important, table-layout: fixed !important, min-width: 0 !important.
        val out = ContinuousStyleInjector.injectInto(sampleHtml, FormattingPreferences())
        assertTrue("riffle-table-fit style block present", out.contains("riffle-table-fit"))
        assertTrue("table width 100% override present", out.contains("width: 100% !important"))
        assertTrue(
            "table-layout fixed must be present so column min-widths cannot push the table beyond 100%",
            out.contains("table-layout: fixed !important"),
        )
        assertTrue(
            "min-width: 0 !important must zero out publisher min-width on cells — O'Reilly epub.css sets min-width: 96px",
            out.contains("min-width: 0 !important"),
        )
        // Must appear after ReadiumCSS-after.css so the !important overrides win in cascade order.
        val afterCssIdx = out.indexOf("ReadiumCSS-after.css")
        val tableFitIdx = out.indexOf("riffle-table-fit")
        val headCloseIdx = out.indexOf("</head>")
        assertTrue("table-fit after ReadiumCSS-after.css", tableFitIdx > afterCssIdx)
        assertTrue("table-fit before </head>", tableFitIdx < headCloseIdx)
    }

    @Test
    fun `injectInto adds default-css only when chapter has no author styles`() {
        val withStyles = "<html><head><style>p{}</style></head><body></body></html>"
        val without = "<html><head><title>t</title></head><body></body></html>"
        assertFalse(ContinuousStyleInjector.injectInto(withStyles, FormattingPreferences())
            .contains("ReadiumCSS-default.css"))
        assertTrue(ContinuousStyleInjector.injectInto(without, FormattingPreferences())
            .contains("ReadiumCSS-default.css"))
    }

    // ── page-load + non-theme live-update style-set JS (no visibility toggle) ────
    //
    // buildStyleSetJs is used at two sites:
    //  1. onPageFinished (initial chapter load): The visibility toggle in buildStyleInjectionJs
    //     creates a race — HEIGHT_MEASUREMENT_JS fires onHeightMeasured → pendingInitialScroll
    //     → container.visibility = VISIBLE, but the RAF restoring visibility: '' hasn't fired
    //     yet. Container is Android-VISIBLE with the chapter root CSS-hidden → blank screen.
    //  2. updatePreferences for non-theme changes (margins, font size, line spacing…): The
    //     visibility:hidden reflow at large margin values (1.8+) is heavy enough to block the
    //     renderer thread longer than the 100 ms restore timeout, causing a persistent blank
    //     screen until the renderer finishes. For layout-only changes the stale tiles show the
    //     old layout shape for at most one or two frames — imperceptible compared to a blank.
    //     Only theme changes need the tile-invalidation toggle (stale sepia tiles against dark
    //     text would make the text invisible).

    @Test
    fun `buildStyleSetJs sets the style attribute without visibility toggle`() {
        val js = ContinuousStyleInjector.buildStyleSetJs(FormattingPreferences(fontSize = 1.5f))
        assertTrue(js.contains("document.documentElement.setAttribute('style'"))
        assertTrue(js.contains("--USER__fontSize: 150% !important;"))
        assertFalse(
            "no visibility: hidden at page load — would race pendingInitialScroll and blank the screen",
            js.contains("visibility"),
        )
    }

    // ── live preference-change JS ───────────────────────────────────────────────

    @Test
    fun `buildStyleInjectionJs sets the documentElement style attribute`() {
        val js = ContinuousStyleInjector.buildStyleInjectionJs(FormattingPreferences(fontSize = 1.5f))
        assertTrue(js.contains("document.documentElement.setAttribute('style'"))
        assertTrue(js.contains("--USER__fontSize: 150% !important;"))
        assertFalse("--USER__textAlign absent when justifyText=false", js.contains("--USER__textAlign"))
    }

    // ── theme-switch tile-cache invalidation ───────────────────────────────────
    //
    // WebSettingsCompat.setOffscreenPreRaster(true) (see #413) is required to stop the
    // chapter-boundary blank flash in Continuous mode, but its side-effect is that a bare
    // :root style-attribute mutation doesn't invalidate the rasterised tiles. The CSSOM
    // updates and getComputedStyle returns the new values, but the composited image on
    // screen still shows the pre-change theme — visible bug: Sepia → Dim leaves sepia
    // background AND the text vanishes entirely.
    //
    // Fix: after the setAttribute, toggle `visibility` on :root to force Chromium to
    // repaint the entire subtree. Restore is idempotent (unconditional `''`) and covered
    // by BOTH requestAnimationFrame AND setTimeout so overlapping rapid switches don't
    // capture a mid-flight `'hidden'` as the "previous" value (which the earlier version
    // did and left the WebView stuck hidden), and a backgrounded WebView with RAF paused
    // still gets restored via the setTimeout fallback.

    @Test
    fun `buildStyleInjectionJs sets root visibility hidden to force Chromium tile invalidation`() {
        val js = ContinuousStyleInjector.buildStyleInjectionJs(FormattingPreferences())
        assertTrue(
            "must set documentElement visibility to 'hidden' after the attribute change — " +
                "this is the ONLY reliable way to invalidate the raster tiles pre-raster keeps alive",
            js.contains("de.style.visibility = 'hidden'"),
        )
    }

    @Test
    fun `buildStyleInjectionJs restores visibility unconditionally not via captured previous value`() {
        // The earlier iteration read `var prevVis = de.style.visibility` and restored via
        // `prevVis || ''`. That looked correct but broke under rapid theme switches: the
        // second call captured `'hidden'` (mid-flight from the first still-pending toggle)
        // and RAF restored to `'hidden'`, stuck-hiding the WebView. This assertion pins
        // the always-empty-string restore so the regression can't return.
        val js = ContinuousStyleInjector.buildStyleInjectionJs(FormattingPreferences())
        assertTrue("restore sets visibility to '' unconditionally", js.contains("de.style.visibility = '';"))
        assertFalse(
            "must NOT restore via captured previous value — race with overlapping switches",
            js.contains("prevVis"),
        )
    }

    @Test
    fun `buildStyleInjectionJs schedules restore via both requestAnimationFrame and setTimeout`() {
        // requestAnimationFrame is paused for backgrounded WebViews; the setTimeout is the
        // belt-and-suspenders fallback so a WV that never comes back on-screen isn't left
        // stuck at `visibility: hidden`.
        val js = ContinuousStyleInjector.buildStyleInjectionJs(FormattingPreferences())
        assertTrue("schedules restore via requestAnimationFrame", js.contains("requestAnimationFrame(restore)"))
        assertTrue("schedules restore via setTimeout fallback", js.contains("setTimeout(restore,"))
    }

    // ── night-mode !important survival ──────────────────────────────────────────
    //
    // ReadiumCSS night mode injects `background-color: transparent !important` on every
    // `:not(a)` descendant of :root. The continuous-mode `<mark>`s are exactly that. Without
    // inline `!important` on each mark's background the highlight paints transparent on Dark
    // / DarkDim — the whole "highlights don't render on dark themes" bug. These assertions
    // pin the `!important` marker on every mark-emitting JS path so a plain revert flips red.

    @Test
    fun `applyAnnotationHighlightsJs new-mark background carries !important`() {
        val js = ContinuousStyleInjector.applyAnnotationHighlightsJs(
            listOf(AnnotationHighlight("id", "text", "rgba(251,191,36,0.50)")),
        )
        // The new-mark assignment is `mark.style.cssText = 'background:' + ann.c + '<suffix>';`.
        // The suffix, embedded verbatim into the JS string, is what carries `!important`.
        assertTrue(
            "new-mark cssText must contain '!important' — actual JS lacks it",
            js.contains("'background:' + ann.c + ' !important;color:inherit;'"),
        )
    }

    @Test
    fun `applyAnnotationHighlightsJs existing-mark recolor carries !important`() {
        // Updating the colour of an already-wrapped annotation must use the same `!important`
        // suffix as the initial wrap. The `.style.background = ann.c` shortcut without
        // `!important` was the original bug on this path.
        val js = ContinuousStyleInjector.applyAnnotationHighlightsJs(
            listOf(AnnotationHighlight("id", "text", "rgba(0,0,0,0.50)")),
        )
        assertTrue(
            "existing-mark recolor must contain '!important' — actual JS lacks it",
            js.contains("m.style.cssText = 'background:' + ann.c + ' !important;color:inherit;'"),
        )
    }

    @Test
    fun `applySearchHighlightsJs inactive-mark background carries !important`() {
        val js = ContinuousStyleInjector.applySearchHighlightsJs(
            inactiveTexts = listOf("query"),
            inactiveCssColor = "rgba(245,166,35,0.30)",
            activeText = null,
            activeProgression = 0f,
            activeCssColor = "rgba(245,166,35,0.30)",
        )
        assertTrue(
            "inactive search mark cssText must contain '!important' — actual JS lacks it",
            js.contains("'background:' + inactiveCss + ' !important;color:inherit;'"),
        )
    }

    @Test
    fun `applySearchHighlightsJs active-mark background carries !important`() {
        val js = ContinuousStyleInjector.applySearchHighlightsJs(
            inactiveTexts = listOf("query"),
            inactiveCssColor = "rgba(245,166,35,0.30)",
            activeText = "query",
            activeProgression = 0.5f,
            activeCssColor = "rgba(245,166,35,0.50)",
        )
        assertTrue(
            "active search mark cssText must contain '!important' — actual JS lacks it",
            js.contains("'background:' + activeCss + ' !important;color:inherit;'"),
        )
    }

    @Test
    fun `highlightTextJs readaloud-sentence mark background carries !important`() {
        val js = ContinuousStyleInjector.highlightTextJs(
            "the quick brown fox",
            "rgba(56,189,248,0.50)",
        )
        // Kotlin-interpolated cssColor bakes into the JS literal — pin the whole background:...
        // decl including the required `!important` marker.
        assertTrue(
            "readaloud-sentence mark cssText must contain '!important' — actual JS lacks it",
            js.contains("'background:rgba(56,189,248,0.50) !important;color:inherit;'"),
        )
    }

    // ── highlight helpers (unchanged) ───────────────────────────────────────────

    @Test
    fun `highlightIdJs uses getElementById not window find so the exact span is highlighted`() {
        // Regression (recording 20260707_162341): continuous mode used `window.find(text)`
        // which lands on the first occurrence in the doc — for repeated phrases or heading
        // text that reappears in body, the mark ended up mid-section instead of at the
        // resolver-picked cd-N. Cadence's `cd-N` ids ARE in the DOM (the tokeniser wrote
        // them) and are chapter-unique, so getElementById is authoritative.
        val js = ContinuousStyleInjector.highlightIdJs("cd-181", "rgba(251,191,36,0.50)")
        assertTrue("must use getElementById for exact-span placement", js.contains("document.getElementById('cd-181')"))
        assertTrue("must NOT fall back to window.find for id-anchored paint", !js.contains("window.find"))
        assertTrue("must clear any prior _riffle_hl mark before applying new one", js.contains("_riffle_hl"))
    }

    @Test
    fun `highlightIdJs blank id short-circuits to CLEAR to avoid a getElementById('') no-op`() {
        val js = ContinuousStyleInjector.highlightIdJs("", "rgba(0,0,0,1)")
        assertEquals(ContinuousStyleInjector.CLEAR_HIGHLIGHT_JS, js)
    }

    @Test
    fun `highlightTextJs escapes single quotes in text`() {
        val js = ContinuousStyleInjector.highlightTextJs("it's a test", "rgba(56,189,248,0.30)")
        assertTrue(js.contains("it\\'s a test"))
        assertFalse(js.contains("it's a test"))
    }

    @Test
    fun `highlightTextJs escapes newlines in text`() {
        val js = ContinuousStyleInjector.highlightTextJs("line one\nline two", "rgba(56,189,248,0.30)")
        assertTrue(js.contains("\\n"))
        assertFalse(js.contains("line one\nline two"))
    }

    @Test
    fun `highlightTextJs uses sentinel to preserve search position after clearing old mark`() {
        // The sentinel trick: a temporary span is inserted AFTER the existing _riffle_hl mark
        // before the outerHTML mutation, so window.find() starts from the end of the previous
        // sentence rather than from the document start (which would find the first occurrence
        // and misplace the highlight when the same word/phrase recurs earlier in the chapter).
        val js = ContinuousStyleInjector.highlightTextJs("test sentence", "rgba(56,189,248,0.30)")
        assertTrue("inserts sentinel after existing mark", js.contains("insertBefore(sentinel, existing.nextSibling)"))
        assertTrue("removes sentinel before searching", js.contains("removeChild(sentinel)"))
        assertTrue("collapses selection after sentinel", js.contains("setStartAfter(sentinel)"))
        // Sentinel must be inserted BEFORE the outerHTML mutation (not after).
        val insertIdx = js.indexOf("insertBefore(sentinel")
        val outerHtmlIdx = js.indexOf("outerHTML = existing.innerHTML")
        assertTrue("sentinel inserted before outerHTML mutation", insertIdx < outerHtmlIdx)
        // And the sentinel must be removed BEFORE window.find() is called.
        val removeIdx = js.indexOf("removeChild(sentinel)")
        val findIdx = js.indexOf("window.find(")
        assertTrue("sentinel removed before window.find()", removeIdx < findIdx)
    }

    // ── CLEAR_ANNOTATION_HIGHLIGHTS_JS ─────────────────────────────────────────

    @Test
    fun `CLEAR removes note-glyph spans before unwrapping marks`() {
        val js = ContinuousStyleInjector.CLEAR_ANNOTATION_HIGHLIGHTS_JS
        val glyphIdx = js.indexOf("data-riffle-note-glyph")
        val markIdx = js.indexOf("data-riffle-ann")
        assertTrue("glyph selector present", glyphIdx >= 0)
        assertTrue("mark selector present", markIdx >= 0)
        assertTrue("glyphs removed before marks (child must go before parent)", glyphIdx < markIdx)
    }

    @Test
    fun `CLEAR uses outerHTML replacement to unwrap marks`() {
        assertTrue(ContinuousStyleInjector.CLEAR_ANNOTATION_HIGHLIGHTS_JS.contains("outerHTML = m.innerHTML"))
    }

    // ── applyAnnotationHighlightsJs — JSON payload ───────────────────────────

    private fun applyJs(vararg annotations: AnnotationHighlight) =
        ContinuousStyleInjector.applyAnnotationHighlightsJs(annotations.toList())

    @Test
    fun `empty list produces empty JSON array`() {
        val js = ContinuousStyleInjector.applyAnnotationHighlightsJs(emptyList())
        assertTrue(js.contains("([])"))
    }

    @Test
    fun `annotation without note emits n colon 0`() {
        val js = applyJs(AnnotationHighlight("ann1", "hello", "#ff0000", hasNote = false))
        assertTrue(js.contains("n:0"))
        assertFalse(js.contains("n:1"))
    }

    @Test
    fun `annotation with note emits n colon 1`() {
        val js = applyJs(AnnotationHighlight("ann1", "hello", "#ff0000", hasNote = true))
        assertTrue(js.contains("n:1"))
    }

    @Test
    fun `each annotation is emitted with id text color and note fields`() {
        val js = applyJs(AnnotationHighlight("myId", "my text", "#abc123", hasNote = false))
        assertTrue("id field", js.contains("id:'myId'"))
        assertTrue("text field", js.contains("t:'my text'"))
        assertTrue("color field", js.contains("c:'#abc123'"))
        assertTrue("note field", js.contains("n:0"))
    }

    @Test
    fun `each annotation is emitted with before and after context fields`() {
        val js = applyJs(
            AnnotationHighlight(
                id = "myId", text = "Куджиа", cssColor = "#abc",
                before = "Али ", after = " решил",
            )
        )
        assertTrue("before field", js.contains("b:'Али '"))
        assertTrue("after field", js.contains("a:' решил'"))
    }

    @Test
    fun `empty before and after produce empty-string b and a fields`() {
        // Legacy annotations (created before context capture) have empty before/after — the
        // emitted JS still carries the fields so the renderer's locateRange can short-circuit
        // to first-match without an undefined-vs-empty-string distinction in JS.
        val js = applyJs(AnnotationHighlight("legacy", "text", "#abc"))
        assertTrue("empty before", js.contains("b:''"))
        assertTrue("empty after", js.contains("a:''"))
    }

    @Test
    fun `single quotes in before and after are escaped`() {
        val js = applyJs(
            AnnotationHighlight(
                "id", "text", "#000",
                before = "don't ", after = " 'quoted'",
            )
        )
        assertTrue("escaped before", js.contains("b:'don\\'t '"))
        assertTrue("escaped after", js.contains("a:' \\'quoted\\''"))
        assertFalse("raw single quote must not appear in before", js.contains("b:'don't "))
    }

    @Test
    fun `newlines in before and after are escaped`() {
        val js = applyJs(
            AnnotationHighlight(
                "id", "text", "#000",
                before = "line1\nline2", after = "tail\rmore",
            )
        )
        // The b field carries the escaped sequence; literal newlines/CRs would break the JS string.
        assertFalse("literal newline must not appear", js.contains("line1\nline2"))
        assertFalse("literal CR must not appear", js.contains("tail\rmore"))
        // Spot-check both escapes survived to the output.
        assertTrue("backslash-n present", js.contains("\\n"))
        assertTrue("backslash-r present", js.contains("\\r"))
    }

    @Test
    fun `multiple annotations are comma-separated in JSON`() {
        val js = applyJs(
            AnnotationHighlight("a1", "first", "#111", hasNote = false),
            AnnotationHighlight("a2", "second", "#222", hasNote = true),
        )
        assertTrue("first id present", js.contains("id:'a1'"))
        assertTrue("second id present", js.contains("id:'a2'"))
        assertTrue("first text present", js.contains("t:'first'"))
        assertTrue("second text present", js.contains("t:'second'"))
        assertTrue("first has n:0", js.contains("n:0"))
        assertTrue("second has n:1", js.contains("n:1"))
    }

    @Test
    fun `single quotes in annotation id are escaped`() {
        val js = applyJs(AnnotationHighlight("it's-id", "text", "#000"))
        assertTrue(js.contains("id:'it\\'s-id'"))
        assertFalse("raw single quote must not appear in id", js.contains("id:'it's-id'"))
    }

    @Test
    fun `single quotes in annotation text are escaped`() {
        val js = applyJs(AnnotationHighlight("ann1", "don't stop", "#000"))
        assertTrue(js.contains("t:'don\\'t stop'"))
        assertFalse("raw single quote must not appear in text", js.contains("t:'don't stop'"))
    }

    @Test
    fun `backslashes in text are escaped`() {
        val js = applyJs(AnnotationHighlight("ann1", "back\\slash", "#000"))
        assertTrue(js.contains("back\\\\slash"))
    }

    @Test
    fun `newlines in text are escaped as backslash-n`() {
        val js = applyJs(AnnotationHighlight("ann1", "line1\nline2", "#000"))
        assertTrue(js.contains("\\n"))
        assertFalse("literal newline must not appear in JS string", js.contains("line1\nline2"))
    }

    @Test
    fun `carriage returns in text are escaped as backslash-r`() {
        val js = applyJs(AnnotationHighlight("ann1", "cr\rtext", "#000"))
        assertTrue(js.contains("\\r"))
    }

    // ── applyAnnotationHighlightsJs — ADR 0056 emphasis ─────────────────────
    // Continuous mode had NO emphasis rendering before this fix: applying B/I/U/S in the
    // highlight sheet did nothing on-page. The renderer now emits an `e:` field carrying the
    // comma-separated tokens, and the injected JS composes an `emphasisStyle()` suffix that
    // is appended to every mark's cssText. Each of the four styles below pins one specific
    // declaration so a regression that drops the suffix (or omits a token) flips exactly one
    // assertion red.

    @Test
    fun `annotation without emphasis emits empty e field`() {
        val js = applyJs(AnnotationHighlight("id", "text", "#000"))
        assertTrue("empty emphasis field", js.contains("e:''"))
    }

    @Test
    fun `annotation with bold emphasis emits bold token in e field`() {
        val js = applyJs(
            AnnotationHighlight("id", "text", "#000", emphasisStyles = setOf(EmphasisStyle.BOLD))
        )
        assertTrue("bold token", js.contains("e:'bold'"))
    }

    @Test
    fun `annotation with multiple styles emits enum-order comma-separated tokens`() {
        // EmphasisStyle.encode joins in enum-declaration order (BOLD,ITALIC,UNDERLINE,STRIKE)
        // so identical sets round-trip to identical strings — pin the ordering here so a
        // regression that sorts alphabetically or by insertion order flips red.
        val js = applyJs(
            AnnotationHighlight(
                "id", "text", "#000",
                emphasisStyles = setOf(EmphasisStyle.UNDERLINE, EmphasisStyle.BOLD),
            )
        )
        assertTrue("enum-ordered tokens", js.contains("e:'bold,underline'"))
    }

    @Test
    fun `emphasisStyle JS helper is injected once per script`() {
        // The helper closure is what actually paints emphasis on each mark — its presence is
        // the load-bearing part of the fix. Without it, `emphasisStyle(ann.e)` is undefined
        // and the mark.style.cssText assignment throws (silently killing the whole per-chapter
        // annotation apply).
        val js = applyJs(AnnotationHighlight("id", "text", "#000"))
        assertTrue("helper declared", js.contains("var emphasisStyle = function(e)"))
    }

    @Test
    fun `emphasisStyle helper maps bold token to font-weight bold important`() {
        val js = applyJs(AnnotationHighlight("id", "text", "#000"))
        assertTrue(
            "bold branch present with !important",
            js.contains("s += 'font-weight:bold !important;'"),
        )
    }

    @Test
    fun `emphasisStyle helper maps italic token to font-style italic important`() {
        val js = applyJs(AnnotationHighlight("id", "text", "#000"))
        assertTrue(
            "italic branch present with !important",
            js.contains("s += 'font-style:italic !important;'"),
        )
    }

    @Test
    fun `emphasisStyle helper combines underline and strike into single text-decoration`() {
        // CSS's `text-decoration: underline line-through` renders both lines on the same
        // element; two separate declarations would overwrite each other so a mark with both
        // styles must combine them.
        val js = applyJs(AnnotationHighlight("id", "text", "#000"))
        assertTrue("underline branch appends underline", js.contains("deco += ' underline'"))
        assertTrue("strike branch appends line-through", js.contains("deco += ' line-through'"))
        assertTrue(
            "combined declaration emitted with !important",
            js.contains("s += 'text-decoration:' + deco.substring(1) + ' !important;'"),
        )
    }

    @Test
    fun `new-mark cssText appends emphasisStyle suffix`() {
        // Regression: without this suffix, applying B/I/U/S on a new highlight in continuous
        // mode has zero visible effect. Pinning the exact assignment shape so a partial
        // revert (e.g. keeping the payload field but dropping the suffix) still fails.
        val js = applyJs(AnnotationHighlight("id", "text", "#000"))
        assertTrue(
            "new-mark cssText concatenates emphasisStyle(ann.e)",
            js.contains(
                "mark.style.cssText = 'background:' + ann.c + ' !important;color:inherit;' + emphasisStyle(ann.e);"
            ),
        )
    }

    @Test
    fun `existing-mark cssText also appends emphasisStyle suffix`() {
        // The in-place update path handles emphasis TOGGLES on already-wrapped highlights
        // (bold → bold+italic without re-locating the range). If it drops the suffix, toggling
        // emphasis on an existing highlight silently no-ops until a full re-decorate.
        val js = applyJs(AnnotationHighlight("id", "text", "#000"))
        assertTrue(
            "existing-mark recolor concatenates emphasisStyle(ann.e)",
            js.contains(
                "m.style.cssText = 'background:' + ann.c + ' !important;color:inherit;' + emphasisStyle(ann.e);"
            ),
        )
    }

    // ── applyAnnotationHighlightsJs — DOM logic ──────────────────────────────

    @Test
    fun `JS sets data-riffle-ann attribute on injected mark`() {
        val js = applyJs(AnnotationHighlight("ann42", "some text", "#ff0"))
        assertTrue(js.contains("data-riffle-ann"))
    }

    @Test
    fun `JS sets data-riffle-note-glyph attribute on injected glyph`() {
        val js = applyJs(AnnotationHighlight("ann42", "text", "#ff0", hasNote = true))
        assertTrue(js.contains("data-riffle-note-glyph"))
    }

    @Test
    fun `note glyph position is clamped to readable viewport inset`() {
        val js = ContinuousStyleInjector.applyAnnotationHighlightsJs(
            listOf(AnnotationHighlight("a1", "text", "red", true, "", "")),
        )

        assertTrue(js.contains("$NOTE_GLYPH_VIEWPORT_INSET_PX - blockRect.left"))
        assertTrue(js.contains("var relLeft = Math.max("))
    }

    @Test
    fun `existing marks are updated in-place via cssText rewrite`() {
        val js = applyJs(AnnotationHighlight("ann1", "text", "#abc"))
        // Multi-paragraph annotations produce one <mark> per block — the in-place update path
        // walks every mark that already shares the id and recolours each. cssText (not the
        // .background shortcut) is required so the `!important` suffix survives ReadiumCSS
        // night-mode's `background-color: transparent !important` on `:not(a)`.
        assertTrue(js.contains("m.style.cssText"))
        // And it relocates only for NEW annotations (after the in-place branch returns).
        assertTrue(js.contains("existingAll"))
    }

    @Test
    fun `new annotations are located via context-aware locateRanges not window-find`() {
        // window.find() matches the FIRST occurrence document-wide — wrong when the highlighted
        // text repeats. The new algorithm builds a flat text index and picks the occurrence whose
        // surrounding context matches the stored b/a.
        val js = applyJs(AnnotationHighlight("ann1", "text", "#abc"))
        assertTrue("locateRanges function defined", js.contains("locateRanges"))
        assertTrue("flat text index built via TreeWalker", js.contains("createTreeWalker"))
        // The match strictly compares to ann.b / ann.a — no fuzzy substring scoring that could
        // pick a wrong occurrence sharing a common 10-char suffix/prefix.
        assertTrue("exact before-context comparison", js.contains("beforeWin === before"))
        assertTrue("exact after-context comparison", js.contains("afterWin === after"))
    }

    @Test
    fun `multi-paragraph snippets are chunked on newlines and located per block`() {
        // Selection.toString() glues block content with "\n" / "\n\n"; the flat index has NO
        // separators between blocks, so a multi-paragraph snippet would never match as a single
        // string. The renderer splits on /\n+/ and locates each chunk sequentially, anchored to
        // after the previous chunk's end so duplicates earlier in the document can't capture it.
        val js = applyJs(AnnotationHighlight("ann1", "text", "#abc"))
        assertTrue("snippet split on newlines", js.contains("ann.t.split(/\\n+/)"))
        assertTrue("sequential anchor via searchFrom", js.contains("searchFrom"))
    }

    @Test
    fun `cross-block ranges are rejected via __riffleSafeWrap to avoid reparenting block elements`() {
        // extractContents() + insertNode() reparents block descendants as inline children of
        // <mark>, orphaning the tail of the last partially-selected block. __riffleSafeWrap
        // checks the block ancestor of each endpoint and refuses to wrap when they differ.
        val js = applyJs(AnnotationHighlight("ann1", "text", "#abc"))
        assertTrue("safe-wrap helper installed", js.contains("__riffleSafeWrap"))
        assertTrue("wrap call goes through the helper", js.contains("window.__riffleSafeWrap(range, mark)"))
    }

    @Test
    fun `text nodes inside existing annotation marks are skipped when building the flat index`() {
        // The b/a context was captured against the unmarked DOM, so the text inside a previously
        // placed [data-riffle-ann] mark must not appear in the flat index — otherwise a new
        // annotation whose context happens to surround an earlier mark could fail to match.
        val js = applyJs(AnnotationHighlight("ann1", "text", "#abc"))
        assertTrue("skip text inside existing marks", js.contains("[data-riffle-ann]"))
    }

    @Test
    fun `flat index is invalidated after each mark insertion to track DOM mutation`() {
        // surroundContents() splits the start/end text nodes — the cached flat index becomes
        // stale, so subsequent annotations in the same call must rebuild it.
        val js = applyJs(
            AnnotationHighlight("ann1", "first", "#abc"),
            AnnotationHighlight("ann2", "second", "#abc"),
        )
        assertTrue("flatIdx invalidated post-insert", js.contains("flatIdx = null"))
    }

    @Test
    fun `stale marks are removed when their id is no longer in the annotation list`() {
        val js = applyJs(AnnotationHighlight("ann1", "text", "#abc"))
        // validIds is the guard that removes marks whose id is absent from the current list.
        assertTrue(js.contains("validIds"))
        assertTrue(js.contains("outerHTML = m.innerHTML"))
    }

    @Test
    fun `glyph is added when annotation gains a note`() {
        val js = applyJs(AnnotationHighlight("ann1", "text", "#abc", hasNote = true))
        // The branch: if ann.n && !eg && !ann.s → makeGlyph. Highlights mode gates on `!ann.s`
        // because the glyph would overlap the accent-bar tap span.
        assertTrue(js.contains("ann.n && !eg && !ann.s"))
        assertTrue(js.contains("makeGlyph"))
    }

    @Test
    fun `glyph is removed when annotation loses its note`() {
        val js = applyJs(AnnotationHighlight("ann1", "text", "#abc", hasNote = false))
        // The branch: (!ann.n || ann.s) && eg → eg.remove(). Removing on ann.s covers the
        // FullBook → Highlights toggle so a stale glyph doesn't linger after the transition.
        assertTrue(js.contains("(!ann.n || ann.s) && eg"))
        assertTrue(js.contains("eg.remove()"))
    }

    // Highlights-mode annotations must NOT get a note glyph — the glyph sits in the same left
    // gutter as the accent-bar tap span and, injected later than the static tap span, catches the
    // click first (only the note reader opens instead of highlight actions). Both the new-mark
    // branch and the in-place update branch are gated on `!ann.s`; reverting either regresses.
    @Test
    fun `Highlights mode suppresses the note glyph on new marks`() {
        val js = applyJs(
            AnnotationHighlight("ann1", "text", "#abc", hasNote = true, suppressMarkClick = true),
        )
        assertTrue(
            "new-mark glyph creation gated on !ann.s",
            js.contains("firstMark && ann.n && !ann.s"),
        )
    }

    @Test
    fun `glyph is positioned 28px to the left of the mark edge not the block edge`() {
        val js = applyJs(AnnotationHighlight("ann1", "text", "#abc", hasNote = true))
        // relLeft = markRect.left - blockRect.left - 28 (28px left of mark, not block left)
        assertTrue(js.contains("markRect.left - blockRect.left - 28"))
    }

    @Test
    fun `glyph click calls onAnnotationNoteTap bridge method`() {
        val js = applyJs(AnnotationHighlight("ann1", "text", "#abc", hasNote = true))
        assertTrue(js.contains("onAnnotationNoteTap"))
    }

    @Test
    fun `mark click calls onAnnotationTap bridge method`() {
        val js = applyJs(AnnotationHighlight("ann1", "text", "#abc"))
        assertTrue(js.contains("onAnnotationTap"))
    }

    // Highlights-mode annotations must NOT install a mark click listener — the accent-bar span in
    // the synthesised HTML owns tap dispatch. The `s:` field on the emitted annotation payload
    // gates the addEventListener call; regressing either the JSON field or the `if (!ann.s)` guard
    // reinstates the on-text tap that the Highlights view explicitly disallows.
    @Test
    fun `suppressMarkClick emits s field of 1 in JSON payload`() {
        val js = applyJs(AnnotationHighlight("ann1", "text", "#abc", suppressMarkClick = true))
        assertTrue("s:1 in payload", js.contains("s:1"))
    }

    @Test
    fun `default suppressMarkClick emits s field of 0 (FullBook mode)`() {
        val js = applyJs(AnnotationHighlight("ann1", "text", "#abc"))
        assertTrue("s:0 in payload", js.contains("s:0"))
    }

    @Test
    fun `mark addEventListener call is gated by the s field so Highlights mode taps skip the mark`() {
        val js = applyJs(AnnotationHighlight("ann1", "text", "#abc", suppressMarkClick = true))
        // The guard: `if (!ann.s) { … markEl.addEventListener('click', …) … }`. Verifying both the
        // guard and the listener call are present in the SAME JS body — reverting the guard would
        // let the click listener attach unconditionally.
        assertTrue("guard uses !ann.s", js.contains("if (!ann.s)"))
        assertTrue("addEventListener is present inside the guarded block", js.contains("markEl.addEventListener('click'"))
    }

    @Test
    fun `selection is cleared after applying annotations`() {
        val js = applyJs(AnnotationHighlight("ann1", "text", "#abc"))
        assertTrue(js.contains("removeAllRanges"))
    }

    // ── applyAnnotationHighlightsJs — note-glyph SVG ────────────────────────

    @Test
    fun `NoteAlt SVG data-URI is embedded in the JS`() {
        val js = applyJs(AnnotationHighlight("ann1", "text", "#abc", hasNote = true))
        // The SVG URI contains the document-page path.
        assertTrue(js.contains("data:image/svg+xml,"))
        // webkit-mask-image is used to render the icon (inherits currentColor).
        assertTrue(js.contains("-webkit-mask-image"))
    }

    @Test
    fun `single quotes in SVG URI are escaped for JS embedding`() {
        // NOTE_GLYPH_SVG_DATA_URI contains literal single quotes (e.g. xmlns='...').
        // The injector must escape them so the SVG_URI string assignment is syntactically valid JS.
        assertTrue("SVG constant has single quotes to escape", NOTE_GLYPH_SVG_DATA_URI.contains("'"))
        val js = applyJs(AnnotationHighlight("ann1", "text", "#abc", hasNote = true))
        // After escaping, xmlns=' becomes xmlns=\' — the raw xmlns=' must not appear in the JS.
        assertFalse("raw xmlns=' must be escaped in the JS", js.contains("xmlns='"))
        // The escaped form IS present.
        assertTrue("escaped xmlns=\\' must appear in the JS", js.contains("xmlns=\\'"))
    }

    // ── AnnotationHighlight data class ───────────────────────────────────────

    @Test
    fun `AnnotationHighlight hasNote defaults to false`() {
        val ann = AnnotationHighlight("id", "text", "#000")
        assertFalse(ann.hasNote)
    }

    @Test
    fun `AnnotationHighlight before and after default to empty strings`() {
        val ann = AnnotationHighlight("id", "text", "#000")
        assertEquals("", ann.before)
        assertEquals("", ann.after)
    }

    @Test
    fun `AnnotationHighlight equality and copy`() {
        val ann = AnnotationHighlight("id", "text", "#000", hasNote = true, before = "b", after = "a")
        assertEquals(ann, AnnotationHighlight("id", "text", "#000", hasNote = true, before = "b", after = "a"))
        assertFalse("hasNote participates in equality", ann == ann.copy(hasNote = false))
        assertFalse("before participates in equality", ann == ann.copy(before = "x"))
        assertFalse("after participates in equality", ann == ann.copy(after = "x"))
    }

    // ── applySearchHighlightsJs ───────────────────────────────────────────────

    @Test
    fun `applySearchHighlightsJs embeds inactive text array in JS output`() {
        val js = ContinuousStyleInjector.applySearchHighlightsJs(
            inactiveTexts = listOf("hello", "world"),
            inactiveCssColor = "rgba(253,230,138,0.30)",
            activeText = null,
            activeProgression = -1f,
            activeCssColor = "rgba(245,166,35,0.30)",
        )
        assertTrue("JS should contain 'hello'", js.contains("'hello'"))
        assertTrue("JS should contain 'world'", js.contains("'world'"))
    }

    @Test
    fun `applySearchHighlightsJs embeds colors in JS output`() {
        val active = "rgba(245,166,35,0.30)"
        val inactive = "rgba(253,230,138,0.30)"
        val js = ContinuousStyleInjector.applySearchHighlightsJs(
            inactiveTexts = listOf("text"),
            inactiveCssColor = inactive,
            activeText = "text",
            activeProgression = 0.5f,
            activeCssColor = active,
        )
        assertTrue(js.contains(active))
        assertTrue(js.contains(inactive))
    }

    @Test
    fun `applySearchHighlightsJs embeds active text and progression when provided`() {
        val js = ContinuousStyleInjector.applySearchHighlightsJs(
            inactiveTexts = listOf("Dune"),
            inactiveCssColor = "rgba(253,230,138,0.30)",
            activeText = "Dune",
            activeProgression = 0.42f,
            activeCssColor = "rgba(245,166,35,0.30)",
        )
        assertTrue("active text in output", js.contains("'Dune'"))
        assertTrue("progression in output", js.contains("0.42"))
    }

    @Test
    fun `applySearchHighlightsJs passes null active text when chapter has no active result`() {
        val js = ContinuousStyleInjector.applySearchHighlightsJs(
            inactiveTexts = listOf("word"),
            inactiveCssColor = "rgba(253,230,138,0.30)",
            activeText = null,
            activeProgression = -1f,
            activeCssColor = "rgba(245,166,35,0.30)",
        )
        assertTrue("null literal in output", js.contains(",null,"))
    }

    @Test
    fun `applySearchHighlightsJs escapes single quotes in text`() {
        val js = ContinuousStyleInjector.applySearchHighlightsJs(
            inactiveTexts = listOf("it's"),
            inactiveCssColor = "rgba(253,230,138,0.30)",
            activeText = "it's",
            activeProgression = 0.5f,
            activeCssColor = "rgba(245,166,35,0.30)",
        )
        assertTrue("single quote escaped", js.contains("\\'"))
    }

    @Test
    fun `applySearchHighlightsJs uses data-riffle-si for inactive and data-riffle-sa for active`() {
        val js = ContinuousStyleInjector.applySearchHighlightsJs(
            inactiveTexts = listOf("word"),
            inactiveCssColor = "rgba(253,230,138,0.30)",
            activeText = "word",
            activeProgression = 0.5f,
            activeCssColor = "rgba(245,166,35,0.30)",
        )
        assertTrue("inactive marker attribute present", js.contains("data-riffle-si"))
        assertTrue("active marker attribute present", js.contains("data-riffle-sa"))
    }

    @Test
    fun `CLEAR_SEARCH_HIGHLIGHTS_JS targets both data-riffle-si and data-riffle-sa`() {
        assertTrue(ContinuousStyleInjector.CLEAR_SEARCH_HIGHLIGHTS_JS.contains("data-riffle-si"))
        assertTrue(ContinuousStyleInjector.CLEAR_SEARCH_HIGHLIGHTS_JS.contains("data-riffle-sa"))
    }

    // Regression for #428: chapter injections can fire before document.body is populated (observed
    // right after a sandboxed WebView process restart). An unguarded
    // `document.createTreeWalker(document.body, ...)` throws "parameter 1 is not of type 'Node'",
    // wedges buildFlat's index build, and the highlight-application pipeline silently no-ops for
    // the rest of the session ("create highlight; nothing appears; app restart fixes it"). Pin the
    // guard so a future edit can't remove it without turning this red.
    @Test
    fun `applyAnnotationHighlightsJs guards buildFlat against a missing document body (issue 428)`() {
        val js = applyJs(AnnotationHighlight("id1", "hello", "#ff0000"))
        assertTrue(
            "buildFlat must early-return when document.body is null (issue #428)",
            js.contains("if (!document.body) return { fullText: '', nodes: [] };"),
        )
    }

    @Test
    fun `sliceHideJs hides sliceable children outside the slice range`() {
        // Blocks are addressed by their data-rfl-blk stamp (measureBlockOffsets flattens nested blocks
        // and stamps each with its index), so hiding keys off the stamp k, not a direct child index —
        // a block may be nested several wrappers deep. Slice [2,4] display:none-s stamps k<2 or k>4.
        val js = ContinuousStyleInjector.sliceHideJs(firstChildIndex = 2, lastChildIndex = 4)
        assertTrue("descends through single wrappers", js.contains("children.length===1"))
        assertTrue("addresses blocks by their data-rfl-blk stamp", js.contains("data-rfl-blk"))
        assertTrue("keeps only the slice range", js.contains("(k<2||k>4)"))
        assertTrue("hides by display:none", js.contains("display"))
    }

    @Test
    fun `sliceHideJs for the first slice keeps from index 0`() {
        val js = ContinuousStyleInjector.sliceHideJs(firstChildIndex = 0, lastChildIndex = 1)
        assertTrue("keeps 0..1", js.contains("(k<0||k>1)"))
    }

    @Test
    fun `sliceHideJs without band params emits no clip or shift`() {
        val js = ContinuousStyleInjector.sliceHideJs(firstChildIndex = 0, lastChildIndex = 2)
        assertTrue("no container clip", !js.contains("overflow"))
        assertTrue("no content shift", !js.contains("marginTop"))
    }

    // bandHeightPx / pixelTopPx are DEVICE px (the slicer measures block offsets in device px),
    // but n.style.height / marginTop are CSS lengths. The band must divide by devicePixelRatio
    // before emitting the CSS px, or the upward shift overshoots the block by the dpr factor and
    // every band past the first renders BLANK (reproduced on an SM-F776B at dpr 2.625: a 16384
    // device-px band shifted the 13509 CSS-px block to top=-16361, entirely above the viewport).
    // The earlier version asserted the raw device-px literals ('8192px' / '-8192px'), which pinned
    // exactly that bug. The clip+shift behaviour is unchanged; only the unit is corrected.
    @Test
    fun `sliceHideJs banded clips the container to the band height and shifts the block up`() {
        val js = ContinuousStyleInjector.sliceHideJs(
            firstChildIndex = 1,
            lastChildIndex = 1,
            pixelTopPx = 8192,
            bandHeightPx = 8192,
        )
        assertTrue("reads devicePixelRatio to convert device px to CSS px", js.contains("window.devicePixelRatio"))
        // The banded block is an atomic, childless over-cap element, so panning must clip the CONTAINER
        // (n) and shift the block through it — clipping the block itself cannot pan an atomic element.
        assertTrue("clips the container to the band height in CSS px", js.contains("n.style.height=(8192/dpr)+'px'"))
        assertTrue("hides the container overflow", js.contains("n.style.overflow='hidden'"))
        // Addresses the banded block by its data-rfl-blk stamp (blocks may be nested, so the old direct
        // child-index c[1] is wrong), walks to its top-level ancestor, and shifts THAT up within n.
        assertTrue("addresses the banded block by its stamp", js.contains("[data-rfl-blk=\"1\"]"))
        assertTrue("walks to the top-level ancestor under n", js.contains("parentElement!==n"))
        assertTrue("shifts the sliced block up by the band top in CSS px", js.contains("marginTop=(-8192/dpr)+'px'"))
        assertFalse("must NOT clip the atomic block itself (cannot pan it)", js.contains("tgt.style.height"))
        assertFalse("must NOT emit the raw device-px shift (overshoots by dpr, blanks the band)", js.contains("marginTop='-8192px'"))
    }

    // ── measureBlockOffsetsJs — device-px scaling anchored to the WebView dpr ──
    //
    // Regression (foldable cover screen, SM-F776B): slice slots were measured in CSS px and scaled
    // to device px by the host Activity's resources.displayMetrics.density. On the cover screen the
    // Activity keeps the MAIN display's Configuration density (420dpi → 2.625) while the WebView
    // renders at the cover panel's window.devicePixelRatio (2.375), so every slice slot was ~10.5%
    // (2.625/2.375) taller than its content → a white gap at each slice boundary. The fix moves the
    // CSS→device conversion into the JS using window.devicePixelRatio. These pin that choice so a
    // revert to the Configuration-density shape flips red.

    @Test
    fun `measureBlockOffsetsJs scales offsets by the WebView devicePixelRatio`() {
        val js = ContinuousStyleInjector.measureBlockOffsetsJs(12288)
        assertTrue("reads window.devicePixelRatio", js.contains("var dpr=window.devicePixelRatio||1;"))
        assertTrue(
            "block bottom offset is scaled to device px by the WebView dpr",
            js.contains("Math.ceil((rr.bottom+(window.pageYOffset||0))*dpr)"),
        )
    }

    @Test
    fun `measureBlockOffsetsJs must NOT emit the pre-fix CSS-only offset that a host density then rescaled`() {
        // The pre-fix JS emitted the raw CSS bottom (no *dpr) and the Kotlin side multiplied by
        // resources.displayMetrics.density. That host-density path is exactly what inserted the
        // cover-screen gap — asserting the un-scaled shape is absent prevents its return.
        val js = ContinuousStyleInjector.measureBlockOffsetsJs(12288)
        assertFalse(
            "must not emit the un-scaled CSS bottom (host-density rescale reintroduces the gap)",
            js.contains("Math.ceil(rr.bottom+(window.pageYOffset||0))+"),
        )
    }

    @Test
    fun `measureBlockOffsetsJs derives the slice cap in CSS px from the WebView dpr`() {
        // The GPU cap is device px; converting it to the CSS threshold the recursion compares against
        // must use the WebView dpr, not a host density, or the flatten granularity drifts per display.
        val js = ContinuousStyleInjector.measureBlockOffsetsJs(12288)
        assertTrue("cap divides the device-px max by dpr", js.contains("var cap=12288/dpr;"))
    }

    @Test
    fun `measureBlockOffsetsJs stamps each flat block with data-rfl-blk and its child-index path`() {
        // Sibling slice WebViews replay these stamps (stampFlatBlocksJs) and sliceHideJs addresses
        // blocks by them, so the stamp + path contract must hold for slicing to line up at all.
        val js = ContinuousStyleInjector.measureBlockOffsetsJs(12288)
        assertTrue("descends through single wrappers like sliceHideJs", js.contains("n.children[0].children.length>0"))
        assertTrue("recurses into blocks taller than the cap", js.contains("if(r.height<=cap||el.children.length===0)"))
        assertTrue("stamps blocks with data-rfl-blk", js.contains("setAttribute('data-rfl-blk',k)"))
        assertTrue("emits the device-px offset and the structural path", js.contains("+'|'+flat[k][1]"))
    }

    @Test
    fun `sliceShowAllJs clears the clip, shift and display on every block`() {
        val js = ContinuousStyleInjector.sliceShowAllJs()
        assertTrue("clears container height", js.contains("n.style.height=''"))
        assertTrue("clears overflow", js.contains("n.style.overflow=''"))
        assertTrue("restores display", js.contains("style.display=''"))
        assertTrue("clears the band shift", js.contains("style.marginTop=''"))
    }
}
