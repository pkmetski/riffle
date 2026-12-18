package com.riffle.core.domain.comic.panel

internal class BalloonDetector(private val config: PanelDetectionConfig = PanelDetectionConfig()) {

    fun detect(grid: PixelGrid): List<PanelDetector.Bbox> {
        val w = grid.width
        val h = grid.height
        if (w == 0 || h == 0) return emptyList()
        val bright = BooleanArray(w * h) { grid.get(it % w, it / w) > config.balloonBrightThreshold }
        val enclosed = enclosedBright(bright, w, h)
        val pageArea = w.toLong() * h
        val minArea = config.balloonMinAreaFraction * pageArea
        val maxArea = config.balloonMaxAreaFraction * pageArea
        val visited = BooleanArray(w * h)
        val stack = IntArray(w * h)
        val members = IntArray(w * h)
        val result = ArrayList<PanelDetector.Bbox>()
        for (start in 0 until w * h) {
            if (!enclosed[start] || visited[start]) continue
            val component = collectComponent(start, enclosed, visited, stack, members, w, h)
            if (component.size > maxArea) continue
            val bbox = component.bbox
            if (bbox.area() < minArea) continue
            if (isBalloon(component, bright, w, minArea)) result.add(bbox)
        }
        return result
    }

    private class Component(val pixels: IntArray, val size: Int, val bbox: PanelDetector.Bbox)

    private fun enclosedBright(bright: BooleanArray, w: Int, h: Int): BooleanArray {
        val reachable = BooleanArray(w * h)
        val stack = IntArray(w * h)
        var sp = 0
        fun seed(i: Int) {
            if (bright[i] && !reachable[i]) {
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
        return BooleanArray(w * h) { bright[it] && !reachable[it] }
    }

    private fun collectComponent(
        start: Int,
        enclosed: BooleanArray,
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
            if (enclosed[j] && !visited[j]) {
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
        bright: BooleanArray,
        w: Int,
        minArea: Double,
    ): Boolean {
        val box = component.bbox
        val bw = box.maxX - box.minX + 1
        val bh = box.maxY - box.minY + 1
        val inComponent = BooleanArray(bw * bh)
        for (k in 0 until component.size) inComponent[(component.pixels[k] / w - box.minY) * bw + (component.pixels[k] % w - box.minX)] = true
        val outside = floodOutside(inComponent, bw, bh)
        var holes = 0L
        var filled = 0L
        for (ly in 0 until bh) for (lx in 0 until bw) {
            val l = ly * bw + lx
            if (inComponent[l]) {
                filled++
            } else if (!outside[l]) {
                filled++
                if (!bright[(ly + box.minY) * w + lx + box.minX]) holes++
            }
        }
        if (filled < minArea) return false
        if (filled.toDouble() / box.area() < config.balloonMinFillRatio) return false
        val density = holes.toDouble() / filled
        return density >= config.balloonTextMinDensity && density <= config.balloonTextMaxDensity
    }

    private fun floodOutside(inComponent: BooleanArray, bw: Int, bh: Int): BooleanArray {
        val outside = BooleanArray(bw * bh)
        val stack = IntArray(bw * bh)
        var sp = 0
        fun seed(i: Int) {
            if (!inComponent[i] && !outside[i]) {
                outside[i] = true
                stack[sp++] = i
            }
        }
        for (x in 0 until bw) {
            seed(x)
            seed((bh - 1) * bw + x)
        }
        for (y in 0 until bh) {
            seed(y * bw)
            seed(y * bw + bw - 1)
        }
        while (sp > 0) {
            val i = stack[--sp]
            val x = i % bw
            val y = i / bw
            if (x > 0) seed(i - 1)
            if (x < bw - 1) seed(i + 1)
            if (y > 0) seed(i - bw)
            if (y < bh - 1) seed(i + bw)
        }
        return outside
    }
}
