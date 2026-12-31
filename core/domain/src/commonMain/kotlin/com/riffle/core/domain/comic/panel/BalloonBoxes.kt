package com.riffle.core.domain.comic.panel

import kotlin.math.roundToInt

/**
 * Detects speech balloons in [image] and returns them as [PanelRegion] rects in the original page
 * coordinate space ([imageWidth] x [imageHeight]). The public boundary around the `internal`
 * [BalloonDetector] so SMART_SPLIT (a different module) can keep its seam clear of bubbles.
 */
fun detectBalloonBoxes(
    image: ColorPageImage,
    imageWidth: Int,
    imageHeight: Int,
    config: PanelDetectionConfig = PanelDetectionConfig(),
): List<PanelRegion> {
    if (image.width <= 0 || image.height <= 0 || imageWidth <= 0 || imageHeight <= 0) return emptyList()
    val scaleX = imageWidth.toFloat() / image.width
    val scaleY = imageHeight.toFloat() / image.height
    return BalloonDetector(config).detect(image.toLumaGrid()).map { b ->
        PanelRegion(
            x = (b.minX * scaleX).roundToInt(),
            y = (b.minY * scaleY).roundToInt(),
            width = ((b.maxX - b.minX + 1) * scaleX).roundToInt().coerceAtLeast(1),
            height = ((b.maxY - b.minY + 1) * scaleY).roundToInt().coerceAtLeast(1),
        )
    }
}

private fun ColorPageImage.toLumaGrid(): PixelGrid {
    val luma = ByteArray(width * height)
    for (i in luma.indices) {
        luma[i] = ((red(i) * 77 + green(i) * 150 + blue(i) * 29) shr 8).toByte()
    }
    return PixelGrid(width, height, luma)
}
