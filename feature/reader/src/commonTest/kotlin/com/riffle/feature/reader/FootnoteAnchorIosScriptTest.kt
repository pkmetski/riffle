package com.riffle.feature.reader

import kotlin.test.Test
import kotlin.test.assertTrue

class FootnoteAnchorIosScriptTest {

    private val js = FOOTNOTE_ANCHOR_IOS_INSTALL_SCRIPT

    @Test
    fun `listener registers in the capture phase`() {
        val pattern = Regex(
            """addEventListener\(\s*['"]click['"]\s*,.+?,\s*true\s*\)""",
            RegexOption.DOT_MATCHES_ALL,
        )
        assertTrue(pattern.containsMatchIn(js), "must register a capture-phase click listener")
    }

    // The constraint: only footnote ids are intercepted; everything else navigates.
    @Test
    fun `listener only intercepts ids present in the pushed footnote set`() {
        assertTrue(js.contains("window.__riffleFootnoteIds"), "must gate on the pushed id set")
        assertTrue(js.contains("hasOwnProperty"), "must use hasOwnProperty so inherited keys never match")
        assertTrue(js.contains("preventDefault"), "must preventDefault for footnotes")
        assertTrue(js.contains("stopPropagation"), "must stopPropagation for footnotes")
    }

    @Test
    fun `listener posts the tapped id to the native bridge`() {
        assertTrue(
            js.contains("window.webkit.messageHandlers.$FOOTNOTE_ANCHOR_IOS_BRIDGE_NAME.postMessage"),
            "must post the id to the WKScriptMessageHandler",
        )
    }

    @Test
    fun `listener normalises tagName case and decodes the fragment`() {
        assertTrue(js.contains("toLowerCase"), "XHTML tag names are lowercase")
        assertTrue(js.contains("decodeURIComponent"), "percent-encoded ids must match raw DOM ids")
    }

    @Test
    fun `listener is idempotent per document`() {
        assertTrue(js.contains("__riffleFootnoteListenerInstalled"))
    }
}
