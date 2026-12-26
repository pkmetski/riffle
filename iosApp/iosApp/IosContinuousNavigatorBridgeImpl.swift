import UIKit
import Riffle

/// Swift implementation of `IosContinuousNavigatorBridge` (#1507), backed by an
/// `IosContinuousScrollView`. A thin delegate: every method forwards to one of the scroll view's
/// `seam*` accessors. `IosContinuousNavigator` (Kotlin) wraps this to satisfy the shared
/// `ContinuousNavigatorSeam`.
///
/// Holds the scroll view weakly — the view is owned by the Readium bridge's host view hierarchy,
/// so the navigator must not keep it alive. When the view is gone, reads return the "absent"
/// sentinels and writes are no-ops.
@objc final class IosContinuousNavigatorBridgeImpl: NSObject, IosContinuousNavigatorBridge {

    private weak var scrollView: IosContinuousScrollView?

    init(scrollView: IosContinuousScrollView) {
        self.scrollView = scrollView
    }

    func loadedSlotIndicesCsv() -> String {
        scrollView?.seamLoadedSlotIndicesCsv ?? ""
    }

    func viewportHeightPx() -> Int32 {
        Int32(scrollView?.seamViewportHeightPx ?? 0)
    }

    func currentScrollY() -> Int32 {
        Int32(scrollView?.seamCurrentScrollY ?? 0)
    }

    func appendSlot(chapterIndex: Int32) {
        scrollView?.seamAppendSlot(chapterIndex: Int(chapterIndex))
    }

    func evictSlot(chapterIndex: Int32) {
        scrollView?.seamEvictSlot(chapterIndex: Int(chapterIndex))
    }

    func evaluateChapterJs(chapterIndex: Int32, script: String) {
        scrollView?.seamEvaluateChapterJs(chapterIndex: Int(chapterIndex), script: script)
    }

    func measuredHeightPx(chapterIndex: Int32) -> Int32 {
        Int32(scrollView?.seamMeasuredHeightPx(chapterIndex: Int(chapterIndex)) ?? -1)
    }

    func scrollToY(y: Int32, smooth: Bool) {
        scrollView?.seamScrollToY(Int(y), smooth: smooth)
    }

    func releasePaintGate() {
        scrollView?.seamReleasePaintGate()
    }

    func slotTopPx(chapterIndex: Int32) -> Int32 {
        Int32(scrollView?.seamSlotTopPx(chapterIndex: Int(chapterIndex)) ?? -1)
    }

    func slotHeightPx(chapterIndex: Int32) -> Int32 {
        Int32(scrollView?.seamSlotHeightPx(chapterIndex: Int(chapterIndex)) ?? -1)
    }
}
