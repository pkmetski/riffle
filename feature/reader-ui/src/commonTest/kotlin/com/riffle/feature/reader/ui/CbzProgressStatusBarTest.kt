package com.riffle.feature.reader.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runComposeUiTest
import com.riffle.feature.designsystem.TestTags
import com.riffle.feature.reader.RailSegment
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Pins the comic status bar to a single horizontal row: page numbers must sit on the same vertical
 * level as the progress rail, not stacked above it. Reverting to the old Column layout would push
 * the page-number text entirely above the rail and fail the vertical-overlap assertions here.
 *
 * Runs on `iosSimulatorArm64` as well as the JVM, so it also covers the iOS comic reader, which
 * mounts this exact composable via `IosCbzReaderScreen`.
 */
class CbzProgressStatusBarTest {

    private val segments = listOf(
        RailSegment("One", "one.xhtml", weight = 10f),
        RailSegment("Two", "two.xhtml", weight = 10f),
    )

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun pageNumbersShareTheVerticalLevelOfTheRail() = runComposeUiTest {
        setContent {
            CbzProgressStatusBar(
                currentPage = 3,
                pageCount = 20,
                showPageNumbers = true,
                railSegments = segments,
                activeRailSegmentIndex = 0,
                railCursorPosition = 0.3f,
                templates = testChapterMapProgressLabelTemplates,
                onSegmentClick = {},
                onHeightChanged = {},
            )
        }

        val rail = onNodeWithTag(TestTags.READER_NAV_RAIL).getUnclippedBoundsInRoot()
        val current = onNodeWithTag(TestTags.CBZ_PAGE_PROGRESS_CURRENT).getUnclippedBoundsInRoot()
        val remaining = onNodeWithTag(TestTags.CBZ_PAGE_PROGRESS_REMAINING).getUnclippedBoundsInRoot()

        assertTrue(
            current.top < rail.bottom && rail.top < current.bottom,
            "current page number ($current) must overlap the rail ($rail) vertically, not stack above it",
        )
        assertTrue(
            remaining.top < rail.bottom && rail.top < remaining.bottom,
            "remaining page number ($remaining) must overlap the rail ($rail) vertically, not stack above it",
        )
        assertTrue(
            current.right <= rail.left,
            "current page number ($current) must sit to the left of the rail ($rail)",
        )
        assertTrue(
            rail.right <= remaining.left,
            "remaining page number ($remaining) must sit to the right of the rail ($rail)",
        )
    }
}
