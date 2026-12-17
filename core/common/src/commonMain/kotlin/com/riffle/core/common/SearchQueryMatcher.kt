package com.riffle.core.common

object SearchQueryMatcher {

    // An empty query matches everything; callers that want a blank query to show nothing gate first.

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
