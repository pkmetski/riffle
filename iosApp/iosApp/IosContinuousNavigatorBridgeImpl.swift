import UIKit
import Riffle

/// Swift `IosContinuousNavigatorBridge` (#1507) over `IosContinuousScrollView`'s `seam*` accessors.
/// Weak scroll-view ref (owned by the Readium bridge's view hierarchy); once gone, reads return the
/// "absent" sentinels and writes are no-ops.
@objc final class IosContinuousNavigatorBridgeImpl: NSObject, IosContinuousNavigatorBridge {

    private weak var scrollView: IosContinuousScrollView?

    init(scrollView: IosContinuousScrollView) {
        self.scrollView = scrollView
    }

    @MainActor
    func loadedSlotIndicesCsv() -> String {
        scrollView?.seamLoadedSlotIndicesCsv ?? ""
    }

    @MainActor
    func viewportHeightPx() -> Int32 {
        Int32(scrollView?.seamViewportHeightPx ?? 0)
    }

    @MainActor
    func currentScrollY() -> Int32 {
        Int32(scrollView?.seamCurrentScrollY ?? 0)
    }

    @MainActor
    func appendSlot(chapterIndex: Int32) {
        scrollView?.seamAppendSlot(chapterIndex: Int(chapterIndex))
    }

    @MainActor
    func evictSlot(chapterIndex: Int32) {
        scrollView?.seamEvictSlot(chapterIndex: Int(chapterIndex))
    }

    @MainActor
    func evaluateChapterJs(chapterIndex: Int32, script: String) {
        scrollView?.seamEvaluateChapterJs(chapterIndex: Int(chapterIndex), script: script)
    }

    @MainActor
    func measuredHeightPx(chapterIndex: Int32) -> Int32 {
        Int32(scrollView?.seamMeasuredHeightPx(chapterIndex: Int(chapterIndex)) ?? -1)
    }

    @MainActor
    func scrollToY(yPx: Int32, smooth: Bool) {
        scrollView?.seamScrollToY(Int(yPx), smooth: smooth)
    }

    @MainActor
    func releasePaintGate() {
        scrollView?.seamReleasePaintGate()
    }

    @MainActor
    func slotTopPx(chapterIndex: Int32) -> Int32 {
        Int32(scrollView?.seamSlotTopPx(chapterIndex: Int(chapterIndex)) ?? -1)
    }

    @MainActor
    func slotHeightPx(chapterIndex: Int32) -> Int32 {
        Int32(scrollView?.seamSlotHeightPx(chapterIndex: Int(chapterIndex)) ?? -1)
    }
}
