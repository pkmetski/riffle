package com.riffle.core.catalog.kavita

import com.fleeksoft.ksoup.Ksoup
import com.fleeksoft.ksoup.nodes.Element
import com.fleeksoft.ksoup.nodes.Node
import com.fleeksoft.ksoup.nodes.TextNode

/**
 * The single, bidirectional boundary between Riffle's epubcfi doc-paths and Kavita's XPath anchors.
 * Kavita is XPath-native (no CFI field) — a highlight is a `(xPath, endingXPath)` element pair plus
 * the literal selected text. This converter is the ONLY place that translation lives, in exactly two
 * directions:
 *
 *  - [cfiDocPathToXPath] / [cfiRangeToXPaths]  — outbound: Riffle annotation → Kavita (CFI → XPath)
 *  - [xPathToCfiDocPath]                        — inbound:  Kavita → Riffle annotation (XPath → CFI)
 *
 * Both operate on the **doc-path portion** of a CFI (the part after `!`) against a single chapter's
 * HTML. The sync target owns spine-prefix assembly (`epubcfi(/6/N!…)`), mirroring how
 * `EbookCfiTranslator` maps spine indices — this keeps the converter a pure, platform-shared
 * (ksoup) function with no I/O.
 *
 * Fidelity is best-effort by design (ADR-aligned with the issue): ID-anchored XPaths survive Kavita's
 * EPUB extraction intact; structural XPaths degrade gracefully (the note stays visible in Kavita, the
 * highlight may land imprecisely). Kavita's XPath carries no character offset, so the round trip is
 * element-anchored — the exact selection is re-located on the Kavita side via the literal selected
 * text. Returns null when the input cannot be parsed or resolved against [chapterHtml].
 */
object KavitaCfiXPathConverter {

    /**
     * Resolve a range CFI into Kavita's `(xPath, endingXPath)` pair. [fullCfi] may be a full
     * `epubcfi(…)` or a bare doc-path; a non-range CFI yields the same XPath for both ends.
     */
    fun cfiRangeToXPaths(fullCfi: String, chapterHtml: String): Pair<String, String>? {
        val docPath = extractDocPath(fullCfi) ?: return null
        val doc = Ksoup.parse(chapterHtml)
        val root = doc.firstElementChild() ?: return null
        return if (docPath.contains(',')) {
            val parts = docPath.split(',')
            if (parts.size != 3) return null
            val parent = parts[0].trimEnd('/')
            val startXPath = xPathForDocPath(parent + parts[1], doc, root) ?: return null
            val endXPath = xPathForDocPath(parent + parts[2], doc, root) ?: startXPath
            startXPath to endXPath
        } else {
            val x = xPathForDocPath(docPath, doc, root) ?: return null
            x to x
        }
    }

    /** Outbound convenience for a single (non-range) CFI doc-path. */
    fun cfiDocPathToXPath(cfiDocPath: String, chapterHtml: String): String? {
        val doc = Ksoup.parse(chapterHtml)
        val root = doc.firstElementChild() ?: return null
        return xPathForDocPath(cfiDocPath, doc, root)
    }

    /**
     * Inbound: resolve a Kavita [xpath] against [chapterHtml] and build a Riffle CFI doc-path to the
     * first text node of the located element (offset 0). Best-effort; returns null when the XPath
     * does not resolve.
     */
    fun xPathToCfiDocPath(xpath: String, chapterHtml: String): String? {
        val doc = Ksoup.parse(chapterHtml)
        val root = doc.firstElementChild() ?: return null
        val el = resolveXPath(xpath, doc, root) ?: return null
        val firstText = firstNonBlankTextNode(el) ?: return null
        return buildCfiDocPath(root, firstText, 0)
    }

    // region CFI → XPath

    private fun xPathForDocPath(docPath: String, doc: Element, root: Element): String? {
        // Prefer the deepest id assertion whose element exists — ID-anchored XPaths survive Kavita's
        // DOM extraction. Fall back to a structural tag/index path from the document root.
        val idAnchored = idAnchoredXPath(docPath, doc)
        if (idAnchored != null) return idAnchored
        val parsed = parseCfiDocPath(docPath) ?: return null
        val node = walkCfiSteps(root, parsed.steps) ?: return null
        val el = (node as? Element) ?: (node.parent() as? Element) ?: return null
        return structuralXPath(el)
    }

    private fun idAnchoredXPath(docPath: String, doc: Element): String? {
        val parts = docPath.trimStart('/').split('/').filter { it.isNotEmpty() }
        for (i in parts.indices.reversed()) {
            val part = parts[i]
            val stepNum = part.substringBefore('[').substringBefore(':').toIntOrNull() ?: continue
            if (stepNum % 2 == 0 && '[' in part) {
                val id = part.substringAfter('[').substringBefore(']')
                if (id.isNotEmpty() && doc.getElementById(id) != null) {
                    return "//*[@id='$id']"
                }
            }
        }
        return null
    }

    private fun structuralXPath(target: Element): String {
        val steps = ArrayDeque<String>()
        var current: Element? = target
        while (current != null) {
            val parent = current.parent() as? Element
            if (parent == null || parent.tagName() == "#root") {
                // Reached the top document element (e.g. <html>); the ksoup Document node ("#root")
                // is itself an Element, so stop here rather than walking into it.
                steps.addFirst("${current.tagName()}[1]")
                break
            }
            val tag = current.tagName()
            val index = parent.children().count { it.tagName() == tag && precedesOrEquals(parent, it, current) }
            steps.addFirst("$tag[$index]")
            current = parent
        }
        return "/" + steps.joinToString("/")
    }

