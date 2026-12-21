package com.riffle.feature.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import coil3.ColorImage
import coil3.annotation.ExperimentalCoilApi
import coil3.compose.AsyncImagePreviewHandler
import coil3.compose.LocalAsyncImagePreviewHandler
import com.riffle.core.models.EbookFormat
import com.riffle.core.models.LibraryItem
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Pins the two halves of the cover-fit fix on the one shared [BookCoverTile]: a cover wider than
 * the 2:3 tile box is shown whole (letterboxed) rather than side-cropped, and once it has loaded
 * the letterbox is flush with the surrounding background rather than the gradient placeholder.
 *
 * Runs on `:feature:design-system:iosSimulatorArm64Test`, so this single `commonTest` covers the
 * cover rendering on both the Android and iOS code paths (the JVM host-test task excludes Compose
 * UI tests — see [BookCoverTileTest]).
 *
 * A red image twice as wide as it is tall is injected through Coil's preview handler, so in the
 * 2:3 box `Fit` scales it to the box width and centres it (artwork in the middle, background above
 * and below) while `Crop` would scale it to cover the box and clip the sides (every pixel red).
 */
@OptIn(ExperimentalTestApi::class, ExperimentalCoilApi::class)
class BookCoverFitTest {

    private val tileWidth = Modifier.width(120.dp)

    private val wideRed = AsyncImagePreviewHandler {
        ColorImage(color = 0xFFFF0000.toInt(), width = 400, height = 200)
    }

    private fun item() = LibraryItem(
        id = "item-1",
        libraryId = "lib-1",
        title = "Wide Cover",
        author = "Author",
        coverUrl = "https://example.test/wide-cover.jpg",
        readingProgress = 0f,
        isCached = false,
        isDownloaded = false,
        ebookFormat = EbookFormat.Epub,
    )

    private fun isRedPixel(c: Color): Boolean = c.red > 0.7f && c.green < 0.3f && c.blue < 0.3f

    @Test
    fun wideCoverIsShownWholeNotSideCropped() = runComposeUiTest {
        setContent {
            CompositionLocalProvider(
                LocalInspectionMode provides true,
                LocalAsyncImagePreviewHandler provides wideRed,
            ) {
                BookCoverTile(item = item(), token = "", onClick = {}, modifier = tileWidth)
            }
        }

        val pixels = onNodeWithContentDescription("Wide Cover").captureToImage().toPixelMap()
        val centerX = pixels.width / 2
        val coverCenterY = (pixels.width * 3) / 4
        val nearTopY = (pixels.width / 20).coerceAtLeast(1)

        assertTrue(isRedPixel(pixels[centerX, coverCenterY]), "cover centre should render the (red) artwork")
        assertTrue(
            !isRedPixel(pixels[centerX, nearTopY]),
            "top of the cover must be letterbox, not clipped artwork (Fit, not Crop)",
        )
    }

    @Test
    fun loadedCoverLetterboxIsFlushWithBackgroundNotPlaceholder() = runComposeUiTest {
        val background = Color(0xFF00FF00)
        setContent {
            CompositionLocalProvider(
                LocalInspectionMode provides true,
                LocalAsyncImagePreviewHandler provides wideRed,
            ) {
                Box(modifier = Modifier.background(background)) {
                    BookCoverTile(item = item(), token = "", onClick = {}, modifier = tileWidth)
                }
            }
        }

        val pixels = onNodeWithContentDescription("Wide Cover").captureToImage().toPixelMap()
        val centerX = pixels.width / 2
        val nearTopY = (pixels.width / 20).coerceAtLeast(1)
        val letterbox = pixels[centerX, nearTopY]

        assertTrue(
            letterbox.green > 0.7f && letterbox.red < 0.3f && letterbox.blue < 0.3f,
            "once the cover loads its letterbox must be flush with the background, not the placeholder gradient",
        )
    }
}
