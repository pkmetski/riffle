package com.riffle.shared.reader

import com.riffle.core.logging.RecordingLogger
import com.riffle.feature.reader.NavigatorEvent
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import platform.UIKit.UIViewController
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Pins the footnote-callback wiring in [ReadiumSwiftNavigator].
 *
 * Readium-Swift calls `EPUBNavigatorDelegate.navigator(_:shouldNavigateToNoteAt:content:referrer:)`
 * when the user taps a `epub:type="noteref"` anchor. The Swift bridge strips the HTML, fires the
 * registered Kotlin callback, and returns `false` so the Readium navigator does not jump to the
 * note location — the `FootnotePopup` composable shows it inline instead.
 *
 * These tests verify the Kotlin side of that seam:
 *  - [ReadiumSwiftNavigator] registers a footnote callback on the bridge during construction.
 *  - Invoking that callback emits [NavigatorEvent.Footnote] on `eventFlow`.
 *  - Closing the navigator clears the callback so later bridge firings are ignored.
 *
 * Reverting the `bridge.setFootnoteCallback { … }` registration in [ReadiumSwiftNavigator], or
 * removing the `is NavigatorEvent.Footnote` branch from the event collector in
 * `IosEpubReaderScreen`, would leave [footnoteCallbackEmitsFootnoteEvent] red.
 */
class ReadiumSwiftNavigatorFootnoteTest {

    private class RecordingBridge : IosEpubNavigatorBridge {
        var footnoteCallback: ((String) -> Unit)? = null
        var anchorTapCallback: ((String) -> Unit)? = null
        var locatorCallback: ((String) -> Unit)? = null
        var resourceHtml: String? = null
        var lastEvaluatedScript: String? = null

        override fun setFootnoteCallback(callback: ((String) -> Unit)?) {
            footnoteCallback = callback
        }

        override fun setAnchorTapCallback(callback: ((String) -> Unit)?) {
            anchorTapCallback = callback
        }

        override fun viewController(): UIViewController = UIViewController()
        override fun openEpub(filePath: String, locatorJson: String?) = Unit
        override fun openSyntheticEpub(dirPath: String, locatorJson: String?) = Unit
        override fun goForward() = Unit
        override fun goBackward() = Unit
        override fun goForwardInstant() = Unit
        override fun goBackwardInstant() = Unit
        override fun goToLocator(locatorJson: String) = Unit
        override fun snapshotLocatorJson(): String? = null
        override fun setLocatorCallback(callback: ((locatorJson: String) -> Unit)?) {
            locatorCallback = callback
        }
        override fun setPageLoadCallback(callback: (() -> Unit)?) = Unit
        override fun setTapCallback(callback: ((TapCoords) -> Unit)?) = Unit
        override fun setErrorCallback(callback: ((message: String) -> Unit)?) = Unit
        override fun setPublicationOpenErrorCallback(callback: ((message: String) -> Unit)?) = Unit
        override fun setItemId(itemId: String) = Unit
        override fun setSelectionCallback(callback: ((selectionJson: String?) -> Unit)?) = Unit
        override fun clearSelection() = Unit
        override fun setDecorationActivatedCallback(callback: ((activationJson: String) -> Unit)?) = Unit
        override fun observeDecorationGroup(group: String) = Unit
        override fun readResourceBase64(href: String, onResult: (String?) -> Unit) = onResult(null)
        override fun readResource(href: String, onResult: (String?) -> Unit) = onResult(resourceHtml)
        override fun evaluateJavaScript(script: String, onResult: (String?) -> Unit) {
            lastEvaluatedScript = script
            onResult(null)
        }
        override fun setFigureTapCallback(callback: ((String) -> Unit)?) = Unit
        override fun setFigureLongPressCallback(callback: ((String) -> Unit)?) = Unit
        override fun disposeNavigator() = Unit
        override fun applyDecorations(decorationsJson: String, group: String) = Unit
        override fun applyContinuousDecorations(decorationsJson: String, group: String) = Unit
        override fun openLazyEpub(shapeJson: String, locatorJson: String?, fetcher: IosLazyChapterFetcher) = Unit
        override fun applyReaderPreferences(preferences: IosReaderPreferences) = Unit
        override fun getTocJson(): String = "[]"
        override fun getSpineJson(): String = """{"hrefs":[],"positionCounts":[]}"""
        override fun scrollByPx(pixels: Int, onResult: (Boolean) -> Unit) = onResult(true)
        override fun startSearch(query: String, onBatch: ((String) -> Unit)?, onDone: (() -> Unit)?) = Unit
        override fun cancelSearch() = Unit
        override fun setRiffleUrlCallback(callback: ((String) -> Unit)?) = Unit
        override fun setInternalLinkCallback(callback: ((String, String) -> Unit)?) = Unit
        override fun setScrollStartCallback(callback: (() -> Unit)?) = Unit
        override fun setPullMoveCallback(callback: ((dy: Float, nowMs: Long) -> Unit)?) = Unit
        override fun setPullResetCallback(callback: (() -> Unit)?) = Unit
        override fun setPullGestureEnabled(enabled: Boolean) = Unit
    }

