package com.riffle.feature.reader.ui

import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.riffle.core.domain.ReaderTheme
import com.riffle.feature.designsystem.TestTags
import com.riffle.feature.reader.RailSegment
import kotlin.test.Test
import kotlin.test.assertTrue

// Runs on iosSimulatorArm64 too, so it also pins the iOS comic reader (IosCbzReaderScreen).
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

        val leadingGap = rail.left - current.right
        val trailingGap = remaining.left - rail.right
        assertTrue(
            leadingGap < 20.dp && trailingGap < 20.dp,
            "page numbers must sit close to the rail (leading=$leadingGap, trailing=$trailingGap); " +
                "a wide reserved min-width would push them far from it",
        )
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun statusBarBackgroundFollowsSelectedReaderThemeNotHardcodedDark() = runComposeUiTest {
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
                readerTheme = ReaderTheme.Light,
            )
        }

        val corner = onNodeWithTag(TestTags.CBZ_PROGRESS_STATUS_BAR)
            .captureToImage()
            .toPixelMap()[1, 1]

        assertTrue(
            corner.red > 0.9f && corner.green > 0.9f && corner.blue > 0.9f,
            "on a Light comic background the status bar must paint the light background " +
                "(got $corner); a near-black corner means it is still hardcoded to Dark",
        )
    }

    @Test
    fun pageNumberColourIsReadableAgainstTheSelectedBackground() {
        val onLight = readerThemeLabelColor(ReaderTheme.Light)
        val onDark = readerThemeLabelColor(ReaderTheme.Dark)

        assertTrue(
            onLight != onDark,
            "the page-number colour must change with the background, not stay fixed to one theme",
        )
        assertTrue(
            onLight.red < 0.5f && onLight.green < 0.5f && onLight.blue < 0.5f,
            "on a light background the page number must be dark to stay readable (got $onLight)",
        )
        assertTrue(
            onDark.red > 0.5f && onDark.green > 0.5f && onDark.blue > 0.5f,
            "on a dark background the page number must be light to stay readable (got $onDark)",
        )
    }
}
