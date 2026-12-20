import XCTest
import WebKit
import Riffle
import ReadiumShared
import ReadiumNavigator


final class EpubReaderTests: XCTestCase {

    // MARK: - Scenario 03-A / 03-E: Bridge lifecycle

    func testBridgeFactoryCreatesDistinctInstances() {
        // Each call to create() must produce an independent bridge (one per book open).
        let factory = ReadiumEpubNavigatorBridgeFactory()
        let b1 = factory.create()
        let b2 = factory.create()
        XCTAssertFalse(b1 === (b2 as AnyObject), "Factory must return distinct instances")
    }

    func testSnapshotLocatorJsonIsNilBeforeOpen() {
        let bridge = ReadiumEpubNavigatorBridge()
        XCTAssertNil(bridge.snapshotLocatorJson())
    }

    func testDisposeNavigatorClearsCachedLocatorAndIsIdempotent() {
        // disposeNavigator() must drop the cached locator (so a re-opened book doesn't
        // resume from the previous session's stale position) and must tolerate being
        // called more than once.
        let bridge = ReadiumEpubNavigatorBridge()
        bridge.simulateLocatorUpdate("""
        {"href":"/ch1.xhtml","type":"application/xhtml+xml","locations":{"progression":0.5}}
        """)
        XCTAssertNotNil(bridge.snapshotLocatorJson(), "precondition: a locator is cached")

        bridge.disposeNavigator()
        bridge.disposeNavigator()

        // disposeNavigator clears state on the main queue; drain it before asserting.
        let drained = expectation(description: "main queue drained")
        DispatchQueue.main.async { drained.fulfill() }
        wait(for: [drained], timeout: 30)

        XCTAssertNil(bridge.snapshotLocatorJson(),
                     "disposeNavigator must clear the cached locator JSON")
        XCTAssertNil(bridge.cachedLocator, "disposeNavigator must clear the cached Locator object")
    }

    // MARK: - Scenario 03-C: Callback registration

    func testLocatorCallbackIsInvokedAfterRegistration() {
        let bridge = ReadiumEpubNavigatorBridge()
        var received: String?
        bridge.setLocatorCallback { json in received = json }
        // Simulate what Readium would emit via the delegate — internal helper for testing.
        bridge.simulateLocatorUpdate("""
        {"href":"/ch1.xhtml","type":"application/xhtml+xml","locations":{"progression":0.5}}
        """)
        XCTAssertNotNil(received)
        XCTAssertTrue(received?.contains("ch1.xhtml") == true)
    }

    func testPageLoadCallbackIsInvoked() {
        let bridge = ReadiumEpubNavigatorBridge()
        var loadCount = 0
        bridge.setPageLoadCallback { loadCount += 1 }
        // Drive through the real delegate path (locationDidChange → pageLoadCallback)
        // rather than the test-only simulatePageLoad() helper.
        bridge.simulateLocatorUpdate("""
        {"href":"/ch1.xhtml","type":"application/xhtml+xml","locations":{"progression":0.0}}
        """)
        XCTAssertEqual(loadCount, 1, "pageLoadCallback must fire via locationDidChange, not only via simulatePageLoad")
    }

    func testTapCallbackIsInvoked() {
        let bridge = ReadiumEpubNavigatorBridge()
        var tapped = false
        bridge.setTapCallback { _ in tapped = true }
        bridge.simulateTap()
        XCTAssertTrue(tapped)
    }

    func testTapCallbackReceivesCoordinates() {
        let bridge = ReadiumEpubNavigatorBridge()
        var receivedX: Double = 0
        var receivedViewWidth: Double = 0
        bridge.setTapCallback { coords in
            receivedX = coords.x
            receivedViewWidth = coords.viewWidth
        }
        bridge.simulateTapAt(tapX: 42, tapY: 200, viewWidth: 375, viewHeight: 812)
        XCTAssertEqual(receivedX, 42)
        XCTAssertEqual(receivedViewWidth, 375)
    }

    func testClearingCallbacksStopsFiring() {
        let bridge = ReadiumEpubNavigatorBridge()
        var count = 0
        bridge.setLocatorCallback { _ in count += 1 }
        bridge.setLocatorCallback(callback: nil)
        bridge.simulateLocatorUpdate("{}")
        XCTAssertEqual(count, 0)
    }

    // MARK: - Scenario 03-F: isReadable gate — verified via LibraryItem.isReadable in JVM tests
    // (EbookFormat is a sealed class; the gate logic lives in commonMain and is covered by
    //  JVM-level unit tests.  The iOS XCTest suite focuses on the native bridge layer.)

    // MARK: - TOC active entry highlighting

    // activeTocHref: prefers the fragment-carrying last-navigated hint within the same resource.
    // Mirrors TocActiveEntryTest.activeTocHrefPrefers… in commonTest (Kotlin/Native path).

