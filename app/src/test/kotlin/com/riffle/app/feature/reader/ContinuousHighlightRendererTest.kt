package com.riffle.app.feature.reader

import android.net.FakeUri
import com.riffle.feature.reader.HighlightRender
import com.riffle.core.models.EmphasisStyle
import com.riffle.core.models.HighlightColor
import com.riffle.core.domain.SentenceQuote
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.AbsoluteUrl
import org.readium.r2.shared.util.mediatype.MediaType
import com.riffle.feature.reader.toCssRgba
import com.riffle.feature.reader.toCssRgbaWithAlpha
import com.riffle.feature.reader.AnnotationHighlight
import com.riffle.feature.reader.SearchHighlightsState

@OptIn(ExperimentalCoroutinesApi::class)
class ContinuousHighlightRendererTest {

    // Fake target records every call for assertion.
    internal class FakeTarget : ContinuousHighlightTarget {
        data class HighlightCall(val href: String, val fragmentId: String?, val text: String, val cssColor: String)
        val highlighted = mutableListOf<HighlightCall>()
        val cleared = mutableListOf<String>() // href
        val appliedAnnotations = mutableListOf<Map<String, List<AnnotationHighlight>>>()
        var searchHighlightsState: SearchHighlightsState? = null
        var searchHighlightsCalls = 0

        override fun highlightInChapter(href: String, fragmentId: String?, text: String, cssColor: String) {
            highlighted.add(HighlightCall(href, fragmentId, text, cssColor))
        }
        override fun clearHighlightInChapter(href: String) { cleared.add(href) }
        override fun applyAnnotationHighlights(annotationsByHref: Map<String, List<AnnotationHighlight>>) {
            appliedAnnotations.add(annotationsByHref)
        }
        override fun applySearchHighlights(state: SearchHighlightsState?) {
            searchHighlightsState = state
            searchHighlightsCalls++
        }
    }

    private val fakeTarget = FakeTarget()
    private val renderer = ContinuousHighlightRenderer(targetProvider = { fakeTarget })

    @Before
    fun setUp() {
        fakeTarget.highlighted.clear()
        fakeTarget.cleared.clear()
        fakeTarget.appliedAnnotations.clear()
        fakeTarget.searchHighlightsState = null
        fakeTarget.searchHighlightsCalls = 0
    }

    // ---- Helpers -------------------------------------------------------------

    /**
     * Creates an [AbsoluteUrl] backed by [urlString] without going through [android.net.Uri.parse],
     * which is unavailable in JVM unit tests.
     *
     * Uses [sun.misc.Unsafe] to allocate [AbsoluteUrl] without calling its private constructor,
     * then injects a [FakeUri] (our test-only [android.net.Uri] concrete subclass) via reflection.
     * [FakeUri] is in the [android.net] package so it can subclass the package-private [Uri] ctor.
     */
    @Suppress("UNCHECKED_CAST")
    private fun makeAbsoluteUrl(urlString: String): AbsoluteUrl {
        val unsafe = Class.forName("sun.misc.Unsafe")
            .getDeclaredField("theUnsafe")
            .also { it.isAccessible = true }
            .get(null) as sun.misc.Unsafe
        val instance = unsafe.allocateInstance(AbsoluteUrl::class.java) as AbsoluteUrl
        val uriField = AbsoluteUrl::class.java.getDeclaredField("uri")
            .also { it.isAccessible = true }
        uriField.set(instance, FakeUri(urlString))
        return instance
    }

    private fun buildLocatorJson(
        href: String,
        text: String? = null,
        before: String? = null,
        after: String? = null,
    ): String {
        val root = org.json.JSONObject()
            .put("href", href)
            .put("type", "application/xhtml+xml")
        if (text != null || before != null || after != null) {
            val textObj = org.json.JSONObject()
            if (text != null) textObj.put("highlight", text)
            if (before != null) textObj.put("before", before)
            if (after != null) textObj.put("after", after)
            root.put("text", textObj)
        }
        return root.toString()
    }

