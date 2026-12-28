package com.riffle.core.data.pdfcover

import kotlin.math.max
import kotlin.math.roundToInt

const val PDF_COVER_MAX_EDGE = 1080

data class CoverSize(val width: Int, val height: Int)

fun coverTargetSize(srcWidth: Int, srcHeight: Int, maxEdge: Int = PDF_COVER_MAX_EDGE): CoverSize {
    val longer = max(srcWidth, srcHeight)
    if (longer <= maxEdge || longer == 0) {
        return CoverSize(srcWidth.coerceAtLeast(1), srcHeight.coerceAtLeast(1))
    }
    val scale = maxEdge.toDouble() / longer
    return CoverSize(
        (srcWidth * scale).roundToInt().coerceAtLeast(1),
        (srcHeight * scale).roundToInt().coerceAtLeast(1),
    )
}