    @Test
    fun footnoteCallbackEmitsFootnoteEvent() = runTest {
        val bridge = RecordingBridge()
        val navigator = ReadiumSwiftNavigator(bridge, RecordingLogger())

        val deferred = async { navigator.eventFlow.first { it is NavigatorEvent.Footnote } }
        yield() // let the async collector subscribe before the callback fires
        bridge.footnoteCallback?.invoke("A stripped footnote")

        val event = deferred.await()
        assertIs<NavigatorEvent.Footnote>(event)
        assertEquals("A stripped footnote", event.content.text)
    }

    @Test
    fun footnoteCallbackExtractsLinksFromRawNoteHtml() = runTest {
        val bridge = RecordingBridge()
        val navigator = ReadiumSwiftNavigator(bridge, RecordingLogger())

        val deferred = async { navigator.eventFlow.first { it is NavigatorEvent.Footnote } }
        yield()
        bridge.footnoteCallback?.invoke(
            "<aside>See <a href=\"https://example.com/x\">the study</a>.</aside>",
        )

        val event = deferred.await()
        assertIs<NavigatorEvent.Footnote>(event)
        assertEquals("See the study.", event.content.text)
        assertEquals("https://example.com/x", event.content.links.single().url)
    }

    // The O'Reilly data-type footnote path: on resource load the navigator pushes the footnote
    // id set to the WebView, and a later anchor tap on one of those ids emits a rich Footnote.
    @Test
    fun anchorTapOnDataTypeFootnoteEmitsFootnoteEvent() = runTest {
        val bridge = RecordingBridge()
        bridge.resourceHtml = """
            <html><body>
              <p>See <a href="#sec1">a section</a> and note<a href="#idm3">3</a>.</p>
              <h2 data-type="sect1" id="sec1">A Section</h2>
              <div data-type="footnotes">
                <p data-type="footnote" id="idm3">Body of note.</p>
              </div>
            </body></html>
        """.trimIndent()
        val navigator = ReadiumSwiftNavigator(bridge, RecordingLogger())

        // Arriving at the resource pushes the footnote id set and caches the parsed doc.
        bridge.locatorCallback?.invoke(
            """{"href":"OEBPS/ch04.html","type":"application/xhtml+xml","locations":{"progression":0.0}}""",
        )
        assertTrue(
            bridge.lastEvaluatedScript?.contains("\"idm3\":1") == true,
            "footnote id must be pushed to the WebView; got ${bridge.lastEvaluatedScript}",
        )
        // Cross-reference ids must NOT be pushed — they keep navigating.
        assertFalse(
            bridge.lastEvaluatedScript?.contains("sec1") == true,
            "cross-reference id must not be in the footnote set",
        )

        val deferred = async { navigator.eventFlow.first { it is NavigatorEvent.Footnote } }
        yield()
        bridge.anchorTapCallback?.invoke("idm3")

        val event = deferred.await()
        assertIs<NavigatorEvent.Footnote>(event)
        assertEquals("Body of note.", event.content.text)
    }

    @Test
    fun closeRegistersNullFootnoteCallback() {
        val bridge = RecordingBridge()
        val navigator = ReadiumSwiftNavigator(bridge, RecordingLogger())

        navigator.close()

        kotlin.test.assertNull(
            bridge.footnoteCallback,
            "close() must clear the footnote callback to prevent leaks"
        )
    }
}
