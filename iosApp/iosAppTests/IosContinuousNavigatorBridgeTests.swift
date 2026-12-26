import XCTest
@testable import Riffle

/// Drives `IosContinuousNavigatorBridgeImpl` over a real `IosContinuousScrollView` (#1507). The
/// Kotlin-side translation is covered by `IosContinuousNavigatorTest` (shared/src/iosTest) and the
/// shared contract by `ContinuousNavigatorSeamContractTest` (feature:reader commonTest); this test
/// pins the Swift thin delegate onto the scroll view's actual `loadedWebViews`/offset/height maps.
@MainActor
final class IosContinuousNavigatorBridgeTests: XCTestCase {

    private func makePrefs() -> IosReaderPreferences {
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
            isContinuousMode: true
        )
    }

    private func makeScrollView() -> IosContinuousScrollView {
        let view = IosContinuousScrollView(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        view.setupSlots(
            spineHrefs: ["chapter1.xhtml", "chapter2.xhtml", "chapter3.xhtml"],
            initialHref: "chapter1.xhtml",
            initialProgression: 0,
            prefs: makePrefs()
        )
        return view
    }

    func testLoadedSlotIndicesCsvReflectsTheLoadedSet() {
        let view = makeScrollView()
        let bridge = IosContinuousNavigatorBridgeImpl(scrollView: view)
        let indices = bridge.loadedSlotIndicesCsv()
            .split(separator: ",")
            .compactMap { Int($0) }
        XCTAssertFalse(indices.isEmpty, "setup materialises the initial window")
        XCTAssertEqual(indices.sorted(), Array(view.loadedChapterIndices).sorted())
    }

    func testAppendAndEvictMutateTheLoadedSet() {
        let view = makeScrollView()
        let bridge = IosContinuousNavigatorBridgeImpl(scrollView: view)

        bridge.evictSlot(chapterIndex: 2)
        XCTAssertFalse(view.loadedChapterIndices.contains(2), "evict drops the slot")

        bridge.appendSlot(chapterIndex: 2)
        XCTAssertTrue(view.loadedChapterIndices.contains(2), "append re-materialises the slot")

        let before = view.loadedChapterIndices
        bridge.appendSlot(chapterIndex: 2)
        XCTAssertEqual(view.loadedChapterIndices, before, "append is idempotent for a present slot")
    }

    func testAppendAndEvictAreEdgeOnly() {
        let view = makeScrollView()
        let bridge = IosContinuousNavigatorBridgeImpl(scrollView: view)
        let loaded = view.loadedChapterIndices
        guard let maxIdx = loaded.max() else { return XCTFail("window should be loaded") }

        bridge.appendSlot(chapterIndex: Int32(maxIdx + 5))
        XCTAssertFalse(view.loadedChapterIndices.contains(maxIdx + 5), "non-edge append is a no-op")

        if loaded.count >= 3, let mid = loaded.sorted().dropFirst().first {
            bridge.evictSlot(chapterIndex: Int32(mid))
            XCTAssertTrue(view.loadedChapterIndices.contains(mid), "evicting an interior slot is a no-op")
        }
    }

    func testMeasuredHeightPxUsesSentinelBeforeMeasurement() {
        let view = makeScrollView()
        let bridge = IosContinuousNavigatorBridgeImpl(scrollView: view)
        XCTAssertEqual(bridge.measuredHeightPx(chapterIndex: 0), -1, "unmeasured chapter reports -1")

        view.simulateHeightMeasuredForTest(href: "chapter1.xhtml", heightPx: 1800)
        XCTAssertEqual(bridge.measuredHeightPx(chapterIndex: 0), 1800)
    }

    func testSlotGeometrySentinelsForUnmaterialisedSlots() {
        let view = makeScrollView()
        let bridge = IosContinuousNavigatorBridgeImpl(scrollView: view)

        bridge.evictSlot(chapterIndex: 2)
        XCTAssertEqual(bridge.slotTopPx(chapterIndex: 2), -1, "absent slot has no top")
        XCTAssertEqual(bridge.slotHeightPx(chapterIndex: 2), -1, "absent slot has no height")

        XCTAssertGreaterThanOrEqual(bridge.slotTopPx(chapterIndex: 0), 0, "slot 0 is materialised")
    }

    func testScrollToYUpdatesCurrentScrollY() {
        let view = makeScrollView()
        view.layoutIfNeeded()
        view.simulateHeightMeasuredForTest(href: "chapter1.xhtml", heightPx: 4000)
        let bridge = IosContinuousNavigatorBridgeImpl(scrollView: view)

        bridge.scrollToY(yPx: 300, smooth: false)
        XCTAssertEqual(bridge.currentScrollY(), 300)
    }

    func testReleasePaintGateDoesNotDisturbTheLoadedSet() {
        let view = makeScrollView()
        let bridge = IosContinuousNavigatorBridgeImpl(scrollView: view)
        let before = view.loadedChapterIndices
        bridge.releasePaintGate()
        XCTAssertEqual(view.loadedChapterIndices, before)
    }
}
