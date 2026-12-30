package com.riffle.core.domain.comic.panel

/**
 * Shared, strategy-agnostic preprocessing for panel detection: binarize the page into a content
 * mask, trim its outer margin, and flood-fill the border-connected gutter. Every strategy consumes
 * these artifacts rather than recomputing them, so the inputs stay identical across strategies.
 */
internal class PanelPreprocessing(private val config: PanelDetectionConfig) {

    /** Binarize the page into a content-vs-background [BinaryMask], or null if it fails. */
    fun binarize(grid: PixelGrid): BinaryMask? {
        val panelMask = PanelMaskBinarizer(config).binarize(grid) ?: return null
        return BinaryMask(panelMask.width, panelMask.height, panelMask.data)
    }

    /** Wrap an already-binarized [PanelBinaryMask] (bypasses binarization). */
    fun fromMask(mask: PanelBinaryMask): BinaryMask = BinaryMask(mask.width, mask.height, mask.data)

    /** Trim the outer margin to the content bounding box, or null if the page is empty. */
    fun trimMargin(mask: BinaryMask): CroppedMask? {
        val w = mask.width
        val h = mask.height
        val threshold = config.marginContentThreshold

        var top = 0
        while (top < h && mask.rowContentCount(top) < threshold) top++
        if (top >= h) return null

        var bottom = h - 1
        while (bottom > top && mask.rowContentCount(bottom) < threshold) bottom--

        var left = 0
        while (left < w && mask.colContentCount(left, top, bottom) < threshold) left++
        if (left >= w) return null

        var right = w - 1
        while (right > left && mask.colContentCount(right, top, bottom) < threshold) right--

        val cw = right - left + 1
        val ch = bottom - top + 1
        val out = ByteArray(cw * ch)
        for (y in 0 until ch) {
            mask.data.copyInto(out, destinationOffset = y * cw, startIndex = (top + y) * w + left, endIndex = (top + y) * w + left + cw)
        }
        return CroppedMask(cw, ch, out, offsetX = left, offsetY = top)
    }

    /**
     * Flood-fill the gutter (background reachable from the page border). A pixel is a gutter pixel
     * when it is background (`0`) and connected to the border through other background pixels — this
     * excludes internal panel white-space that merely looks like a gutter.
     */
    fun floodFillGutter(cropped: CroppedMask): BooleanArray {
        val w = cropped.width
        val h = cropped.height
        val gutter = BooleanArray(w * h)
        val queue = ArrayDeque<Int>()

        fun seed(x: Int, y: Int) {
            val idx = y * w + x
            if (!gutter[idx] && cropped.data[idx] == 0.toByte()) {
                gutter[idx] = true
                queue.addLast(idx)
            }
        }
        for (x in 0 until w) { seed(x, 0); seed(x, h - 1) }
        for (y in 0 until h) { seed(0, y); seed(w - 1, y) }

        while (queue.isNotEmpty()) {
            val idx = queue.removeFirst()
            val x = idx % w
            val y = idx / w
            if (x > 0) seed(x - 1, y)
            if (x < w - 1) seed(x + 1, y)
            if (y > 0) seed(x, y - 1)
            if (y < h - 1) seed(x, y + 1)
        }
        return gutter
    }
}
