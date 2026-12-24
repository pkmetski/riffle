package com.riffle.app.feature.reader

import androidx.compose.ui.graphics.toArgb
import com.riffle.core.domain.FormattingPreferences
import com.riffle.core.domain.ReaderFontFamily
import com.riffle.core.domain.ReaderTheme
import com.riffle.feature.settings.ui.readersettings.DARK_DIM_TEXT
import com.riffle.feature.reader.TableFit
import com.riffle.feature.reader.AnnotationHighlight

/**
 * Produces the CSS injection for Continuous-mode chapters.
 *
 * Continuous mode renders each chapter in its own [ChapterWebView] from the raw EPUB HTML, so it
 * does NOT go through Readium's navigator. To keep Continuous mode pixel-identical to Scroll and
 * Paginated mode, we inject the *exact same ReadiumCSS* Readium itself injects:
 *
 *   1. `<link>` to `ReadiumCSS-before.css` at the start of `<head>` (+ a `ReadiumCSS-default.css`
 *      link when the chapter has no author styles, matching Readium's CSS06 ordering rule).
 *   2. `<link>` to `ReadiumCSS-after.css` before `</head>`, plus our bundled `@font-face` rules.
 *   3. A `style="--USER__…: … !important; …"` attribute on `<html>` carrying the user-settings
 *      CSS variables and the `readium-*-on` flags — computed exactly as Readium's
 *      `EpubSettings`/`UserProperties.toCss()` does for the same preferences.
 *
 * Because the actual styling is then performed by the very same ReadiumCSS stylesheets that Scroll
 * mode uses, heading sizes (type scale), font switching, line-height compensation, page margins,
 * justification and theme colours all match Scroll mode by construction — there is no hand-rolled
 * CSS left to drift. The CSS files and bundled fonts are served from Android assets by
 * [ChapterWebView.shouldInterceptRequest] under the `readium/readium-css/` and `readium/fonts/`
 * paths on the `readium_package` virtual host.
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
     * True when every `<img>` in [html] declares numeric `width` and `height` attributes. Chromium
     * maps those to an intrinsic aspect ratio, so the layout height is final at DOMContentLoaded
     * and does not change as the images decode. Only then is it safe for the parent to measure
     * and reveal the chapter before the `load` event (see [DOM_READY_SCRIPT]); a chapter with an
     * unsized image keeps the load-event path so image decode can't reflow a revealed viewport.
     */
    internal fun allImagesSized(html: String): Boolean =
        REGEX_IMG_TAG.findAll(html).all { m ->
            REGEX_IMG_WIDTH.containsMatchIn(m.value) && REGEX_IMG_HEIGHT.containsMatchIn(m.value)
        }

    /**
     * Inline script that calls `window.RiffleChapter.onDomReady()` at DOMContentLoaded when
     * [sized] is true. Cold-open latency on image-heavy chapters is dominated by image decode
     * between DOMContentLoaded and `load` (measured 0.1–0.6 s to DOM-ready vs 0.5–1.3 s to load
     * on a 16–26-image O'Reilly chapter); the parent can style, measure and reveal at DOM-ready
     * and let the images stream in behind the already-visible text. CDATA-wrapped so the strict
     * XHTML parser accepts it.
     */
    internal fun domReadyScript(sized: Boolean): String =
        "<script type=\"text/javascript\">//<![CDATA[\n" +
            "(function(){var s=$sized;document.addEventListener('DOMContentLoaded',function(){" +
            "if(s&&window.RiffleChapter&&window.RiffleChapter.onDomReady){window.RiffleChapter.onDomReady();}});})();\n" +
            "//]]></script>\n"

    /**
     * Builds the value of the `style` attribute injected onto `<html>` — the `--USER__*` CSS
     * variables plus `readium-*-on` flags. Mirrors Readium's `EpubSettings.update()` →
     * `UserProperties.toCss()` for our [FormattingPreferencesMapper] mapping, so Continuous mode
     * resolves identically to Scroll/Paginated mode.
     *
     * Continuous mode is always scrolled (`readium-scroll-on`) and always runs in advanced mode
     * (`readium-advanced-on`, i.e. publisherStyles=false) — the same as our Scroll-mode config.
     */
    fun buildHtmlStyleAttr(prefs: FormattingPreferences): String {
        val props = LinkedHashMap<String, String>()

        // View: always scrolled in Continuous mode.
        props["--USER__view"] = "readium-scroll-on"

        // Page margins (Readium passes the raw Double via putCss → Double.toString()).
        props["--USER__pageMargins"] = prefs.margins.toDouble().toString()

        // Appearance + DarkDim text colour (mirrors FormattingPreferencesMapper).
        when (prefs.theme) {
            ReaderTheme.Dark, ReaderTheme.DarkDim -> props["--USER__appearance"] = "readium-night-on"
            ReaderTheme.Sepia -> props["--USER__appearance"] = "readium-sepia-on"
            ReaderTheme.Light, ReaderTheme.Auto -> { /* no appearance flag */ }
        }
        if (prefs.theme == ReaderTheme.DarkDim) {
            props["--USER__textColor"] = DARK_DIM_TEXT_HEX
        }

        // Font family: Original maps to null (no override → publisher font, exactly like
        // Readium's null mapping). Other families set --USER__fontFamily + the readium-font-on
        // flag; the generic "Serif" resolves to the CSS `serif` system font.
        val fontStack = fontFamilyStack(prefs.fontFamily)
        if (fontStack != null) {
            props["--USER__fontOverride"] = "readium-font-on"
            props["--USER__fontFamily"] = fontStack.joinToString(", ") { "\"$it\"" }
        }

        // Font size as a percentage (Length.Percent → value*100, max 2 fraction digits).
        props["--USER__fontSize"] = percentCss(prefs.fontSize)

        // Advanced settings: Continuous always runs with publisherStyles off (advanced on).
        props["--USER__advancedSettings"] = "readium-advanced-on"

        // Text alignment: set only when justify is on. When off, omit --USER__textAlign entirely
        // so the publisher's own text-align is preserved — matching FormattingPreferencesMapper's
        // contract (null when justifyText=false) and the Scroll/Paginated mode behaviour where the
        // variable is left unset and the publisher's alignment shows through.
        if (prefs.justifyText) {
            props["--USER__textAlign"] = "justify"
        }

        // Line height only when the user moved it off the default (mirrors the mapper's null-gating).
        if (prefs.lineSpacing != FormattingPreferences.DEFAULT_LINE_SPACING) {
            props["--USER__lineHeight"] = prefs.lineSpacing.toDouble().toString()
        }

        return props.entries.joinToString(" ") { "${it.key}: ${it.value} !important;" }
    }

    /**
     * The font stack for [family], or null when no override should be emitted (Original →
     * publisher font). Mirrors Readium's `resolveFontStack`: our app registers Literata/
     * Merriweather/OpenDyslexic with no alternates, so each resolves to a single-entry stack
     * — identical to what Scroll mode produces. Generic "Serif" resolves to CSS `serif`.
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

    /**
     * `@font-face` declarations for the app's bundled fonts, served from assets at [FONT_BASE].
     * Injected unconditionally (like Readium's `fontsInjectableCss`) so the chosen
     * --USER__fontFamily can resolve whichever bundled font the user selects.
     */
    private fun bundledFontFaces(): String = buildString {
        append("@font-face{font-family:Literata;font-style:normal;font-weight:400;")
        append("src:url('$FONT_BASE/Literata-Regular.ttf') format('truetype');}\n")
        append("@font-face{font-family:Merriweather;font-style:normal;font-weight:400;")
        append("src:url('$FONT_BASE/Merriweather-Regular.ttf') format('truetype');}\n")
        append("@font-face{font-family:OpenDyslexic;font-style:normal;font-weight:400;")
        append("src:url('$FONT_BASE/OpenDyslexic-Regular.otf') format('opentype');}\n")
    }

    /**
     * JS (an IIFE) that flattens the chapter body into render blocks (recursing into any element
     * taller than the GPU raster cap) and returns each block's cumulative bottom offset in DEVICE px
     * plus its structural child-index path, as `"<devicePx>|<path>"` entries joined by commas.
     *
     * The CSS→device conversion uses the WebView's own `window.devicePixelRatio`, NOT the host
     * Activity's `resources.displayMetrics.density`. Those two normally match, but on a foldable
     * cover screen the Activity keeps the main display's Configuration density while Chromium renders
     * at the cover panel's devicePixelRatio — so scaling by the Configuration density over-sized every
     * slice slot by that ratio, inserting a white gap at each slice boundary. Anchoring to
     * devicePixelRatio (the same source [sliceHideJs] divides by, and the anchor/annotation offset
     * readers already use) keeps each slot exactly as tall as what Chromium paints on any display.
     */
    fun measureBlockOffsetsJs(maxRenderableHeightPx: Int): String =
        "(function(){var n=document.body;if(!n)return '';" +
            "while(n.children.length===1&&n.children[0].children.length>0)n=n.children[0];" +
            "var dpr=window.devicePixelRatio||1;" +
            "var cap=$maxRenderableHeightPx/dpr;" +
            "var prev=n.querySelectorAll('[data-rfl-blk]');for(var p=0;p<prev.length;p++)prev[p].removeAttribute('data-rfl-blk');" +
            "var flat=[];" +
            "function visit(el,path){var r=el.getBoundingClientRect();" +
            "if(r.height<=cap||el.children.length===0){flat.push([el,path]);}" +
            "else{for(var i=0;i<el.children.length;i++)visit(el.children[i],path+(path?'/':'')+i);}}" +
            "for(var i=0;i<n.children.length;i++)visit(n.children[i],''+i);" +
            "var o=[];for(var k=0;k<flat.length;k++){flat[k][0].setAttribute('data-rfl-blk',k);" +
            "var rr=flat[k][0].getBoundingClientRect();" +
            "o.push(Math.ceil((rr.bottom+(window.pageYOffset||0))*dpr)+'|'+flat[k][1]);}" +
            "return o.join(',');})()"

    /**
     * JS (an IIFE) that hides every sliceable block outside the 0-based inclusive range
     * [[firstChildIndex], [lastChildIndex]] so a sliced chapter's sub-WebView lays out only its own
     * blocks (≤ the GPU raster limit) at internal-scroll 0. It first descends through single-child
     * wrappers (`<body><div>…`) to the real block level — the SAME descent the offset measurement
     * uses, so indices agree — then `display:none`-s the out-of-range children, collapsing their
     * height so the slice's blocks sit at the top.
     */
    fun sliceHideJs(
        firstChildIndex: Int,
        lastChildIndex: Int,
        pixelTopPx: Int = 0,
        bandHeightPx: Int = 0,
    ): String =
        "(function(){var n=document.body;if(!n)return;" +
            "while(n.children.length===1&&n.children[0].children.length>0)n=n.children[0];" +
            // Show only the flat blocks in [first,last]; collapse any top-level container with no in-range block, else its box pushes slice content off the top.
            "var fb=n.querySelectorAll('[data-rfl-blk]');" +
            "for(var i=0;i<fb.length;i++){var k=+fb[i].getAttribute('data-rfl-blk');" +
            "fb[i].style.display=(k<$firstChildIndex||k>$lastChildIndex)?'none':'';}" +
            "var tops=n.children;" +
            "for(var t=0;t<tops.length;t++){var top=tops[t];" +
            "if(top.hasAttribute('data-rfl-blk'))continue;" +
            "var inner=top.querySelectorAll('[data-rfl-blk]');var any=false;" +
            "for(var j=0;j<inner.length;j++){var kk=+inner[j].getAttribute('data-rfl-blk');" +
            "if(kk>=$firstChildIndex&&kk<=$lastChildIndex){any=true;break;}}" +
            "top.style.display=any?'':'none';}" +
            // Fallback for a childless over-cap block (e.g. a giant image): clip the CONTAINER and pan the block through it; bandHeightPx/pixelTopPx are DEVICE px so divide by dpr or bands render blank.
            (
                if (bandHeightPx > 0) {
                    "var dpr=window.devicePixelRatio||1;" +
                        "n.style.height=($bandHeightPx/dpr)+'px';n.style.overflow='hidden';" +
                        "var tgt=n.querySelector('[data-rfl-blk=\"$firstChildIndex\"]');" +
                        "while(tgt&&tgt.parentElement!==n)tgt=tgt.parentElement;" +
                        "if(tgt)tgt.style.marginTop=(${-pixelTopPx}/dpr)+'px';"
                } else {
                    ""
                }
                ) +
            "})()"

    /**
     * Stamp a slice WebView's render blocks with `data-rfl-blk="<index>"` for the [paths] computed by
     * the primary's [ChapterWebView.measureBlockOffsets], so [sliceHideJs] shows/hides the same blocks
     * the slicer measured. Each path is a `/`-separated list of child indices from the descended body
     * root; resolving it is purely structural, so every per-slice document ends up with identical
     * stamps regardless of its own transient layout.
     */
    fun stampFlatBlocksJs(paths: List<String>): String {
        val arrayLiteral = paths.joinToString(",") { "\"$it\"" }
        return "(function(){var n=document.body;if(!n)return;" +
            "while(n.children.length===1&&n.children[0].children.length>0)n=n.children[0];" +
            "var prev=n.querySelectorAll('[data-rfl-blk]');for(var p=0;p<prev.length;p++)prev[p].removeAttribute('data-rfl-blk');" +
            "var paths=[$arrayLiteral];" +
            "for(var k=0;k<paths.length;k++){var parts=paths[k].split('/');var el=n;var ok=true;" +
            "for(var j=0;j<parts.length;j++){var idx=+parts[j];if(el&&el.children&&el.children[idx]){el=el.children[idx];}else{ok=false;break;}}" +
            "if(ok&&el&&el!==n)el.setAttribute('data-rfl-blk',k);}})()"
    }

    /** Undo [sliceHideJs]: show every flat block, clear the band clip/shift, so the full chapter lays out. */
    fun sliceShowAllJs(): String =
        "(function(){var n=document.body;if(!n)return;" +
            "while(n.children.length===1&&n.children[0].children.length>0)n=n.children[0];" +
            "n.style.height='';n.style.overflow='';" +
            "var tops=n.children;for(var t=0;t<tops.length;t++){tops[t].style.display='';tops[t].style.marginTop='';}" +
            "var fb=n.querySelectorAll('[data-rfl-blk]');" +
            "for(var i=0;i<fb.length;i++){fb[i].style.display='';fb[i].style.height='';" +
            "fb[i].style.overflow='';fb[i].style.marginTop='';}})()"

    /**
     * Injects ReadiumCSS + the user-settings `style` attribute into a raw EPUB chapter [html],
     * returning the styled HTML. Mirrors Readium's `ReadiumCss.injectHtml`.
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
            // Match Readium's overflow fix so scroll layout behaves identically.
            // Also override --RS__maxMediaHeight to break the vh feedback loop that collapses
            // images in continuous mode. The ChapterWebView is capped to 3× the viewport height
            // (sliding renderable window), so window.innerHeight is at most 3× viewport, not the
            // full chapter height. ReadiumCSS's max-height: 95vh !important would then constrain
            // images to 2.85× viewport, shrinking tall images. Setting none removes the cap;
            // images remain bounded by max-width: 100% from the same ReadiumCSS rule.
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
        // The typography override CSS must come after ReadiumCSS-after.css because it needs to
        // beat after.css's `text-align: inherit !important` rule (specificity 0,2,4) for justify.
        // It uses the same gate selectors as the paginated-mode typographyOverrideInjectionJs()
        // path, so toggling justify via buildStyleInjectionJs() (which updates --USER__textAlign
        // on <html>) automatically activates/deactivates the override without reloading the page.
        val afterBlock = buildString {
            append("\n<link rel=\"stylesheet\" type=\"text/css\" href=\"$CSS_BASE/ReadiumCSS-after.css\"/>\n")
            append("<style type=\"text/css\">\n")
            append(bundledFontFaces())
            append("</style>\n")
            append(com.riffle.feature.reader.TYPOGRAPHY_OVERRIDE_STYLE_ELEMENT)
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

    /** Escapes [this] for embedding inside a JS single-quoted string literal. */
    private fun String.escapeForJs() = replace("\\", "\\\\").replace("'", "\\'")

    /**
     * JS that sets the `--USER__*` style attribute on `<html>` at initial page load (from
     * [onPageFinished]), and also for live non-theme preference changes (margins, font size, …).
     * Does NOT toggle `visibility: hidden` for two reasons:
     *
     * - **Initial load:** Fresh pages have no stale rasterised tiles, so the tile-cache
     *   invalidation is unnecessary. The toggle creates a race: HEIGHT_MEASUREMENT_JS fires
     *   `onHeightMeasured` → `pendingInitialScroll` → `container.visibility = VISIBLE`, but the
     *   RAF restore for `visibility: hidden` hasn't fired yet. The container is Android-VISIBLE
     *   with the chapter root CSS-hidden → blank screen until RAF fires.
     *
     * - **Live layout changes (margins, font size, line spacing, …):** At large margin values
     *   (1.8+) the CSS reflow is heavy (narrow content → more text wrapping), blocking the
     *   renderer thread longer than the 100 ms RAF/setTimeout restore window. The blank persists
     *   for the full reflow duration. Stale tiles for layout-only changes show the old geometry
     *   for one or two frames at most — imperceptible compared to a persistent blank.
     *
     * Use [buildStyleInjectionJs] only for theme switches, where stale tile colours (sepia bg
     * against dark text) make content unreadable.
     */
    fun buildStyleSetJs(prefs: FormattingPreferences): String {
        val styleAttr = buildHtmlStyleAttr(prefs).escapeForJs()
        return "(function() { document.documentElement.setAttribute('style', '$styleAttr'); })();"
    }

    /**
     * Picks between [buildStyleSetJs] and [buildStyleInjectionJs] for a live preference change.
     * Theme changes require tile-cache invalidation (stale sepia tiles against dark text make
     * content invisible); all other changes (layout, font, justification) use the no-toggle path
     * to avoid a blank screen at large margin values.
     */
    fun buildLiveUpdateJs(oldPrefs: FormattingPreferences, newPrefs: FormattingPreferences): String =
        if (oldPrefs.theme != newPrefs.theme) buildStyleInjectionJs(newPrefs) else buildStyleSetJs(newPrefs)

    // Force Chromium to invalidate the composited raster tiles for this WebView after every theme
    // change. WebSettingsCompat.setOffscreenPreRaster(true) (#413) keeps rasterised tiles alive
    // for off-screen chapters so the chapter-boundary blank-flash doesn't return; the side-effect
    // is that a bare `:root` style-attribute mutation doesn't reliably invalidate those cached
    // tiles. The CSSOM updates, ReadiumCSS re-cascades, `getComputedStyle` returns the new
    // colours, but the composited image on screen still shows the pre-change theme: users see the
    // OLD background survive a Sepia → Dim switch, with the text vanishing entirely because the
    // stale sepia raster is now displaying dark-mode text against sepia bg with contrast the tile
    // was never rasterised for.
    //
    // Toggling `visibility: hidden` on `:root`, then restoring on the next animation frame, is a
    // paint-invalidating change that overrides the pre-raster tile cache. Restoration is
    // unconditional (always `''`, never a captured "previous value") so overlapping fast switches
    // can't leave the document stuck hidden — the earlier iteration captured the current visibility
    // as the previous, which under rapid switches was a mid-flight `hidden` from an in-progress
    // toggle, and RAF then restored to hidden and stuck-hid the WebView. A `setTimeout` belt-and-
    // suspenders guards against `requestAnimationFrame` being throttled or paused (Chromium pauses
    // RAF for backgrounded WebViews; off-screen stacked WebViews can hit that state).
    fun buildStyleInjectionJs(prefs: FormattingPreferences): String {
        val styleAttr = buildHtmlStyleAttr(prefs).escapeForJs()
        return """
            (function() {
                document.documentElement.setAttribute('style', '$styleAttr');
                var de = document.documentElement;
                de.style.visibility = 'hidden';
                var restore = function() { de.style.visibility = ''; };
                requestAnimationFrame(restore);
                setTimeout(restore, 100);
            })();
        """.trimIndent()
    }


    val CLEAR_HIGHLIGHT_JS = """
        (function() {
            var m = document.getElementById('_riffle_hl');
            if (m) m.outerHTML = m.innerHTML;
        })();
    """.trimIndent()

    /**
     * Inline JS that wraps [range] in [mark] iff the range stays within a single block element.
     * Defines `window.__riffleSafeWrap` (idempotent). Use as a `try { surroundContents } catch` /
     * `extractContents()+insertNode()` replacement so cross-block ranges can never reparent block
     * elements as inline children of `<mark>` (which historically destroyed paragraphs whenever
     * `surroundContents()` threw on a multi-paragraph annotation selection). Returns true when the
     * mark was inserted, false when the range was rejected as cross-block.
     */
    private const val SAFE_WRAP_HELPER_JS = """
        if (!window.__riffleSafeWrap) window.__riffleSafeWrap = function(range, mark) {
            var sc = range.startContainer, ec = range.endContainer;
            function blockOf(n) {
                while (n && n.nodeType === 1) {
                    var d = window.getComputedStyle(n).display;
                    // Treat every block-like display value as a "block" for cross-block detection.
                    // Missing any one of these would let a range that spans e.g. two table rows
                    // (table-row / table-row-group) pass the check, after which extractContents
                    // would reparent the rows as inline children of <mark>. inline-block /
                    // inline-flex are intentionally excluded — they flow inline so wrapping one
                    // inside <mark> is safe.
                    if (d === 'block' || d === 'list-item' || d === 'flex' || d === 'grid' || d === 'flow-root' ||
                        d === 'table' || d === 'table-row' || d === 'table-row-group' ||
                        d === 'table-header-group' || d === 'table-footer-group' || d === 'table-cell' ||
                        d === 'table-caption') return n;
                    n = n.parentNode;
                }
                return n;
            }
            var sb = blockOf(sc.nodeType === 3 ? sc.parentNode : sc);
            var eb = blockOf(ec.nodeType === 3 ? ec.parentNode : ec);
            if (!sb || sb !== eb) return false;
            try {
                range.surroundContents(mark);
            } catch (e) {
                var frag = range.extractContents();
                mark.appendChild(frag);
                range.insertNode(mark);
            }
            return true;
        };
    """

    /** Removes all search inactive ([data-riffle-si]) and active ([data-riffle-sa]) marks. */
    val CLEAR_SEARCH_HIGHLIGHTS_JS = """
        (function() {
            document.querySelectorAll('[data-riffle-si],[data-riffle-sa]').forEach(function(m) {
                m.outerHTML = m.innerHTML;
            });
        })();
    """.trimIndent()

    /**
     * JS that marks all occurrences of each text in [inactiveTexts] with `data-riffle-si` and
     * [inactiveCssColor], then promotes the occurrence of [activeText] closest to [activeProgression]
     * (a 0–1 document fraction) to `data-riffle-sa` with [activeCssColor].
     *
     * Call this ONLY after clearing existing marks via [CLEAR_SEARCH_HIGHLIGHTS_JS] (via a
     * [WebView.evaluateJavascript] callback), because Chrome won't reliably find text in a DOM
     * that was just mutated synchronously in the same JS block.
     *
     * Pass [activeText] as null (and [activeProgression] < 0) when this chapter has no active result.
     */
    fun applySearchHighlightsJs(
        inactiveTexts: List<String>,
        inactiveCssColor: String,
        activeText: String?,
        activeProgression: Float,
        activeCssColor: String,
    ): String {
        val textsJson = buildString {
            append('[')
            inactiveTexts.forEachIndexed { i, text ->
                if (i > 0) append(',')
                val safe = text
                    .replace("\\", "\\\\")
                    .replace("'", "\\'")
                    .replace("\n", "\\n")
                    .replace("\r", "\\r")
                append("'$safe'")
            }
            append(']')
        }
        val safeActive = activeText
            ?.replace("\\", "\\\\")?.replace("'", "\\'")?.replace("\n", "\\n")?.replace("\r", "\\r")
        val activeTextJs = if (safeActive != null) "'$safeActive'" else "null"
        // Colors are machine-generated CSS rgba() strings — no quote escaping needed.
        return """
            $SAFE_WRAP_HELPER_JS
            $HIGHLIGHT_LEADING_ADJUSTMENT_HELPER_JS
            (function(texts,inactiveCss,activeT,activeProg,activeCss) {
                var sel = window.getSelection();
                var seen = {};
                texts.forEach(function(text) {
                    if (!text || seen[text]) return;
                    seen[text] = true;
                    try {
                        var r0 = document.createRange();
                        r0.setStart(document.body || document.documentElement, 0);
                        r0.collapse(true);
                        if (sel) { sel.removeAllRanges(); sel.addRange(r0); }
                    } catch(e) { return; }
                    // window.find scrolls each hit into view. The chapter WebView is a
                    // viewport-sized window that ContinuousWindowController keeps in sync with
                    // the outer scroll (its internal scroll is NOT 0), so restore the offset
                    // after the sweep or the reader would jump to the last match.
                    var savedScrollY = window.pageYOffset || 0;
                    var limit = 500;
                    // Track the previous match's flat-text position. window.find resumes from the
                    // current selection, but if the skip-advance somehow leaves the selection on the
                    // same hit (an extremely defensive guard for browser quirks), break out of the
                    // loop rather than burning the iteration budget on the same match.
                    var prevKey = null;
                    while (limit-- > 0) {
                        if (!window.find(text, false, false, false, false, false, false)) break;
                        sel = window.getSelection();
                        if (!sel || sel.rangeCount === 0) break;
                        var range = sel.getRangeAt(0);
                        var matchKey = (range.startContainer === document ? '' : range.startContainer.textContent && range.startContainer.textContent.length) + ':' + range.startOffset;
                        if (matchKey === prevKey) break;
                        prevKey = matchKey;
                        var cont = range.commonAncestorContainer;
                        if (cont.nodeType !== 1) cont = cont.parentNode;
                        if (cont && cont.hasAttribute &&
                            (cont.hasAttribute('data-riffle-si') || cont.hasAttribute('data-riffle-sa'))) {
                            var skip = document.createRange();
                            skip.setStartAfter(cont); skip.collapse(true);
                            sel.removeAllRanges(); sel.addRange(skip);
                            continue;
                        }
                        var mark = document.createElement('mark');
                        mark.setAttribute('data-riffle-si', '');
                        mark.style.cssText = 'background:' + inactiveCss + '$HIGHLIGHT_INLINE_STYLE_SUFFIX';
                        if (!window.__riffleSafeWrap(range, mark)) {
                            // Cross-block match — skip past the END of this hit (a collapsed
                            // selection at range.end* makes window.find resume strictly after the
                            // current hit). Combined with the matchKey guard above, this guarantees
                            // forward progress even if window.find's resume semantics misbehave.
                            var skipR = document.createRange();
                            skipR.setStart(range.endContainer, range.endOffset); skipR.collapse(true);
                            sel.removeAllRanges(); sel.addRange(skipR);
                            continue;
                        }
                        window.__riffleFillInlineHighlightLeading(mark);
                        var advance = document.createRange();
                        advance.setStartAfter(mark); advance.collapse(true);
                        sel.removeAllRanges(); sel.addRange(advance);
                    }
                    window.scrollTo(0, savedScrollY);
                });
                if (activeT && activeProg >= 0) {
                    var docH = Math.max(
                        document.documentElement.scrollHeight,
                        document.body ? document.body.scrollHeight : 0, 1
                    );
                    var targetY = activeProg * docH;
                    var best = null, bestDist = Infinity;
                    document.querySelectorAll('[data-riffle-si]').forEach(function(m) {
                        if (m.textContent.toLowerCase().indexOf(activeT.toLowerCase()) < 0) return;
                        var rect = m.getBoundingClientRect();
                        var absY = rect.top + (window.pageYOffset || document.documentElement.scrollTop || 0);
                        var dist = Math.abs(absY - targetY);
                        if (dist < bestDist) { bestDist = dist; best = m; }
                    });
                    if (best) {
                        best.setAttribute('data-riffle-sa', '');
                        best.removeAttribute('data-riffle-si');
                        best.style.cssText = 'background:' + activeCss + '$HIGHLIGHT_INLINE_STYLE_SUFFIX';
                        window.__riffleFillInlineHighlightLeading(best);
                    }
                }
                if (sel) sel.removeAllRanges();
            })($textsJson,'$inactiveCssColor',$activeTextJs,${activeProgression},'$activeCssColor');
        """.trimIndent()
    }

    val CLEAR_ANNOTATION_HIGHLIGHTS_JS = """
        (function() {
            document.querySelectorAll('[data-riffle-note-glyph]').forEach(function(s) { s.remove(); });
            document.querySelectorAll('[data-riffle-ann]').forEach(function(m) { m.outerHTML = m.innerHTML; });
        })();
    """.trimIndent()

    /**
     * JS that applies [annotations] as `<mark>` elements (keyed by `data-riffle-ann`) and optional
     * note-glyph `<span>` elements (keyed by `data-riffle-note-glyph`).
     *
     * Smart DOM diffing avoids the clear-and-reapply pattern: existing marks are updated in-place
     * (colour only, no DOM structure change), marks for deleted annotations are removed, and only
     * newly-added annotations go through occurrence-locating. This prevents the race where clearing
     * existing marks via `outerHTML = innerHTML` modifies the DOM just before locating runs — a new
     * highlight appears immediately without requiring a page reload.
     *
     * Occurrence resolution: when the highlighted text repeats in the chapter, `window.find()`
     * would always pick the FIRST occurrence. Instead we walk text nodes, build a flat document
     * string + node/offset index, and pick the occurrence of `ann.t` whose surrounding context
     * matches the stored `ann.b` (before) / `ann.a` (after). Legacy annotations created before
     * context capture have empty b/a and fall back to first-match (existing behaviour preserved).
     *
     * For annotations with notes a small ◆ glyph span is injected after the mark. Tapping it calls
     * `window.RiffleChapter.onAnnotationNoteTap` so the host can open the note reader.
     */
    fun applyAnnotationHighlightsJs(annotations: List<AnnotationHighlight>): String {
        val json = buildString {
            append('[')
            annotations.forEachIndexed { i, ann ->
                if (i > 0) append(',')
                val safeId = ann.id.replace("\\", "\\\\").replace("'", "\\'")
                val safeText = ann.text.replace("\\", "\\\\").replace("'", "\\'").replace("\n", "\\n").replace("\r", "\\r")
                val safeBefore = ann.before.replace("\\", "\\\\").replace("'", "\\'").replace("\n", "\\n").replace("\r", "\\r")
                val safeAfter = ann.after.replace("\\", "\\\\").replace("'", "\\'").replace("\n", "\\n").replace("\r", "\\r")
                // cssColor is machine-generated (e.g. "rgba(56,189,248,0.50)") — no quote escaping needed.
                // s: suppressMarkClick — the emitted `<mark>` gets NO click listener when 1. Owned
                // by the accent-bar span in the synthesised HTML in that case (Highlights mode).
                // e: ADR 0056 emphasis tokens, comma-separated (empty string when no emphasis).
                // Machine-generated by [EmphasisStyle.encode] from a fixed enum vocabulary — no
                // quote escaping needed.
                val emphasisTokens = com.riffle.core.models.EmphasisStyle.encode(ann.emphasisStyles).orEmpty()
                append(
                    "{id:'$safeId',t:'$safeText',b:'$safeBefore',a:'$safeAfter'," +
                        "c:'${ann.cssColor}',n:${if (ann.hasNote) 1 else 0}," +
                        "s:${if (ann.suppressMarkClick) 1 else 0}," +
                        "e:'$emphasisTokens'}"
                )
            }
            append(']')
        }
        // Single quotes inside the SVG percent-encoded URI must be escaped for JS string embedding.
        val safeSvgUri = NOTE_GLYPH_SVG_DATA_URI.replace("'", "\\'")
        return """
            $SAFE_WRAP_HELPER_JS
            $HIGHLIGHT_LEADING_ADJUSTMENT_HELPER_JS
            (function(anns) {
                var SVG_URI = '$safeSvgUri';
                // ADR 0056: build the extra inline CSS the emphasis set contributes to a mark's
                // style attribute. Kept as a suffix so the base 'background:... !important;
                // color:inherit;' declaration (pinned by regression tests) stays intact — a mark
                // with no emphasis produces the empty string. All declarations use `!important`
                // so publisher `<em>`/`<strong>` styles inside the range don't undo the toggle
                // (mirrors the paginated DOM-injector rule).
                //
                // Token literals ('bold' / 'italic' / 'underline' / 'strike') are interpolated
                // from `EmphasisStyle.<X>.token` so the JS matchers can't drift from the wire
                // form `EmphasisStyle.encode` produces — a rename on the enum flows through both
                // sides at compile time (AGENTS.md: "Always reference constants, never the literal").
                var emphasisStyle = function(e) {
                    if (!e) return '';
                    var s = '';
                    if (e.indexOf('${com.riffle.core.models.EmphasisStyle.BOLD.token}') !== -1) s += 'font-weight:bold !important;';
                    if (e.indexOf('${com.riffle.core.models.EmphasisStyle.ITALIC.token}') !== -1) s += 'font-style:italic !important;';
                    var deco = '';
                    if (e.indexOf('${com.riffle.core.models.EmphasisStyle.UNDERLINE.token}') !== -1) deco += ' underline';
                    if (e.indexOf('${com.riffle.core.models.EmphasisStyle.STRIKE.token}') !== -1) deco += ' line-through';
                    if (deco.length > 0) {
                        s += 'text-decoration:' + deco.substring(1) + ' !important;';
                    }
                    return s;
                };
                // makeGlyph: positions the NoteAlt icon 28px to the left of anchorEl's first line,
                // matching the paged-mode NoteGlyphStyle margin position.
                var makeGlyph = function(id, anchorEl) {
                    // Walk up to the nearest block ancestor so we can position within its coordinate space.
                    var blockEl = document.body || document.documentElement;
                    var p = anchorEl.parentNode;
                    while (p && p.nodeType === 1 && p !== document.documentElement) {
                        var d = window.getComputedStyle(p).display;
                        if (d === 'block' || d === 'list-item') { blockEl = p; break; }
                        p = p.parentNode;
                    }
                    if (window.getComputedStyle(blockEl).position === 'static') {
                        blockEl.style.position = 'relative';
                    }
                    var markRect = anchorEl.getBoundingClientRect();
                    var blockRect = blockEl.getBoundingClientRect();
                    var relTop = Math.max(0, markRect.top - blockRect.top + 2);
                    // Mirror paged-mode NoteGlyphStyle: position 28px to the LEFT of the mark's
                    // first-line left edge (not the block's left edge, which is the page margin).
                    var relLeft = Math.max(
                        markRect.left - blockRect.left - 28,
                        $NOTE_GLYPH_VIEWPORT_INSET_PX - blockRect.left
                    );
                    var s = document.createElement('span');
                    s.setAttribute('data-riffle-note-glyph', id);
                    s.style.cssText = 'position:absolute;left:' + relLeft + 'px;top:' + relTop + 'px;' +
                        'width:28px;height:28px;cursor:pointer;opacity:0.40;' +
                        '-webkit-mask-image:url("' + SVG_URI + '");' +
                        '-webkit-mask-size:contain;-webkit-mask-repeat:no-repeat;' +
                        'background-color:currentColor;' +
                        '-webkit-user-select:none;user-select:none;';
                    s.addEventListener('click', function(e) {
                        e.stopPropagation();
                        var r = s.getBoundingClientRect();
                        window.RiffleChapter.onAnnotationNoteTap(id, r.left, r.top, r.right, r.bottom);
                    });
                    blockEl.appendChild(s);
                    // Correct for reflow: if blockEl shifted after we measured it, the glyph's
                    // viewport-left drifts below NOTE_GLYPH_VIEWPORT_INSET_PX. Re-clamp after one
                    // layout frame so the settled position is always >= the inset.
                    requestAnimationFrame(function() {
                        var br2 = blockEl.getBoundingClientRect();
                        var sr = s.getBoundingClientRect();
                        if (sr.left < $NOTE_GLYPH_VIEWPORT_INSET_PX) {
                            s.style.left = Math.max(0, $NOTE_GLYPH_VIEWPORT_INSET_PX - br2.left) + 'px';
                        }
                    });
                };
                // Build a flat text index of the document (text nodes outside existing marks),
                // used to resolve the right occurrence when an annotation's text repeats. Built
                // lazily (only when we actually need to locate a new annotation).
                var flatIdx = null;
                var buildFlat = function() {
                    var fullText = '';
                    var nodes = [];
                    // #428 guard: chapter injections can fire before document.body is populated
                    // (e.g. right after a sandboxed WebView restart); createTreeWalker throws
                    // "parameter 1 is not of type 'Node'" and silently wedges highlight
                    // rendering for the rest of the session.
                    if (!document.body) return { fullText: '', nodes: [] };
                    var w = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT, null, false);
                    var n;
                    while (n = w.nextNode()) {
                        // Skip text inside COMMITTED annotation marks so the b/a context matches.
                        // The draft mark ("${com.riffle.feature.reader.AnnotationSession.DRAFT_ANNOTATION_ID}")
                        // is intentionally NOT skipped: when the committed ann is emitted by Room before
                        // consumeDraft() removes the draft mark, findIdx must still locate the word inside
                        // the draft mark so __riffleSafeWrap can nest the committed mark inside it.
                        // consumeDraft's cleanup (outerHTML = innerHTML) then promotes the committed mark.
                        if (n.parentNode && n.parentNode.closest && n.parentNode.closest('[data-riffle-ann]:not([data-riffle-ann="${com.riffle.feature.reader.AnnotationSession.DRAFT_ANNOTATION_ID}"])')) continue;
                        nodes.push({ node: n, start: fullText.length, len: n.nodeValue.length });
                        fullText += n.nodeValue;
                    }
                    return { fullText: fullText, nodes: nodes };
                };
                // Find `snippet` in flatIdx.fullText at or after `searchFrom`. If `before`/`after`
                // are non-empty, prefer the occurrence whose neighbouring text matches them; fall
                // through to the first occurrence at/after searchFrom otherwise.
                var findIdx = function(snippet, before, after, searchFrom) {
                    var text = flatIdx.fullText;
                    var firstIdx = -1, idx = searchFrom - 1;
                    while ((idx = text.indexOf(snippet, idx + 1)) !== -1) {
                        if (firstIdx < 0) firstIdx = idx;
                        if (!before && !after) return idx;
                        var beforeWin = before ? text.substring(Math.max(0, idx - before.length), idx) : '';
                        var afterWin = after ? text.substring(idx + snippet.length, idx + snippet.length + after.length) : '';
                        if ((!before || beforeWin === before) && (!after || afterWin === after)) return idx;
                    }
                    return firstIdx;
                };
                // Build a Range from a flat-text offset/length using flatIdx.nodes.
                var idxToRange = function(startIdx, length) {
                    var endIdx = startIdx + length;
                    var n0 = null, off0 = 0, n1 = null, off1 = 0;
                    for (var k = 0; k < flatIdx.nodes.length; k++) {
                        var nd = flatIdx.nodes[k];
                        if (n0 === null && startIdx < nd.start + nd.len) { n0 = nd.node; off0 = startIdx - nd.start; }
                        if (n1 === null && endIdx <= nd.start + nd.len) { n1 = nd.node; off1 = endIdx - nd.start; }
                        if (n0 && n1) break;
                    }
                    if (!n0 || !n1) return null;
                    var range = document.createRange();
                    try { range.setStart(n0, off0); range.setEnd(n1, off1); }
                    catch (e) { return null; }
                    return range;
                };
                // Resolve one annotation to a list of ranges — one range per block the snippet
                // crosses. A `Selection.toString()` snippet glues block content with "\n" / "\n\n";
                // the flat-text index has NO separators between blocks, so a multi-paragraph
                // snippet would never match as a single string. Split on `\n+` and locate each
                // chunk sequentially (anchored to after the previous chunk so we don't capture an
                // earlier duplicate). The first chunk uses ann.b for disambiguation, the last uses
                // ann.a; middle chunks rely on the sequential anchor.
                var locateRanges = function(ann) {
                    if (!flatIdx) flatIdx = buildFlat();
                    if (!ann.t) return [];
                    var chunks = ann.t.split(/\n+/).map(function(s) { return s.trim(); }).filter(function(s) { return s.length > 0; });
                    if (chunks.length === 0) return [];
                    var ranges = [];
                    var searchFrom = 0;
                    for (var i = 0; i < chunks.length; i++) {
                        var before = (i === 0) ? ann.b : '';
                        var after = (i === chunks.length - 1) ? ann.a : '';
                        var hit = findIdx(chunks[i], before, after, searchFrom);
                        if (hit < 0) continue;
                        var r = idxToRange(hit, chunks[i].length);
                        if (r) ranges.push(r);
                        searchFrom = hit + chunks[i].length;
                    }
                    return ranges;
                };
                // Remove marks/glyphs for annotations no longer in the list.
                var validIds = {};
                anns.forEach(function(a) { validIds[a.id] = true; });
                document.querySelectorAll('[data-riffle-ann]').forEach(function(m) {
                    if (!validIds[m.getAttribute('data-riffle-ann')]) {
                        var g = document.querySelector('[data-riffle-note-glyph="' + m.getAttribute('data-riffle-ann') + '"]');
                        if (g) g.remove();
                        m.outerHTML = m.innerHTML;
                    }
                });
                var sel = window.getSelection();
                anns.forEach(function(ann) {
                    // Multi-paragraph annotations can have several marks sharing the same id — one
                    // per block. Update colour in-place across all of them and skip relocation.
                    var existingAll = document.querySelectorAll('[data-riffle-ann="' + ann.id + '"]');
                    if (existingAll.length > 0) {
                        existingAll.forEach(function(m) {
                            m.style.cssText = 'background:' + ann.c + '$HIGHLIGHT_INLINE_STYLE_SUFFIX' + emphasisStyle(ann.e);
                            window.__riffleFillInlineHighlightLeading(m);
                        });
                        var eg = document.querySelector('[data-riffle-note-glyph="' + ann.id + '"]');
                        // Highlights mode (ann.s === 1) suppresses the note glyph: the glyph would
                        // overlap the accent-bar tap span in the left gutter and swallow taps that
                        // should open the highlight-actions popup. The note is already visible as
                        // an <aside> beneath the highlight in the synthesised HTML.
                        if (ann.n && !eg && !ann.s) {
                            makeGlyph(ann.id, existingAll[0]);
                        } else if ((!ann.n || ann.s) && eg) {
                            eg.remove();
                        }
                        return;
                    }
                    // New annotation — locate the correct occurrence(s). One range per block the
                    // snippet crosses. __riffleSafeWrap rejects any cross-block range (the data
                    // model produces single-block ranges by construction, but the guard prevents
                    // the historical extractContents+insertNode catastrophe if anything slips).
                    var ranges = locateRanges(ann);
                    if (ranges.length === 0) return;
                    if (sel) sel.removeAllRanges();
                    var firstMark = null;
                    ranges.forEach(function(range) {
                        var mark = document.createElement('mark');
                        mark.setAttribute('data-riffle-ann', ann.id);
                        mark.style.cssText = 'background:' + ann.c + '$HIGHLIGHT_INLINE_STYLE_SUFFIX' + emphasisStyle(ann.e);
                        if (!window.__riffleSafeWrap(range, mark)) return;
                        window.__riffleFillInlineHighlightLeading(mark);
                        // The mark just split a text node — invalidate the flat index so the NEXT
                        // annotation's locateRanges() rebuilds against the updated DOM. The other
                        // ranges in THIS annotation already hold their own text-node refs (captured
                        // pre-wrap by idxToRange), and they live in different blocks, so the wrap
                        // here doesn't disturb their boundaries.
                        flatIdx = null;
                        if (!ann.s) {
                            (function(markEl, annId) {
                                markEl.addEventListener('click', function(e) {
                                    e.stopPropagation();
                                    var r = markEl.getBoundingClientRect();
                                    window.RiffleChapter.onAnnotationTap(annId, r.left, r.top, r.right, r.bottom);
                                });
                            })(mark, ann.id);
                        }
                        if (!firstMark) firstMark = mark;
                    });
                    // Highlights mode suppresses the glyph (see the in-place branch above).
                    if (firstMark && ann.n && !ann.s) makeGlyph(ann.id, firstMark);
                });
                if (sel) sel.removeAllRanges();
            })($json);
        """.trimIndent()
    }

    /**
     * JS that highlights [text] via `window.find` + DOM `<mark>` injection, replacing
     * any existing mark with id `_riffle_hl`. Pass an empty string to clear.
     * Single quotes and backslashes in [text] are escaped before embedding in JS.
     *
     * `surroundContents()` throws when the selection range crosses an inline element boundary
     * (e.g. `<em>`, `<span class="smallcaps">`). The fallback uses `extractContents()` +
     * `insertNode()` which handles multi-node ranges correctly.
     *
     * The sentinel trick: before removing the old mark we insert a temporary empty `<span>`
     * immediately after it. `outerHTML = innerHTML` removes the mark but leaves the sentinel
     * in place. We then collapse the selection to right after the sentinel and remove it.
     * This makes `window.find()` search forward from the end of the previous sentence rather
     * than from the document start (the unpredictable position the DOM mutation leaves the
     * selection at), so consecutive sentences that share a repeated word/phrase always resolve
     * to the next occurrence in reading order instead of the first one in the document.
     */
    /**
     * Highlight the DOM element with [fragmentId] directly, no text search. Preferred for
     * Cadence (whose `cd-N` ids are chapter-unique and known at paint time) — using
     * [highlightTextJs] instead makes `window.find` land on the FIRST occurrence of the
     * sentence text anywhere in the document, which for short/common phrases (or heading
     * text that recurs verbatim in the body) is not the span we want. The "highlight starts
     * from midscreen and not the closest chapter/subchapter" regression was exactly that:
     * resolver picked cd-N inside the visible heading, paint via `window.find(heading text)`
     * matched an earlier body occurrence, and the mark landed one paragraph away.
     *
     * Replaces any existing `_riffle_hl` mark. Silently no-ops if the id isn't in the DOM.
     */
    fun highlightIdJs(fragmentId: String, cssColor: String): String {
        if (fragmentId.isBlank()) return CLEAR_HIGHLIGHT_JS
        val safe = fragmentId.replace("\\", "\\\\").replace("'", "\\'")
        return """
            $SAFE_WRAP_HELPER_JS
            $HIGHLIGHT_LEADING_ADJUSTMENT_HELPER_JS
            (function() {
                var existing = document.getElementById('_riffle_hl');
                if (existing && existing.parentNode) existing.outerHTML = existing.innerHTML;
                var el = document.getElementById('$safe');
                if (!el) return;
                var range = document.createRange();
                try { range.selectNodeContents(el); } catch (e) { return; }
                var mark = document.createElement('mark');
                mark.id = '_riffle_hl';
                mark.style.cssText = '${highlightInlineStyle("$cssColor")}';
                if (!window.__riffleSafeWrap(range, mark)) return;
                window.__riffleFillInlineHighlightLeading(mark);
                var sel = window.getSelection ? window.getSelection() : null;
                if (sel) sel.removeAllRanges();
            })();
        """.trimIndent()
    }

    fun highlightTextJs(text: String, cssColor: String): String {
        if (text.isBlank()) return CLEAR_HIGHLIGHT_JS
        val safe = text.replace("\\", "\\\\").replace("'", "\\'").replace("\n", "\\n").replace("\r", "\\r")
        return """
            $SAFE_WRAP_HELPER_JS
            $HIGHLIGHT_LEADING_ADJUSTMENT_HELPER_JS
            (function() {
                var existing = document.getElementById('_riffle_hl');
                var sentinel = null;
                if (existing && existing.parentNode) {
                    sentinel = document.createElement('span');
                    existing.parentNode.insertBefore(sentinel, existing.nextSibling);
                    existing.outerHTML = existing.innerHTML;
                }
                var sel = window.getSelection ? window.getSelection() : null;
                if (sel) sel.removeAllRanges();
                if (sentinel && sentinel.parentNode) {
                    try {
                        var r = document.createRange();
                        r.setStartAfter(sentinel);
                        r.collapse(true);
                        if (sel) sel.addRange(r);
                    } catch(e) {}
                    sentinel.parentNode.removeChild(sentinel);
                }
                // window.find scrolls the hit into view; the continuous chapter WebView keeps a
                // managed internal scroll offset, so put it back once the range is captured.
                var savedScrollY = window.pageYOffset || 0;
                var found = window.find('$safe', false, false, false, false, false, false);
                window.scrollTo(0, savedScrollY);
                if (!found) return;
                sel = window.getSelection();
                if (!sel || sel.rangeCount === 0) return;
                var range = sel.getRangeAt(0);
                var mark = document.createElement('mark');
                mark.id = '_riffle_hl';
                mark.style.cssText = '${highlightInlineStyle("$cssColor")}';
                // Skip cross-block matches — extractContents would reparent block elements as
                // inline children of <mark>, breaking the surrounding paragraphs.
                if (!window.__riffleSafeWrap(range, mark)) { sel.removeAllRanges(); return; }
                window.__riffleFillInlineHighlightLeading(mark);
                sel.removeAllRanges();
            })();
        """.trimIndent()
    }
}
