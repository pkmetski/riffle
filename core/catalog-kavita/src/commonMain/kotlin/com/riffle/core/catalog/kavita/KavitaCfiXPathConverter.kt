package com.riffle.core.catalog.kavita

import com.fleeksoft.ksoup.Ksoup
import com.fleeksoft.ksoup.nodes.Document
import com.fleeksoft.ksoup.nodes.Element
import com.fleeksoft.ksoup.nodes.Node
import com.fleeksoft.ksoup.nodes.TextNode

/**
 * The single, bidirectional boundary between a Riffle annotation and a Kavita native annotation.
 *
 * Kavita anchors a highlight to an element-level `(xPath, endingXPath)` pair computed against the
 * server-transformed HTML returned by `GET /api/Book/{chapterId}/book-page?page=N` — NOT the raw
 * EPUB content document Readium renders. The two DOMs differ structurally, so a direct
 * CFI-docpath↔XPath translation (which assumes identical DOM on both sides) does not round-trip.
 * The universal anchor that survives both readers is the literal selected text: Kavita stores it in
 * `selectedText`, Riffle re-anchors by it (`EpubHighlightText.anchorRangeToSnippet`). This converter
 * is therefore text-anchored and lives in exactly two directions:
 *
 *  - [riffleSelectionToKavitaXPaths] — outbound: Riffle selection text → Kavita element XPaths
 *  - [kavitaAnnotationToRiffleAnchor] — inbound:  Kavita annotation → Riffle text anchor + context
 *
 * Both operate against a single Kavita book-page's HTML. XPaths match Kavita's own format
 * (`reader.service.ts#getXPath` + `descopeBookReaderXpath`): `id("elementId")` when the element
 * carries an id, else `//body/<tag>[n]/…` counting same-tag siblings 1-based, rooted at the
 * book-page fragment's top element (Kavita's `.book-content` first child ≡ the EPUB `<body>`).
 *
 * Fidelity is best-effort by design (the issue accepts this): the anchor is element-granular (Kavita
 * discards the intra-text offset), and the Kavita page ↔ Readium spine mapping is approximate. The
 * sync target owns page discovery and spine assembly; this converter is a pure, platform-shared
 * (ksoup) function with no I/O. Returns null when the text or XPath cannot be located.
 */
object KavitaCfiXPathConverter {

    private const val CONTEXT_LEN = 40

    /** Kavita's `(xPath, endingXPath)` element pair plus the character count of the selection. */
    data class KavitaXPathAnchor(
        val startXPath: String,
        val endXPath: String,
        val highlightCount: Int,
    )

    /** The text anchor Riffle positions a synced highlight by, plus a within-page progression fallback. */
    data class RiffleTextAnchor(
        val textSnippet: String,
        val textBefore: String,
        val textAfter: String,
        val withinPageProgression: Double,
    )

    /**
     * Outbound. Locate [selectedText] (disambiguated by [textBefore]/[textAfter]) in [pageHtml] and
     * return the Kavita element XPaths of the elements containing the start and end of the match.
     * Returns null when the text cannot be located in this page.
     */
    fun riffleSelectionToKavitaXPaths(
        pageHtml: String,
        selectedText: String,
        textBefore: String,
        textAfter: String,
    ): KavitaXPathAnchor? {
        if (selectedText.isBlank()) return null
        val body = bodyElement(Ksoup.parse(pageHtml)) ?: return null
        val nodes = collectTextNodes(body)
        if (nodes.isEmpty()) return null
        val stream = TextStream.of(nodes)
        val match = stream.locate(selectedText, textBefore, textAfter) ?: return null
        val startNode = stream.nodeAt(match.first) ?: return null
        val endNode = stream.nodeAt((match.second - 1).coerceAtLeast(match.first)) ?: return null
        val startEl = startNode.parent() as? Element ?: return null
        val endEl = endNode.parent() as? Element ?: return null
        return KavitaXPathAnchor(
            startXPath = kavitaXPath(startEl, body),
            endXPath = kavitaXPath(endEl, body),
            highlightCount = selectedText.length,
        )
    }

