package com.riffle.app.feature.reader

import com.riffle.core.domain.epubCfiToSpineIndex
import com.riffle.core.domain.normalizeEpubHref
import com.riffle.core.domain.EbookCfiTranslator
import com.riffle.core.domain.CfiChapterDocument
import com.riffle.core.domain.extractCfiDocPath
import com.riffle.core.domain.progressionToCfiDocPath
import com.riffle.core.domain.readOpfSpineHrefs
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipFile

/**
 * Headless CFI↔Locator translator backed by a cached EPUB ZIP (ADR 0013). Opens the ZIP
 * per-operation and closes it immediately; parsed spine and chapter HTML are cached in memory so
 * subsequent calls within the same sweep item require no further I/O. Safe to call concurrently;
 * designed to be short-lived (one per sweep item, not a singleton).
 */
internal class EbookCfiTranslatorImpl(private val epubFile: File) : EbookCfiTranslator {

    private val cacheLock = Mutex()
    private var spineHrefs: List<String>? = null
    private val htmlCache = mutableMapOf<Int, String>()

    override suspend fun cfiToLocatorJson(epubcfi: String): String? {
        if (!epubcfi.startsWith("epubcfi(")) return null
        val spineIndex = epubCfiToSpineIndex(epubcfi) ?: return null
        val hrefs = ensureSpine() ?: return null
        val href = hrefs.getOrNull(spineIndex)?.takeIf { it.isNotEmpty() } ?: return null
        val html = readChapterHtml(hrefs, spineIndex) ?: return null
        val docPath = extractCfiDocPath(epubcfi) ?: return null
        val progression = CfiChapterDocument(html).progressionAtOrNearest(docPath) ?: return null
        return JSONObject()
            .put("href", href)
            .put("type", "application/xhtml+xml")
            .put("locations", JSONObject().put("progression", progression))
            .toString()
    }

    override suspend fun locatorJsonToCfi(locatorJson: String): String? {
        if (locatorJson.startsWith("epubcfi(")) return locatorJson
        val json = runCatching { JSONObject(locatorJson) }.getOrNull() ?: return null
        val href = json.optString("href").takeIf { it.isNotBlank() } ?: return null
        val progression = json.optJSONObject("locations")?.optDouble("progression")
            ?.takeIf { !it.isNaN() } ?: return null
        val hrefs = ensureSpine() ?: return null
        val spineIndex = hrefs.indexOfFirst {
            normalizeEpubHref(it) == normalizeEpubHref(href)
        }
        if (spineIndex < 0) return null
        val html = readChapterHtml(hrefs, spineIndex) ?: return null
        val docPath = progressionToCfiDocPath(progression, html) ?: return null
        return "epubcfi(/6/${(spineIndex + 1) * 2}!$docPath)"
    }

    private suspend fun ensureSpine(): List<String>? = cacheLock.withLock {
        spineHrefs ?: runCatching {
            ZipFile(epubFile).use { zip ->
                readOpfSpineHrefs { path ->
                    zip.getEntry(path)?.let { zip.getInputStream(it).bufferedReader().readText() }
                }
            }
        }.getOrNull()?.also { spineHrefs = it }
    }

    private suspend fun readChapterHtml(hrefs: List<String>, spineIndex: Int): String? = cacheLock.withLock {
        htmlCache[spineIndex] ?: runCatching {
            ZipFile(epubFile).use { z ->
                z.getEntry(normalizeEpubHref(hrefs[spineIndex]))
                    ?.let { z.getInputStream(it).bufferedReader().readText() }
            }
        }.getOrNull()?.also { htmlCache[spineIndex] = it }
    }
}
