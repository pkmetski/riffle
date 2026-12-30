package com.riffle.core.domain

import com.fleeksoft.ksoup.Ksoup
import com.fleeksoft.ksoup.nodes.Document
import com.fleeksoft.ksoup.nodes.Element
import com.fleeksoft.ksoup.nodes.Node
import com.fleeksoft.ksoup.nodes.TextNode
import com.fleeksoft.ksoup.parser.Parser

/**
 * One chapter, parsed for EPUB CFI document paths (the part after `!`).
 *
 * Paths follow the EPUB CFI spec: the chapter is read as XHTML (so `<a id="p10"/>` is empty, as in
 * the file, instead of an HTML open tag that swallows what follows), even steps count element
 * children, and an odd step `2k+1` is the slot after the k-th element child, its offset counting
 * every character in that slot. Positions are exchanged as offsets into Riffle's readable-text
 * stream (the chapter body's non-blank text nodes), the same stream highlights and search use.
 *
 * Riffle used to write paths from an HTML parse that numbered only non-blank text nodes. Those are
 * still read via [legacyCharAt]; [charAt] tries the standard reading first.
 */
class CfiChapterDocument(private val html: String) {

    private val doc: Document by lazy { parseChapterForCfi(html) }
    private val root: Element? by lazy { doc.children().firstOrNull { it.normalName() == "html" } ?: doc.children().firstOrNull() }
    private val body: Element? by lazy { root?.children()?.firstOrNull { it.normalName() == "body" } }
    private val readableNodes: List<TextNode> by lazy { body?.let(::readableTextNodes).orEmpty() }
    private val legacyDoc: Document by lazy { Ksoup.parse(html) }

    val readableChars: Long by lazy { readableNodes.sumOf { it.getWholeText().length.toLong() } }

    /** The standard path of readable character [char] (clamped into the chapter). */
    fun docPathAtChar(char: Long): String? {
        if (readableChars == 0L) return null
        var remaining = char.coerceIn(0L, readableChars - 1L)
        for (node in readableNodes) {
            val length = node.getWholeText().length
            if (remaining < length) return pathOf(node, remaining.toInt())
            remaining -= length
        }
        return null
    }

    fun docPathAtProgression(progression: Double): String? =
        docPathAtChar((progression.coerceIn(0.0, 1.0) * readableChars).toLong())

    /**
     * The readable character a path points at: the standard reading, else Riffle's legacy one. When
     * both resolve to different places, [expectedChar] (what the caller stored alongside the CFI)
     * picks the closer one, so legacy paths that happen to be valid standard paths too are not misread.
     */
    fun charAt(docPath: String, expectedChar: Long? = null): Long? {
        val standard = standardCharAt(docPath)
        val legacy = if (standard == null || expectedChar != null) legacyCharAt(docPath) else null
        if (standard != null && legacy != null && expectedChar != null && legacy != standard) {
            return if (abs(legacy - expectedChar) < abs(standard - expectedChar)) legacy else standard
        }
        return standard ?: legacy
    }

    /** [charAt], else the start of the deepest element on the path that exists, else null. */
    fun charAtOrNearest(docPath: String, expectedChar: Long? = null): Long? =
        charAt(docPath, expectedChar) ?: nearestElementCharAt(docPath)

    fun progressionAt(docPath: String, expectedProgression: Double? = null): Double? {
        if (readableChars == 0L) return null
        val expectedChar = expectedProgression?.let { (it * readableChars).toLong() }
        return charAt(docPath, expectedChar)?.let { (it.toDouble() / readableChars).coerceIn(0.0, 1.0) }
    }

    fun progressionAtOrNearest(docPath: String): Double? {
        if (readableChars == 0L) return null
        return charAtOrNearest(docPath)?.let { (it.toDouble() / readableChars).coerceIn(0.0, 1.0) }
    }

    fun standardCharAt(docPath: String): Long? {
        val path = parsePath(docPath) ?: return null
        var current: Element = root ?: return null
        path.steps.forEachIndexed { index, step ->
            val isLast = index == path.steps.lastIndex
            if (step.number % 2 == 0) {
                current = elementStep(current, step) ?: return null
                if (isLast) return readableCharsBefore(current, 0)
            } else {
                if (!isLast) return null
                return charInSlot(current, step.number, path.offset)
            }
        }
        return null
    }

    fun legacyCharAt(docPath: String): Long? = ksoupLegacyCfiDocPathToChar(docPath, legacyDoc)

    private fun nearestElementCharAt(docPath: String): Long? {
        val path = parsePath(docPath) ?: return null
        var current: Element = root ?: return null
        for (step in path.steps) {
            if (step.number % 2 != 0) break
            current = elementStep(current, step) ?: break
        }
        return if (current === root || current.normalName() == "head") 0L else readableCharsBefore(current, 0)
    }

    private fun elementStep(parent: Element, step: PathStep): Element? {
        val byIndex = parent.children().getOrNull(step.number / 2 - 1)
        val asserted = step.id ?: return byIndex
        if (byIndex?.id() == asserted) return byIndex
        return doc.getElementById(asserted) ?: byIndex
    }

