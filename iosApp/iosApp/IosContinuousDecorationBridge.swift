import WebKit
import Riffle

// Support types split out of IosContinuousScrollView.swift to keep that file within its size budget
// (epic #1506 / #1510). All are internal to the Riffle module.

// MARK: - IosChapterTarget / IosDecorationSeam (shared ContinuousDecorationDispatcher bridge)

/// One continuous-mode chapter WebView as a [ContinuousDecorationTarget]. Holds the per-WebView
/// decoration memo (the #1497 fix); `evaluateJavascript` bridges to WKWebView.
final class IosChapterTarget: ContinuousDecorationTarget {
    private let href: String
    private weak var webView: WKWebView?

    init(href: String, webView: WKWebView) {
        self.href = href
        self.webView = webView
    }

    var chapterHref: String { href }

    func evaluateJavascript(js: String, callback: ((String?) -> Void)?) {
        guard let webView = webView else { callback?(nil); return }
        webView.evaluateJavaScript(js) { result, _ in callback?(result as? String) }
    }

    var lastAppliedAnnotations: [ContinuousAnnotationInput]?
    var figureBordersEverApplied: Bool = false
}

/// Seam over the loaded chapter targets. Only the annotation/search paths are driven on iOS; the
/// scroll-oriented members exist for the shared highlightInChapter path, which iOS does not route
/// through this dispatcher, so they are inert.
final class IosDecorationSeam: ContinuousDecorationDispatcherSeam {
    weak var owner: IosContinuousScrollView?

    init(owner: IosContinuousScrollView) { self.owner = owner }

    // The dispatcher is only ever called on the main thread (all WebView work is), so these reach the
    // MainActor-isolated owner state through assumeIsolated.
    func forEachLoadedTarget(block: @escaping (ContinuousDecorationTarget) -> Void) {
        MainActor.assumeIsolated {
            guard let owner = owner else { return }
            for target in owner.chapterTargets.values { block(target) }
        }
    }

    func findLoadedTarget(href: String) -> ContinuousDecorationTarget? {
        MainActor.assumeIsolated {
            owner?.chapterTargets.values.first { $0.chapterHref == href }
        }
    }

    func smoothScrollTo(y yPx: Int32) {}
    func clearLandingHold() {}
    func buildWindow() -> [ContinuousPositionTracker.ChapterSlot] { [] }
    var viewportHeightPx: Int32 { 0 }
    var currentScrollY: Int32 { 0 }
}

// MARK: - WeakScriptMessageHandler

/// Breaks the retain cycle between WKUserContentController (strong → handler) and the view.
final class WeakScriptMessageHandler: NSObject, WKScriptMessageHandler {
    weak var target: IosContinuousScrollView?
    init(target: IosContinuousScrollView) { self.target = target }

    func userContentController(_ ucc: WKUserContentController, didReceive message: WKScriptMessage) {
        target?.userContentController(ucc, didReceive: message)
    }
}

// MARK: - IosAboveSlotCompensationGate

/// Swift port of `AboveSlotCompensationGate` (feature:reader commonMain).
/// Sequences external `navigateTo` calls against pending above-viewport slot height measurements.
/// When a chapter above the viewport reports a new height asynchronously (JS message handler),
/// any `navigateTo` call that arrives in the window between chapter load and height measurement
/// would use stale `slotOffsets`. The gate defers those navigations until the slot is settled.
///
/// Each `loadChapter` call opens a gate with `begin(index)`; `onHeightMeasured` closes it with
/// `end(index)`. Eviction also calls `end(index)` so evicted slots can't deadlock the gate.
/// `navigateTo(href:progression:)` goes through `runWhenSettled`; the scroll fires immediately
/// when no compensation is pending, or once the last slot reports its height.
///
/// Design rules (mirror the Kotlin class): only the LATEST `runWhenSettled` block is kept;
/// older deferred calls are dropped because they were computed for stale geometry.
final class IosAboveSlotCompensationGate {
    private var pendingIndices = Set<Int>()
    private var deferred: (() -> Void)?

    var pending: Int { pendingIndices.count }

    func begin(_ index: Int) {
        pendingIndices.insert(index)
    }

    func end(_ index: Int) {
        guard pendingIndices.remove(index) != nil, pendingIndices.isEmpty else { return }
        let block = deferred
        deferred = nil
        block?()
    }

    func runWhenSettled(_ block: @escaping () -> Void) {
        if !pendingIndices.isEmpty { deferred = block } else { block() }
    }

    func cancelDeferred() { deferred = nil }

    func reset() {
        pendingIndices.removeAll()
        deferred = nil
    }
}
