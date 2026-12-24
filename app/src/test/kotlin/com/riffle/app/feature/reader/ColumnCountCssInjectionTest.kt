package com.riffle.app.feature.reader

import com.riffle.feature.reader.TYPOGRAPHY_OVERRIDE_STYLE_ID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.readium.r2.shared.util.AbsoluteUrl
import org.readium.r2.shared.util.Try
import org.readium.r2.shared.util.data.ReadError
import org.readium.r2.shared.util.resource.Resource

/**
 * Pins the Android Readium glue that bakes the pre-paint column-count `<style>` into each served
 * (X)HTML resource. The cross-platform injection + path-targeting logic is covered by
 * `TypographyOverrideCssTest` (commonTest, runs on iOS too); this exercises the Kotlin/Readium
 * [ReaderTypographyCssResource.transform] decode→inject→encode seam. The `openPublication` wiring that
 * applies [injectingReaderTypographyCss] is validated on-device (Readium/WebView code).
 */
class ColumnCountCssInjectionTest {

    // `transform` operates only on the supplied bytes, never on the wrapped resource — a stub whose
    // read/length/properties throw proves that and keeps the test free of a live Readium Container.
    private val stubResource = object : Resource {
        override val sourceUrl: AbsoluteUrl? get() = null
        override suspend fun properties() = throw UnsupportedOperationException()
        override suspend fun length() = throw UnsupportedOperationException()
        override suspend fun read(range: LongRange?) = throw UnsupportedOperationException()
        override fun close() {}
    }

    @Test
    fun injects_column_style_into_html_bytes() {
        val html = "<html><head><title>t</title></head><body><p>hi</p></body></html>"
        val out = runBlocking {
            ReaderTypographyCssResource(stubResource).transform(Try.success(html.encodeToByteArray()))
        }.getOrNull()!!.decodeToString()
        assertTrue("Served HTML must carry the pre-paint typography style", out.contains("id=\"$TYPOGRAPHY_OVERRIDE_STYLE_ID\""))
        assertTrue(out.indexOf("id=\"$TYPOGRAPHY_OVERRIDE_STYLE_ID\"") < out.indexOf("</head>"))
        // The served element must carry the full typography override (font-family here), not just the
        // column rule — otherwise paginated/vertical apply font/line/justify post-paint and the text
        // visibly reflows on open. The per-rule content is pinned in commonTest; this proves the
        // Android serve path emits the full element pre-paint.
        assertTrue(
            "Served HTML must carry the font-family override pre-paint",
            out.contains(":root[style*=\"--USER__fontFamily\"]"),
        )
    }

    @Test
    fun leaves_bytes_unchanged_when_no_head() {
        val fragment = "<div>no head here</div>".encodeToByteArray()
        val out = runBlocking {
            ReaderTypographyCssResource(stubResource).transform(Try.success(fragment))
        }.getOrNull()!!
        assertEquals("<div>no head here</div>", out.decodeToString())
        assertFalse(out.decodeToString().contains(TYPOGRAPHY_OVERRIDE_STYLE_ID))
    }

    @Test
    fun leaves_non_utf8_bytes_unchanged() {
        val head = "<html><head></head><body>".encodeToByteArray()
        val tail = "</body></html>".encodeToByteArray()
        val nonUtf8 = head + byteArrayOf(0xE9.toByte()) + tail
        val out = runBlocking {
            ReaderTypographyCssResource(stubResource).transform(Try.success(nonUtf8))
        }.getOrNull()!!
        assertTrue("Non-UTF-8 HTML must be returned byte-for-byte unchanged", out.contentEquals(nonUtf8))
    }

    @Test
    fun propagates_read_failure_without_transforming() {
        val failure: Try<ByteArray, ReadError> =
            Try.failure(ReadError.Decoding("boom"))
        val out = runBlocking { ReaderTypographyCssResource(stubResource).transform(failure) }
        assertTrue(out.isFailure)
    }
}
