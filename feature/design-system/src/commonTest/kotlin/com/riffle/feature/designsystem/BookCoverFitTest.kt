package com.riffle.feature.designsystem

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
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
 * Pins the cover-fit decision of the one shared [BookCoverTile]: a cover wider than the 2:3 tile
 * box must be shown whole (letterboxed) rather than side-cropped. The assertion flips red if the
 * tile is reverted from `ContentScale.Fit` to `Crop`.
 *
 * Runs on `:feature:design-system:iosSimulatorArm64Test`, so this single `commonTest` covers the
 * cover rendering on both the Android and iOS code paths (the JVM host-test task excludes Compose
 * UI tests — see [BookCoverTileTest]).
 *
 * A red image twice as wide as it is tall is injected through Coil's preview handler. In the 2:3
 * box, `Fit` scales it to the box width and centres it, leaving the gradient placeholder visible
 * above and below; `Crop` would scale it to cover the box and clip the sides, filling every pixel
 * with red. So the centre of the cover is red (the image rendered) while a row near the top is not
 * — which is only true under `Fit`.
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

    @Test
    fun wideCoverIsShownWholeNotSideCropped() = runComposeUiTest {
        setContent {
            CompositionLocalProvider(
                LocalInspectionMode provides true,
                LocalAsyncImagePreviewHandler provides wideRed,
            ) {
                BookCoverTile(
                    item = item(),
                    token = "",
                    onClick = {},
                    modifier = tileWidth,
                )
            }
        }

        val pixels = onNodeWithContentDescription("Wide Cover").captureToImage().toPixelMap()
        val width = pixels.width
        val centerX = width / 2
        val coverCenterY = (width * 3) / 4
        val nearTopY = (width / 20).coerceAtLeast(1)

        fun isRed(x: Int, y: Int): Boolean {
            val c = pixels[x, y]
            return c.red > 0.7f && c.green < 0.3f && c.blue < 0.3f
        }

        assertTrue(isRed(centerX, coverCenterY), "cover centre should render the (red) artwork")
        assertTrue(
            !isRed(centerX, nearTopY),
            "top of the cover must be the letterbox placeholder, not clipped artwork (Fit, not Crop)",
        )
    }
}