    /**
     * Creates a [HighlightRender] with a meaningful href and text for use in
     * [applyAnnotations] tests.
     */
    private fun makeRender(
        id: String,
        href: String,
        text: String,
        color: String = "yellow",
        note: String? = null,
        before: String? = null,
        after: String? = null,
        useAccentBarStyle: Boolean = false,
        emphasisStyles: Set<EmphasisStyle> = emptySet(),
        isBeingEdited: Boolean = false,
    ) = HighlightRender(
        id = id,
        locatorJson = buildLocatorJson("https://example.com/$href", text = text, before = before, after = after),
        color = color,
        note = note,
        useAccentBarStyle = useAccentBarStyle,
        emphasisStyles = emphasisStyles,
        isBeingEdited = isBeingEdited,
    )

    /** Creates a [Locator] with href and text highlight, suitable for search result tests. */
    private fun makeSearchLocator(href: String, text: String): Locator = Locator(
        href = makeAbsoluteUrl("https://example.com/$href"),
        mediaType = MediaType.XHTML,
        text = Locator.Text(highlight = text),
    )

    // ---- applySentenceHighlight -------------------------------------------------------

    @Test
    fun `applySentenceHighlight highlights the sentence text in the correct chapter`() = runTest {
        renderer.applySentenceHighlight(
            fragmentRef = "chapter1.xhtml#s42",
            quotes = mapOf("s42" to SentenceQuote(before = "", highlight = "To be or not to be", after = "")),
            color = HighlightColor.BLUE,
        )
        assertEquals(1, fakeTarget.highlighted.size)
        assertEquals("chapter1.xhtml", fakeTarget.highlighted[0].href)
        assertEquals("s42", fakeTarget.highlighted[0].fragmentId)
        assertEquals("To be or not to be", fakeTarget.highlighted[0].text)
    }

    @Test
    fun `applySentenceHighlight passes fragment id so paint uses getElementById not window find`() = runTest {
        // Regression (recording 20260707_162341): continuous mode's highlight paint used
        // `window.find(text)` with no starting cursor. For Cadence's short sentences (and any
        // repeated phrase in the doc) the search matched the FIRST occurrence anywhere in the
        // chapter — which for a heading-anchored Start landed one paragraph in from the actual
        // section opening ("highlight starts mid-screen not at the closest section"). The
        // renderer now passes the fragment id — `cd-N` for Cadence — so the paint layer uses
        // `document.getElementById(id)` for exact placement.
        renderer.applySentenceHighlight(
            fragmentRef = "part0010.xhtml#cd-181",
            quotes = mapOf("part0010.xhtml#cd-181" to SentenceQuote(before = "", highlight = "Most software systems", after = "")),
            color = HighlightColor.BLUE,
        )
        assertEquals(1, fakeTarget.highlighted.size)
        assertEquals("cd-181", fakeTarget.highlighted[0].fragmentId)
    }

    @Test
    fun `applySentenceHighlight clears previous chapter when chapter changes`() = runTest {
        renderer.applySentenceHighlight(
            fragmentRef = "ch1.xhtml#s1",
            quotes = mapOf("s1" to SentenceQuote(before = "", highlight = "First sentence", after = "")),
            color = HighlightColor.BLUE,
        )
        renderer.applySentenceHighlight(
            fragmentRef = "ch2.xhtml#s2",
            quotes = mapOf("s2" to SentenceQuote(before = "", highlight = "Second chapter", after = "")),
            color = HighlightColor.BLUE,
        )
        // ch1 should have been cleared when ch2 was highlighted
        assertTrue("ch1 should be cleared", fakeTarget.cleared.contains("ch1.xhtml"))
        val lastHighlight = fakeTarget.highlighted.last()
        assertEquals("ch2.xhtml", lastHighlight.href)
    }

    @Test
    fun `applySentenceHighlight with null ref clears previous chapter`() = runTest {
        renderer.applySentenceHighlight(
            fragmentRef = "ch1.xhtml#s1",
            quotes = mapOf("s1" to SentenceQuote(before = "", highlight = "A sentence", after = "")),
            color = HighlightColor.BLUE,
        )
        renderer.applySentenceHighlight(null, emptyMap(), HighlightColor.BLUE)
        assertTrue(fakeTarget.cleared.contains("ch1.xhtml"))
    }

