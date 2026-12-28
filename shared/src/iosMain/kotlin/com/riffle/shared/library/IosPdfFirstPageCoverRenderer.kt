package com.riffle.shared.library

import com.riffle.core.data.pdfcover.PdfFirstPageCoverRenderer
import com.riffle.core.data.pdfcover.coverTargetSize
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import platform.CoreGraphics.CGSizeMake
import platform.Foundation.NSURL
import platform.Foundation.writeToFile
import platform.PDFKit.PDFDocument
import platform.PDFKit.kPDFDisplayBoxMediaBox
import platform.UIKit.UIImageJPEGRepresentation

@OptIn(ExperimentalForeignApi::class)
internal class IosPdfFirstPageCoverRenderer : PdfFirstPageCoverRenderer {

    override suspend fun renderFirstPageCover(pdfPath: String, outputPath: String): Boolean =
        runCatching {
            val document = PDFDocument(NSURL.fileURLWithPath(pdfPath))
            if (document.pageCount.toInt() <= 0) return@runCatching false
            val page = document.pageAtIndex(0u) ?: return@runCatching false

            val bounds = page.boundsForBox(kPDFDisplayBoxMediaBox)
            val widthPt = bounds.useContents { size.width }
            val heightPt = bounds.useContents { size.height }
            if (widthPt <= 0.0 || heightPt <= 0.0) return@runCatching false

            val target = coverTargetSize(widthPt.toInt(), heightPt.toInt())
            val image = page.thumbnailOfSize(
                CGSizeMake(target.width.toDouble(), target.height.toDouble()),
                forBox = kPDFDisplayBoxMediaBox,
            )
            val data = UIImageJPEGRepresentation(image, 0.85) ?: return@runCatching false
            data.writeToFile(outputPath, atomically = true)
        }.getOrElse { false }
}
