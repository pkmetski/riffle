import XCTest

// Covers audiobook player scenarios (issue #909 / scenario 04). Uses AbsHarnessTestCase so
// the stub ABS server provides a listenable "Test Audiobook" item; no XCTSkip.
final class AudiobookPlayerTests: AbsHarnessTestCase {

    private var audiobookTile: XCUIElement {
        app.buttons.matching(
            NSPredicate(format: "label CONTAINS[c] 'audiobook'")
        ).firstMatch
    }

    // The transport is the shared `:feature:player-ui` chrome now, so the play/pause control is a
    // Material icon button whose accessibility label is "Play"/"Pause" rather than a "▶"/"⏸" glyph.
    private var playPause: XCUIElement {
        app.buttons.matching(
            NSPredicate(format: "label == 'Play' OR label == 'Pause'")
        ).firstMatch
    }

    /// Match the pills on their Compose `testTag`, which reaches iOS as an
    /// `accessibilityIdentifier`, not on their visible label.
    ///
    /// Two reasons. The label is not stable — the sleep pill merges its icon's
    /// `contentDescription` ("Sleep timer") with its text ("Sleep"), so an exact `buttons["Sleep"]`
    /// match never hits it. And #1072 is about to localise `shared`, at which point every
    /// English-text selector in this suite breaks; identifiers do not.
    private func pill(_ identifier: String) -> XCUIElement {
        app.descendants(matching: .any)
            .matching(NSPredicate(format: "identifier == %@", identifier))
            .firstMatch
    }

    private var chaptersPill: XCUIElement { pill("player_chapters_pill") }

    // MARK: - Scenario 04-A: Player opens from library

    /// 04-A.1 — Opening a listenable item lands on the audiobook player screen.
    func testAudiobookPlayerOpensFromLibrary() throws {
        _ = app.activityIndicators.firstMatch.waitForNonExistence(timeout: 15)
        // Gate on the home sections, not just the (absent) spinner: the 10 s tile wait below
        // starts counting from app launch otherwise and trips under CI clone contention.
        XCTAssertTrue(waitForLibraryHome(in: app), "Library home must load")
        XCTAssertTrue(waitForLibraryTile(audiobookTile, in: app, timeout: 10),
                      "Audiobook tile must be visible in the library")

        let backButton = openReader(from: audiobookTile, in: app)
        // openReader already waits up to 150 s for the back button; the extra waitForExistence here
        // guards against a race where the CMP accessibility bridge depopulates the node between
        // openReader's internal waitForExistence returning true and this re-read on a loaded runner.
        XCTAssertTrue(backButton.waitForExistence(timeout: 10), "Audiobook player screen should show its back control")
        // 150 s, raised from 90 s: the CMP iOS accessibility bridge populates the player controls
        // asynchronously after the screen opens. Observed failures at exactly 90 s (142 s total
        // test time) on contended CI runners where the controls were still rendering at the limit.
        XCTAssertTrue(playPause.waitForExistence(timeout: 150), "Player screen must show its play/pause control")
    }

    // MARK: - Scenario 04-C: Player controls visible

    /// 04-C.1 — Player screen shows play/pause control.
    func testAudiobookPlayerControlsVisible() throws {
        _ = app.activityIndicators.firstMatch.waitForNonExistence(timeout: 15)
        // Gate on the home sections, not just the (absent) spinner: the 10 s tile wait below
        // starts counting from app launch otherwise and trips under CI clone contention.
        XCTAssertTrue(waitForLibraryHome(in: app), "Library home must load")
        XCTAssertTrue(waitForLibraryTile(audiobookTile, in: app, timeout: 10))

        let backButton = openReader(from: audiobookTile, in: app)
        XCTAssertTrue(backButton.waitForExistence(timeout: 10), "Player screen must open")
        // 300s, raised from 200s (raised from 150s, raised from 90s): under Clone 2 resource
        // pressure the CMP accessibility bridge populates controls asynchronously; observed a 230s
        // total test time at the 200s limit on a contended CI runner where controls were still
        // rendering. Raised to 300s to match the sibling testAudiobookPlayerShowsSpeedSleepAndListControls.
        XCTAssertTrue(
            playPause.waitForExistence(timeout: 300),
            "Play/pause button should be visible on the player screen"
        )
    }