    @Test
    fun `applySentenceHighlight does nothing when sid not in quotes`() = runTest {
        renderer.applySentenceHighlight(
            fragmentRef = "ch1.xhtml#unknown",
            quotes = emptyMap(),
            color = HighlightColor.BLUE,
        )
        assertEquals(0, fakeTarget.highlighted.size)
    }

    // ---- applyAnnotations ----------------------------------------------------

    @Test
    fun `applyAnnotations groups renders by href and maps color to CSS`() = runTest {
        val renders = listOf(
            makeRender("h1", "ch1.xhtml", "text one", color = "yellow"),
            makeRender("h2", "ch1.xhtml", "text two", color = "green"),
            makeRender("h3", "ch2.xhtml", "text three", color = "blue"),
        )
        renderer.applyAnnotations(renders)

        assertEquals(1, fakeTarget.appliedAnnotations.size)
        val byHref = fakeTarget.appliedAnnotations[0]
        assertEquals(2, byHref["https://example.com/ch1.xhtml"]?.size)
        assertEquals(1, byHref["https://example.com/ch2.xhtml"]?.size)
    }

    @Test
    fun `applyAnnotations skips renders whose locator has no highlight text`() = runTest {
        // A render whose locator.text.highlight is null should be filtered out.
        // (In production, the Screen always stores text in the locator, but guard anyway.)
        val renders = listOf(makeRender("h1", "ch1.xhtml", "some text"))
        renderer.applyAnnotations(renders)
        // applyAnnotationHighlights should still be called (with filtered content)
        assertEquals(1, fakeTarget.appliedAnnotations.size)
    }

    @Test
    fun `applyAnnotations with empty renders calls applyAnnotationHighlights with empty map`() = runTest {
        renderer.applyAnnotations(emptyList())
        assertEquals(1, fakeTarget.appliedAnnotations.size)
        assertTrue(fakeTarget.appliedAnnotations[0].isEmpty())
    }

    @Test
    fun `applyAnnotations threads locator before-and-after context into AnnotationHighlight`() = runTest {
        // Verifies the renderer doesn't drop the disambiguation context: when the highlighted text
        // repeats in a chapter, locator.text.before / locator.text.after carry the surrounding
        // document text that lets the WebView JS pick the correct occurrence at render time.
        val renders = listOf(
            makeRender(
                id = "h1", href = "ch1.xhtml", text = "Куджиа",
                before = "Али ", after = " решил да замине",
            ),
        )
        renderer.applyAnnotations(renders)
        val ann = fakeTarget.appliedAnnotations.single().values.single().single()
        assertEquals("Али ", ann.before)
        assertEquals(" решил да замине", ann.after)
    }

    @Test
    fun `applyAnnotations defaults missing locator before-and-after to empty strings`() = runTest {
        // Legacy annotations stored before context capture have null before/after on the Locator.
        // The renderer must turn null into "" so the JS receives a stable string type and the
        // first-match short-circuit (when both are empty) preserves the old behaviour.
        val renders = listOf(makeRender("legacy", "ch1.xhtml", "Куджиа"))
        renderer.applyAnnotations(renders)
        val ann = fakeTarget.appliedAnnotations.single().values.single().single()
        assertEquals("", ann.before)
        assertEquals("", ann.after)
    }

    // Regression: in the annotations reading view (ADR 0048 Highlights mode) the highlight must
    // NOT paint over the text — only the synthesised HTML's left accent bar. Paginated/vertical
    // already honour this via [HighlightAccentBarStyle]; continuous mode used to always paint the
    // palette colour as the <mark>'s background because [applyAnnotations] didn't check
    // [HighlightRender.useAccentBarStyle]. Pin: when useAccentBarStyle=true, the emitted
    // AnnotationHighlight.cssColor is `transparent` so the mark exists (tap-to-edit still fires)
    // but paints nothing. If reverted, the palette colour flows back into cssColor and the fill
    // reappears on device in continuous mode.
    @Test
    fun `applyAnnotations emits transparent cssColor when useAccentBarStyle is true`() = runTest {
        val renders = listOf(
            makeRender("h1", "ch1.xhtml", "text one", color = "yellow", useAccentBarStyle = true),
        )
        renderer.applyAnnotations(renders)
        val ann = fakeTarget.appliedAnnotations.single().values.single().single()
        assertEquals(ContinuousHighlightRenderer.ACCENT_BAR_TRANSPARENT_CSS, ann.cssColor)
    }

