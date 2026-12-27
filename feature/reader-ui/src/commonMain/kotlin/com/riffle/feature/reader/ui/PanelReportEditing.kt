package com.riffle.feature.reader.ui

import com.riffle.core.domain.comic.panel.PanelRegion

internal enum class PanelHandle { TopLeft, TopRight, BottomLeft, BottomRight }

internal sealed interface PanelHitTarget {
    data class Handle(val index: Int, val handle: PanelHandle) : PanelHitTarget
    data class Body(val index: Int) : PanelHitTarget
    data object None : PanelHitTarget
}

private fun PanelRegion.corner(handle: PanelHandle): Pair<Int, Int> = when (handle) {
    PanelHandle.TopLeft -> x to y
    PanelHandle.TopRight -> right to y
    PanelHandle.BottomLeft -> x to bottom
    PanelHandle.BottomRight -> right to bottom
}

internal fun hitTestDrawnPanels(
    panels: List<PanelRegion>,
    selectedIndex: Int?,
    imageX: Float,
    imageY: Float,
    handleRadiusImagePx: Float,
): PanelHitTarget {
    val selected = selectedIndex?.let { panels.getOrNull(it) }
    if (selected != null) {
        val r2 = handleRadiusImagePx * handleRadiusImagePx
        var best: PanelHandle? = null
        var bestDist = Float.MAX_VALUE
        for (handle in PanelHandle.entries) {
            val (cx, cy) = selected.corner(handle)
            val dx = imageX - cx
            val dy = imageY - cy
            val dist = dx * dx + dy * dy
            if (dist <= r2 && dist < bestDist) {
                bestDist = dist
                best = handle
            }
        }
        if (best != null) return PanelHitTarget.Handle(selectedIndex, best)
    }
    for (i in panels.indices.reversed()) {
        val p = panels[i]
        if (imageX >= p.x && imageX <= p.right && imageY >= p.y && imageY <= p.bottom) {
            return PanelHitTarget.Body(i)
        }
    }
    return PanelHitTarget.None
}

internal fun resizePanel(
    region: PanelRegion,
    handle: PanelHandle,
    newCornerImageX: Int,
    newCornerImageY: Int,
    imageWidth: Int,
    imageHeight: Int,
    minSizeImagePx: Int,
): PanelRegion {
    val maxX = (imageWidth - 1).coerceAtLeast(0)
    val maxY = (imageHeight - 1).coerceAtLeast(0)
    val min = minSizeImagePx.coerceAtLeast(1)

    val (fixedX, fixedY) = when (handle) {
        PanelHandle.TopLeft -> region.right to region.bottom
        PanelHandle.TopRight -> region.x to region.bottom
        PanelHandle.BottomLeft -> region.right to region.y
        PanelHandle.BottomRight -> region.x to region.y
    }
    val movesLeftEdge = handle == PanelHandle.TopLeft || handle == PanelHandle.BottomLeft
    val movesTopEdge = handle == PanelHandle.TopLeft || handle == PanelHandle.TopRight

    val movingX = if (movesLeftEdge) {
        newCornerImageX.coerceIn(0, (fixedX - min).coerceAtLeast(0))
    } else {
        newCornerImageX.coerceIn((fixedX + min).coerceAtMost(maxX), maxX)
    }
    val movingY = if (movesTopEdge) {
        newCornerImageY.coerceIn(0, (fixedY - min).coerceAtLeast(0))
    } else {
        newCornerImageY.coerceIn((fixedY + min).coerceAtMost(maxY), maxY)
    }

    val left = minOf(fixedX, movingX)
    val top = minOf(fixedY, movingY)
    val right = maxOf(fixedX, movingX)
    val bottom = maxOf(fixedY, movingY)
    if (right <= left || bottom <= top) return region
    return PanelRegion(x = left, y = top, width = right - left, height = bottom - top, crop = region.crop)
}

internal fun movePanel(
    region: PanelRegion,
    dxImage: Int,
    dyImage: Int,
    imageWidth: Int,
    imageHeight: Int,
): PanelRegion {
    val maxX = ((imageWidth - 1) - region.width).coerceAtLeast(0)
    val maxY = ((imageHeight - 1) - region.height).coerceAtLeast(0)
    val newX = (region.x + dxImage).coerceIn(0, maxX)
    val newY = (region.y + dyImage).coerceIn(0, maxY)
    return region.copy(x = newX, y = newY)
}
