package com.riffle.feature.reader

/**
 * Normalised, host-neutral view of the user's formatting preferences as they map onto the
 * ReadiumCSS `--USER__*` custom properties for a continuous-mode chapter.
 *
 * Each value is already formatted as the CSS token it becomes (e.g. `pageMarginsCss = "1.0"` on
 * Android, `"1"` on iOS — a cosmetic WebKit/Chromium number-formatting difference preserved per
 * host). The shared [ContinuousStyleBuilders] decides *which* variables are emitted and in which
 * order; the host mapper decides *how each value prints*. Null means "omit this variable" for the
 * HTML-attribute builder and "remove this property" for the live-update builder.
 */
data class ContinuousUserStyle(
    val pageMarginsCss: String,
    val appearance: ContinuousAppearance,
    val textColorHex: String?,
    val fontFamilyCss: String?,
    val fontSizePercentCss: String,
    val justify: Boolean,
    val lineHeightCss: String?,
)

/** ReadiumCSS `--USER__appearance` value for the three themeable continuous appearances. */
enum class ContinuousAppearance(val css: String?) {
    None(null),
    Night("readium-night-on"),
    Sepia("readium-sepia-on"),
}

/**
 * Pure string builders for continuous-mode CSS and JS, lifted out of the Android-only
 * `ContinuousStyleInjector` and the Swift `IosContinuousCssInjector` so both hosts construct the
 * ReadiumCSS user-variable attribute, the live-update JS, the bundled `@font-face` block, the
 * DOM-ready script and the chapter-slicing JS from one source (epic #1506, slice E4 / #1510).
 *
 * The actual byte-level *injection* — where in `<head>` the CSS links go, which host-specific
 * extras (viewport meta on WebKit, image cap) are added — stays in each host's `injectInto`, which
 * calls these builders. This object owns the decisions that previously drifted between the two
 * copies: variable ordering, the `readium-scroll-on`/`readium-advanced-on` flags, the
 * fontOverride+fontFamily pairing, the `@font-face` URLs and the slice-hide arithmetic.
 */
object ContinuousStyleBuilders {

    /**
     * Builds the value of the `--USER__*` style attribute placed on `<html>` at injection time.
     * [emitImportant] appends `!important` to each declaration (Chromium honours it on custom
     * properties set via an HTML attribute; WebKit does not, so iOS passes false).
     */
    fun buildUserStyleAttr(style: ContinuousUserStyle, emitImportant: Boolean): String {
        val decls = userStyleDeclarations(style)
        val suffix = if (emitImportant) " !important;" else ";"
        return decls.joinToString(" ") { (k, v) -> "$k: $v$suffix" }
    }

    /**
     * Live-update JS for a non-theme preference change on Android/Chromium: re-sets the entire
     * `style` attribute on `<html>`. Does NOT toggle visibility (that path is reserved for theme
     * switches in [buildStyleInjectionJs]).
     */
    fun buildStyleSetAttributeJs(style: ContinuousUserStyle): String {
        val styleAttr = buildUserStyleAttr(style, emitImportant = true).escapeForJsSingleQuote()
        return "(function() { document.documentElement.setAttribute('style', '$styleAttr'); })();"
    }

    /**
     * Theme-switch live-update JS for Android/Chromium: re-sets the `style` attribute, then toggles
     * `visibility:hidden` and restores it on the next frame so the composited raster tiles the
     * off-screen pre-raster cache holds are invalidated (otherwise a Sepia→Dim switch keeps the
     * stale raster and the text vanishes).
     */
    fun buildStyleInjectionJs(style: ContinuousUserStyle): String {
        val styleAttr = buildUserStyleAttr(style, emitImportant = true).escapeForJsSingleQuote()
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

    /**
     * Live-update JS for WebKit/iOS: sets each `--USER__*` property via the three-argument
     * `setProperty(key, value, 'important')` and `removeProperty` for cleared values. WebKit
     * silently drops `!important` when it rides inside a `setAttribute('style', …)` value, so the
     * per-property form is the only one that makes ReadiumCSS's `[style*="--USER__…"]` selectors
     * match on a live update.
     */
    fun buildStyleSetPropertiesJs(style: ContinuousUserStyle): String {
        val lines = StringBuilder()
        lines.append("var r=document.documentElement;")
        setProp(lines, "--USER__view", "readium-scroll-on")
        setProp(lines, "--USER__pageMargins", style.pageMarginsCss)
        when (style.appearance.css) {
            null -> removeProp(lines, "--USER__appearance")
            else -> setProp(lines, "--USER__appearance", style.appearance.css)
        }
        if (style.textColorHex != null) setProp(lines, "--USER__textColor", style.textColorHex)
        else removeProp(lines, "--USER__textColor")
        if (style.fontFamilyCss != null) {
            setProp(lines, "--USER__fontOverride", "readium-font-on")
            setProp(lines, "--USER__fontFamily", style.fontFamilyCss)
        } else {
            removeProp(lines, "--USER__fontOverride")
            removeProp(lines, "--USER__fontFamily")
        }
        setProp(lines, "--USER__fontSize", style.fontSizePercentCss)
        setProp(lines, "--USER__advancedSettings", "readium-advanced-on")
        if (style.justify) setProp(lines, "--USER__textAlign", "justify")
        else removeProp(lines, "--USER__textAlign")
        if (style.lineHeightCss != null) setProp(lines, "--USER__lineHeight", style.lineHeightCss)
        else removeProp(lines, "--USER__lineHeight")
        return "(function(){$lines})()"
    }

    private fun userStyleDeclarations(style: ContinuousUserStyle): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        out += "--USER__view" to "readium-scroll-on"
        out += "--USER__pageMargins" to style.pageMarginsCss
        style.appearance.css?.let { out += "--USER__appearance" to it }
        style.textColorHex?.let { out += "--USER__textColor" to it }
        if (style.fontFamilyCss != null) {
            out += "--USER__fontOverride" to "readium-font-on"
            out += "--USER__fontFamily" to style.fontFamilyCss
        }
        out += "--USER__fontSize" to style.fontSizePercentCss
        out += "--USER__advancedSettings" to "readium-advanced-on"
        if (style.justify) out += "--USER__textAlign" to "justify"
        style.lineHeightCss?.let { out += "--USER__lineHeight" to it }
        return out
    }