    /**
     * Inbound. Given a Kavita annotation's [startXPath]/[endXPath]/[selectedText], resolve it against
     * [pageHtml] and return the text anchor Riffle re-locates the highlight by, with surrounding
     * context and a within-page progression. Falls back to the XPath-resolved element's text when the
     * literal [selectedText] cannot be found (e.g. Kavita normalised whitespace differently).
     */
    fun kavitaAnnotationToRiffleAnchor(
        pageHtml: String,
        startXPath: String,
        endXPath: String,
        selectedText: String,
    ): RiffleTextAnchor? {
        val body = bodyElement(Ksoup.parse(pageHtml)) ?: return null
        val nodes = collectTextNodes(body)
        if (nodes.isEmpty()) return null
        val stream = TextStream.of(nodes)

        val startEl = resolveKavitaXPath(startXPath, body)
        val anchorOffset = startEl?.let { stream.firstOffsetWithin(it) } ?: 0

        val snippet = selectedText.trim()
        val range = if (snippet.isNotEmpty()) stream.locateFrom(snippet, anchorOffset) else null
        val (start, end) = when {
            range != null -> range
            startEl != null -> {
                val from = stream.firstOffsetWithin(startEl) ?: return null
                val to = resolveKavitaXPath(endXPath, body)?.let { stream.lastOffsetWithin(it) } ?: from
                from to (to + 1)
            }
            else -> return null
        }
        val resolvedSnippet = if (snippet.isNotEmpty()) snippet else stream.substring(start, end)
        return RiffleTextAnchor(
            textSnippet = resolvedSnippet,
            textBefore = stream.substring((start - CONTEXT_LEN).coerceAtLeast(0), start),
            textAfter = stream.substring(end, (end + CONTEXT_LEN).coerceAtMost(stream.length)),
            withinPageProgression = if (stream.length == 0) 0.0 else start.toDouble() / stream.length,
        )
    }

    // region Kavita XPath format

    /** Build a Kavita-format XPath for [el], rooted at [body] (the book-page fragment top element). */
    private fun kavitaXPath(el: Element, body: Element): String {
        val id = el.id()
        if (id.isNotEmpty()) return "id(\"$id\")"
        if (el === body) return "//body"
        val steps = ArrayDeque<String>()
        var current: Element = el
        while (current !== body) {
            val parent = current.parent() as? Element ?: break
            steps.addFirst("${current.tagName()}[${sameTagIndex(parent, current)}]")
            current = parent
        }
        return "//body/" + steps.joinToString("/")
    }

    private fun sameTagIndex(parent: Element, child: Element): Int {
        var index = 1
        for (sibling in parent.children()) {
            if (sibling === child) break
            if (sibling.tagName() == child.tagName()) index++
        }
        return index
    }

