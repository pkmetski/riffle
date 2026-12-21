package com.riffle.app.feature.reader

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class CachedChapterEntry(
    val xhtmlBytes: ByteArray,
    val heightPx: Int,
    val blockOffsetsPx: List<Int> = emptyList(),
    val blockPaths: List<String> = emptyList(),
    val measuredWidthPx: Int = 0,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CachedChapterEntry) return false
        return heightPx == other.heightPx &&
            measuredWidthPx == other.measuredWidthPx &&
            blockOffsetsPx == other.blockOffsetsPx &&
            blockPaths == other.blockPaths &&
            xhtmlBytes.contentEquals(other.xhtmlBytes)
    }

    override fun hashCode(): Int {
        var h = 31 * heightPx + xhtmlBytes.contentHashCode()
        h = 31 * h + measuredWidthPx
        h = 31 * h + blockOffsetsPx.hashCode()
        h = 31 * h + blockPaths.hashCode()
        return h
    }
}

class ReaderChapterCache(private val cacheDir: File) {

    private val dir get() = File(cacheDir, "reader_chapter")
    private val metaFile get() = File(dir, "meta.json")
    private val metaTmpFile get() = File(dir, "meta.tmp")
    private val bodyFile get() = File(dir, "body.bin")

    suspend fun save(
        itemId: String,
        chapterHref: String,
        prefsFingerprint: String,
        xhtmlBytes: ByteArray,
        heightPx: Int,
        blockOffsetsPx: List<Int> = emptyList(),
        blockPaths: List<String> = emptyList(),
        measuredWidthPx: Int = 0,
    ) = withContext(Dispatchers.IO) {
        runCatching {
            dir.mkdirs()
            bodyFile.writeBytes(xhtmlBytes)
            val meta = JSONObject().apply {
                put("itemId", itemId)
                put("chapterHref", chapterHref)
                put("prefsFingerprint", prefsFingerprint)
                put("heightPx", heightPx)
                put("xhtmlSize", xhtmlBytes.size)
                put("measuredWidthPx", measuredWidthPx)
                put("blockOffsetsPx", JSONArray(blockOffsetsPx))
                put("blockPaths", JSONArray(blockPaths))
            }
            metaTmpFile.writeText(meta.toString())
            check(metaTmpFile.renameTo(metaFile)) { "atomic rename failed" }
        }
        Unit
    }

    fun load(itemId: String, chapterHref: String, prefsFingerprint: String): CachedChapterEntry? {
        return runCatching {
            if (!metaFile.exists()) return null
            val meta = JSONObject(metaFile.readText())
            if (meta.getString("itemId") != itemId) return null
            if (meta.getString("chapterHref") != chapterHref) return null
            if (meta.getString("prefsFingerprint") != prefsFingerprint) return null
            val xhtmlSize = meta.getInt("xhtmlSize")
            val heightPx = meta.getInt("heightPx")
            val bytes = bodyFile.readBytes()
            if (bytes.size != xhtmlSize) return null
            CachedChapterEntry(
                xhtmlBytes = bytes,
                heightPx = heightPx,
                blockOffsetsPx = meta.optJSONArray("blockOffsetsPx")?.toIntList() ?: emptyList(),
                blockPaths = meta.optJSONArray("blockPaths")?.toStringList() ?: emptyList(),
                measuredWidthPx = meta.optInt("measuredWidthPx", 0),
            )
        }.getOrNull()
    }

    private fun JSONArray.toIntList(): List<Int> = (0 until length()).map { getInt(it) }
    private fun JSONArray.toStringList(): List<String> = (0 until length()).map { getString(it) }
}
