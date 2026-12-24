package com.riffle.feature.reader

import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Pins the inline figure-backing CSS injected into the reader WebView so transparent line-art
 * diagrams stay legible in Dark/DarkDim without zooming. The rule must (1) key off ReadiumCSS's
 * `readium-night-on` flag so it applies only to dark themes and reacts to live theme toggles,
 * (2) out-specify night mode's `background-color: transparent !important` on `:not(a)` (0,2,1) by
 * matching `img:not(a)` / `svg:not(a)` at (0,2,2), and (3) be idempotent via a stable style id.
 */
class DiagramBackingScriptTest {

    private val script = DiagramBackingScript.installScript(argbToCssHex(DIAGRAM_BACKING_DIM_ARGB))

    @Test
    fun applies_only_under_the_night_flag() {
        assertTrue(
            script.contains(":root[style*=readium-night-on] img:not(a)"),
            "must target img under the night flag to beat ReadiumCSS's transparent override",
        )
        assertTrue(
            script.contains(":root[style*=readium-night-on] svg:not(a)"),
            "must also target inline svg diagrams under the night flag",
        )
    }

    @Test
    fun paints_the_shared_dimmed_backing_color_with_important() {
        assertTrue(
            script.contains("background-color:${argbToCssHex(DIAGRAM_BACKING_DIM_ARGB)} !important"),
            "must paint the shared dimmed backing colour with !important so night mode can't erase it",
        )
    }

    @Test
    fun is_idempotent_via_a_stable_style_id() {
        assertTrue(
            script.contains(DiagramBackingScript.STYLE_ELEMENT_ID),
            "must reference a stable style-element id so re-injection updates rather than duplicates",
        )
        assertTrue(
            script.contains("getElementById"),
            "must look up the existing style element to stay idempotent across re-injections",
        )
    }
}