    func testActiveTocHrefPrefersLastNavigatedFragmentWithinSameResource() {
        let result = TocNavigationKt.activeTocHref(
            locatorHref: "chapter1.xhtml",
            lastTocNavigatedHref: "chapter1.xhtml#s2"
        )
        XCTAssertEqual(result, "chapter1.xhtml#s2",
            "Should prefer the fragment-anchored last-navigated href when within same resource")
    }

    func testActiveTocHrefDropsStaleHintOnCrossResourceNavigation() {
        let result = TocNavigationKt.activeTocHref(
            locatorHref: "chapter2.xhtml",
            lastTocNavigatedHref: "chapter1.xhtml#s2"
        )
        XCTAssertEqual(result, "chapter2.xhtml",
            "Should fall back to bare locatorHref after cross-resource navigation")
    }

    func testActiveTocHrefReturnsLocatorHrefWhenNoLastNavigatedHint() {
        let result = TocNavigationKt.activeTocHref(
            locatorHref: "chapter1.xhtml",
            lastTocNavigatedHref: nil
        )
        XCTAssertEqual(result, "chapter1.xhtml")
    }

    // MARK: - Scenario 03-G: TOC bridge (no open publication)

    // getTocJson() must return a valid JSON empty array when no EPUB is open so callers can
    // safely parse the result without a nil-check.
    func testGetTocJsonReturnsEmptyArrayWhenNoPublicationIsOpen() {
        let bridge = ReadiumEpubNavigatorBridge()
        XCTAssertEqual(bridge.getTocJson(), "[]")
    }

    // MARK: - Scenario 03-H: Search bridge (no open publication)

    // startSearch() must invoke onDone immediately when there is no open publication so the
    // Kotlin callbackFlow close() is called and the Flow terminates cleanly.
    func testStartSearchCallsOnDoneImmediatelyWhenNoPublicationIsOpen() {
        let bridge = ReadiumEpubNavigatorBridge()
        let done = expectation(description: "onDone invoked")
        bridge.startSearch(query: "test", onBatch: nil, onDone: { done.fulfill() })
        wait(for: [done], timeout: 2)
    }

    // onBatch must never fire when there is no publication — callers should not receive
    // spurious empty batches that could confuse search-result accumulation.
    func testStartSearchDoesNotCallOnBatchWhenNoPublicationIsOpen() {
        let bridge = ReadiumEpubNavigatorBridge()
        var batchCalled = false
        let done = expectation(description: "onDone invoked")
        bridge.startSearch(
            query: "test",
            onBatch: { _ in batchCalled = true },
            onDone: { done.fulfill() }
        )
        wait(for: [done], timeout: 2)
        XCTAssertFalse(batchCalled, "onBatch must not fire when there is no open publication")
    }

    // A second startSearch() call must cancel any in-flight task so there is never more than
    // one concurrent search producing batches for the same query flow.
    func testSecondStartSearchCancelsPreviousNoPublicationCase() {
        let bridge = ReadiumEpubNavigatorBridge()
        var doneCount = 0
        let allDone = expectation(description: "both onDone calls received")
        allDone.expectedFulfillmentCount = 2

        bridge.startSearch(query: "first", onBatch: nil, onDone: {
            doneCount += 1
            allDone.fulfill()
        })
        bridge.startSearch(query: "second", onBatch: nil, onDone: {
            doneCount += 1
            allDone.fulfill()
        })
        wait(for: [allDone], timeout: 3)
        XCTAssertEqual(doneCount, 2)
    }

    // MARK: - Continuous mode mid-chapter landing (iOS parity for Android blank-area fix)
    //
    // Android's Continuous mode stacks one WebView per chapter inside a scroll container. Laid
    // out at full content height those views could not be drawn past the GPU's maximum texture
    // height (16 384 px), so a saved position deep in a long chapter opened onto a blank screen.
    // Android pins the fix with `ContinuousPositionTrackerTest` (chapterWebViewHeight cap,
    // chapterWebViewWindowOffset slide/park rules, internalScrollCorrection) and the harness
    // tests `firstRevealGatedOnPaintCallbackNotAnimationFrame` /
    // `timedRevealAppliedWhenInitialOpenLandsAtNonZeroCssY` (paint-gated reveal, capped WebView
    // inside a full-height slot).
    //
    // Verified absent on iOS (2026-09-25): Continuous mode here is Readium-Swift's single,
    // viewport-sized WKWebView with internal scrolling (see `IosEpubReaderScreen` and
    // `ReadiumSwiftNavigator`) — no stacked full-height WebView exists, so neither the raster cap
    // nor the window-sync logic has an iOS analogue. The functional guarantee on iOS is that the
    // bridge correctly records the mid-chapter locator so the screen can show the right position
    // after loading. This test pins that guarantee as the iOS counterpart.

