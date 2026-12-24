package com.riffle.feature.reader.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.runComposeUiTest
import com.riffle.core.domain.ReaderTheme
import com.riffle.feature.designsystem.TestTags
import com.riffle.feature.reader.FigureZoomState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Shared FigureZoomOverlay — gesture logic and content dispatch.
 *
 * The overlay routes image vs. SVG through platform-supplied lambdas; the shared part is the
 * dispatch decision and the AnimatedVisibility show/hide. Both Android and iOS mount the same
 * composable, injecting their own image/SVG rendering via the lambda slots.
 */
@OptIn(ExperimentalTestApi::class)
class FigureZoomOverlayTest {

    @Test
    fun overlayIsNotVisibleWhenStateIsNull() = runComposeUiTest {
        setContent {
            FigureZoomOverlay(
                state = null,
                onDismiss = {},
                imageContent = { _, _ -> Text("image") },
                svgContent = { _, _ -> Text("svg") },
            )
        }
        onNodeWithText("image").assertDoesNotExist()
        onNodeWithText("svg").assertDoesNotExist()
    }

    @Test
    fun imageContentIsInvokedForRasterState() = runComposeUiTest {
        var imageCallCount = 0
        setContent {
            FigureZoomOverlay(
                state = FigureZoomState(href = "cover.jpg", naturalWidth = 800, naturalHeight = 600),
                onDismiss = {},
                imageContent = { _, imgModifier ->
                    imageCallCount++
                    Text("image-content", modifier = imgModifier)
                },
                svgContent = { _, imgModifier ->
                    Text("svg-content", modifier = imgModifier)
                },
            )
        }
        onNodeWithText("image-content").assertIsDisplayed()
        assertEquals(true, imageCallCount > 0, "imageContent lambda must be invoked for raster state")
    }

    @Test
    fun svgContentIsInvokedForSvgState() = runComposeUiTest {
        var svgCallCount = 0
        setContent {
            FigureZoomOverlay(
                state = FigureZoomState(
                    href = "",
                    naturalWidth = 400,
                    naturalHeight = 300,
                    svgMarkup = "<svg><rect width='400' height='300'/></svg>",
                ),
                onDismiss = {},
                imageContent = { _, imgModifier ->
                    Text("image-content", modifier = imgModifier)
                },
                svgContent = { _, imgModifier ->
                    svgCallCount++
                    Text("svg-content", modifier = imgModifier)
                },
            )
        }
        onNodeWithText("svg-content").assertIsDisplayed()
        assertEquals(true, svgCallCount > 0, "svgContent lambda must be invoked for SVG state")
    }

    @Test
    fun zoomedFigureBackingIsSolidWhiteInLightTheme() = runComposeUiTest {
        setContent {
            FigureZoomOverlay(
                state = FigureZoomState(href = "diagram.png", naturalWidth = 800, naturalHeight = 600),
                onDismiss = {},
                theme = ReaderTheme.Light,
                imageContent = { _, imgModifier -> Box(modifier = imgModifier) },
                svgContent = { _, imgModifier -> Box(modifier = imgModifier) },
            )
        }

        val corner = onNodeWithTag(TestTags.READER_FIGURE_ZOOM_IMAGE)
            .captureToImage()
            .toPixelMap()[1, 1]

        assertTrue(
            corner.red > 0.9f && corner.green > 0.9f && corner.blue > 0.9f && corner.alpha > 0.9f,
            "in Light theme the zoomed figure must paint a solid white card so transparent " +
                "line-art diagrams stay legible on the dark scrim (got $corner)",
        )
    }

    @Test
    fun zoomedFigureBackingIsDimmedNotWhiteInDarkTheme() = runComposeUiTest {
        setContent {
            FigureZoomOverlay(
                state = FigureZoomState(href = "diagram.png", naturalWidth = 800, naturalHeight = 600),
                onDismiss = {},
                theme = ReaderTheme.Dark,
                imageContent = { _, imgModifier -> Box(modifier = imgModifier) },
                svgContent = { _, imgModifier -> Box(modifier = imgModifier) },
            )
        }

        val corner = onNodeWithTag(TestTags.READER_FIGURE_ZOOM_IMAGE)
            .captureToImage()
            .toPixelMap()[1, 1]

        // Dimmed grey card (matches the inline diagram backing), opaque but clearly not pure white
        // so it doesn't glare against a dark page.
        assertTrue(
            corner.alpha > 0.9f &&
                corner.red in 0.6f..0.9f &&
                corner.green in 0.6f..0.9f &&
                corner.blue in 0.6f..0.9f,
            "in Dark theme the zoomed figure backing must be an opaque dimmed grey, not white " +
                "and not transparent (got $corner)",
        )
    }

    @Test
    fun whiteCardScalesWithTheImageWhenZoomedInNotLeavingTheDiagramOnTheScrim() = runComposeUiTest {
        setContent {
            FigureZoomOverlay(
                state = FigureZoomState(href = "diagram.png", naturalWidth = 400, naturalHeight = 400),
                onDismiss = {},
                // Transparent figure content: the only white pixels come from the shared white
                // card, so its painted share of the screen is a direct measure of its coverage.
                imageContent = { _, imgModifier -> Box(modifier = imgModifier) },
                svgContent = { _, imgModifier -> Box(modifier = imgModifier) },
            )
        }

        val beforeZoom = whiteFraction(onRoot().captureToImage())

        onRoot().performTouchInput {
            pinch(
                start0 = center + Offset(-40f, 0f),
                end0 = center + Offset(-width / 3f, 0f),
                start1 = center + Offset(40f, 0f),
                end1 = center + Offset(width / 3f, 0f),
            )
        }
        waitForIdle()

        val afterZoom = whiteFraction(onRoot().captureToImage())

        assertTrue(
            afterZoom > beforeZoom + 0.05f,
            "zooming in must grow the white card with the image (before=$beforeZoom, after=$afterZoom); " +
                "if the card stays a fixed-size patch the zoomed diagram overruns it onto the dark scrim",
        )
    }

    private fun whiteFraction(image: ImageBitmap): Float {
        val pixels = image.toPixelMap()
        var white = 0
        var total = 0
        val step = 8
        var y = 0
        while (y < pixels.height) {
            var x = 0
            while (x < pixels.width) {
                val c = pixels[x, y]
                if (c.red > 0.9f && c.green > 0.9f && c.blue > 0.9f && c.alpha > 0.9f) white++
                total++
                x += step
            }
            y += step
        }
        return if (total == 0) 0f else white.toFloat() / total
    }

    @Test
    fun overlayBecomesVisibleWhenStateTransitionsFromNull() = runComposeUiTest {
        var state by mutableStateOf<FigureZoomState?>(null)
        setContent {
            FigureZoomOverlay(
                state = state,
                onDismiss = {},
                imageContent = { _, _ -> Text("visible-image") },
                svgContent = { _, _ -> Text("visible-svg") },
            )
        }
        onNodeWithText("visible-image").assertDoesNotExist()
        state = FigureZoomState(href = "photo.png", naturalWidth = 600, naturalHeight = 400)
        waitForIdle()
        onNodeWithText("visible-image").assertIsDisplayed()
    }
}
