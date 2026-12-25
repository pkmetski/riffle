package com.riffle.core.domain

/**
 * Converts between Readium's `readingOrder` positions and EPUB CFI spine steps (`/6/N`).
 *
 * A CFI spine step counts every OPF `<itemref>`, including `linear="no"` ones, but Readium leaves
 * those out of `readingOrder`. When such an item comes first (usually the cover), numbering CFIs by
 * reading-order position puts every one of them a chapter early. Without an OPF spine (O'Reilly
 * books are built from a spine list, so reading order is the spine) the two numberings coincide.
 */
class CfiSpineMap(
    readingOrderHrefs: List<String>,
    opfSpineHrefs: List<String>?,
) {
    private val readingOrder = readingOrderHrefs.map(::normalizeEpubHref)
    private val opfSpine = opfSpineHrefs?.map(::normalizeEpubHref)

    fun spineStep(readingOrderIndex: Int): Int = (opfIndexOf(readingOrderIndex) + 1) * 2

    fun spineStepForHref(href: String): Int? =
        readingOrder.indexOf(normalizeEpubHref(href)).takeIf { it >= 0 }?.let(::spineStep)

    /** The reading-order position a CFI points into, or null for a `linear="no"` item or an unknown step. */
    fun readingOrderIndex(cfi: String): Int? {
        val opfIndex = epubCfiToSpineIndex(cfi) ?: return null
        val spine = opfSpine ?: return opfIndex.takeIf { it in readingOrder.indices }
        val href = spine.getOrNull(opfIndex)?.takeIf { it.isNotEmpty() } ?: return null
        return readingOrder.indexOf(href).takeIf { it >= 0 }
    }

    fun chapterCfi(readingOrderIndex: Int): String = "epubcfi(/6/${spineStep(readingOrderIndex)}!/4/2)"

    /**
     * Rewrites a CFI that was numbered by reading-order position into OPF numbering. Only a CFI
     * whose step is exactly the reading-order step for [chapterHref] is touched, so CFIs other
     * clients wrote with the correct numbering are left alone. Null when nothing needs changing.
     */
    fun repairReadingOrderNumberedCfi(cfi: String, chapterHref: String): String? {
        if (opfSpine == null) return null
        val readingOrderIndex = readingOrder.indexOf(normalizeEpubHref(chapterHref)).takeIf { it >= 0 } ?: return null
        val readingOrderStep = (readingOrderIndex + 1) * 2
        val correctStep = spineStep(readingOrderIndex)
        if (correctStep == readingOrderStep) return null
        val match = LEADING_SPINE_STEP.find(cfi) ?: return null
        if (match.groupValues[1].toIntOrNull() != readingOrderStep) return null
        return "epubcfi(/6/$correctStep" + cfi.substring(match.range.last + 1)
    }

    private fun opfIndexOf(readingOrderIndex: Int): Int {
        val spine = opfSpine ?: return readingOrderIndex
        val href = readingOrder.getOrNull(readingOrderIndex) ?: return readingOrderIndex
        return spine.indexOf(href).takeIf { it >= 0 } ?: readingOrderIndex
    }

    private companion object {
        val LEADING_SPINE_STEP = Regex("""^epubcfi\(/6/(\d+)""")
    }
}

/**
 * Every spine itemref's href relative to the EPUB root, in OPF order, `linear="no"` ones included.
 * An itemref whose idref is missing from the manifest keeps its slot as an empty string so the
 * items after it keep their positions. [readEntry] reads a ZIP entry as text.
 */
suspend fun readOpfSpineHrefs(readEntry: suspend (path: String) -> String?): List<String>? {
    val containerXml = readEntry("META-INF/container.xml") ?: return null
    val rootfileTag = Regex("""<rootfile\b[^>]*>""").find(containerXml)?.value ?: return null
    val opfPath = xmlAttribute(rootfileTag, "full-path") ?: return null
    val opfXml = readEntry(opfPath) ?: return null
    return parseOpfSpineHrefs(opfXml, opfDir = opfPath.substringBeforeLast('/', ""))
}

fun parseOpfSpineHrefs(opfXml: String, opfDir: String): List<String>? {
    val manifest = Regex("""<(?:\w+:)?manifest\b[^>]*>([\s\S]*?)</(?:\w+:)?manifest>""")
        .find(opfXml)?.groupValues?.get(1) ?: return null
    val spine = Regex("""<(?:\w+:)?spine\b[^>]*>([\s\S]*?)</(?:\w+:)?spine>""")
        .find(opfXml)?.groupValues?.get(1) ?: return null
    val hrefById = Regex("""<(?:\w+:)?item\b[^>]*>""").findAll(manifest).mapNotNull { item ->
        val id = xmlAttribute(item.value, "id") ?: return@mapNotNull null
        val href = xmlAttribute(item.value, "href") ?: return@mapNotNull null
        id to href
    }.toMap()
    return Regex("""<(?:\w+:)?itemref\b[^>]*>""").findAll(spine).map { itemref ->
        val href = xmlAttribute(itemref.value, "idref")?.let(hrefById::get)
        if (href == null) "" else resolveEpubHref(decodePercentEscapes(href), opfDir)
    }.toList()
}

private fun xmlAttribute(tag: String, name: String): String? =
    Regex("""\b$name\s*=\s*(["'])(.*?)\1""").find(tag)?.groupValues?.get(2)?.let(::decodeXmlEntities)

private fun decodeXmlEntities(value: String): String =
    value.replace("&quot;", "\"").replace("&apos;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")

private fun decodePercentEscapes(value: String): String {
    if ('%' !in value) return value
    val bytes = ArrayList<Byte>(value.length)
    var i = 0
    while (i < value.length) {
        val c = value[i]
        if (c == '%' && i + 2 <= value.lastIndex) {
            val byte = value.substring(i + 1, i + 3).toIntOrNull(16)
            if (byte != null) {
                bytes += byte.toByte()
                i += 3
                continue
            }
        }
        c.toString().encodeToByteArray().forEach { bytes += it }
        i += 1
    }
    return bytes.toByteArray().decodeToString()
}