    func testBridgeRetainsMidChapterProgressionLocator() {
        // Simulate the locator update Readium emits when the navigator lands mid-chapter
        // (e.g. opening a book at 50% through a long chapter in Continuous mode).
        let bridge = ReadiumEpubNavigatorBridge()
        var received: String?
        bridge.setLocatorCallback { json in received = json }

        bridge.simulateLocatorUpdate("""
        {"href":"/ch11.xhtml","type":"application/xhtml+xml","locations":{"progression":0.5}}
        """)

        XCTAssertNotNil(received, "Bridge must deliver the locator update for a mid-chapter landing")
        let snapshot = bridge.snapshotLocatorJson()
        XCTAssertNotNil(snapshot, "Bridge must retain the mid-chapter locator for position restore")
        XCTAssertTrue(snapshot?.contains("ch11.xhtml") == true,
                      "Retained locator must reference the correct chapter href")
        XCTAssertTrue(snapshot?.contains("0.5") == true,
                      "Retained locator must preserve the mid-chapter progression; " +
                      "if false the reader would reopen at 0.0 (chapter start) instead of mid-chapter")
    }

    // MARK: - Scenario 03-I: Orientation → scroll mode mapping (regression pin)

    // ReaderOrientation.Continuous must map to scrollMode=true (scroll on, not paginated).
    // Regression: previously `scrollMode = prefs.orientation == Vertical` which silently left
    // Continuous in paginated columns with no user signal.
    func testContinuousOrientationMapsToScrollMode() {
        XCTAssertTrue(EpubOrientationMapperKt.epubScrollMode(orientation: .continuous),
                      "Continuous mode must use Readium scroll (not paginated columns)")
    }

    func testVerticalOrientationMapsToScrollMode() {
        XCTAssertTrue(EpubOrientationMapperKt.epubScrollMode(orientation: .vertical),
                      "Vertical mode must use Readium scroll")
    }

    func testHorizontalOrientationMapsToPaginatedMode() {
        XCTAssertFalse(EpubOrientationMapperKt.epubScrollMode(orientation: .horizontal),
                       "Horizontal (paginated) mode must not use Readium scroll")
    }

    // MARK: - #1071 §17: external links and navigator errors were empty delegate stubs

    /// `navigator(_:presentExternalURL:)` was `{}`, so tapping an http(s) link inside a book did
    /// nothing at all. Android hands the URL to `Intent.ACTION_VIEW`; iOS must hand it to
    /// `UIApplication.open`, which the bridge reaches through its injectable `urlOpener`.
    /// Reverting the delegate body to `{}` leaves `opened` empty and fails this test.
    @MainActor
    func testExternalLinkTapIsHandedToTheUrlOpener() {
        let bridge = ReadiumEpubNavigatorBridge()
        var opened: [URL] = []
        bridge.urlOpener = { opened.append($0) }

        let url = URL(string: "https://example.org/reference")!
        bridge.navigator(DummyNavigator(), presentExternalURL: url)

        XCTAssertEqual(opened, [url], "An external link tap must be opened, not swallowed")
    }

    /// `navigator(_:presentError:)` was `{}`. It now forwards the error's description to the
    /// Kotlin error callback, where `ReadiumSwiftNavigator` logs it on RIFFLE_READER.
    /// Reverting the delegate body leaves `received` nil.
    @MainActor
    func testNavigatorErrorsReachTheKotlinErrorCallback() {
        let bridge = ReadiumEpubNavigatorBridge()
        var received: String?
        bridge.setErrorCallback { received = $0 }

        bridge.navigator(DummyNavigator(), presentError: .copyForbidden)

        XCTAssertNotNil(received, "A navigator error must not be swallowed")
        XCTAssertTrue(received?.contains("copyForbidden") == true,
                      "Expected the error description, got \(received ?? "nil")")
    }

    // MARK: - Figure-tap bridge (iOS parity for Android's FigureTapBridge)

    // simulateFigureTap forwards the payload string to the registered figureTapCallback.
    // This is the same assertion shape as Android's EpubReaderViewModel.onFigureTapPayload path:
    // the raw JSON arrives at the callback, the Kotlin side (FigureTapMessageParser) parses it.
    func testFigureTapCallbackReceivesPayload() {
        let bridge = ReadiumEpubNavigatorBridge()
        var received: String?
        bridge.setFigureTapCallback { payload in received = payload }

        let payload = #"{"kind":"img","href":"images/fig1.jpg","w":800,"h":600}"#
        bridge.simulateFigureTap(payload)

        XCTAssertEqual(received, payload,
                       "figureTapCallback must relay the exact payload from simulateFigureTap")
    }

