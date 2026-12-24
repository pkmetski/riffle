package com.riffle.feature.reader

import com.fleeksoft.ksoup.Ksoup
import com.fleeksoft.ksoup.nodes.Document
import com.fleeksoft.ksoup.nodes.Element
import com.fleeksoft.ksoup.nodes.Node
import com.fleeksoft.ksoup.nodes.TextNode

// Detects footnote-style link targets so the reader can show a popup even when
// Readium's strict EPUB3 noteref classification doesn't fire. Real-world EPUBs
// frequently mark only the first link with epub:type="noteref" while the
// targets sit in a <section epub:type="footnotes"> or carry class="footnote";
// O'Reilly Atlas books use data-type instead of epub:type. Shared by Android
// (JS bridge) and iOS (anchor-tap bridge), so the detection cannot drift.
object FootnoteResolver {

    private val FOOTNOTE_EPUB_TYPES = setOf(
        "footnote", "endnote", "rearnote",
        "footnotes", "endnotes", "rearnotes",
        "doc-footnote", "doc-endnote",
    )

    private val FOOTNOTE_ROLES = setOf(
        "doc-footnote", "doc-endnote",
    )

    private val FOOTNOTE_CLASSES = setOf(
        "footnote", "endnote", "rearnote",
        "footnotes", "endnotes", "rearnotes",
        "fn", "footnote-text", "footnote-definition",
    )

    // The outcome of classifying a tapped in-document anchor (href="#id").
    sealed interface AnchorTarget {
        data class Footnote(val content: FootnoteContent) : AnchorTarget

        // A regular in-document element (e.g. a "Figure 4.1" cross-reference).
        // The caller must navigate it, not pop it up.
        data object CrossReference : AnchorTarget

        // Can't tell — cache cold, no current resource, or the id isn't in the
        // current spine doc. Leave it to the platform's default handling.
        data object Unresolved : AnchorTarget
    }

    fun parse(html: String): Document = Ksoup.parse(html)

    // Anchors whose entire text is just a note marker — "7", "7.", "[7]",
    // "(7)", "7)" — are back-references into the body, not note content.
    private val MARKER_REGEX = Regex("""[\[(]?\d{1,4}[.)\]]?""")

    private val BARE_URL_REGEX = Regex("""https?://[^\s<>()]+""", RegexOption.IGNORE_CASE)

    private const val URL_TRAILING_PUNCTUATION = ".,;:!?\"')]}>"

    private val BLOCK_TAGS = setOf(
        "p", "div", "section", "aside", "article", "blockquote", "pre",
        "ul", "ol", "li", "dl", "dt", "dd",
        "table", "thead", "tbody", "tr", "td", "th",
        "figure", "figcaption", "h1", "h2", "h3", "h4", "h5", "h6", "hr",
    )

    private val BACKLINK_GLYPHS = setOf(
        "↑", "⤴", "↩", "↪", "↰", "↵", "⏎", "⬆",
    )

    private val BACKLINK_EPUB_TYPES = setOf("backlink")
    private val BACKLINK_ROLES = setOf("doc-backlink")

    // Returns the footnote body for [targetId] within [doc], or null if the
    // element with that id does not look like a footnote.
    //
    // Uses getElementById, NOT CSS selectors: EPUB footnote IDs frequently
    // contain a dot (O'Reilly's `ftn.ch01fn01`), which `select("#ftn.ch01fn01")`
    // parses as "id=ftn AND class=ch01fn01" and matches nothing.
    fun extractFootnoteContent(doc: Document, targetId: String): FootnoteContent? {
        val target = doc.getElementById(targetId) ?: return null
        if (!looksLikeFootnote(target)) return null
        val block = if (isBackReference(target)) noteEntryFor(target) ?: return null else target
        return noteContent(block).takeIf { it.text.isNotEmpty() }
    }

    fun footnoteContent(noteHtml: String): FootnoteContent? =
        noteContent(Ksoup.parse(noteHtml).body()).takeIf { it.text.isNotEmpty() }

    // The plain visible text of a raw HTML fragment, tags stripped. Used as a safe fallback so a
    // note whose body [footnoteContent] can't resolve never surfaces raw markup in the popup.
    fun plainText(html: String): String = Ksoup.parse(html).body().text()

    fun classifyAnchorTap(
        currentHref: String?,
        cache: Map<String, Document>,
        fragmentId: String,
    ): AnchorTarget {
        val href = currentHref ?: return AnchorTarget.Unresolved
        val doc = cache[href.substringBefore('#')] ?: return AnchorTarget.Unresolved
        doc.getElementById(fragmentId) ?: return AnchorTarget.Unresolved
        val footnote = extractFootnoteContent(doc, fragmentId)
        return if (footnote != null) {
            AnchorTarget.Footnote(footnote)
        } else {
            AnchorTarget.CrossReference
        }
    }

    fun resolveAnchorTap(
        currentHref: String?,
        cache: Map<String, Document>,
        fragmentId: String,
    ): FootnoteContent? =
        (classifyAnchorTap(currentHref, cache, fragmentId) as? AnchorTarget.Footnote)?.content

    // Every element id in [doc] that resolves to a footnote. iOS pushes this set
    // into the WebView so its click listener only intercepts (preventDefault)
    // footnote anchors, leaving cross-reference navigation untouched.
    fun footnoteTargetIds(doc: Document): Set<String> =
        doc.select("[id]")
            .map { it.id() }
            .filter { it.isNotEmpty() && extractFootnoteContent(doc, it) != null }
            .toSet()

