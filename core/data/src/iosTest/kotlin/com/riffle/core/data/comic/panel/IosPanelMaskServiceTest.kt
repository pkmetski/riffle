package com.riffle.core.data.comic.panel

import com.riffle.core.domain.IosDispatcherProvider
import com.riffle.core.domain.comic.panel.PanelBinaryMask
import com.riffle.core.domain.comic.panel.PanelDetectionConfig
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.set
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.test.runTest
import platform.CoreGraphics.CGBitmapContextCreate
import platform.CoreGraphics.CGBitmapContextCreateImage
import platform.CoreGraphics.CGBitmapContextGetData
import platform.CoreGraphics.CGColorSpaceCreateDeviceRGB
import platform.CoreGraphics.CGColorSpaceRelease
import platform.CoreGraphics.CGContextRelease
import platform.CoreGraphics.CGImageAlphaInfo
import platform.CoreGraphics.CGImageRelease
import platform.UIKit.UIImage
import platform.UIKit.UIImagePNGRepresentation
import platform.posix.memcpy
import platform.posix.uint8_tVar
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Exercises the real iOS panel-mask path: [IosPageImageDecoder]'s CoreGraphics PNG decode and
 * [IosPanelMaskServiceImpl]'s decode → binarize pipeline. Both only run on device/simulator. The
 * [encodeMaskToPng] fixture builder synthesises copyright-safe PNG pages for the decoder to consume.
 */
class IosPanelMaskServiceTest {

    /** 4x2 mask: row 0 gutter (white), row 1 content (black). */
    private fun twoRowMask() = PanelBinaryMask(
        width = 4,
        height = 2,
        data = ByteArray(8) { idx -> if (idx / 4 == 1) 1 else 0 },
    )

    @Test
    fun `encoded PNG decodes back to the mask dimensions`() {
        val mask = twoRowMask()
        val png = encodeMaskToPng(mask)!!

        val decoded = IosPageImageDecoder().decode(png)

        assertNotNull(decoded)
        assertEquals(mask.width, decoded.originalWidth)
        assertEquals(mask.height, decoded.originalHeight)
    }

    @Test
    fun `encoded PNG preserves content as black and gutter as white`() {
        val mask = twoRowMask()
        val png = encodeMaskToPng(mask)!!

        val grid = IosPageImageDecoder().decode(png)!!.grid

        // Row 0 was gutter -> white (luma 255); row 1 was content -> black (luma 0).
        for (x in 0 until mask.width) {
            assertEquals(255, grid.get(x, 0), "gutter pixel ($x,0) should be white")
            assertEquals(0, grid.get(x, 1), "content pixel ($x,1) should be black")
        }
    }

    @Test
    fun `generateMask runs the full decode binarize encode pipeline`() = runTest {
        // A synthetic "page": a dark content block on a light background, encoded as a real PNG so
        // the service has to decode it exactly as it would a CBZ page entry.
        val pageWidth = 40
        val pageHeight = 40
        val page = PanelBinaryMask(
            width = pageWidth,
            height = pageHeight,
            data = ByteArray(pageWidth * pageHeight) { idx ->
                val y = idx / pageWidth
                val x = idx % pageWidth
                if (y in 8..31 && x in 8..31) 1 else 0
            },
        )
        val pagePng = encodeMaskToPng(page)!!

        val service = IosPanelMaskServiceImpl(PanelDetectionConfig(), IosPageImageDecoder(), IosDispatcherProvider)
        val mask = service.generateMask(pageIndex = 0, rawImageBytes = pagePng)

        assertNotNull(mask, "expected a mask for a page with both content and gutter")
        assertEquals(pageWidth, mask.width)
        assertEquals(pageHeight, mask.height)
        assertTrue(mask.data.any { it == 1.toByte() }, "expected the dark block to binarize as content")
        assertTrue(mask.data.any { it == 0.toByte() }, "expected the light margin to binarize as gutter")
    }

    @Test
    fun `generateMask returns null for undecodable bytes`() = runTest {
        val service = IosPanelMaskServiceImpl(PanelDetectionConfig(), IosPageImageDecoder(), IosDispatcherProvider)
        assertNull(service.generateMask(pageIndex = 0, rawImageBytes = ByteArray(0)))
    }
}

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
private fun encodeMaskToPng(mask: PanelBinaryMask): ByteArray? {
    val width = mask.width
    val height = mask.height
    if (width <= 0 || height <= 0) return null

    val colorSpace = CGColorSpaceCreateDeviceRGB()
    val context = CGBitmapContextCreate(
        data = null,
        width = width.toULong(),
        height = height.toULong(),
        bitsPerComponent = 8u,
        bytesPerRow = (width * 4).toULong(),
        space = colorSpace,
        bitmapInfo = CGImageAlphaInfo.kCGImageAlphaNoneSkipLast.value,
    )
    CGColorSpaceRelease(colorSpace)
    if (context == null) return null

    return try {
        val raw = CGBitmapContextGetData(context)?.reinterpret<uint8_tVar>() ?: return null
        for (i in 0 until width * height) {
            val content = mask.data[i] == 1.toByte()
            val channel: UByte = if (content) 0u else 255u
            val base = i * 4
            raw[base] = channel
            raw[base + 1] = channel
            raw[base + 2] = channel
            raw[base + 3] = 0u
        }
        val cgImage = CGBitmapContextCreateImage(context) ?: return null
        try {
            val pngData = UIImagePNGRepresentation(UIImage.imageWithCGImage(cgImage)) ?: return null
            ByteArray(pngData.length.toInt()).also { out ->
                if (out.isNotEmpty()) {
                    out.usePinned { pinned -> memcpy(pinned.addressOf(0), pngData.bytes, pngData.length) }
                }
            }
        } finally {
            CGImageRelease(cgImage)
        }
    } finally {
        CGContextRelease(context)
    }
}
