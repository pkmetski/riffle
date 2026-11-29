package com.riffle.feature.player

import com.riffle.core.domain.AudiobookChapter
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * [AudiobookPlayerUiState.hasMultipleChapters] drives whether the player exposes any chapter
 * affordances (the Chapters pill, the prev/next-chapter transport buttons). A book needs MORE THAN
 * ONE chapter for there to be anywhere to navigate.
 */
class AudiobookChapterVisibilityTest {

    private fun chapter(index: Int) =
        AudiobookChapter(index = index, startSec = index * 60.0, endSec = (index + 1) * 60.0, title = "Ch $index")

    @Test
    fun noChaptersIsNotMultiple() {
        assertFalse(AudiobookPlayerUiState(chapters = emptyList()).hasMultipleChapters)
    }

    @Test
    fun singleChapterIsNotMultiple() {
        assertFalse(AudiobookPlayerUiState(chapters = listOf(chapter(0))).hasMultipleChapters)
    }

    @Test
    fun twoOrMoreChaptersIsMultiple() {
        assertTrue(AudiobookPlayerUiState(chapters = listOf(chapter(0), chapter(1))).hasMultipleChapters)
    }
}
