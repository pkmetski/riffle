package com.riffle.feature.reader

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FootnoteResolverTest {

    private fun assertPlain(expected: String, content: FootnoteContent?) {
        assertNotNull(content)
        assertEquals(expected, content.text)
        assertTrue(content.links.isEmpty(), "expected no links, got ${content.links}")
    }

    @Test
    fun `target with epub-type footnote is detected`() {
        val html = """
            <html xmlns:epub="http://www.idpf.org/2007/ops"><body>
              <aside epub:type="footnote" id="fn1"><p>Note one.</p></aside>
            </body></html>
        """.trimIndent()
        val doc = FootnoteResolver.parse(html)
        assertPlain("Note one.", FootnoteResolver.extractFootnoteContent(doc, "fn1"))
    }

    @Test
    fun `target with only class footnote is detected`() {
        val html = """
            <html><body>
              <section><div class="footnote" id="ftn.ch01fn02"><p>Body text.</p></div></section>
            </body></html>
        """.trimIndent()
        val doc = FootnoteResolver.parse(html)
        assertPlain("Body text.", FootnoteResolver.extractFootnoteContent(doc, "ftn.ch01fn02"))
    }

    @Test
    fun `target inside section with epub-type footnotes is detected`() {
        val html = """
            <html xmlns:epub="http://www.idpf.org/2007/ops"><body>
              <section epub:type="footnotes">
                <div id="ftn.ch01fn03"><p>Third note.</p></div>
              </section>
            </body></html>
        """.trimIndent()
        val doc = FootnoteResolver.parse(html)
        assertPlain("Third note.", FootnoteResolver.extractFootnoteContent(doc, "ftn.ch01fn03"))
    }

    @Test
    fun `target with role doc-footnote is detected`() {
        val html = """
            <html><body>
              <div role="doc-footnote" id="dfn1"><p>Aria note.</p></div>
            </body></html>
        """.trimIndent()
        val doc = FootnoteResolver.parse(html)
        assertPlain("Aria note.", FootnoteResolver.extractFootnoteContent(doc, "dfn1"))
    }

    // O'Reilly Atlas EPUBs mark notes with data-type="footnote" inside
    // <div data-type="footnotes">, not epub:type. Before data-type was
    // recognised these tapped through to a page navigation instead of a popup.
    @Test
    fun `target with data-type footnote is detected`() {
        val html = """
            <html><body>
              <div data-type="footnotes">
                <p data-type="footnote" id="idm3"><sup><a href="ch04.html#idm3-marker">3</a></sup> For a detailed presentation on this topic, you can view a recording of Kresten Krab Thorup's talk <a href="http://bit.ly/2m1CvLP">"Riak on Drugs (and the Other Way Around)"</a>.</p>
              </div>
            </body></html>
        """.trimIndent()
        val doc = FootnoteResolver.parse(html)
        val content = FootnoteResolver.extractFootnoteContent(doc, "idm3")
        assertNotNull(content)
        assertTrue(
            content.text.startsWith("3 For a detailed presentation on this topic"),
            "expected note body, got: ${content.text}",
        )
        assertEquals(1, content.links.size)
        assertEquals("http://bit.ly/2m1CvLP", content.links[0].url)
    }

    // The user's constraint: data-type="xref" chapter/figure cross-references
    // must keep navigating, so the resolver must NOT treat them as footnotes.
    @Test
    fun `data-type xref cross-reference is not a footnote`() {
        val html = """
            <html><body>
              <h2 data-type="sect1" id="xref-target">A Section</h2>
            </body></html>
        """.trimIndent()
        val doc = FootnoteResolver.parse(html)
        assertNull(FootnoteResolver.extractFootnoteContent(doc, "xref-target"))
        assertEquals(
            FootnoteResolver.AnchorTarget.CrossReference,
            FootnoteResolver.classifyAnchorTap("ch04.html", mapOf("ch04.html" to doc), "xref-target"),
        )
    }

    @Test
    fun `target with class fn is detected`() {
        val html = """<html><body><p class="fn" id="fn7">Short note.</p></body></html>"""
        val doc = FootnoteResolver.parse(html)
        assertPlain("Short note.", FootnoteResolver.extractFootnoteContent(doc, "fn7"))
    }

    @Test
    fun `target with class footnote-text is detected`() {
        val html = """<html><body><div class="footnote-text" id="n1">Body.</div></body></html>"""
        val doc = FootnoteResolver.parse(html)
        assertPlain("Body.", FootnoteResolver.extractFootnoteContent(doc, "n1"))
    }

    // mdBook-style footnote definitions.
    @Test
    fun `target with class footnote-definition is detected`() {
        val html = """<html><body><div class="footnote-definition" id="d1"><p>Def.</p></div></body></html>"""
        val doc = FootnoteResolver.parse(html)
        assertPlain("Def.", FootnoteResolver.extractFootnoteContent(doc, "d1"))
    }

    @Test
    fun `regular cross-reference target returns null`() {
        val html = """
            <html><body>
              <h2 id="sec1">Section One</h2>
              <p>Some paragraph.</p>
            </body></html>
        """.trimIndent()
        val doc = FootnoteResolver.parse(html)
        assertNull(FootnoteResolver.extractFootnoteContent(doc, "sec1"))
    }

    @Test
    fun `missing target id returns null`() {
        val doc = FootnoteResolver.parse("<html><body><p id=\"x\">Hi</p></body></html>")
        assertNull(FootnoteResolver.extractFootnoteContent(doc, "nope"))
    }

    @Test
    fun `empty footnote body returns null`() {
        val html = """<html><body><div class="footnote" id="fn1"></div></body></html>"""
        val doc = FootnoteResolver.parse(html)
        assertNull(FootnoteResolver.extractFootnoteContent(doc, "fn1"))
    }

    // Regression for Readium 3.0.0's select("#id") bug: O'Reilly ids like
    // ftn.ch01fn01 have a dot, which a CSS selector parses as a class separator.
    @Test
    fun `dotted target id is still found`() {
        val html = """
            <html xmlns:epub="http://www.idpf.org/2007/ops"><body>
              <section epub:type="footnotes">
                <div id="ftn.ch01fn01"><p>Dotted body.</p></div>
              </section>
            </body></html>
        """.trimIndent()
        val doc = FootnoteResolver.parse(html)
        assertPlain("Dotted body.", FootnoteResolver.extractFootnoteContent(doc, "ftn.ch01fn01"))
    }

    @Test
    fun `resolveAnchorTap returns content on cache hit and footnote target`() {
        val html = """
            <html><body>
              <div class="footnote" id="fn1"><p>Body.</p></div>
            </body></html>
        """.trimIndent()
        val cache = mapOf("OEBPS/ch01.html" to FootnoteResolver.parse(html))
        assertEquals(
            "Body.",
            FootnoteResolver.resolveAnchorTap("OEBPS/ch01.html", cache, "fn1")?.text,
        )
    }

    @Test
    fun `resolveAnchorTap strips fragment from current href before lookup`() {
        val html = """<html><body><div class="footnote" id="fn1">x</div></body></html>"""
        val cache = mapOf("OEBPS/ch01.html" to FootnoteResolver.parse(html))
        assertNotNull(
            FootnoteResolver.resolveAnchorTap("OEBPS/ch01.html#somewhere", cache, "fn1"),
        )
    }

    @Test
    fun `resolveAnchorTap returns null on cache miss`() {
        assertNull(
            FootnoteResolver.resolveAnchorTap("OEBPS/ch01.html", emptyMap(), "fn1"),
        )
    }

    @Test
    fun `resolveAnchorTap returns null when no current href`() {
        val cache = mapOf("OEBPS/ch01.html" to FootnoteResolver.parse("<html/>"))
        assertNull(FootnoteResolver.resolveAnchorTap(null, cache, "fn1"))
    }

    @Test
    fun `resolveAnchorTap returns null for non-footnote target`() {
        val html = """<html><body><h2 id="sec1">Section</h2></body></html>"""
        val cache = mapOf("OEBPS/ch01.html" to FootnoteResolver.parse(html))
        assertNull(FootnoteResolver.resolveAnchorTap("OEBPS/ch01.html", cache, "sec1"))
    }

    @Test
    fun `classifyAnchorTap reports a non-footnote in-document target as CrossReference`() {
        val html = """
            <html><body>
              <p>See <a href="#fig41">Figure 4.1</a>.</p>
              <figure id="fig41"><img src="fig41.png"/><figcaption>Figure 4.1</figcaption></figure>
            </body></html>
        """.trimIndent()
        val cache = mapOf("OEBPS/ch08.html" to FootnoteResolver.parse(html))
        assertEquals(
            FootnoteResolver.AnchorTarget.CrossReference,
            FootnoteResolver.classifyAnchorTap("OEBPS/ch08.html", cache, "fig41"),
        )
    }

    @Test
    fun `classifyAnchorTap reports a footnote target as Footnote`() {
        val html = """
            <html xmlns:epub="http://www.idpf.org/2007/ops"><body>
              <aside epub:type="footnote" id="fn1"><p>Note one.</p></aside>
            </body></html>
        """.trimIndent()
        val cache = mapOf("OEBPS/ch08.html" to FootnoteResolver.parse(html))
        assertEquals(
            FootnoteResolver.AnchorTarget.Footnote(FootnoteContent("Note one.")),
            FootnoteResolver.classifyAnchorTap("OEBPS/ch08.html", cache, "fn1"),
        )
    }

    @Test
    fun `classifyAnchorTap reports a missing id as Unresolved`() {
        val html = """<html><body><h2 id="sec1">Section</h2></body></html>"""
        val cache = mapOf("OEBPS/ch08.html" to FootnoteResolver.parse(html))
        assertEquals(
            FootnoteResolver.AnchorTarget.Unresolved,
            FootnoteResolver.classifyAnchorTap("OEBPS/ch08.html", cache, "nope"),
        )
    }

    @Test
    fun `classifyAnchorTap reports an empty-body footnote as CrossReference`() {
        val html = """<html><body><div class="footnote" id="fn1"></div></body></html>"""
        val cache = mapOf("OEBPS/ch08.html" to FootnoteResolver.parse(html))
        assertEquals(
            FootnoteResolver.AnchorTarget.CrossReference,
            FootnoteResolver.classifyAnchorTap("OEBPS/ch08.html", cache, "fn1"),
        )
    }

    @Test
    fun `classifyAnchorTap reports a cold cache as Unresolved`() {
        assertEquals(
            FootnoteResolver.AnchorTarget.Unresolved,
            FootnoteResolver.classifyAnchorTap("OEBPS/ch08.html", emptyMap(), "fig41"),
        )
        assertEquals(
            FootnoteResolver.AnchorTarget.Unresolved,
            FootnoteResolver.classifyAnchorTap(null, emptyMap(), "fig41"),
        )
    }

    // "Influence Without Authority": the in-text reference links to the inner
    // back-reference anchor whose text is just "1.", so we climb to the enclosing
    // note entry and return its body with the marker number preserved.
    @Test
    fun `back-reference marker target resolves to the note body with the number preserved`() {
        val html = """
            <html xmlns:epub="http://www.idpf.org/2007/ops"><body>
              <section epub:type="rearnotes">
                <aside id="en2" class="noteEntry" epub:type="rearnote">
                  <a id="c07-note-0002" href="#backTNT2">1.</a> Kanter, <i>Change Masters</i>.
                </aside>
              </section>
            </body></html>
        """.trimIndent()
        val doc = FootnoteResolver.parse(html)
        assertPlain(
            "1. Kanter, Change Masters.",
            FootnoteResolver.extractFootnoteContent(doc, "c07-note-0002"),
        )
    }

    @Test
    fun `note entry target preserves the leading marker number as plain text`() {
        val html = """
            <html xmlns:epub="http://www.idpf.org/2007/ops"><body>
              <aside id="en2" class="noteEntry" epub:type="rearnote">
                <a id="c07-note-0002" href="#backTNT2">1.</a> Kanter, <i>Change Masters</i>.
              </aside>
            </body></html>
        """.trimIndent()
        val doc = FootnoteResolver.parse(html)
        assertPlain(
            "1. Kanter, Change Masters.",
            FootnoteResolver.extractFootnoteContent(doc, "en2"),
        )
    }

    // Lean Customer Development: the note entry's back-marker links to an in-text
    // noteref that itself carries class="footnote" but sits in prose. We must NOT
    // return "[4]"; null lets the reader navigate to the reference instead.
    @Test
    fun `back-marker resolving to an in-prose noteref is not a footnote`() {
        val html = """
            <html xmlns:epub="http://www.idpf.org/2007/ops"><body>
              <p>Market matters most.<sup>[<a id="ch01fn02" href="#ftn.ch01fn02" class="footnote">4</a>]</sup></p>
              <div class="footnote" id="ftn.ch01fn02">
                <p><sup>[<a href="#ch01fn02" class="para">4</a>] </sup>
                  <a class="ulink" href="http://blog.pmarca.com/x">http://blog.pmarca.com/x</a></p>
              </div>
            </body></html>
        """.trimIndent()
        val doc = FootnoteResolver.parse(html)
        assertNull(FootnoteResolver.extractFootnoteContent(doc, "ch01fn02"))
    }

    @Test
    fun `in-text noteref still resolves to the note body`() {
        val html = """
            <html xmlns:epub="http://www.idpf.org/2007/ops"><body>
              <p>Market matters most.<sup>[<a id="ch01fn02" href="#ftn.ch01fn02" class="footnote">4</a>]</sup></p>
              <div class="footnote" id="ftn.ch01fn02">
                <p><sup>[<a href="#ch01fn02" class="para">4</a>] </sup>
                  <a class="ulink" href="http://blog.pmarca.com/x">http://blog.pmarca.com/x</a></p>
              </div>
            </body></html>
        """.trimIndent()
        val doc = FootnoteResolver.parse(html)
        val content = FootnoteResolver.extractFootnoteContent(doc, "ftn.ch01fn02")
        assertNotNull(content)
        assertEquals("[4] http://blog.pmarca.com/x", content.text)
        assertEquals("http://blog.pmarca.com/x", content.links.single().url)
    }

    @Test
    fun `classifyAnchorTap treats a note back-marker as CrossReference`() {
        val html = """
            <html xmlns:epub="http://www.idpf.org/2007/ops"><body>
              <p>Market matters most.<sup>[<a id="ch01fn02" href="#ftn.ch01fn02" class="footnote">4</a>]</sup></p>
              <div class="footnote" id="ftn.ch01fn02">
                <p><sup>[<a href="#ch01fn02" class="para">4</a>] </sup>
                  <a class="ulink" href="http://blog.pmarca.com/x">http://blog.pmarca.com/x</a></p>
              </div>
            </body></html>
        """.trimIndent()
        val cache = mapOf("OEBPS/ch01.html" to FootnoteResolver.parse(html))
        assertEquals(
            FootnoteResolver.AnchorTarget.CrossReference,
            FootnoteResolver.classifyAnchorTap("OEBPS/ch01.html", cache, "ch01fn02"),
        )
    }

    @Test
    fun `numeric marker wrapped by text brackets is preserved`() {
        val html = """
            <html><body>
              <div class="footnote" id="fn10">[<a href="#ref10">10</a>] KISSmetrics CEO talked.</div>
            </body></html>
        """.trimIndent()
        val doc = FootnoteResolver.parse(html)
        assertPlain(
            "[10] KISSmetrics CEO talked.",
            FootnoteResolver.extractFootnoteContent(doc, "fn10"),
        )
    }

    @Test
    fun `numeric body content is preserved when not a back-reference`() {
        val html = """
            <html xmlns:epub="http://www.idpf.org/2007/ops"><body>
              <aside id="en3" epub:type="rearnote"><p>1984 was a pivotal year.</p></aside>
            </body></html>
        """.trimIndent()
        val doc = FootnoteResolver.parse(html)
        assertPlain(
            "1984 was a pivotal year.",
            FootnoteResolver.extractFootnoteContent(doc, "en3"),
        )
    }

    // Renamed from the comma-bearing JVM name (illegal in Kotlin/Native backticks)
    // when moved to commonTest. See Removed-test trailer on the moving commit.
    @Test
    fun `leading marker kept and trailing up-arrow back-link stripped`() {
        val html = """
            <html xmlns:epub="http://www.idpf.org/2007/ops"><body>
              <div epub:type="footnote" id="note_3-1"><p>
                <a href="#ref_3-1" title="Back to text">[1]</a>
                Ostermalm is a district. Note. <a href="#ref_3-1" title="Back to text">↑</a>
              </p></div>
            </body></html>
        """.trimIndent()
        val doc = FootnoteResolver.parse(html)
        assertPlain(
            "[1] Ostermalm is a district. Note.",
            FootnoteResolver.extractFootnoteContent(doc, "note_3-1"),
        )
    }

    @Test
    fun `non-numeric epub-type backlink is stripped`() {
        val html = """
            <html xmlns:epub="http://www.idpf.org/2007/ops"><body>
              <aside epub:type="footnote" id="fn9"><p>
                Note body. <a epub:type="backlink" href="#ref9">Return</a>
              </p></aside>
            </body></html>
        """.trimIndent()
        val doc = FootnoteResolver.parse(html)
        assertPlain("Note body.", FootnoteResolver.extractFootnoteContent(doc, "fn9"))
    }

    @Test
    fun `adjacent block elements are separated by a space`() {
        val html = """
            <html><body>
              <div class="footnote" id="fn1"><p>First paragraph.</p><p>Second paragraph.</p></div>
            </body></html>
        """.trimIndent()
        val doc = FootnoteResolver.parse(html)
        assertPlain(
            "First paragraph. Second paragraph.",
            FootnoteResolver.extractFootnoteContent(doc, "fn1"),
        )
    }

    @Test
    fun `line break is treated as a separating space`() {
        val html = """
            <html><body>
              <div class="footnote" id="fn1"><p>Line one<br/>Line two</p></div>
            </body></html>
        """.trimIndent()
        val doc = FootnoteResolver.parse(html)
        assertPlain(
            "Line one Line two",
            FootnoteResolver.extractFootnoteContent(doc, "fn1"),
        )
    }

    @Test
    fun `inline elements do not introduce spurious spaces`() {
        val html = """
            <html xmlns:epub="http://www.idpf.org/2007/ops"><body>
              <aside id="en2" epub:type="rearnote">
                <a id="m" href="#b">1.</a> Kanter, <i>Change Masters</i>.
              </aside>
            </body></html>
        """.trimIndent()
        val doc = FootnoteResolver.parse(html)
        assertPlain("1. Kanter, Change Masters.", FootnoteResolver.extractFootnoteContent(doc, "en2"))
    }

    @Test
    fun `class footnotes plural on container is detected`() {
        val html = """
            <html><body>
              <div class="footnotes">
                <div id="fnX"><p>Container plural.</p></div>
              </div>
            </body></html>
        """.trimIndent()
        val doc = FootnoteResolver.parse(html)
        assertPlain("Container plural.", FootnoteResolver.extractFootnoteContent(doc, "fnX"))
    }

    @Test
    fun `external anchor link is preserved with its href and visible-text offsets`() {
        val html = """
            <html><body>
              <div class="footnote" id="fn1"><p>See <a href="https://example.com/study">the study</a> for details.</p></div>
            </body></html>
        """.trimIndent()
        val doc = FootnoteResolver.parse(html)
        val content = FootnoteResolver.extractFootnoteContent(doc, "fn1")
        assertNotNull(content)
        assertEquals("See the study for details.", content.text)
        assertEquals(1, content.links.size)
        val link = content.links.single()
        assertEquals("https://example.com/study", link.url)
        assertEquals("the study", content.text.substring(link.start, link.end))
    }

    @Test
    fun `bare text url is linkified`() {
        val html = """
            <html><body>
              <div class="footnote" id="fn1"><p>Source: http://www.slideshare.net/hnshah/x</p></div>
            </body></html>
        """.trimIndent()
        val doc = FootnoteResolver.parse(html)
        val content = FootnoteResolver.extractFootnoteContent(doc, "fn1")
        assertNotNull(content)
        assertEquals("Source: http://www.slideshare.net/hnshah/x", content.text)
        val link = content.links.single()
        assertEquals("http://www.slideshare.net/hnshah/x", link.url)
        assertEquals("http://www.slideshare.net/hnshah/x", content.text.substring(link.start, link.end))
    }

    @Test
    fun `bare url trailing punctuation is trimmed from the link`() {
        val html = """
            <html><body>
              <div class="footnote" id="fn1"><p>See http://example.com/a.</p></div>
            </body></html>
        """.trimIndent()
        val doc = FootnoteResolver.parse(html)
        val content = FootnoteResolver.extractFootnoteContent(doc, "fn1")
        assertNotNull(content)
        assertEquals("See http://example.com/a.", content.text)
        val link = content.links.single()
        assertEquals("http://example.com/a", link.url)
        assertEquals("http://example.com/a", content.text.substring(link.start, link.end))
    }

    @Test
    fun `url that is already an anchor is not double-linkified`() {
        val html = """
            <html><body>
              <div class="footnote" id="fn1"><p><a href="http://example.com">http://example.com</a></p></div>
            </body></html>
        """.trimIndent()
        val doc = FootnoteResolver.parse(html)
        val content = FootnoteResolver.extractFootnoteContent(doc, "fn1")
        assertNotNull(content)
        assertEquals("http://example.com", content.text)
        assertEquals(1, content.links.size)
        assertEquals("http://example.com", content.links.single().url)
    }

    @Test
    fun `footnoteContent parses raw note html with marker preserved and url linkified`() {
        val noteHtml = "<aside>[<a href=\"#r\">2</a>] See http://example.com/x</aside>"
        val content = FootnoteResolver.footnoteContent(noteHtml)
        assertNotNull(content)
        assertEquals("[2] See http://example.com/x", content.text)
        assertEquals("http://example.com/x", content.links.single().url)
    }

    @Test
    fun `footnoteContent returns null for empty note html`() {
        assertNull(FootnoteResolver.footnoteContent("<aside></aside>"))
    }

    // ── footnoteTargetIds / footnoteIdsJsLiteral (iOS anchor-tap gating) ─────────

    @Test
    fun `footnoteTargetIds includes data-type footnotes and excludes cross-references`() {
        val html = """
            <html><body>
              <p>See <a href="#sec1">a section</a> and note<a href="#idm3">3</a>.</p>
              <h2 data-type="sect1" id="sec1">A Section</h2>
              <figure id="fig1"><img src="x.png"/></figure>
              <div data-type="footnotes">
                <p data-type="footnote" id="idm3">Body of note.</p>
              </div>
            </body></html>
        """.trimIndent()
        val doc = FootnoteResolver.parse(html)
        assertEquals(setOf("idm3"), FootnoteResolver.footnoteTargetIds(doc))
    }

    @Test
    fun `footnoteIdsJsLiteral emits object with escaped keys`() {
        assertEquals("{}", FootnoteResolver.footnoteIdsJsLiteral(emptySet()))
        assertEquals("""{"a":1}""", FootnoteResolver.footnoteIdsJsLiteral(setOf("a")))
        assertEquals(
            """{"a\"b":1}""",
            FootnoteResolver.footnoteIdsJsLiteral(setOf("a\"b")),
        )
    }
}
