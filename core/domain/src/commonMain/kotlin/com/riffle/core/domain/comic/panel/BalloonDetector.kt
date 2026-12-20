package com.riffle.core.domain.comic.panel

import kotlin.math.sqrt

/**
 * Hue-agnostic speech-balloon detector. A balloon is a region of uniform fill (any colour)
 * sealed by a dark ink outline and holding glyph-row lettering. Detection is keyed on the
 * outline, not on fill brightness, so it finds white and coloured balloons alike, and a
 * balloon that overflows into a white gutter stays sealed by its own outline.
 *
 * Pipeline: ink mask (luma < darkThreshold) → dilate to bridge outline gaps → flood the
 * non-ink space from the border → the sealed (non-ink, non-border-reachable) regions are
 * balloon-interior candidates → keep those with a flat fill and enough glyph-sized ink blobs.
 */
internal class BalloonDetector(private val config: PanelDetectionConfig = PanelDetectionConfig()) {

    fun detect(grid: PixelGrid): List<PanelDetector.Bbox> {
        val w = grid.width
        val h = grid.height
        if (w == 0 || h == 0) return emptyList()
        val n = w * h
        val ink = BooleanArray(n) { grid.get(it % w, it / w) < config.balloonDarkThreshold }
        val wall = dilate(ink, w, h, config.balloonDarkDilation)
        val sealed = sealedRegions(wall, w, h)

        val pageArea = w.toLong() * h
        val minArea = config.balloonMinAreaFraction * pageArea
        val maxArea = config.balloonMaxAreaFraction * pageArea
        val visited = BooleanArray(n)
        val stack = IntArray(n)
        val members = IntArray(n)
        val result = ArrayList<PanelDetector.Bbox>()
        for (start in 0 until n) {
            if (!sealed[start] || visited[start]) continue
            val component = collectComponent(start, sealed, visited, stack, members, w, h)
            if (component.size > maxArea) continue
            if (component.bbox.area() < minArea) continue
            if (isBalloon(component, grid, ink, w)) result.add(component.bbox)
        }
        return result
    }

    private class Component(val pixels: IntArray, val size: Int, val bbox: PanelDetector.Bbox)

    private fun dilate(mask: BooleanArray, w: Int, h: Int, iterations: Int): BooleanArray {
        if (iterations <= 0) return mask
        var cur = mask
        repeat(iterations) {
            val next = BooleanArray(w * h)
            for (y in 0 until h) {
                for (x in 0 until w) {
                    val i = y * w + x
                    if (cur[i]) {
                        next[i] = true
                        continue
                    }
                    var on = false
                    var dy = -1
                    while (dy <= 1 && !on) {
                        val ny = y + dy
                        if (ny in 0 until h) {
                            var dx = -1
                            while (dx <= 1) {
                                val nx = x + dx
                                if (nx in 0 until w && cur[ny * w + nx]) {
                                    on = true
                                    break
                                }
                                dx++
                            }
                        }
                        dy++
                    }
                    next[i] = on
                }
            }
            cur = next
        }
        return cur
    }

    private fun sealedRegions(wall: BooleanArray, w: Int, h: Int): BooleanArray {
        val reachable = BooleanArray(w * h)
        val stack = IntArray(w * h)
        var sp = 0
        fun seed(i: Int) {
            if (!wall[i] && !reachable[i]) {
                reachable[i] = true
                stack[sp++] = i
            }
        }
        for (x in 0 until w) {
            seed(x)
            seed((h - 1) * w + x)
        }
        for (y in 0 until h) {
            seed(y * w)
            seed(y * w + w - 1)
        }
        while (sp > 0) {
            val i = stack[--sp]
            val x = i % w
            val y = i / w
            if (x > 0) seed(i - 1)
            if (x < w - 1) seed(i + 1)
            if (y > 0) seed(i - w)
            if (y < h - 1) seed(i + w)
        }
        return BooleanArray(w * h) { !wall[it] && !reachable[it] }
    }

    private fun collectComponent(
        start: Int,
        sealed: BooleanArray,
        visited: BooleanArray,
        stack: IntArray,
        members: IntArray,
        w: Int,
        h: Int,
    ): Component {
        var count = 0
        var sp = 0
        visited[start] = true
        stack[sp++] = start
        var minX = w
        var minY = h
        var maxX = 0
        var maxY = 0
        fun push(j: Int) {
            if (sealed[j] && !visited[j]) {
                visited[j] = true
                stack[sp++] = j
            }
        }
        while (sp > 0) {
            val i = stack[--sp]
            members[count++] = i
            val x = i % w
            val y = i / w
            if (x < minX) minX = x
            if (x > maxX) maxX = x
            if (y < minY) minY = y
            if (y > maxY) maxY = y
            if (x > 0) push(i - 1)
            if (x < w - 1) push(i + 1)
            if (y > 0) push(i - w)
            if (y < h - 1) push(i + w)
        }
        return Component(members, count, PanelDetector.Bbox(minX, minY, maxX, maxY))
    }

    private fun isBalloon(component: Component, grid: PixelGrid, ink: BooleanArray, w: Int): Boolean {
        var sum = 0.0
        var sumSq = 0.0
        for (k in 0 until component.size) {
            val v = grid.get(component.pixels[k] % w, component.pixels[k] / w).toDouble()
            sum += v
            sumSq += v * v
        }
        val count = component.size
        val mean = sum / count
        val variance = (sumSq / count - mean * mean).coerceAtLeast(0.0)
        if (sqrt(variance) > config.balloonFillUniformityMaxStd) return false
        return glyphCount(component.bbox, ink, w) >= config.balloonMinGlyphs
    }

    private fun glyphCount(box: PanelDetector.Bbox, ink: BooleanArray, w: Int): Int {
        val bw = box.maxX - box.minX + 1
        val bh = box.maxY - box.minY + 1
        val visited = BooleanArray(bw * bh)
        val stack = IntArray(bw * bh)
        var glyphs = 0
        fun isInk(local: Int): Boolean = ink[(local / bw + box.minY) * w + (local % bw + box.minX)]
        for (startLy in 0 until bh) {
            for (startLx in 0 until bw) {
                val localStart = startLy * bw + startLx
                if (visited[localStart] || !isInk(localStart)) continue
                var sp = 0
                var size = 0
                visited[localStart] = true
                stack[sp++] = localStart
                fun push(l: Int) {
                    if (!visited[l] && isInk(l)) {
                        visited[l] = true
                        stack[sp++] = l
                    }
                }
                while (sp > 0) {
                    val l = stack[--sp]
                    size++
                    val x = l % bw
                    val y = l / bw
                    if (x > 0) push(l - 1)
                    if (x < bw - 1) push(l + 1)
                    if (y > 0) push(l - bw)
                    if (y < bh - 1) push(l + bw)
                }
                if (size in config.balloonGlyphMinArea..config.balloonGlyphMaxArea) glyphs++
            }
        }
        return glyphs
    }
}
