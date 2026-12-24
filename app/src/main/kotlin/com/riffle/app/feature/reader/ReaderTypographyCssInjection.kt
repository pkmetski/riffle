package com.riffle.app.feature.reader

import com.riffle.feature.reader.injectTypographyOverrideStyleElement
import com.riffle.feature.reader.isReflowableHtmlPath
import org.readium.r2.shared.util.Try
import org.readium.r2.shared.util.data.Container
import org.readium.r2.shared.util.data.ReadError
import org.readium.r2.shared.util.resource.Resource
import org.readium.r2.shared.util.resource.TransformingContainer
import org.readium.r2.shared.util.resource.TransformingResource

internal fun Container<Resource>.injectingReaderTypographyCss(): Container<Resource> =
    TransformingContainer(this) { url, resource ->
        if (isReflowableHtmlPath(url.path)) ReaderTypographyCssResource(resource) else resource
    }

internal class ReaderTypographyCssResource(resource: Resource) : TransformingResource(resource) {
    override suspend fun transform(
        data: Try<ByteArray, ReadError>,
    ): Try<ByteArray, ReadError> = data.map { bytes ->
        val html = bytes.decodeToString()
        // Only touch bytes that round-trip losslessly through UTF-8; non-UTF-8 docs would be
        // corrupted by re-encoding the U+FFFD-substituted decode, so leave them untouched.
        if (!html.encodeToByteArray().contentEquals(bytes)) return@map bytes
        val injected = injectTypographyOverrideStyleElement(html)
        if (injected == html) bytes else injected.encodeToByteArray()
    }
}