    // A JS object-literal of footnote ids ({"id1":1,"id2":1}) for injection into
    // the WebView. Keys are JSON-escaped so odd ids can't break the script.
    fun footnoteIdsJsLiteral(ids: Set<String>): String =
        ids.joinToString(separator = ",", prefix = "{", postfix = "}") { "${jsonString(it)}:1" }

    private fun jsonString(value: String): String {
        val sb = StringBuilder("\"")
        for (c in value) {
            when (c) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (c < ' ') {
                    sb.append("\\u")
                    val hex = c.code.toString(16)
                    repeat(4 - hex.length) { sb.append('0') }
                    sb.append(hex)
                } else {
                    sb.append(c)
                }
            }
        }
        return sb.append("\"").toString()
    }

    private fun noteContent(block: Element): FootnoteContent {
        val clone = block.clone()
        rewriteAnchors(clone)
        val builder = InlineTextBuilder()
        appendInline(clone, builder)
        linkifyBareUrls(builder.text, builder.links)
        return FootnoteContent(builder.text, builder.links.toList())
    }

    private fun rewriteAnchors(root: Element) {
        root.select("a").forEach { a ->
            when {
                isExternalLink(a) -> Unit
                isBackReferenceChrome(a) -> a.remove()
                else -> a.unwrap()
            }
        }
    }

    private fun isExternalLink(a: Element): Boolean {
        val href = a.attr("href").lowercase()
        return href.startsWith("http://") ||
            href.startsWith("https://") ||
            href.startsWith("mailto:")
    }

    private fun isBackReferenceChrome(a: Element): Boolean {
        if (MARKER_REGEX.matches(a.text().trim())) return false
        return isTypedOrGlyphBacklink(a)
    }

    private fun isTypedOrGlyphBacklink(a: Element): Boolean {
        if (matchesAny(a.attr("epub:type"), BACKLINK_EPUB_TYPES)) return true
        if (matchesAny(a.attr("role"), BACKLINK_ROLES)) return true
        return a.text().trim() in BACKLINK_GLYPHS
    }

    private fun appendInline(node: Node, builder: InlineTextBuilder) {
        for (child in node.childNodes()) {
            when {
                child is TextNode -> builder.append(child.getWholeText())
                child is Element && isExternalLink(child) -> {
                    val range = builder.append(child.text())
                    if (range != null) {
                        builder.links.add(FootnoteLink(range.first, range.second, child.attr("href")))
                    }
                }
                child is Element && child.tagName().equals("br", ignoreCase = true) ->
                    builder.markBoundary()
                child is Element && child.tagName().lowercase() in BLOCK_TAGS -> {
                    builder.markBoundary()
                    appendInline(child, builder)
                    builder.markBoundary()
                }
                child is Element -> appendInline(child, builder)
            }
        }
    }

    private fun linkifyBareUrls(text: String, links: MutableList<FootnoteLink>) {
        for (match in BARE_URL_REGEX.findAll(text)) {
            val start = match.range.first
            var end = match.range.last + 1
            while (end > start && text[end - 1] in URL_TRAILING_PUNCTUATION) end--
            if (end <= start) continue
            if (links.any { it.start < end && start < it.end }) continue
            links.add(FootnoteLink(start, end, text.substring(start, end)))
        }
    }

    // Accumulates text with whitespace collapsed to single spaces, never leading
    // or trailing, so recorded link offsets line up exactly with the final text.
    private class InlineTextBuilder {
        private val sb = StringBuilder()
        val links = mutableListOf<FootnoteLink>()
        private var pendingSpace = false

        val text: String get() = sb.toString()

        fun markBoundary() {
            if (sb.isNotEmpty()) pendingSpace = true
        }

        fun append(raw: String): Pair<Int, Int>? {
            var first = -1
            var last = -1
            for (c in raw) {
                if (c.isWhitespace()) {
                    if (sb.isNotEmpty()) pendingSpace = true
                } else {
                    if (pendingSpace) {
                        sb.append(' ')
                        pendingSpace = false
                    }
                    if (first < 0) first = sb.length
                    sb.append(c)
                    last = sb.length
                }
            }
            return if (first < 0) null else first to last
        }
    }

    private fun isBackReference(element: Element): Boolean {
        if (!element.tagName().equals("a", ignoreCase = true)) return false
        if (!element.attr("href").startsWith("#")) return false
        if (isTypedOrGlyphBacklink(element)) return true
        return MARKER_REGEX.matches(element.text().trim())
    }

    private fun noteEntryFor(marker: Element): Element? {
        var node: Element? = marker.parent()
        while (node != null) {
            if (carriesFootnoteSignal(node)) return node
            node = node.parent()
        }
        return null
    }

    private fun looksLikeFootnote(element: Element): Boolean {
        var node: Element? = element
        while (node != null) {
            if (carriesFootnoteSignal(node)) return true
            node = node.parent()
        }
        return false
    }

    private fun carriesFootnoteSignal(node: Element): Boolean {
        if (matchesAny(node.attr("epub:type"), FOOTNOTE_EPUB_TYPES)) return true
        if (matchesAny(node.attr("data-type"), FOOTNOTE_EPUB_TYPES)) return true
        if (matchesAny(node.attr("role"), FOOTNOTE_ROLES)) return true
        if (node.classNames().any { it.lowercase() in FOOTNOTE_CLASSES }) return true
        return false
    }

    private fun matchesAny(attr: String, allowed: Set<String>): Boolean {
        if (attr.isEmpty()) return false
        return attr.lowercase().split(Regex("\\s+")).any { it in allowed }
    }
}