    /// 04-C.2 — The player renders the shared chrome, not the old three-button stub: a speed pill,
    /// a sleep-timer pill and the bookmarks entry point (#1072 §3). Before the move to
    /// `:feature:player-ui` iOS had none of these. The harness audiobook is chapterless, so the
    /// Chapters pill is correctly absent — a book with no chapters has nothing to list (the pill is
    /// gated on more-than-one chapter; the "pill appears" case is covered by PlayerListPillsRenderTest).
    func testAudiobookPlayerShowsSpeedSleepAndListControls() throws {
        // 1700 s: the combined playPause wait (480 s) + pills wait (900 s) can reach 1380 s under
        // extreme CI load; the default XCTest execution allowance (420 s / 7 min) truncates the
        // pills wait before it can settle, producing "exceeded execution time allowance" failures
        // on main even when the app is working correctly. Raised from 1200 s after a run whose
        // simulator was under memory-pressure jetsam (runningboardd memorystatus errors) stalled the
        // CMP accessibility bridge past the previous 600 s pills cap; raised again to 1700 s after
        // the playPause cap moved to 480 s (see below).
        executionTimeAllowance = 1700
        _ = app.activityIndicators.firstMatch.waitForNonExistence(timeout: 15)
        // Gate on the home sections, not just the (absent) spinner: the 10 s tile wait below
        // starts counting from app launch otherwise and trips under CI clone contention.
        XCTAssertTrue(waitForLibraryHome(in: app), "Library home must load")
        XCTAssertTrue(waitForLibraryTile(audiobookTile, in: app, timeout: 10))

        let backButton = openReader(from: audiobookTile, in: app)
        XCTAssertTrue(backButton.waitForExistence(timeout: 10), "Player screen must open")
        // 200 s: the CMP iOS accessibility bridge populates the player controls asynchronously
        // after the reader screen opens. On Clone 1 after 5+ min of sequential heavy tests the
        // tree can take >90 s to settle; raised from 150 s after observing exact 150 s timeout
        // hits (150.6 s total test time) on contended CI runners — the player was still loading
        // at the limit. Raised to 300 s after observing 243 s total test times on Clone 2 when
        // it runs after a heavy sequential test sequence (~292 s of prior testing). Raised to 480 s
        // after a run whose simulator was under memory-pressure jetsam (runningboardd pid_suspend
        // "Operation not permitted" errors, whole suite 3x its normal wall time) left the player
        // still loading at the 300 s cap; 480 s stays within the 1700 s per-test execution allowance.
        XCTAssertTrue(playPause.waitForExistence(timeout: 480), "Player must finish loading")

        // The three always-present pills render together when loading=false, but the CMP iOS
        // accessibility bridge populates the tree incrementally, so a pill can be visible before its
        // node lands. Wait for all three in ONE bounded expectation that polls until every pill is
        // present, rather than three compounding per-pill timeouts: the old 45s-each form could
        // stack to 180s under load and was the suite's single most frequent flake. This form passes
        // the instant the tree settles.
        //
        // Label predicates (not testTag identifiers) because CMP does not expose sibling chips'
        // testTags to XCUITest — only the first element in a group propagates its identifier:
        //   - bookmarks: "0 bookmarks" (CONTAINS 'bookmark')
        //   - sleep: icon contentDescription "Sleep timer" + text "Sleep" (CONTAINS 'sleep')
        //   - speed: text "1×" (CONTAINS '×', U+00D7)
        let bookmarksPill = app.buttons.matching(NSPredicate(format: "label CONTAINS[c] 'bookmark'")).firstMatch
        let sleepPill = app.buttons.matching(NSPredicate(format: "label CONTAINS[c] 'sleep'")).firstMatch
        let speedPill = app.buttons.matching(NSPredicate(format: "label CONTAINS '×'")).firstMatch
        let corePillsPresent = NSPredicate { _, _ in
            bookmarksPill.exists && sleepPill.exists && speedPill.exists
        }
        // 900 s: playPause appeared but the CMP tree can still be settling under CI load; the cap
        // was raised repeatedly as CI contention grew (120 → 180 → 240 → 300 → 400 → 600 → 900 s)
        // after observing total test times climb toward the previous limit under heavy sequential
        // runs and memory-pressure jetsam that freezes the accessibility bridge mid-populate.
        let pillsResult = XCTWaiter.wait(
            for: [XCTNSPredicateExpectation(predicate: corePillsPresent, object: nil)],
            timeout: 900
        )
        XCTAssertEqual(pillsResult, .completed,
                       "Player must offer bookmarks, sleep-timer and speed controls")
        // The harness audiobook has no chapters, so the Chapters pill is intentionally hidden.
        XCTAssertFalse(chaptersPill.exists,
                       "A chapterless audiobook must not show the Chapters pill")
    }

    // MARK: - Scenario 04-G: Back navigation

    /// 04-G.1 — Tapping '← Back' from the player returns to the library.
    func testAudiobookPlayerBackNavigationReturnsToLibrary() throws {
        _ = app.activityIndicators.firstMatch.waitForNonExistence(timeout: 15)
        // Gate on the home sections, not just the (absent) spinner: the 10 s tile wait below
        // starts counting from app launch otherwise and trips under CI clone contention.
        XCTAssertTrue(waitForLibraryHome(in: app), "Library home must load")
        XCTAssertTrue(waitForLibraryTile(audiobookTile, in: app, timeout: 10))

        let backButton = openReader(from: audiobookTile, in: app)
        XCTAssertTrue(backButton.waitForExistence(timeout: 10), "Player screen must open")
        // Retry the back tap if the first is swallowed while the player is still settling — the
        // failure mode that made this the suite's last flake (both retry iterations failed while
        // sibling tests using the same openReader passed).
        tapBackToLibrary(backButton, in: app)
    }
}
