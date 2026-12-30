package com.riffle.core.domain

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import platform.Foundation.NSData
import platform.Foundation.dataWithContentsOfFile

/**
 * iOS [EbookCfiTranslator] backed by a cached EPUB file on disk (ADR 0013). Opens the ZIP
 * per-operation via [IosZipArchive]; parsed spine and chapter HTML are cached in memory so
 * repeated calls against the same instance need no further I/O — mirrors the JVM
 * EbookCfiTranslatorImpl's caching shape. Safe to call concurrently.
 */
class IosEbookCfiTranslator(private val epubFilePath: String) : EbookCfiTranslator {

    private val archive: IosZipArchive? by lazy { readArchive() }
    private val cacheLock = Mutex()
    private var spineHrefs: List<String>? = null
    private val htmlCache = mutableMapOf<Int, String>()

    override suspend fun cfiToLocatorJson(epubcfi: String): String? {
        if (!epubcfi.startsWith("epubcfi(")) return null
        val spineIndex = epubCfiToSpineIndex(epubcfi) ?: return null
        val hrefs = ensureSpine() ?: return null
        val href = hrefs.getOrNull(spineIndex)?.takeIf { it.isNotEmpty() } ?: return null
        val html = readChapterHtml(hrefs, spineIndex) ?: return null
        val docPath = ksoupExtractCfiDocPath(epubcfi) ?: return null
        val progression = CfiChapterDocument(html).progressionAtOrNearest(docPath) ?: return null
        val escapedHref = href.jsonEscaped()
        return """{"href":"$escapedHref","type":"application/xhtml+xml","locations":{"progression":$progression}}"""
    }

    override suspend fun locatorJsonToCfi(locatorJson: String): String? {
        if (locatorJson.startsWith("epubcfi(")) return locatorJson
        val href = extractJsonStringField(locatorJson, "href") ?: return null
        val progression = extractJsonProgression(locatorJson) ?: return null
        val hrefs = ensureSpine() ?: return null
        val spineIndex = hrefs.indexOfFirst { normalizeEpubHref(it) == normalizeEpubHref(href) }
        if (spineIndex < 0) return null
        val html = readChapterHtml(hrefs, spineIndex) ?: return null
        val docPath = CfiChapterDocument(html).docPathAtProgression(progression) ?: return null
        return "epubcfi(/6/${(spineIndex + 1) * 2}!$docPath)"
    }

    private suspend fun ensureSpine(): List<String>? = cacheLock.withLock {
        spineHrefs ?: archive?.let { a ->
            readOpfSpineHrefs { path -> a.readEntryAsText(path) }?.also { spineHrefs = it }
        }
    }

    private suspend fun readChapterHtml(hrefs: List<String>, spineIndex: Int): String? = cacheLock.withLock {
        htmlCache[spineIndex] ?: archive?.readEntryAsText(normalizeEpubHref(hrefs[spineIndex]))
            ?.also { htmlCache[spineIndex] = it }
    }

    @OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
    private fun readArchive(): IosZipArchive? {
        val data = NSData.dataWithContentsOfFile(epubFilePath) ?: return null
        val bytes = ByteArray(data.length.toInt())
        if (bytes.isNotEmpty()) {
            bytes.usePinnedWrite(data)
        }
        return IosZipArchive(bytes)
    }
}

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
private fun ByteArray.usePinnedWrite(data: NSData) {
    this.usePinned { pinned ->
        platform.posix.memcpy(pinned.addressOf(0), data.bytes, data.length)
    }
}

private fun String.jsonEscaped(): String =
    replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r")

/** Minimal `{"href":"..."}` string-field reader — the locator JSON is always our own serialisation. */
private fun extractJsonStringField(json: String, field: String): String? {
    val regex = Regex(""""$field"\s*:\s*"((?:[^"\\]|\\.)*)"""")
    val match = regex.find(json) ?: return null
    return match.groupValues[1].replace("\\\"", "\"").replace("\\\\", "\\")
}

private fun extractJsonProgression(json: String): Double? {
    val regex = Regex(""""progression"\s*:\s*([0-9.eE+-]+)""")
    return regex.find(json)?.groupValues?.get(1)?.toDoubleOrNull()
}