    private fun setProp(sb: StringBuilder, key: String, value: String) {
        val safe = value.escapeForJsSingleQuote()
        sb.append("r.style.setProperty('$key','$safe','important');")
    }

    private fun removeProp(sb: StringBuilder, key: String) {
        sb.append("r.style.removeProperty('$key');")
    }

    /**
     * `@font-face` declarations for the app's bundled reader fonts, served from [fontBase]
     * (Android: the `readium_package` virtual host; iOS: the `riffle-epub://app-fonts` scheme).
     */
    fun bundledFontFaces(fontBase: String): String = buildString {
        append("@font-face{font-family:Literata;font-style:normal;font-weight:400;")
        append("src:url('$fontBase/Literata-Regular.ttf') format('truetype');}\n")
        append("@font-face{font-family:Merriweather;font-style:normal;font-weight:400;")
        append("src:url('$fontBase/Merriweather-Regular.ttf') format('truetype');}\n")
        append("@font-face{font-family:OpenDyslexic;font-style:normal;font-weight:400;")
        append("src:url('$fontBase/OpenDyslexic-Regular.otf') format('opentype');}\n")
    }

    /**
     * Inline `<script>` that calls `window.RiffleChapter.onDomReady()` at DOMContentLoaded. When
     * [gateOnSized] is true (Android) the call is guarded by [sized] so only an all-images-sized
     * chapter reveals at DOM-ready; iOS passes [gateOnSized] false and always calls. CDATA-wrapped
     * for the strict XHTML parser.
     */
    fun domReadyScript(sized: Boolean, gateOnSized: Boolean): String =
        if (gateOnSized) {
            "<script type=\"text/javascript\">//<![CDATA[\n" +
                "(function(){var s=$sized;document.addEventListener('DOMContentLoaded',function(){" +
                "if(s&&window.RiffleChapter&&window.RiffleChapter.onDomReady){window.RiffleChapter.onDomReady();}});})();\n" +
                "//]]></script>\n"
        } else {
            "<script type=\"text/javascript\">//<![CDATA[\n" +
                "(function(){document.addEventListener('DOMContentLoaded',function(){" +
                "if(window.RiffleChapter&&window.RiffleChapter.onDomReady){window.RiffleChapter.onDomReady();}});})();\n" +
                "//]]></script>\n"
        }

    // IIFE: flattens the chapter body into render blocks (recursing into any element taller than the
    // GPU raster cap) and returns each block's cumulative bottom offset in DEVICE px plus its
    // child-index path, as "<devicePx>|<path>" entries joined by commas. The CSS→device conversion
    // uses window.devicePixelRatio, NOT the Activity density: the two diverge on a foldable cover
    // screen, where scaling by the Activity density over-sizes every slice slot (white-gap bug).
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
     * blocks (≤ the GPU raster limit) at internal-scroll 0. [pixelTopPx]/[bandHeightPx] are DEVICE
     * px (divided by dpr inside the JS) and drive the fallback clip+pan for a childless over-cap block.
     */
    fun sliceHideJs(
        firstChildIndex: Int,
        lastChildIndex: Int,
        pixelTopPx: Int = 0,
        bandHeightPx: Int = 0,
    ): String =
        "(function(){var n=document.body;if(!n)return;" +
            "while(n.children.length===1&&n.children[0].children.length>0)n=n.children[0];" +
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
     * the primary's block measurement, so [sliceHideJs] shows/hides the same blocks the slicer
     * measured. Each path is a `/`-separated list of child indices from the descended body root.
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

    private fun String.escapeForJsSingleQuote(): String = replace("\\", "\\\\").replace("'", "\\'")
}