    private fun precedesOrEquals(parent: Element, candidate: Element, target: Element): Boolean {
        for (child in parent.children()) {
            if (child === candidate) return true
            if (child === target) return false
        }
        return false
    }

    // endregion

    // region XPath → element resolution

    private fun resolveXPath(xpath: String, doc: Element, root: Element): Element? {
        val trimmed = xpath.trim()
        // ID-anchored: //*[@id='x'] optionally followed by /tag[n] steps.
        if (trimmed.startsWith("//*[@id=")) {
            val id = trimmed.substringAfter("//*[@id=").trim('\'', '"', ']', '[')
                .trim('\'', '"')
            val anchor = doc.getElementById(id) ?: return null
            val remainder = trimmed.substringAfter("]", "").trimStart('/')
            return if (remainder.isEmpty()) anchor else descend(anchor, remainder)
        }
        // Structural: /html[1]/body[1]/...
        val steps = trimmed.trimStart('/').split('/').filter { it.isNotEmpty() }
        if (steps.isEmpty()) return null
        // First step is the document root element (html).
        var current: Element = root
        val firstTag = tagOf(steps.first())
        if (!root.tagName().equals(firstTag, ignoreCase = true)) return null
        for (step in steps.drop(1)) {
            current = childByTagIndex(current, step) ?: return null
        }
        return current
    }

    private fun descend(from: Element, path: String): Element? {
        var current: Element = from
        for (step in path.split('/').filter { it.isNotEmpty() }) {
            current = childByTagIndex(current, step) ?: return null
        }
        return current
    }

    private fun childByTagIndex(parent: Element, step: String): Element? {
        val tag = tagOf(step)
        val index = step.substringAfter('[', "").substringBefore(']').toIntOrNull() ?: 1
        val matches = parent.children().filter { it.tagName().equals(tag, ignoreCase = true) }
        return matches.getOrNull(index - 1)
    }

    private fun tagOf(step: String): String = step.substringBefore('[').trim()

    // endregion

    // region shared ksoup CFI primitives (ports of core/domain's jsoup helpers)

    private data class ParsedCfiDocPath(val steps: List<Int>, val charOffset: Int)

    private fun parseCfiDocPath(docPath: String): ParsedCfiDocPath? {
        val parts = docPath.trimStart('/').split('/').filter { it.isNotEmpty() }
        if (parts.isEmpty()) return null
        val steps = mutableListOf<Int>()
        var charOffset = 0
        for ((i, part) in parts.withIndex()) {
            val noAssertion = part.substringBefore('[')
            if (i == parts.lastIndex && ':' in noAssertion) {
                val colon = noAssertion.indexOf(':')
                steps.add(noAssertion.substring(0, colon).toIntOrNull() ?: return null)
                charOffset = noAssertion.substring(colon + 1).toIntOrNull() ?: return null
            } else {
                steps.add(noAssertion.toIntOrNull() ?: return null)
            }
        }
        return if (steps.isEmpty()) null else ParsedCfiDocPath(steps, charOffset)
    }

    // even step N → element child at index N/2-1; odd step N → non-blank text node at (N-1)/2
    private fun walkCfiSteps(root: Element, steps: List<Int>): Node? {
        var current: Node = root
        for (step in steps) {
            val parent = current as? Element ?: return null
            current = if (step % 2 == 0) {
                parent.children().getOrNull(step / 2 - 1) ?: return null
            } else {
                parent.childNodes()
                    .filterIsInstance<TextNode>()
                    .filter { !it.isBlank() }
                    .getOrNull((step - 1) / 2) ?: return null
            }
        }
        return current
    }

    private fun firstNonBlankTextNode(el: Element): TextNode? {
        fun visit(node: Node): TextNode? = when (node) {
            is TextNode -> if (!node.isBlank()) node else null
            is Element -> node.childNodes().firstNotNullOfOrNull { visit(it) }
            else -> null
        }
        return el.childNodes().firstNotNullOfOrNull { visit(it) }
    }

    private fun buildCfiDocPath(root: Element, textNode: TextNode, offset: Int): String? {
        val textParent = textNode.parent() as? Element ?: return null
        val textStep = run {
            val nonBlank = textParent.childNodes().filterIsInstance<TextNode>().filter { !it.isBlank() }
            val idx = nonBlank.indexOf(textNode)
            if (idx < 0) return null
            idx * 2 + 1
        }
        val elementSteps = mutableListOf<String>()
        var current: Element = textParent
        while (current !== root) {
            val parent = current.parent() as? Element ?: return null
            val idx = parent.children().indexOf(current)
            if (idx < 0) return null
            val stepNum = (idx + 1) * 2
            val id = current.id().takeIf { it.isNotEmpty() }
            elementSteps.add(0, if (id != null) "$stepNum[$id]" else "$stepNum")
            current = parent
        }
        return "/${(elementSteps + textStep.toString()).joinToString("/")}:$offset"
    }

    private fun extractDocPath(fullCfi: String): String? {
        if (!fullCfi.startsWith("epubcfi(")) return fullCfi.takeIf { it.isNotEmpty() }
        if (!fullCfi.endsWith(")")) return null
        val inner = fullCfi.removePrefix("epubcfi(").removeSuffix(")")
        val bang = inner.indexOf('!')
        return if (bang < 0) inner.takeIf { it.isNotEmpty() } else inner.substring(bang + 1).takeIf { it.isNotEmpty() }
    }

    // endregion
}
