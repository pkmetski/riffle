import XCTest
@testable import Riffle

// Tests for the elided Annotations View iOS path — IosElidedEpubAssembler and
// ReadiumEpubNavigatorBridge.openSyntheticEpub.
//
// Scope note: the chapter-grouping logic, OPF/nav XML generation, and UI-suppression
// decisions all live in feature:reader commonMain and run on iOS via
// :feature:reader:iosSimulatorArm64Test. This file covers the iOS-only portions:
//   1. IosElidedEpubAssembler returns nil for chapters with no highlights.
//   2. IosElidedEpubAssembler writes a valid directory tree to NSTemporaryDirectory when
//      highlights are present.
//   3. ReadiumEpubNavigatorBridge.openSyntheticEpub accepts the path without crashing.

final class ElidedAnnotationsViewTests: XCTestCase {

    // MARK: - Helpers

    // Type inferred from constructor argument labels — same pattern as OfflineAvailabilityTests.
    // Avoid annotating the return type explicitly: bare 'LibraryItem' is ambiguous between
    // Riffle and DeveloperToolsSupport, 'Riffle.LibraryItem' is non-deterministic when a class
    // named 'Riffle' exists in scope, and 'RiffleLibraryItem' is the deprecated ObjC alias.
    private let item = LibraryItem(
        id: "book1",
        libraryId: "lib1",
        title: "My Book",
        author: "Author",
        coverUrl: nil,
        readingProgress: 0,
        isCached: false,
        isDownloaded: false,
        ebookFormat: EbookFormat.Epub.shared,
        ebookFileIno: nil,
        hasAudio: false,
        audioDurationSec: 0,
        description: nil,
        seriesName: nil,
        publishedYear: nil,
        genres: [],
        publisher: nil,
        language: nil,
        lastOpenedAt: nil,
        addedAt: nil,
        isbn: nil,
        asin: nil,
        sourceId: "src",
        pageCount: nil,
        generatedCoverUrl: nil
    )

    /// Returns a minimal AnnotationEntity for a highlight, providing all Kotlin constructor
    /// parameters (Kotlin/Native does not expose default values to Swift).
    private func fakeHighlight(id: String = "h1", chapterHref: String = "ch1.xhtml") -> AnnotationEntity {
        AnnotationEntity(
            id: id,
            sourceId: "src",
            itemId: "book1",
            type: AnnotationEntity.companion.TYPE_HIGHLIGHT,
            cfi: "epubcfi(/6/4!/4,/1,/2)",
            color: "yellow",
            note: nil,
            textSnippet: "Hello world",
            textBefore: "",
            textAfter: "",
            chapterHref: chapterHref,
            spineIndex: 0,
            progression: 0.1,
            bookmarkTitle: "",
            createdAt: 1000,
            updatedAt: 1000,
            originDeviceId: "",
            lastModifiedByDeviceId: "",
            deleted: false,
            lastSyncedAt: 0,
            embeddedFigures: nil,
            imageHref: nil,
            imageSvg: nil,
            imageBytes: nil,
            originFontFamily: nil,
            emphasisStyles: nil,
            textSnippetHtml: nil,
            fragmentAnchor: nil
        )
    }

    // MARK: - IosElidedEpubAssembler

    func testAssemblerReturnsNilForEmptyChapters() {
        let result = IosElidedEpubAssembler.shared.assemble(item: item, chapters: [], emphasisBarCss: "", dataUriByHref: [:], publisherFontFaceCss: "")
        XCTAssertNil(result, "assemble should return nil when no chapters provided")
    }

    func testAssemblerReturnsNilForChaptersWithNoHighlights() {
        let emptyChapter = ChapterElision(href: "ch1.xhtml", title: "Chapter 1", highlights: [])
        let result = IosElidedEpubAssembler.shared.assemble(item: item, chapters: [emptyChapter], emphasisBarCss: "", dataUriByHref: [:], publisherFontFaceCss: "")
        XCTAssertNil(result, "assemble should return nil when all chapters have empty highlights")
    }

    func testAssemblerCreatesDirectoryWithRequiredFiles() {
        let chapters = [ChapterElision(href: "ch1.xhtml", title: "Chapter 1", highlights: [fakeHighlight()])]
        guard let dirPath = IosElidedEpubAssembler.shared.assemble(item: item, chapters: chapters, emphasisBarCss: "", dataUriByHref: [:], publisherFontFaceCss: "") else {
            XCTFail("assemble returned nil for non-empty chapters")
            return
        }
        let fm = FileManager.default
        XCTAssertTrue(fm.fileExists(atPath: dirPath + "/mimetype"),
                      "mimetype file must exist")
        XCTAssertTrue(fm.fileExists(atPath: dirPath + "/META-INF/container.xml"),
                      "META-INF/container.xml must exist")
        XCTAssertTrue(fm.fileExists(atPath: dirPath + "/content.opf"),
                      "content.opf must exist")
        XCTAssertTrue(fm.fileExists(atPath: dirPath + "/nav.xhtml"),
                      "nav.xhtml must exist")
        XCTAssertTrue(fm.fileExists(atPath: dirPath + "/highlights/ch0.xhtml"),
                      "highlights/ch0.xhtml must exist")
    }

