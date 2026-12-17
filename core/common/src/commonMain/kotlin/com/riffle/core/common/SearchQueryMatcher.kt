package com.riffle.core.common

/**
 * Shared search-matching contract used by every library and source search surface.
 *
 * A query matches an item when *all* of its whitespace-separated words are present, each word
 * found (case-insensitive, as a substring) in *at least one* of the item's provided fields. Blank
 * or null fields are ignored, so a source that only exposes title/author still matches on what it
 * has. An empty query matches everything; callers that want a blank query to show nothing gate on
 * that before calling.
 */
object SearchQueryMatcher {

    private val WHITESPACE = Regex("\\s+")

    fun words(query: String): List<String> =
        query.trim().lowercase().split(WHITESPACE).filter { it.isNotEmpty() }

    fun matchesAllWords(words: List<String>, fields: List<String?>): Boolean {
        if (words.isEmpty()) return true
        val haystacks = fields.mapNotNull { field -> field?.takeIf { it.isNotBlank() }?.lowercase() }
        if (haystacks.isEmpty()) return false
        return words.all { word -> haystacks.any { it.contains(word) } }
    }

    fun matches(query: String, fields: List<String?>): Boolean =
        matchesAllWords(words(query), fields)
}