    private fun resolveKavitaXPath(xpath: String, body: Element): Element? {
        val trimmed = xpath.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.startsWith("id(")) {
            val id = trimmed.removePrefix("id(").removeSuffix(")").trim().trim('"', '\'')
            if (id.isEmpty()) return null
            return findById(body, id)
        }
        val rest = trimmed.removePrefix("//body").trimStart('/')
        if (rest.isEmpty()) return body
        var current: Element = body
        for (step in rest.split('/').filter { it.isNotEmpty() }) {
            current = childByTagIndex(current, step) ?: return null
        }
        return current
    }

    private fun findById(root: Element, id: String): Element? {
        if (root.id() == id) return root
        for (child in root.children()) {
            findById(child, id)?.let { return it }
        }
        return null
    }

    private fun childByTagIndex(parent: Element, step: String): Element? {
        val tag = step.substringBefore('[').trim()
        val index = step.substringAfter('[', "").substringBefore(']').toIntOrNull() ?: 1
        return parent.children()
            .filter { it.tagName().equals(tag, ignoreCase = true) }
            .getOrNull(index - 1)
    }

    // endregion

    // region text stream

    /**
     * The element Kavita treats as `//body` when it anchors an XPath. Kavita injects the book-page
     * fragment into `.book-content` and rebases XPaths onto `.book-content`'s first element child
     * (`reader.service.ts#descopeBookReaderXpath`) — i.e. the fragment's single top-level wrapper. In
     * ksoup that is `body.firstElementChild()`; if the fragment has no wrapper element we fall back to
     * the parsed body itself.
     */
    private fun bodyElement(doc: Document): Element? =
        doc.body().firstElementChild() ?: doc.firstElementChild()

    private fun collectTextNodes(root: Element): List<TextNode> {
        val out = mutableListOf<TextNode>()
        fun visit(node: Node) {
            when (node) {
                is TextNode -> if (!node.isBlank()) out.add(node)
                is Element -> node.childNodes().forEach { visit(it) }
                else -> {}
            }
        }
        root.childNodes().forEach { visit(it) }
        return out
    }

    /**
     * The readable-text stream of a page: non-blank text nodes concatenated verbatim, with each
     * node's start offset tracked so a matched character range maps back to the owning node. Mirrors
     * `EpubHighlightText.anchorRangeToSnippet`'s collapsed-whitespace matching so Riffle and Kavita
     * agree on where a snippet lands.
     */
    private class TextStream private constructor(
        private val raw: String,
        private val starts: IntArray,
        private val nodes: List<TextNode>,
    ) {
        val length: Int get() = raw.length

        fun substring(from: Int, to: Int): String =
            raw.substring(from.coerceIn(0, raw.length), to.coerceIn(from.coerceIn(0, raw.length), raw.length))

        fun nodeAt(offset: Int): TextNode? {
            if (offset < 0 || offset >= raw.length) return null
            for (i in nodes.indices) {
                val start = starts[i]
                val end = start + nodes[i].getWholeText().length
                if (offset in start until end) return nodes[i]
            }
            return nodes.lastOrNull()
        }

        fun firstOffsetWithin(el: Element): Int? {
            for (i in nodes.indices) {
                if (isDescendant(el, nodes[i])) return starts[i]
            }
            return null
        }

        fun lastOffsetWithin(el: Element): Int? {
            for (i in nodes.indices.reversed()) {
                if (isDescendant(el, nodes[i])) return starts[i] + nodes[i].getWholeText().length
            }
            return null
        }

        /**
         * Anchor a (possibly multi-element) [snippet] by its first and last chunks independently —
         * adjacent text nodes concatenate with no separator, so a key spanning that gap would never
         * match (the exact reason `EpubHighlightText.anchorRangeToSnippet` keys on one paragraph).
         * Start keys on the snippet's first chunk (disambiguated by [before]); end keys on its last
         * chunk searched forward from the start.
         */
        fun locate(snippet: String, before: String, @Suppress("UNUSED_PARAMETER") after: String): Pair<Int, Int>? {
            val collapsed = collapse(raw)
            val firstKey = collapse(snippet.substringBefore('\n')).take(CONTEXT_LEN)
                .ifEmpty { collapse(snippet).take(CONTEXT_LEN) }
            if (firstKey.isEmpty()) return null
            val beforeKey = collapse(before).takeLast(CONTEXT_LEN)
            val startCollapsed = when {
                beforeKey.isNotEmpty() -> {
                    val at = collapsed.indexOf("$beforeKey $firstKey")
                    if (at >= 0) at + beforeKey.length + 1 else collapsed.indexOf(firstKey)
                }
                else -> collapsed.indexOf(firstKey)
            }
            if (startCollapsed < 0) return null
            val start = collapsedToRaw(collapsed, startCollapsed)

            val lastKey = collapse(snippet.substringAfterLast('\n')).takeLast(CONTEXT_LEN)
                .ifEmpty { collapse(snippet).takeLast(CONTEXT_LEN) }
            val lastAt = collapsed.indexOf(lastKey, startCollapsed)
            val endCollapsed = if (lastAt >= 0) lastAt + lastKey.length else startCollapsed + collapse(snippet).length
            val end = collapsedToRaw(collapsed, endCollapsed).coerceAtMost(raw.length)
            return start to end.coerceAtLeast(start + 1)
        }

        fun locateFrom(snippet: String, from: Int): Pair<Int, Int>? {
            val at = raw.indexOf(snippet, from.coerceIn(0, raw.length))
            val hit = if (at >= 0) at else raw.indexOf(snippet)
            if (hit < 0) return null
            return hit to (hit + snippet.length).coerceAtMost(raw.length)
        }

        private fun collapsedToRaw(collapsed: String, collapsedIndex: Int): Int {
            var rawIdx = 0
            var colIdx = 0
            while (colIdx < collapsedIndex && rawIdx < raw.length) {
                if (raw[rawIdx].isWhitespace()) {
                    while (rawIdx < raw.length && raw[rawIdx].isWhitespace()) rawIdx++
                    colIdx++
                } else {
                    rawIdx++
                    colIdx++
                }
            }
            return rawIdx
        }

        companion object {
            fun of(nodes: List<TextNode>): TextStream {
                val sb = StringBuilder()
                val starts = IntArray(nodes.size)
                for (i in nodes.indices) {
                    starts[i] = sb.length
                    sb.append(nodes[i].getWholeText())
                }
                return TextStream(sb.toString(), starts, nodes)
            }

            private fun collapse(s: String): String = s.replace(WHITESPACE, " ").trim()

            private val WHITESPACE = Regex("\\s+")

            private fun isDescendant(ancestor: Element, node: Node): Boolean {
                var p: Node? = node.parent()
                while (p != null) {
                    if (p === ancestor) return true
                    p = p.parent()
                }
                return false
            }
        }
    }

    // endregion
}