    func testAssemblerMimetypeContent() throws {
        let chapters = [ChapterElision(href: "ch1.xhtml", title: "Chapter 1", highlights: [fakeHighlight()])]
        guard let dirPath = IosElidedEpubAssembler.shared.assemble(item: item, chapters: chapters, emphasisBarCss: "", dataUriByHref: [:], publisherFontFaceCss: "") else {
            XCTFail("assemble returned nil")
            return
        }
        let data = try Data(contentsOf: URL(fileURLWithPath: dirPath + "/mimetype"))
        let content = String(data: data, encoding: .utf8)
        XCTAssertEqual("application/epub+zip", content,
                       "mimetype must contain exactly application/epub+zip")
    }

    // MARK: - Close-on-empty decision

    // Deleting the last highlight produces an empty chapters list; the assembler returns nil
    // so the screen's collect loop must call onBack() — assemble(nil) is the signal.
    func testCloseOnEmptyChaptersAssemblerReturnsNil() {
        let result = IosElidedEpubAssembler.shared.assemble(item: item, chapters: [], emphasisBarCss: "", dataUriByHref: [:], publisherFontFaceCss: "")
        XCTAssertNil(result, "nil dirPath from empty chapters signals the screen to close")
    }

    // MARK: - Live rebuild

    // The assembler deliberately reuses the same keyed path (riffle_elided_<itemId>) for each
    // book, removing and recreating the directory on every call so the content is always fresh.
    // This test verifies that a second call succeeds even when the directory already exists —
    // i.e., the overwrite path is exercised without error.
    func testAssemblerSucceedsOnRepeatCallOverwritingExistingDirectory() {
        let chapters = [ChapterElision(href: "ch1.xhtml", title: "Chapter 1", highlights: [fakeHighlight()])]
        guard let path1 = IosElidedEpubAssembler.shared.assemble(
            item: item, chapters: chapters, emphasisBarCss: "", dataUriByHref: [:], publisherFontFaceCss: ""
        ) else {
            XCTFail("first assemble call returned nil")
            return
        }
        guard let path2 = IosElidedEpubAssembler.shared.assemble(
            item: item, chapters: chapters, emphasisBarCss: "", dataUriByHref: [:], publisherFontFaceCss: ""
        ) else {
            XCTFail("second assemble call returned nil — overwrite of existing directory failed")
            return
        }
        XCTAssertEqual(path1, path2, "assembler reuses the same keyed path for the same book")
        let fm = FileManager.default
        XCTAssertTrue(fm.fileExists(atPath: path2 + "/content.opf"),
                      "content.opf must exist after overwrite call")
    }

    // MARK: - openSyntheticEpub

    // Verify that openSyntheticEpub successfully parses and attaches a navigator when given a
    // valid assembled directory.  Before the localPath ordering fix the navigator's attach() was
    // called before UIKitViewController existed, so the EPUBNavigatorViewController was never
    // added to the view hierarchy.  After the fix the bridge must produce a non-nil epubNavigator.
    @MainActor
    func testOpenSyntheticEpubWithValidPathAttachesNavigator() async {
        let chapters = [ChapterElision(href: "ch1.xhtml", title: "Chapter 1", highlights: [fakeHighlight()])]
        guard let dirPath = IosElidedEpubAssembler.shared.assemble(
            item: item, chapters: chapters, emphasisBarCss: "", dataUriByHref: [:], publisherFontFaceCss: ""
        ) else {
            XCTFail("assemble returned nil — precondition for this test failed")
            return
        }
        let bridge = ReadiumEpubNavigatorBridge()
        var openError: String? = nil
        bridge.setPublicationOpenErrorCallback { msg in openError = msg }

        bridge.openSyntheticEpub(dirPath: dirPath, locatorJson: nil)

        // Allow the async Task in openSyntheticEpub time to complete.
        try? await Task.sleep(nanoseconds: 5_000_000_000)

        XCTAssertNil(openError, "openSyntheticEpub reported an error: \(openError ?? "")")
        XCTAssertNotNil(bridge.epubNavigator,
                        "epubNavigator must be non-nil after successfully opening a valid synthetic EPUB")
    }

    // MARK: - Resume helpers (KMP commonMain via Swift bridge)

    func testHighlightsResumeChapterHrefResolvesIndex() {
        let h1 = fakeHighlight(id: "h1", chapterHref: "ch1.xhtml")
        let h2 = fakeHighlight(id: "h2", chapterHref: "ch2.xhtml")
        let chapters: [ChapterElision] = [
            ChapterElision(href: "ch1.xhtml", title: "Chapter 1", highlights: [h1]),
            ChapterElision(href: "ch2.xhtml", title: "Chapter 2", highlights: [h2]),
        ]
        let result = HighlightsViewLogicKt.highlightsResumeChapterHref(
            chapters: chapters, lastAnnotationId: "h2", readingOrderSize: 2
        )
        XCTAssertEqual("highlights/ch1.xhtml", result)
    }

    func testHighlightsResumeChapterHrefReturnsNilForMissingHighlight() {
        let h1 = fakeHighlight(id: "h1", chapterHref: "ch1.xhtml")
        let chapters: [ChapterElision] = [
            ChapterElision(href: "ch1.xhtml", title: "Chapter 1", highlights: [h1]),
        ]
        let result = HighlightsViewLogicKt.highlightsResumeChapterHref(
            chapters: chapters, lastAnnotationId: "deleted-id", readingOrderSize: 1
        )
        XCTAssertNil(result)
    }

}
