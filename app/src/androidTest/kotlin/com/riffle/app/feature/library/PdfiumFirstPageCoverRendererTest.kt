package com.riffle.app.feature.library

import android.graphics.BitmapFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.riffle.core.domain.DefaultDispatcherProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.max

@RunWith(AndroidJUnit4::class)
class PdfiumFirstPageCoverRendererTest {

    private val appContext = InstrumentationRegistry.getInstrumentation().targetContext
    private val testContext = InstrumentationRegistry.getInstrumentation().context

    @Test
    fun rendersFirstPageToCappedJpeg() = runBlocking {
        val pdf = File(appContext.cacheDir, "cover-fixture.pdf").apply {
            writeBytes(testContext.assets.open("test.pdf").use { it.readBytes() })
        }
        val out = File(appContext.cacheDir, "cover-out.jpg").apply { delete() }

        val ok = PdfiumFirstPageCoverRenderer(appContext, DefaultDispatcherProvider).renderFirstPageCover(pdf.absolutePath, out.absolutePath)

        assertTrue("renderer should report success", ok)
        assertTrue("cover file should be non-empty", out.length() > 0)
        val bitmap = BitmapFactory.decodeFile(out.absolutePath)
        assertTrue("cover should decode", bitmap != null)
        assertTrue("longer edge must be capped at 1080", max(bitmap.width, bitmap.height) <= 1080)
    }

    @Test
    fun returnsFalseForNonPdf() = runBlocking {
        val notPdf = File(appContext.cacheDir, "not-a.pdf").apply { writeText("this is not a pdf") }
        val out = File(appContext.cacheDir, "not-a-out.jpg").apply { delete() }

        val ok = PdfiumFirstPageCoverRenderer(appContext, DefaultDispatcherProvider).renderFirstPageCover(notPdf.absolutePath, out.absolutePath)

        assertFalse("non-PDF input should not produce a cover", ok)
    }
}
