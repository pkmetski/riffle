package com.riffle.core.domain.comic.panel

import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Hue-agnostic speech-balloon detector: it keys on the dark outline, not fill brightness, so it
 * finds white and coloured balloons alike and keeps a balloon that overflows into a white gutter.
 */
internal class BalloonDetector(private val config: PanelDetectionConfig = PanelDetectionConfig()) {

    fun detect(grid: PixelGrid): List<PanelDetector.Bbox> {
        val w = grid.width
        val h = grid.height
        if (w == 0 || h == 0) return emptyList()
        val n = w * h
        val scale = (maxOf(w, h).toDouble() / config.balloonReferenceLongEdge).coerceAtLeast(1.0)
        val dilation = (config.balloonDarkDilation * scale).roundToInt().coerceAtLeast(config.balloonDarkDilation)
        val glyphMinArea = (config.balloonGlyphMinArea * scale * scale).roundToInt()
        val glyphMaxArea = (config.balloonGlyphMaxArea * scale * scale).roundToInt()
        val ink = BooleanArray(n) { grid.get(it % w, it / w) < config.balloonDarkThreshold }
        val outline = BooleanArray(n) { grid.get(it % w, it / w) < config.balloonOutlineThreshold }
        val wall = dilate(outline, w, h, dilation)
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
            if (isBalloon(component, grid, ink, w, glyphMinArea, glyphMaxArea)) result.add(component.bbox)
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

    private fun isBalloon(
        component: Component,
        grid: PixelGrid,
        ink: BooleanArray,
        w: Int,
        glyphMinArea: Int,
        glyphMaxArea: Int,
    ): Boolean {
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
        return glyphCount(component.bbox, ink, w, glyphMinArea, glyphMaxArea) >= config.balloonMinGlyphs
    }

    private fun glyphCount(box: PanelDetector.Bbox, ink: BooleanArray, w: Int, glyphMinArea: Int, glyphMaxArea: Int): Int {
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
                if (size in glyphMinArea..glyphMaxArea) glyphs++
            }
        }
        return glyphs
    }
}