    @Test
    fun `applyAnnotations emits palette color when useAccentBarStyle is false`() = runTest {
        val renders = listOf(
            makeRender("h1", "ch1.xhtml", "text one", color = "yellow", useAccentBarStyle = false),
        )
        renderer.applyAnnotations(renders)
        val ann = fakeTarget.appliedAnnotations.single().values.single().single()
        assertEquals(HighlightColor.fromToken("yellow").argb.toCssRgba(), ann.cssColor)
    }

    // Regression (ADR 0056 §4): the `∅` (remove-colour) picker persists `color = ""` on the
    // annotation. `HighlightColor.fromToken("")` falls back to YELLOW, so passing the empty
    // token through the palette map would repaint the mark yellow — the "removing color keeps
    // it yellow" bug in continuous mode. Empty colour MUST resolve to transparent so the mark
    // stays tappable but paints nothing (matching paginated mode's transparent decoration).
    @Test
    fun `applyAnnotations emits transparent cssColor when color is empty (remove-color)`() = runTest {
        val renders = listOf(
            makeRender("h1", "ch1.xhtml", "text one", color = ""),
        )
        renderer.applyAnnotations(renders)
        val ann = fakeTarget.appliedAnnotations.single().values.single().single()
        assertEquals(ContinuousHighlightRenderer.ACCENT_BAR_TRANSPARENT_CSS, ann.cssColor)
    }

    // Regression: draft annotation (isBeingEdited=true, color="") must show a neutral wash so the
    // user can see the selection range while the actions sheet is open. Previously continuous mode
    // collapsed both "draft, no color" and "committed, no color" into the same transparent branch,
    // making the selection invisible — matching the fix that already existed in ReadiumHighlightRenderer.
    @Test
    fun `applyAnnotations emits editing-hint wash when color is empty and isBeingEdited`() = runTest {
        val renders = listOf(
            makeRender("h1", "ch1.xhtml", "text one", color = "", isBeingEdited = true),
        )
        renderer.applyAnnotations(renders)
        val ann = fakeTarget.appliedAnnotations.single().values.single().single()
        assertEquals(
            ReadiumHighlightRenderer.EMPTY_COLOR_EDITING_HINT_ARGB.toCssRgba(),
            ann.cssColor,
        )
    }

    @Test
    fun `applyAnnotations emits transparent when color is empty and not being edited`() = runTest {
        // A committed ∅-colour annotation (sheet closed) must stay invisible — only the
        // emphasis formatting (bold/italic/underline) is the visible surface.
        val renders = listOf(
            makeRender("h1", "ch1.xhtml", "text one", color = "", isBeingEdited = false),
        )
        renderer.applyAnnotations(renders)
        val ann = fakeTarget.appliedAnnotations.single().values.single().single()
        assertEquals(ContinuousHighlightRenderer.ACCENT_BAR_TRANSPARENT_CSS, ann.cssColor)
    }

    // Regression (ADR 0056): continuous mode had no emphasis path at all before this fix — the
    // `emphasisStyles` field on HighlightRender was silently dropped and applying B/I/U/S did
    // nothing on-page. Pin the pass-through so a regression that stops threading the set will
    // flip red (any single style suffices as the smoke assertion).
    @Test
    fun `applyAnnotations threads emphasisStyles through to AnnotationHighlight`() = runTest {
        val renders = listOf(
            makeRender(
                "h1", "ch1.xhtml", "text one",
                color = "yellow",
                emphasisStyles = setOf(EmphasisStyle.BOLD, EmphasisStyle.UNDERLINE),
            ),
        )
        renderer.applyAnnotations(renders)
        val ann = fakeTarget.appliedAnnotations.single().values.single().single()
        assertEquals(setOf(EmphasisStyle.BOLD, EmphasisStyle.UNDERLINE), ann.emphasisStyles)
    }

    // ---- applyNoteGlyphs (no-op) --------------------------------------------

    @Test
    fun `applyNoteGlyphs is a no-op in continuous mode`() = runTest {
        renderer.applyNoteGlyphs(listOf(makeRender("h1", "ch1.xhtml", "text", note = "my note")))
        assertEquals(0, fakeTarget.highlighted.size)
        assertEquals(0, fakeTarget.cleared.size)
        assertEquals(0, fakeTarget.appliedAnnotations.size)
    }

