import XCTest
import Riffle

// Unit tests for the footnote-callback wiring in ReadiumEpubNavigatorBridge.
//
// The delegate path (navigator(_:shouldNavigateToNoteAt:content:referrer:)) cannot be driven
// directly in a unit test because it requires a live Readium Navigator instance. The bridge
// exposes simulateFootnoteTap(content:) as a test seam that exercises the same stripping and
// dispatch logic. Reverting setFootnoteCallback's storage, removing the stripping regex, or
// deleting the guard/return-false branch would each flip at least one test here red.
final class FootnoteBridgeTests: XCTestCase {

    // The Swift bridge now forwards the raw note HTML; the shared FootnoteResolver (Kotlin) does the
    // stripping AND extracts links, so the old Swift-side regex stripping was retired.
    func testCallbackReceivesRawNoteHtml() {
        let bridge = ReadiumEpubNavigatorBridge()
        var received: String?
        bridge.setFootnoteCallback { text in received = text }

        _ = bridge.simulateFootnoteTap(content: "<aside><p>A footnote <em>here</em>.</p></aside>")

        XCTAssertEqual(received, "<aside><p>A footnote <em>here</em>.</p></aside>",
                       "Raw note HTML must be forwarded for the shared resolver to parse")
    }

    func testReturnsFalseWhenCallbackRegistered() {
        let bridge = ReadiumEpubNavigatorBridge()
        bridge.setFootnoteCallback { _ in }

        let handled = bridge.simulateFootnoteTap(content: "<p>Note</p>")

        XCTAssertFalse(handled,
                       "Must return false (intercept navigation) when a callback is registered")
    }

    func testReturnsTrueWhenNoCallbackRegistered() {
        let bridge = ReadiumEpubNavigatorBridge()

        let handled = bridge.simulateFootnoteTap(content: "<p>Note</p>")

        XCTAssertTrue(handled,
                      "Must return true (allow Readium to navigate) when no callback is registered")
    }

    func testCallbackNotInvokedAfterCleared() {
        let bridge = ReadiumEpubNavigatorBridge()
        var callCount = 0
        bridge.setFootnoteCallback { _ in callCount += 1 }
        bridge.setFootnoteCallback(callback: nil)

        _ = bridge.simulateFootnoteTap(content: "<p>Note</p>")

        XCTAssertEqual(callCount, 0,
                       "Cleared callback must not fire on subsequent footnote taps")
    }

    // The anchor-tap bridge (RiffleFootnoteBridge message handler) forwards the tapped fragment id
    // to the anchorTap callback; the Kotlin side resolves it to a footnote via the shared resolver.
    func testAnchorTapCallbackReceivesFragmentId() {
        let bridge = ReadiumEpubNavigatorBridge()
        var received: String?
        bridge.setAnchorTapCallback { id in received = id }

        bridge.simulateAnchorTap(id: "idm46387401823448")

        XCTAssertEqual(received, "idm46387401823448",
                       "Tapped footnote anchor id must reach the anchorTap callback")
    }

    func testAnchorTapCallbackNotInvokedAfterCleared() {
        let bridge = ReadiumEpubNavigatorBridge()
        var callCount = 0
        bridge.setAnchorTapCallback { _ in callCount += 1 }
        bridge.setAnchorTapCallback(callback: nil)

        bridge.simulateAnchorTap(id: "idm1")

        XCTAssertEqual(callCount, 0,
                       "Cleared anchorTap callback must not fire on subsequent taps")
    }
}
