import XCTest
import Riffle
import ReadiumShared

// iOS counterpart to Android's ColumnCountCssInjectionTest. Exercises the real production transform
// `Container.injectingReaderTypographyCss()` (ColumnCountCssInjection.swift) that the bridge wraps every
// opened publication's asset with before `opener.open(asset:)`. Baking the ungated column-count
// <style> into the served HTML means each chapter — including off-screen preloaded spreads — paints
// its final column count on first paint, with no visible 1->2 reflow at chapter start.
final class ColumnCountCssInjectionTests: XCTestCase {

    func testColumnCountCssIsBakedIntoHtmlResourceBeforeHeadClose() async {
        let html = "<html><head><title>x</title></head><body><p>hi</p></body></html>"
        let container = InMemoryContainer(["ch1.xhtml": Data(html.utf8)]).injectingReaderTypographyCss()
        guard let resource = container[AnyURL(path: "ch1.xhtml")!] else {
            return XCTFail("transformed container must serve the html resource")
        }
        guard let out = await readAll(resource), let outString = String(data: out, encoding: .utf8) else {
            return XCTFail("transformed html resource must stream UTF-8 bytes")
        }
        XCTAssertTrue(outString.contains("id=\"riffle-typography-override\""),
                      "HTML resource must carry the baked typography-override <style>")
        XCTAssertTrue(outString.contains("column-count: var(--USER__colCount) !important"),
                      "Baked style must carry the ungated column-count rule")
        // The baked element must carry the FULL typography override, not only column-count, so
        // paginated/vertical paint font/line/justify on first paint instead of reflowing on open.
        XCTAssertTrue(outString.contains(":root[style*=\"--USER__fontFamily\"]"),
                      "Baked style must carry the font-family override pre-paint")
        let styleIdx = outString.range(of: "riffle-typography-override")!.lowerBound
        let headCloseIdx = outString.range(of: "</head>")!.lowerBound
        XCTAssertTrue(styleIdx < headCloseIdx, "Style must be inserted before </head>")
    }

    func testColumnCountCssLeavesNonHtmlResourceUnchanged() async {
        let css = "body { color: red; }"
        let container = InMemoryContainer(["style.css": Data(css.utf8)]).injectingReaderTypographyCss()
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
        let container = InMemoryContainer(["ch.xhtml": bytes]).injectingReaderTypographyCss()
        guard let resource = container[AnyURL(path: "ch.xhtml")!] else {
            return XCTFail("transformed container must serve the html resource")
        }
        let out = await readAll(resource)
        XCTAssertEqual(out, bytes, "Non-UTF-8 HTML must be returned byte-for-byte unchanged")
    }

    func testColumnCountCssInjectionIsIdempotent() async {
        let html = "<html><head><style id=\"riffle-typography-override\"></style></head><body></body></html>"
        let container = InMemoryContainer(["ch.xhtml": Data(html.utf8)]).injectingReaderTypographyCss()
        guard let resource = container[AnyURL(path: "ch.xhtml")!] else {
            return XCTFail("transformed container must serve the html resource")
        }
        let out = await readAll(resource)
        XCTAssertEqual(out.flatMap { String(data: $0, encoding: .utf8) }, html,
                       "A resource already carrying the column-count style must not be double-injected")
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

    private func readAll(_ resource: Resource) async -> Data? {
        var acc = Data()
        switch await resource.stream(range: nil, consume: { acc.append($0) }) {
        case .success: return acc
        case .failure: return nil
        }
    }
}

// In-memory Readium `Container`/`Resource` fakes serving fixed bytes keyed by path so the real
// `injectingReaderTypographyCss()` transform can be exercised without parsing an EPUB.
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
