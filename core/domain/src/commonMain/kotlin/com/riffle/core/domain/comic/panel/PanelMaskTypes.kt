package com.riffle.core.domain.comic.panel

/**
 * Binary content masks shared across the panel-detection strategies and their preprocessing.
 *
 * A pixel is CONTENT (`1`) or BACKGROUND (`0`). [BinaryMask] is the full-page mask produced by
 * binarization; [CroppedMask] is the same mask with the outer margin trimmed, carrying its offset
 * back into the full page. [Bbox] is an inclusive pixel rectangle in cropped-mask coordinates.
 *
 * These were nested in `PanelDetector`; they are top-level `internal` so every strategy file and
 * the shared preprocessing can use them without the monolith being the owner of record.
 */
internal class BinaryMask(val width: Int, val height: Int, val data: ByteArray) {
    fun rowContentCount(y: Int): Int {
        var c = 0
        val base = y * width
        for (x in 0 until width) if (data[base + x] == 1.toByte()) c++
        return c
    }

    fun colContentCount(x: Int, yStart: Int, yEnd: Int): Int {
        var c = 0
        for (y in yStart..yEnd) if (data[y * width + x] == 1.toByte()) c++
        return c
    }
}

internal class CroppedMask(
    val width: Int,
    val height: Int,
    val data: ByteArray,
    val offsetX: Int,
    val offsetY: Int,
) {
    fun rowContentCount(y: Int, xStart: Int = 0, xEnd: Int = width - 1): Int {
        var c = 0
        val base = y * width
        for (x in xStart..xEnd) if (data[base + x] == 1.toByte()) c++
        return c
    }

    fun colContentCount(x: Int, yStart: Int, yEnd: Int): Int {
        var c = 0
        for (y in yStart..yEnd) if (data[y * width + x] == 1.toByte()) c++
        return c
    }
}

internal data class Bbox(val minX: Int, val minY: Int, val maxX: Int, val maxY: Int) {
    fun area(): Long = (maxX - minX + 1).toLong() * (maxY - minY + 1).toLong()
}
