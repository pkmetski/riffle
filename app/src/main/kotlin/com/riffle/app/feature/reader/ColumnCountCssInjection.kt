package com.riffle.app.feature.reader

import com.riffle.feature.reader.injectColumnCountStyleElement
import com.riffle.feature.reader.isReflowableHtmlPath
import org.readium.r2.shared.util.Try
import org.readium.r2.shared.util.data.Container
import org.readium.r2.shared.util.data.ReadError
import org.readium.r2.shared.util.resource.Resource
import org.readium.r2.shared.util.resource.TransformingContainer
import org.readium.r2.shared.util.resource.TransformingResource

internal fun Container<Resource>.injectingColumnCountCss(): Container<Resource> =
    TransformingContainer(this) { url, resource ->
        if (isReflowableHtmlPath(url.path)) ColumnCountCssResource(resource) else resource
    }

// EPUB 3 mandates UTF-8/UTF-16 for content documents; UTF-8 is near-universal in practice, so we
// decode as UTF-8 and leave the bytes untouched when no `</head>` is present (malformed or non-UTF-8).
internal class ColumnCountCssResource(resource: Resource) : TransformingResource(resource) {
    override suspend fun transform(
        data: Try<ByteArray, ReadError>,
    ): Try<ByteArray, ReadError> = data.map { bytes ->
        val html = bytes.decodeToString()
        val injected = injectColumnCountStyleElement(html)
        if (injected == html) bytes else injected.encodeToByteArray()
    }
}
