package com.riffle.feature.reader

import com.riffle.core.domain.FormattingPreferences
import com.riffle.core.domain.ReaderTheme
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.Test

/**
 * Pins the highlight-picker swatch backdrop to the exact opaque colour Readium paints for each
 * reader theme. Every highlight-colour picker (reader popup, Readaloud settings, Cadence settings)
 * reads [swatchBackdropArgb] and paints it under the alpha-0x80 highlight fill so the picker
 * previews the colour against the same paper the book will draw. If someone shifted the picker
 * back to `MaterialTheme.colorScheme.surface`, the picker would follow the app theme instead of
 * the reader theme — the bug this suite exists to prevent.
 *
 * The specific colours mirror Readium's `--RS__backgroundColor` declarations documented in
 * [ReaderThemeArgbPalette]. If Readium's palette ever moves, both the palette and Readium's own
 * rendering must move together; this test flips red first.
 */
class ReaderThemePaletteTest {

    @Test
    fun light_theme_backdrop_matches_readium_white_page() {
        val prefs = FormattingPreferences(theme = ReaderTheme.Light)
        assertEquals(0xFFFFFFFF, prefs.swatchBackdropArgb)
    }

    @Test
    fun dark_theme_backdrop_matches_readium_black_page() {
        val prefs = FormattingPreferences(theme = ReaderTheme.Dark)
        assertEquals(0xFF000000, prefs.swatchBackdropArgb)
    }

    @Test
    fun darkDim_theme_backdrop_reuses_dark_background() {
        val prefs = FormattingPreferences(theme = ReaderTheme.DarkDim)
        assertEquals(0xFF000000, prefs.swatchBackdropArgb)
    }

    @Test
    fun sepia_theme_backdrop_matches_readium_sepia_page() {
        val prefs = FormattingPreferences(theme = ReaderTheme.Sepia)
        assertEquals(0xFFFAF4E8, prefs.swatchBackdropArgb)
    }

    @Test
    fun auto_theme_backdrop_falls_back_to_light_so_previews_never_crash_on_missed_resolution() {
        val prefs = FormattingPreferences(theme = ReaderTheme.Auto)
        assertEquals(0xFFFFFFFF, prefs.swatchBackdropArgb)
    }

    @Test
    fun diagram_backing_reuses_the_theme_page_background_on_light_pages() {
        // Reuse, not copy: the backing must track each light theme's own page colour so the figure
        // blends into the page (white on Light, sepia on Sepia) and never drifts from the palette.
        assertEquals(ReaderTheme.Light.argbPalette.background, ReaderTheme.Light.diagramBackingArgb)
        assertEquals(ReaderTheme.Sepia.argbPalette.background, ReaderTheme.Sepia.diagramBackingArgb)
        assertEquals(0xFFFFFFFF, ReaderTheme.Light.diagramBackingArgb)
        assertEquals(0xFFFAF4E8, ReaderTheme.Sepia.diagramBackingArgb)
    }

    @Test
    fun diagram_backing_is_dimmed_on_dark_pages() {
        assertEquals(DIAGRAM_BACKING_DIM_ARGB, ReaderTheme.Dark.diagramBackingArgb)
        assertEquals(DIAGRAM_BACKING_DIM_ARGB, ReaderTheme.DarkDim.diagramBackingArgb)
    }

    @Test
    fun diagram_backing_dim_is_opaque_and_not_white() {
        assertEquals(0xFF000000, DIAGRAM_BACKING_DIM_ARGB and 0xFF000000, "backing must be opaque")
        assertTrue(DIAGRAM_BACKING_DIM_ARGB != 0xFFFFFFFF, "dark backing must be dimmed, not white")
    }

    @Test
    fun diagram_backing_auto_falls_back_to_light() {
        assertEquals(ReaderTheme.Light.diagramBackingArgb, ReaderTheme.Auto.diagramBackingArgb)
    }

    @Test
    fun argb_to_css_hex_drops_alpha_and_lowercases() {
        assertEquals("#cccccc", argbToCssHex(0xFFCCCCCC))
        assertEquals("#ffffff", argbToCssHex(0xFFFFFFFF))
        assertEquals("#010203", argbToCssHex(0xFF010203))
    }
}