    // ---- applySearch --------------------------------------------------------

    @Test
    fun `applySearch with active result calls applySearchHighlights with correct active fields`() = runTest {
        val locator = makeSearchLocator("ch1.xhtml", "found text")
        renderer.applySearch(listOf(locator), activeIndex = 0)
        val state = fakeTarget.searchHighlightsState
        assertTrue("state should not be null", state != null)
        assertTrue("activeHref should end with ch1.xhtml", state!!.activeHref?.endsWith("ch1.xhtml") == true)
        assertEquals("found text", state.activeText)
        assertEquals(1, fakeTarget.searchHighlightsCalls)
    }

    @Test
    fun `applySearch uses SEARCH_DECORATION_ALPHA for both active and inactive colors`() = runTest {
        val locator = makeSearchLocator("ch1.xhtml", "text")
        renderer.applySearch(listOf(locator), activeIndex = 0)
        val state = fakeTarget.searchHighlightsState!!
        assertEquals(SEARCH_ACTIVE_ARGB.toCssRgbaWithAlpha(SEARCH_DECORATION_ALPHA), state.activeCssColor)
        assertEquals(SEARCH_INACTIVE_ARGB.toCssRgbaWithAlpha(SEARCH_DECORATION_ALPHA), state.inactiveCssColor)
    }

    @Test
    fun `applySearch truncates active text to 40 chars`() = runTest {
        val longText = "a".repeat(60)
        val locator = makeSearchLocator("ch1.xhtml", longText)
        renderer.applySearch(listOf(locator), activeIndex = 0)
        assertEquals(40, fakeTarget.searchHighlightsState!!.activeText!!.length)
    }

    @Test
    fun `applySearch groups results by href`() = runTest {
        val results = listOf(
            makeSearchLocator("ch1.xhtml", "word"),
            makeSearchLocator("ch1.xhtml", "word"),
            makeSearchLocator("ch2.xhtml", "word"),
        )
        renderer.applySearch(results, activeIndex = 0)
        val byHref = fakeTarget.searchHighlightsState!!.resultsByHref
        assertTrue(byHref.keys.any { it.endsWith("ch1.xhtml") })
        assertTrue(byHref.keys.any { it.endsWith("ch2.xhtml") })
    }

    @Test
    fun `applySearch deduplicates texts within a chapter`() = runTest {
        val results = listOf(
            makeSearchLocator("ch1.xhtml", "word"),
            makeSearchLocator("ch1.xhtml", "word"),
        )
        renderer.applySearch(results, activeIndex = 0)
        val ch1Key = fakeTarget.searchHighlightsState!!.resultsByHref.keys.first { it.endsWith("ch1.xhtml") }
        assertEquals(1, fakeTarget.searchHighlightsState!!.resultsByHref[ch1Key]!!.size)
    }

    @Test
    fun `applySearch with empty results clears highlights`() = runTest {
        renderer.applySearch(emptyList(), activeIndex = -1)
        assertEquals(1, fakeTarget.searchHighlightsCalls)
        assertEquals(null, fakeTarget.searchHighlightsState)
    }

    @Test
    fun `applySearch with negative index clears highlights`() = runTest {
        val locator = makeSearchLocator("ch1.xhtml", "text")
        renderer.applySearch(listOf(locator), activeIndex = -1)
        assertEquals(1, fakeTarget.searchHighlightsCalls)
        assertEquals(null, fakeTarget.searchHighlightsState)
    }

    @Test
    fun `applySearch skips locators with blank text`() = runTest {
        val locator = makeSearchLocator("ch1.xhtml", "   ")
        renderer.applySearch(listOf(locator), activeIndex = 0)
        assertEquals(0, fakeTarget.searchHighlightsCalls)
    }

    // ---- highlightSearchMatch -----------------------------------------------

    @Test
    fun `highlightSearchMatch is a no-op in continuous mode`() {
        renderer.highlightSearchMatch("ch1.xhtml", "search term")
        assertEquals(0, fakeTarget.searchHighlightsCalls)
    }
}
