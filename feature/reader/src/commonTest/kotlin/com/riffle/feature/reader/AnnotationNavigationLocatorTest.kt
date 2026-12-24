package com.riffle.feature.reader

import com.riffle.core.database.AnnotationEntity
import com.riffle.core.models.Annotation
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AnnotationNavigationLocatorTest {

    private fun annotation(
        type: String,
        progression: Double = 0.0,
        fragmentAnchor: String? = null,
        textSnippet: String = "",
        textBefore: String = "",
        textAfter: String = "",
    ) = Annotation(
        id = "a1",
        sourceId = "srv",
        itemId = "item1",
        type = type,
        cfi = "epubcfi(/6/2!/4)",
        color = "yellow",
        note = null,
        textSnippet = textSnippet,
        textBefore = textBefore,
        textAfter = textAfter,
        chapterHref = "ch1.xhtml",
        spineIndex = 0,
        progression = progression,
        bookmarkTitle = "Bookmark",
        createdAt = 0L,
        updatedAt = 0L,
        fragmentAnchor = fragmentAnchor,
    )

    private fun locations(json: LocatorJson) =
        Json.parseToJsonElement(json).jsonObject["locations"]!!.jsonObject

    private fun fragments(json: LocatorJson) =
        locations(json)["fragments"]?.jsonArray?.map { it.jsonPrimitive.content }

    private fun progression(json: LocatorJson) =
        locations(json)["progression"]?.jsonPrimitive?.doubleOrNull

    @Test
    fun `new-style bookmark injects fragment anchor and overrides progression`() {
        val input = """{"href":"ch1.xhtml","type":"application/xhtml+xml","locations":{"cfi":"/4","progression":0.9}}"""
        val out = input.withAnnotationNavigationAnchor(
            annotation(AnnotationEntity.TYPE_BOOKMARK, progression = 0.42, fragmentAnchor = "para-7"),
        )
        assertEquals(listOf("para-7"), fragments(out))
        assertEquals(0.42, progression(out)!!, 1e-9)
        // Other locations fields (the CFI) are preserved.
        assertEquals("/4", locations(out)["cfi"]?.jsonPrimitive?.content)
    }

    @Test
    fun `new-style bookmark at progression zero still trusts the stored value`() {
        val input = """{"href":"ch1.xhtml","type":"application/xhtml+xml","locations":{"progression":0.8}}"""
        val out = input.withAnnotationNavigationAnchor(
            annotation(AnnotationEntity.TYPE_BOOKMARK, progression = 0.0, fragmentAnchor = "para-1"),
        )
        assertEquals(listOf("para-1"), fragments(out))
        assertEquals(0.0, progression(out)!!, 1e-9)
    }

    @Test
    fun `legacy bookmark clears fragments and uses stored progression when positive`() {
        val input = """{"href":"ch1.xhtml","type":"application/xhtml+xml","locations":{"fragments":["section-ch01"],"progression":0.9}}"""
        val out = input.withAnnotationNavigationAnchor(
            annotation(AnnotationEntity.TYPE_BOOKMARK, progression = 0.33, fragmentAnchor = null),
        )
        assertEquals(emptyList(), fragments(out))
        assertEquals(0.33, progression(out)!!, 1e-9)
    }

    @Test
    fun `legacy bookmark at stored progression zero keeps the resolved progression`() {
        val input = """{"href":"ch1.xhtml","type":"application/xhtml+xml","locations":{"fragments":["section-ch01"],"progression":0.75}}"""
        val out = input.withAnnotationNavigationAnchor(
            annotation(AnnotationEntity.TYPE_BOOKMARK, progression = 0.0, fragmentAnchor = null),
        )
        assertEquals(emptyList(), fragments(out))
        assertEquals(0.75, progression(out)!!, 1e-9)
    }

    @Test
    fun `highlight with snippet attaches the text quote anchor`() {
        val input = """{"href":"ch1.xhtml","type":"application/xhtml+xml","locations":{"progression":0.5}}"""
        val out = input.withAnnotationNavigationAnchor(
            annotation(
                AnnotationEntity.TYPE_HIGHLIGHT,
                textSnippet = "the quick brown fox",
                textBefore = "before ",
                textAfter = " after",
            ),
        )
        val text = Json.parseToJsonElement(out).jsonObject["text"]!!.jsonObject
        assertEquals("the quick brown fox", text["highlight"]?.jsonPrimitive?.content)
        assertEquals("before ", text["before"]?.jsonPrimitive?.content)
        assertEquals(" after", text["after"]?.jsonPrimitive?.content)
        // Locations untouched for a highlight.
        assertEquals(0.5, progression(out)!!, 1e-9)
    }

    @Test
    fun `highlight with blank snippet is unchanged`() {
        val input = """{"href":"ch1.xhtml","type":"application/xhtml+xml","locations":{"progression":0.5}}"""
        val out = input.withAnnotationNavigationAnchor(
            annotation(AnnotationEntity.TYPE_HIGHLIGHT, textSnippet = "   "),
        )
        assertEquals(input, out)
    }

    @Test
    fun `null annotation leaves the locator unchanged`() {
        val input = """{"href":"ch1.xhtml","type":"application/xhtml+xml","locations":{"progression":0.5}}"""
        assertEquals(input, input.withAnnotationNavigationAnchor(null))
    }

    @Test
    fun `image annotation leaves the locator unchanged`() {
        val input = """{"href":"ch1.xhtml","type":"application/xhtml+xml","locations":{"progression":0.5}}"""
        val out = input.withAnnotationNavigationAnchor(annotation(AnnotationEntity.TYPE_IMAGE))
        assertEquals(input, out)
    }

    @Test
    fun `href is preserved through enrichment`() {
        val input = """{"href":"OEBPS/ch1.xhtml","type":"application/xhtml+xml","locations":{"progression":0.5}}"""
        val out = input.withAnnotationNavigationAnchor(
            annotation(AnnotationEntity.TYPE_BOOKMARK, progression = 0.1, fragmentAnchor = "p1"),
        )
        assertEquals("OEBPS/ch1.xhtml", Json.parseToJsonElement(out).jsonObject["href"]?.jsonPrimitive?.content)
    }

    @Test
    fun `malformed json is returned unchanged`() {
        val input = "not json"
        assertEquals(input, input.withAnnotationNavigationAnchor(annotation(AnnotationEntity.TYPE_BOOKMARK)))
    }

    @Test
    fun `legacy bookmark with no resolved progression falls back to stored progression`() {
        val input = """{"href":"ch1.xhtml","type":"application/xhtml+xml","locations":{}}"""
        val out = input.withAnnotationNavigationAnchor(
            annotation(AnnotationEntity.TYPE_BOOKMARK, progression = 0.6, fragmentAnchor = null),
        )
        assertEquals(emptyList(), fragments(out))
        assertEquals(0.6, progression(out)!!, 1e-9)
    }

    @Test
    fun `highlight does not add fragments`() {
        val input = """{"href":"ch1.xhtml","type":"application/xhtml+xml","locations":{"progression":0.5}}"""
        val out = input.withAnnotationNavigationAnchor(
            annotation(AnnotationEntity.TYPE_HIGHLIGHT, textSnippet = "x"),
        )
        assertNull(fragments(out))
        assertTrue(out.contains("\"text\""))
    }
}