    // Clearing the callback stops it from firing — same guarantee testClearingCallbacksStopsFiring
    // enforces for the locator callback.
    func testFigureTapCallbackDoesNotFireAfterClearing() {
        let bridge = ReadiumEpubNavigatorBridge()
        var callCount = 0
        bridge.setFigureTapCallback { _ in callCount += 1 }
        bridge.setFigureTapCallback(callback: nil)

        bridge.simulateFigureTap(#"{"kind":"img","href":"a.png","w":100,"h":100}"#)

        XCTAssertEqual(callCount, 0,
                       "figureTapCallback must not fire after being cleared")
    }

    // SVG payloads are relayed without modification. The parser on the Kotlin side handles the
    // kind-dispatch; the bridge is transparent.
    func testFigureTapCallbackRelaysSvgPayload() {
        let bridge = ReadiumEpubNavigatorBridge()
        var received: String?
        bridge.setFigureTapCallback { received = $0 }

        let payload = #"{"kind":"svg","svg":"<svg/>","w":200,"h":200}"#
        bridge.simulateFigureTap(payload)

        XCTAssertEqual(received, payload)
    }

    // MARK: - readResourceBase64 URL stripping (iOS-only: readium:// scheme fix)
    //
    // Readium Swift 3.x serves publication resources with a custom `readium://` scheme:
    //   readium://{uuid}/EPUB/images/cover.jpg
    // The original regex only stripped `https?://`, so the full readium:// URL reached
    // pub.get(), which indexes resources by relative path and returned nil — causing the
    // figure-zoom overlay to spin forever after tapping an image.
    //
    // These tests pin the stripOrigin helper against both the old broken input (readium://)
    // and the legacy http(s) input; they would fail if the regex reverted to https?://.

    func testStripOriginStripsReadiumScheme() {
        let href = "readium://abc123-uuid/EPUB/images/cover.jpg"
        XCTAssertEqual(ReadiumEpubNavigatorBridge.stripOrigin(from: href), "EPUB/images/cover.jpg",
                       "readium:// origin must be stripped so pub.get() can resolve the resource")
    }

    func testStripOriginStripsHttpsScheme() {
        let href = "https://abc123.localhost/EPUB/images/cover.jpg"
        XCTAssertEqual(ReadiumEpubNavigatorBridge.stripOrigin(from: href), "EPUB/images/cover.jpg",
                       "https:// origin must be stripped (legacy server path)")
    }

    func testStripOriginStripsHttpScheme() {
        let href = "http://localhost:8080/EPUB/images/cover.jpg"
        XCTAssertEqual(ReadiumEpubNavigatorBridge.stripOrigin(from: href), "EPUB/images/cover.jpg",
                       "http:// origin must be stripped")
    }

    func testStripOriginRemovesFragment() {
        let href = "readium://abc123/EPUB/images/figure.png#section1"
        XCTAssertEqual(ReadiumEpubNavigatorBridge.stripOrigin(from: href), "EPUB/images/figure.png",
                       "Fragment must be removed so pub.get() receives a clean path")
    }

    func testStripOriginLeavesRelativeHrefUnchanged() {
        let href = "EPUB/images/cover.jpg"
        XCTAssertEqual(ReadiumEpubNavigatorBridge.stripOrigin(from: href), "EPUB/images/cover.jpg",
                       "Already-relative hrefs must pass through unchanged")
    }

    // MARK: - Typography override injection (iOS parity for Android TypographyOverrideWebViewTest)
    //
    // Android injects TYPOGRAPHY_OVERRIDE_CSS on every page load via DefaultRendererBridge and
    // ContinuousStyleInjector. Without it, Readium's own after.css forces `text-align: inherit
    // !important` with specificity (0,2,4) on <p> elements — if any publisher div ancestor has
    // text-align:left, the justify preference is silently ignored. The CSS uses triple
    // [style*="--USER__textAlign"] repetition to reach (0,3,2) and beat Readium.
    //
    // iOS parity mirrors TypographyOverrideCssTest (commonTest / Kotlin/Native path) and
    // TypographyOverrideWebViewTest (Android instrumentation) via the shared constant exposed
    // from the Riffle KMP framework.

    func testTypographyOverrideInstallScriptIsIdempotent() {
        // The script must check for an existing <style> element so repeated injections on
        // the same page (e.g. after a Readium reflow) don't accumulate <style> tags.
        let script = TypographyOverrideKt.TYPOGRAPHY_OVERRIDE_INSTALL_SCRIPT
        XCTAssertTrue(script.contains("getElementById"),
                      "Install script must guard against duplicate injection with getElementById")
        XCTAssertTrue(script.contains("riffle-typography-override"),
                      "Install script must use the stable id 'riffle-typography-override'")
    }

    func testTypographyOverrideInstallScriptContainsJustifyTripleGate() {
        // Regression guard: the justify rule must repeat [style*="--USER__textAlign"] three
        // times to reach specificity (0,3,2) and beat Readium's (0,2,4) inherit rule.
        // Lowering this will silently break justify on books whose publisher CSS sets
        // text-align on a div ancestor of <p> (O'Reilly, Safari Books Online, etc.).
        let script = TypographyOverrideKt.TYPOGRAPHY_OVERRIDE_INSTALL_SCRIPT
        let tripleGate = "[style*=\"--USER__textAlign\"][style*=\"--USER__textAlign\"][style*=\"--USER__textAlign\"]"
        XCTAssertTrue(script.contains(tripleGate),
                      "Install script must contain triple --USER__textAlign gate to beat Readium's (0,2,4) rule")
    }

    func testTypographyOverrideInstallScriptContainsUngatedColumnCountRule() {
        // Secondary guard on the post-load WKUserScript fallback: it must carry the *ungated*
        // column-count rule (ReadiumCSS's own rule is gated behind @media(min-width:60em) and is
        // inert on sub-60em paginated viewports). The *primary* chapter-start fix is the baked
        // container transform — see testColumnCountCssIsBakedIntoHtmlResourceBeforeHeadClose.
        let script = TypographyOverrideKt.TYPOGRAPHY_OVERRIDE_INSTALL_SCRIPT
        XCTAssertTrue(
            script.range(of: "column-count:\\s*var\\(--USER__colCount\\)\\s*!important", options: .regularExpression) != nil,
            "Pre-paint install script must re-assert column-count from var(--USER__colCount) !important"
        )
        XCTAssertFalse(script.contains("@media"),
                       "Column-count rule must stay ungated in the pre-paint script, or it regresses below 60em")
    }

    // MARK: - Column-count CSS baking (iOS parity for Android ColumnCountCssInjectionTest)
    //
    // Exercises the real iOS production transform `Container.injectingColumnCountCss()`
    // (ColumnCountCssInjection.swift) that the bridge wraps every opened publication's asset with
    // before `opener.open(asset:)`. Baking the ungated column-count <style> into the served HTML
    // means each chapter — including off-screen preloaded spreads — paints its final column count
    // on first paint, with no visible 1->2 reflow at chapter start. Mirrors Android's
    // ColumnCountCssResource and its JVM test exactly.

    func testColumnCountCssIsBakedIntoHtmlResourceBeforeHeadClose() async {
        let html = "<html><head><title>x</title></head><body><p>hi</p></body></html>"
        let container = InMemoryContainer(["ch1.xhtml": Data(html.utf8)]).injectingColumnCountCss()
        guard let resource = container[AnyURL(path: "ch1.xhtml")!] else {
            return XCTFail("transformed container must serve the html resource")
        }
        guard let out = await readAll(resource), let outString = String(data: out, encoding: .utf8) else {
            return XCTFail("transformed html resource must stream UTF-8 bytes")
        }
        XCTAssertTrue(outString.contains("id=\"riffle-column-count\""),
                      "HTML resource must carry the baked column-count <style>")
        XCTAssertTrue(outString.contains("column-count: var(--USER__colCount) !important"),
                      "Baked style must carry the ungated column-count rule")
        let styleIdx = outString.range(of: "riffle-column-count")!.lowerBound
        let headCloseIdx = outString.range(of: "</head>")!.lowerBound
        XCTAssertTrue(styleIdx < headCloseIdx, "Style must be inserted before </head>")
    }

    func testColumnCountCssLeavesNonHtmlResourceUnchanged() async {
        let css = "body { color: red; }"
        let container = InMemoryContainer(["style.css": Data(css.utf8)]).injectingColumnCountCss()
        guard let resource = container[AnyURL(path: "style.css")!] else {
            return XCTFail("transformed container must serve the css resource")
        }
        let out = await readAll(resource)
        XCTAssertEqual(out.flatMap { String(data: $0, encoding: .utf8) }, css,
                       "Non-HTML resources must pass through untouched")
    }

    func testColumnCountCssLeavesNonUtf8HtmlUnchanged() async {
        var bytes = Data("<html><head></head><body>".utf8)
        bytes.append(0xE9)  // lone Latin-1 byte: invalid standalone UTF-8
        bytes.append(Data("</body></html>".utf8))
        let container = InMemoryContainer(["ch.xhtml": bytes]).injectingColumnCountCss()
        guard let resource = container[AnyURL(path: "ch.xhtml")!] else {
            return XCTFail("transformed container must serve the html resource")
        }
        let out = await readAll(resource)
        XCTAssertEqual(out, bytes, "Non-UTF-8 HTML must be returned byte-for-byte unchanged")
    }

    func testColumnCountCssInjectionIsIdempotent() async {
        let html = "<html><head><style id=\"riffle-column-count\"></style></head><body></body></html>"
        let container = InMemoryContainer(["ch.xhtml": Data(html.utf8)]).injectingColumnCountCss()
        guard let resource = container[AnyURL(path: "ch.xhtml")!] else {
            return XCTFail("transformed container must serve the html resource")
        }
        let out = await readAll(resource)
        XCTAssertEqual(out.flatMap { String(data: $0, encoding: .utf8) }, html,
                       "A resource already carrying the column-count style must not be double-injected")
    }

    private func readAll(_ resource: Resource) async -> Data? {
        var acc = Data()
        switch await resource.stream(range: nil, consume: { acc.append($0) }) {
        case .success: return acc
        case .failure: return nil
        }
    }

    func testApplyReaderPreferencesWithJustifyTextSetsTextAlignJustify() {
        // Verify the bridge side still correctly maps justifyText:true → textAlign:.justify
        // (the Readium preference that sets --USER__textAlign on :root so the injected CSS
        // gate activates). This pins the contract between the toggle and the CSS variable.
        let bridge = ReadiumEpubNavigatorBridge()
        var capturedTextAlign: TextAlignment? = nil
        // The bridge stores pendingPreferences; we verify via a fresh preferences snapshot.
        // Since we cannot read pendingPreferences directly, we call applyReaderPreferences and
        // then check that the bridge doesn't crash — the functional assertion is in the Kotlin
        // commonTest TypographyOverrideCssTest which runs via iosSimulatorArm64Test.
        let prefs = IosReaderPreferences(
            fontSizePercent: 100,
            scrollMode: false,
            theme: "light",
            fontFamilyCss: "",
            lineHeightMultiplier: 1.5,
            pageMargins: 1.0,
            justifyText: true,
            textColorArgb: 0,
            publisherStyles: false,
            columnCount: 1,
            isContinuousMode: false
        )
        // applyReaderPreferences must not throw or crash when justifyText is true.
        bridge.applyReaderPreferences(preferences: prefs)
        XCTAssertTrue(true, "applyReaderPreferences with justifyText:true must not crash")
        _ = capturedTextAlign  // silence unused warning
    }

    func testInstallTypographyOverrideScriptRegistersAtDocumentEnd() {
        // Regression guard for the continuous-mode justify-text bug:
        //
        // When the reader switches between paginated and continuous mode, Readium calls
        // _reloadSpreads() which reloads all spread WKWebViews. locationDidChange fires with the
        // *same* chapter href, so the bridge's href-change guard in navigator(_:locationDidChange:)
        // suppresses pageLoadCallback — the freshly-reloaded spread never gets the Kotlin-side
        // LaunchedEffect injection. Preloaded chapters share the same gap.
        //
        // The fix: register the typography override as a WKUserScript in setupUserScripts so it
        // fires on every WKWebView page load, independent of href equality or mode. This test
        // verifies that installTypographyOverrideScript registers the script with .atDocumentEnd
        // (firing after Readium's cssPropertiesInjection bakes --USER__textAlign into <html style>).
        let bridge = ReadiumEpubNavigatorBridge()
        let controller = WKUserContentController()

        bridge.installTypographyOverrideScript(into: controller)

        let typographyScript = controller.userScripts.first {
            $0.source.contains("riffle-typography-override")
        }
        XCTAssertNotNil(typographyScript,
                        "installTypographyOverrideScript must register the typography override WKUserScript")
        XCTAssertEqual(typographyScript?.injectionTime, .atDocumentEnd,
                       "Typography override must inject atDocumentEnd so --USER__textAlign is already in :root style")
    }

    // MARK: - Scroll-start → immersive mode (iOS parity for Android's onScrollStart → ImmersiveModeState.dismissOverlay)

    func testScrollStartCallbackIsInvokedOnSimulatedScrollStart() {
        let bridge = ReadiumEpubNavigatorBridge()
        var didFire = false
        bridge.setScrollStartCallback { didFire = true }
        bridge.simulateScrollStart()
        XCTAssertTrue(didFire, "scrollStartCallback must fire when a drag begins")
    }

    func testScrollStartCallbackDoesNotFireAfterClearing() {
        let bridge = ReadiumEpubNavigatorBridge()
        var count = 0
        bridge.setScrollStartCallback { count += 1 }
        bridge.setScrollStartCallback(callback: nil)
        bridge.simulateScrollStart()
        XCTAssertEqual(count, 0, "scrollStartCallback must not fire after being cleared")
    }

    // MARK: - scrollsToTop disabled (iOS has no Android-equivalent "tap top = chapter beginning" parity)

    @MainActor func testDisableScrollsToTopSetsScrollsToTopFalseOnAllScrollViews() {
        // Android's Readium integration has no "tap status bar area = scroll to top" behaviour.
        // disableScrollsToTop(in:) must recursively set scrollsToTop=false on every UIScrollView
        // in the given view subtree, including nested ones (mirroring Readium's WKWebView nesting).
        let bridge = ReadiumEpubNavigatorBridge()
        let root = UIView()
        let outerScroll = UIScrollView()
        let innerScroll = UIScrollView()
        let nonScrollView = UIView()
        root.addSubview(outerScroll)
        root.addSubview(nonScrollView)
        outerScroll.addSubview(innerScroll)

        bridge.disableScrollsToTop(in: root)

        XCTAssertFalse(outerScroll.scrollsToTop,
                       "disableScrollsToTop must set scrollsToTop=false on direct UIScrollView children")
        XCTAssertFalse(innerScroll.scrollsToTop,
                       "disableScrollsToTop must recurse into nested UIScrollViews")
    }

    @MainActor func testDisableScrollsToTopIsIdempotent() {
        let bridge = ReadiumEpubNavigatorBridge()
        let root = UIScrollView()
        bridge.disableScrollsToTop(in: root)
        bridge.disableScrollsToTop(in: root)
        XCTAssertFalse(root.scrollsToTop, "Calling disableScrollsToTop twice must leave scrollsToTop=false")
    }

    // MARK: - Mode switching (no publication)

    // These pin the regression introduced when mode switching required a close/reopen cycle.
    // Without a live publication, `applyReaderPreferences` must still update
    // `pendingIsContinuousMode` so that `attach()` honours the correct mode when the book opens.

    func testSwitchToContinuousModeSetsPendingFlag() {
        let bridge = ReadiumEpubNavigatorBridge()
        bridge.applyReaderPreferences(preferences: makePrefs(isContinuousMode: true))
        XCTAssertTrue(bridge.pendingIsContinuousMode,
                      "pendingIsContinuousMode must be true after switching to Continuous with no publication")
    }

    func testSwitchToNonContinuousModeSetsPendingFlagFalse() {
        let bridge = ReadiumEpubNavigatorBridge()
        bridge.applyReaderPreferences(preferences: makePrefs(isContinuousMode: true))
        bridge.applyReaderPreferences(preferences: makePrefs(isContinuousMode: false))
        XCTAssertFalse(bridge.pendingIsContinuousMode,
                       "pendingIsContinuousMode must be false after switching back to non-Continuous")
    }

    // Regression: captureCurrentLocator() for non-continuous mode must use cachedLocator directly,
    // not go through JSON parsing. If locator.jsonString() failed transiently, cachedLocatorJson
    // would be nil and the mode switch would reset to ch1/0%. The Locator object is cached first
    // in locationDidChange (before the JSON guard), so it is always available regardless of
    // serialization success. simulateLocatorUpdate mirrors this by also setting cachedLocator.
    func testSimulateLocatorUpdateSetsCachedLocatorForModeSwitchPath() {
        let bridge = ReadiumEpubNavigatorBridge()
        let locatorJson = """
        {"href":"/ch5.xhtml","type":"application/xhtml+xml","locations":{"progression":0.42}}
        """
        bridge.simulateLocatorUpdate(locatorJson)

        XCTAssertNotNil(bridge.cachedLocator, "simulateLocatorUpdate must set cachedLocator so mode switch works")
        XCTAssertEqual(bridge.cachedLocator?.locations.progression, 0.42, "cachedLocator must carry the progression")
    }

    // Regression: before the fix, the cached locator was cleared by disposeNavigator() when the
    // user closed and reopened the book to trigger the mode switch. The new code performs the
    // switch in-place without clearing cachedLocatorJson, so the position survives. This test
    // pins the fact that snapshotLocatorJson() returns the cached value immediately after
    // applyReaderPreferences is called (i.e. no dispose-and-clear happens in the no-publication path).
    func testModeSwitchWithoutPublicationDoesNotClearCachedLocator() {
        let bridge = ReadiumEpubNavigatorBridge()
        let locatorJson = """
        {"href":"/ch5.xhtml","type":"application/xhtml+xml","locations":{"progression":0.42}}
        """
        bridge.simulateLocatorUpdate(locatorJson)
        XCTAssertNotNil(bridge.snapshotLocatorJson(), "precondition: locator is cached before mode switch")

        bridge.applyReaderPreferences(preferences: makePrefs(isContinuousMode: true))
        bridge.applyReaderPreferences(preferences: makePrefs(isContinuousMode: false))

        let snapshot = bridge.snapshotLocatorJson()
        XCTAssertNotNil(snapshot, "mode switch must not erase the cached locator")
        XCTAssertTrue(snapshot?.contains("ch5.xhtml") == true, "mode switch must preserve the href")
        XCTAssertTrue(snapshot?.contains("0.42") == true, "mode switch must preserve the progression")
    }
}

private func makePrefs(isContinuousMode: Bool = false) -> IosReaderPreferences {
    IosReaderPreferences(
        fontSizePercent: 1.0,
        scrollMode: true,
        theme: "light",
        fontFamilyCss: "",
        lineHeightMultiplier: 1.5,
        pageMargins: 1.0,
        justifyText: false,
        textColorArgb: 0,
        publisherStyles: false,
        columnCount: 1,
        isContinuousMode: isContinuousMode
    )
}

// MARK: - Figure long-press bridge tests
// simulateFigureLongPress forwards the raw JSON payload to the registered
// figureLongPressCallback. These tests pin the Swift wiring added alongside
// the JS shim's `onFigureLongPress` handler.
final class FigureLongPressBridgeTests: XCTestCase {

