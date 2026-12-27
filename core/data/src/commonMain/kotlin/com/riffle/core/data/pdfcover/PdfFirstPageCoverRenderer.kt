package com.riffle.core.data.pdfcover

interface PdfFirstPageCoverRenderer {
    suspend fun renderFirstPageCover(pdfPath: String, outputPath: String): Boolean
}
