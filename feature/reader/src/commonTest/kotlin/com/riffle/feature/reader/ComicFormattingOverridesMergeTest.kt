package com.riffle.feature.reader

import com.riffle.core.domain.ReaderTheme
import com.riffle.core.domain.comic.BookComicFormattingOverrides
import com.riffle.core.domain.comic.ComicEffectIntensity
import com.riffle.core.domain.comic.ComicLook
import com.riffle.core.domain.comic.PanelOverflowBehavior
import kotlin.test.Test
import kotlin.test.assertEquals

class ComicFormattingOverridesMergeTest {

    @Test
    fun `merge applies backgroundTheme patch without dropping existing comic options`() {
        val current = BookComicFormattingOverrides(
            panelViewOn = true,
            panelOverflow = PanelOverflowBehavior.SMART_SPLIT,
            panelAnimationSpeedMs = 450,
            showChapterMap = true,
            showPageProgress = false,
        )

        val merged = mergeComicFormattingOverrides(
            current = current,
            patch = BookComicFormattingOverrides(backgroundTheme = ReaderTheme.Sepia),
        )

        assertEquals(ReaderTheme.Sepia, merged.backgroundTheme)
        assertEquals(true, merged.panelViewOn)
        assertEquals(PanelOverflowBehavior.SMART_SPLIT, merged.panelOverflow)
        assertEquals(450, merged.panelAnimationSpeedMs)
        assertEquals(true, merged.showChapterMap)
        assertEquals(false, merged.showPageProgress)
    }

    @Test
    fun `merge preserves existing backgroundTheme when patch leaves it unset`() {
        val current = BookComicFormattingOverrides(backgroundTheme = ReaderTheme.Dark)

        val merged = mergeComicFormattingOverrides(
            current = current,
            patch = BookComicFormattingOverrides(panelAnimationSpeedMs = 0),
        )

        assertEquals(ReaderTheme.Dark, merged.backgroundTheme)
        assertEquals(0, merged.panelAnimationSpeedMs)
    }

    @Test
    fun `merge applies comicLook patch without dropping existing comic options`() {
        val current = BookComicFormattingOverrides(panelViewOn = true)

        val merged = mergeComicFormattingOverrides(
            current = current,
            patch = BookComicFormattingOverrides(comicLook = ComicLook.HALFTONE),
        )

        assertEquals(ComicLook.HALFTONE, merged.comicLook)
        assertEquals(true, merged.panelViewOn)
    }

    @Test
    fun `merge preserves existing comicLook when patch leaves it unset`() {
        val current = BookComicFormattingOverrides(comicLook = ComicLook.HALFTONE)

        val merged = mergeComicFormattingOverrides(
            current = current,
            patch = BookComicFormattingOverrides(panelViewOn = false),
        )

        assertEquals(ComicLook.HALFTONE, merged.comicLook)
    }

    @Test
    fun `merge applies comicEffectIntensity patch without dropping existing comicLook`() {
        val current = BookComicFormattingOverrides(comicLook = ComicLook.HALFTONE)

        val merged = mergeComicFormattingOverrides(
            current = current,
            patch = BookComicFormattingOverrides(comicEffectIntensity = ComicEffectIntensity.HIGH),
        )

        assertEquals(ComicEffectIntensity.HIGH, merged.comicEffectIntensity)
        assertEquals(ComicLook.HALFTONE, merged.comicLook)
    }

    @Test
    fun `merge preserves existing comicEffectIntensity when patch leaves it unset`() {
        val current = BookComicFormattingOverrides(comicEffectIntensity = ComicEffectIntensity.MEDIUM)

        val merged = mergeComicFormattingOverrides(
            current = current,
            patch = BookComicFormattingOverrides(panelViewOn = true),
        )

        assertEquals(ComicEffectIntensity.MEDIUM, merged.comicEffectIntensity)
    }
}
