package com.riffle.core.domain

import com.fleeksoft.ksoup.Ksoup

/** ksoup-backed [SentenceSpanReader] shared by every target's readaloud path. */
object KsoupSentenceSpanReader : SentenceSpanReader {
    override fun read(html: String): List<SentenceSpan> {
        val doc = try { Ksoup.parse(html) } catch (_: Exception) { return emptyList() }
        return doc.select("span[id]").map { SentenceSpan(id = it.id(), text = it.text()) }
    }
}

