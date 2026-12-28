package com.riffle.core.data.pdfcover

import com.riffle.core.data.NS_PDF_COVERS
import kotlin.test.Test
import kotlin.test.assertEquals

class PdfCoverPathsTest {
    @Test
    fun buildsSourceScopedJpgPath() {
        assertEquals("src1/item9.jpg", pdfCoverRelativePath("src1", "item9"))
    }

    @Test
    fun namespaceIsPdfCovers() {
        assertEquals("pdf-covers", NS_PDF_COVERS)
    }
}
