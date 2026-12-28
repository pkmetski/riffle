package com.riffle.app.feature.library

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.os.ParcelFileDescriptor
import com.riffle.core.data.pdfcover.PdfFirstPageCoverRenderer
import com.riffle.core.data.pdfcover.coverTargetSize
import com.riffle.core.domain.DispatcherProvider
import com.shockwave.pdfium.PdfiumCore
import kotlinx.coroutines.withContext
import java.io.File

class PdfiumFirstPageCoverRenderer(
    private val context: Context,
    private val dispatchers: DispatcherProvider,
) : PdfFirstPageCoverRenderer {

    override suspend fun renderFirstPageCover(pdfPath: String, outputPath: String): Boolean =
        withContext(dispatchers.io) {
            val core = PdfiumCore(context)
            runCatching {
                ParcelFileDescriptor.open(File(pdfPath), ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    val doc = core.newDocument(pfd)
                    try {
                        if (core.getPageCount(doc) <= 0) return@use false
                        core.openPage(doc, 0)
                        val widthPt = core.getPageWidthPoint(doc, 0)
                        val heightPt = core.getPageHeightPoint(doc, 0)
                        if (widthPt <= 0 || heightPt <= 0) return@use false
                        val size = coverTargetSize(widthPt, heightPt)
                        val bitmap = Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888)
                        bitmap.eraseColor(Color.WHITE)
                        core.renderPageBitmap(doc, bitmap, 0, 0, 0, size.width, size.height)
                        val out = File(outputPath)
                        out.parentFile?.mkdirs()
                        val ok = out.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it) }
                        bitmap.recycle()
                        ok
                    } finally {
                        core.closeDocument(doc)
                    }
                }
            }.getOrElse { false }
        }
}