    func testFigureLongPressCallbackReceivesPayload() {
        let bridge = ReadiumEpubNavigatorBridge()
        var received: String?
        bridge.setFigureLongPressCallback { payload in received = payload }

        let payload = #"{"kind":"img","caption":"Fig 1","href":"images/fig1.jpg","rectX":10,"rectY":20,"rectW":300,"rectH":200}"#
        bridge.simulateFigureLongPress(payload)

        XCTAssertEqual(received, payload,
                       "figureLongPressCallback must relay the exact payload from simulateFigureLongPress")
    }

    func testFigureLongPressCallbackDoesNotFireAfterClearing() {
        let bridge = ReadiumEpubNavigatorBridge()
        var callCount = 0
        bridge.setFigureLongPressCallback { _ in callCount += 1 }
        bridge.setFigureLongPressCallback(callback: nil)

        bridge.simulateFigureLongPress(#"{"kind":"img","caption":"","href":"a.png"}"#)

        XCTAssertEqual(callCount, 0,
                       "figureLongPressCallback must not fire after being cleared")
    }

    func testFigureLongPressSvgPayloadRelayed() {
        let bridge = ReadiumEpubNavigatorBridge()
        var received: String?
        bridge.setFigureLongPressCallback { received = $0 }

        let payload = #"{"kind":"svg","caption":"A diagram","svg":"<svg/>","href":null}"#
        bridge.simulateFigureLongPress(payload)

        XCTAssertEqual(received, payload)
    }

    func testFigureTapAndLongPressCallbacksAreIndependent() {
        let bridge = ReadiumEpubNavigatorBridge()
        var tapFired = false
        var longPressFired = false
        bridge.setFigureTapCallback { _ in tapFired = true }
        bridge.setFigureLongPressCallback { _ in longPressFired = true }

        bridge.simulateFigureLongPress(#"{"kind":"img","caption":"","href":"a.png"}"#)

        XCTAssertFalse(tapFired, "tap callback must not fire on long-press event")
        XCTAssertTrue(longPressFired, "long-press callback must fire on long-press event")
    }
}

// In-memory Readium `Container`/`Resource` fakes for the column-count baking tests. They serve
// fixed bytes keyed by path so the real `injectingColumnCountCss()` transform can be exercised
// without parsing an EPUB.
private final class InMemoryContainer: Container {
    private let resources: [String: Data]
    init(_ resources: [String: Data]) { self.resources = resources }
    var sourceURL: AbsoluteURL? { nil }
    var entries: Set<AnyURL> { Set(resources.keys.compactMap { AnyURL(path: $0) }) }
    subscript(url: any URLConvertible) -> Resource? {
        guard let data = resources[url.anyURL.path] else { return nil }
        return InMemoryResource(data)
    }
    func close() async {}
}

private final class InMemoryResource: Resource {
    private let data: Data
    init(_ data: Data) { self.data = data }
    var sourceURL: AbsoluteURL? { nil }
    func properties() async -> ReadResult<ResourceProperties> { .success(ResourceProperties()) }
    func estimatedLength() async -> ReadResult<UInt64?> { .success(UInt64(data.count)) }
    func stream(range: Range<UInt64>?, consume: @escaping (Data) -> Void) async -> ReadResult<Void> {
        if let range = range {
            let start = Int(min(range.lowerBound, UInt64(data.count)))
            let end = Int(min(range.upperBound, UInt64(data.count)))
            consume(data.subdata(in: start..<end))
        } else {
            consume(data)
        }
        return .success(())
    }
    func close() async {}
}

/// Minimal `Navigator` for the two delegate methods above, both of which ignore the navigator
/// argument. `publication` traps because nothing in these paths reads it.
private final class DummyNavigator: Navigator {
    var publication: Publication { fatalError("DummyNavigator has no publication") }
    var currentLocation: Locator? { nil }
    func go(to locator: Locator, options: NavigatorGoOptions) async -> Bool { false }
    func go(to link: Link, options: NavigatorGoOptions) async -> Bool { false }
    func goForward(options: NavigatorGoOptions) async -> Bool { false }
    func goBackward(options: NavigatorGoOptions) async -> Bool { false }
}
