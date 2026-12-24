package com.riffle.feature.reader

/**
 * Injects a stylesheet that paints a dimmed backing behind figures in Dark/DarkDim reading themes.
 *
 * Transparent line-art diagrams (dark strokes on an alpha background) authored for a light page
 * become invisible in night mode: ReadiumCSS darkens the page and forces
 * `background-color: transparent !important` on every `:not(a)` element
 * (`:root[style*=readium-night-on] :not(a)`, specificity (0,2,1)). Our rule targets `img`/`svg`
 * with specificity (0,2,2), so it beats that declaration regardless of source order — no per-element
 * inline styles needed.
 *
 * Because the selector keys off ReadiumCSS's own `readium-night-on` root flag (set for both Dark and
 * DarkDim and cleared for Light/Sepia), it reacts to live theme toggles with no re-injection, and it
 * applies automatically to images added later — crucial for continuous mode, which materialises
 * slices after load. Opaque images hide the backing behind their own pixels, so only transparent
 * diagrams are visibly affected.
 *
 * The colour mirrors [ReaderTheme.diagramBackingArgb] for Dark/DarkDim so an inline diagram looks
 * identical to the same figure in the fullscreen zoom overlay.
 */
object DiagramBackingScript {

    const val STYLE_ELEMENT_ID: String = "riffle-diagram-backing"

    fun installScript(dimHex: String): String = """
        (function() {
            var existing = document.getElementById('$STYLE_ELEMENT_ID');
            var css = ':root[style*=readium-night-on] img:not(a),' +
                      ':root[style*=readium-night-on] svg:not(a){background-color:$dimHex !important;}';
            if (existing) { existing.textContent = css; return; }
            var style = document.createElement('style');
            style.id = '$STYLE_ELEMENT_ID';
            style.textContent = css;
            (document.head || document.documentElement).appendChild(style);
        })();
    """.trimIndent()
}