    private fun charInSlot(parent: Element, step: Int, offset: Int): Long? {
        val elementsBefore = (step - 1) / 2
        var seen = 0
        val slot = mutableListOf<TextNode>()
        var nodeAfterSlot: Node? = null
        for (child in parent.childNodes()) {
            if (child is Element) {
                if (seen == elementsBefore) {
                    nodeAfterSlot = child
                    break
                }
                seen++
            } else if (seen == elementsBefore && child is TextNode) {
                slot += child
            }
        }
        if (seen < elementsBefore) return null
        var remaining = offset
        for (node in slot) {
            val length = node.getWholeText().length
            if (remaining < length) return readableCharsBefore(node, remaining)
            remaining -= length
        }
        val after = nodeAfterSlot ?: return slot.lastOrNull()?.let { readableCharsBefore(it, it.getWholeText().length) }
            ?: readableCharsAfter(parent)
        return readableCharsBefore(after, 0)
    }

    private fun readableCharsBefore(target: Node, offsetInTarget: Int): Long? {
        var count = 0L
        for (node in readableNodes) {
            if (node === target) return count + offsetInTarget.coerceAtMost(node.getWholeText().length)
            if (precedes(target, node)) return count
            count += node.getWholeText().length
        }
        return if (body != null && isInside(target, body!!)) count else null
    }

    private fun readableCharsAfter(element: Element): Long {
        var count = 0L
        for (node in readableNodes) {
            if (!isInside(node, element) && precedes(element, node)) return count
            count += node.getWholeText().length
        }
        return count
    }

    private fun pathOf(textNode: TextNode, offsetInNode: Int): String? {
        val parent = textNode.parent() ?: return null
        var elementsBefore = 0
        var slotChars = 0
        for (child in parent.childNodes()) {
            if (child === textNode) break
            when (child) {
                is Element -> {
                    elementsBefore++
                    slotChars = 0
                }
                is TextNode -> slotChars += child.getWholeText().length
            }
        }
        val elementSteps = mutableListOf<String>()
        var current: Element = parent
        val top = root ?: return null
        while (current !== top) {
            val up = current.parent() as? Element ?: return null
            val step = (up.children().indexOfFirst { it === current } + 1) * 2
            if (step <= 0) return null
            val id = current.id().takeIf { it.isNotEmpty() }
            elementSteps.add(0, if (id != null) "$step[$id]" else "$step")
            current = up
        }
        return "/" + (elementSteps + "${elementsBefore * 2 + 1}:${slotChars + offsetInNode}").joinToString("/")
    }

    private class PathStep(val number: Int, val id: String?)

    private class ParsedPath(val steps: List<PathStep>, val offset: Int)

    private fun parsePath(docPath: String): ParsedPath? {
        val parts = docPath.trim().trimStart('/').split('/').filter { it.isNotEmpty() }
        if (parts.isEmpty()) return null
        var offset = 0
        val steps = parts.mapIndexed { index, rawPart ->
            val part = rawPart.substringBefore('~').substringBefore('@')
            val id = part.substringAfter('[', "").substringBefore(']').substringBefore(';').takeIf { '[' in part && it.isNotEmpty() }
            var numberPart = part.substringBefore('[')
            if (index == parts.lastIndex && ':' in part) {
                val afterColon = part.substringAfter(':').substringBefore('[')
                offset = afterColon.toIntOrNull() ?: return null
                numberPart = numberPart.substringBefore(':')
            }
            PathStep(numberPart.toIntOrNull()?.takeIf { it > 0 } ?: return null, id)
        }
        return ParsedPath(steps, offset)
    }

    private fun abs(value: Long): Long = if (value < 0) -value else value
}

private val NON_TEXT_CONTAINERS = setOf("script", "style", "head", "title", "noscript")

private fun parseChapterForCfi(html: String): Document =
    if (html.contains("http://www.w3.org/1999/xhtml") || html.trimStart().startsWith("<?xml")) {
        Ksoup.parse(html = html, parser = Parser.xmlParser())
    } else {
        Ksoup.parse(html)
    }

private fun readableTextNodes(body: Element): List<TextNode> {
    val out = mutableListOf<TextNode>()
    fun visit(node: Node) {
        when (node) {
            is TextNode -> if (node.getWholeText().isNotBlank()) out += node
            is Element -> if (node.normalName() !in NON_TEXT_CONTAINERS) node.childNodes().forEach(::visit)
        }
    }
    body.childNodes().forEach(::visit)
    return out
}

private fun isInside(node: Node, ancestor: Element): Boolean {
    var current: Node? = node
    while (current != null) {
        if (current === ancestor) return true
        current = current.parent()
    }
    return false
}

/** Whether [a] starts before [b] in document order (an ancestor starts before its descendants). */
private fun precedes(a: Node, b: Node): Boolean {
    if (a === b) return false
    val chainA = ancestry(a)
    val chainB = ancestry(b)
    var i = 0
    while (i < chainA.size && i < chainB.size && chainA[i] === chainB[i]) i++
    if (i == chainA.size) return true
    if (i == chainB.size) return false
    return chainA[i].siblingIndex() < chainB[i].siblingIndex()
}

private fun ancestry(node: Node): List<Node> {
    val chain = ArrayDeque<Node>()
    var current: Node? = node
    while (current != null) {
        chain.addFirst(current)
        current = current.parent()
    }
    return chain
}
