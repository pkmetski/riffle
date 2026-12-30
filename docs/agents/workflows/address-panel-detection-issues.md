# Address Panel Detection Issues

> **Agnostic workflow procedure.** This file is the single source of truth for the *steps* of this workflow and is followed by any agent (Claude Code via the `/`-command shim, or Codex/Cursor/Gemini reading `AGENTS.md`). Repo-wide **rules** — tests required before a PR, commit discipline, branch protection / never `--admin`, no empty commits, iOS/Android parity, no real book titles — live in [`AGENTS.md`](../../../AGENTS.md) and [`docs/agents/`](../) and are referenced here, not copied.

Work through all open GitHub issues labeled `panel-view-issue` one at a time. Each issue reports a comic page where the detector returns the wrong panel count, wrong regions, a false Fallback, or a panel crop that cuts off a speech balloon. The fix cycle is: **claim the issue with `in-progress` (2a) -> fetch the original page privately (2a) -> prove the repro is faithful (2b-fidelity) -> check agreement with the user report (2b-agreement) -> write a failing SYNTHETIC regression test (2c) -> render every generated page next to its original and confirm it is a faithful representation BEFORE touching the algorithm (2c-visual) -> fix -> pass -> device-verify (2g-device) -> close via the PR's `Closes #N` link**.

**The iron rule: no conclusion from an unverified reproduction.** Every diagnosis must rest on output you reproduced coordinate-for-coordinate against device ground truth (the issue's "Detected panels" list or the pulled `files/comic-panels/*.json` cache). If your decode, book, or page hasn't been proven to match what the device did, you are guessing.

**Copyright rule: the real page never enters the repo, an issue, a gist, or a commit.** Reports reference the page (ADR 0062 amendment, 2026-12-18); you pull it privately, keep it in a scratch directory outside the repo, and commit only a geometry-faithful synthetic fixture. **No real book titles anywhere** (commits, PRs, comments, tests) — use opaque IDs only.

## Repo context

| What | Where |
|---|---|
| Detection algorithm (commonMain, runs on Android + iOS) | `core/domain/src/commonMain/kotlin/com/riffle/core/domain/comic/panel/PanelDetector.kt` |
| Balloon detection (luma-based) | `core/domain/src/commonMain/kotlin/com/riffle/core/domain/comic/panel/BalloonDetector.kt` |
| Balloon ownership | `associateBalloons` stage at the end of `detectFromMask` (grid-gated; skipped for Fallback or `grid == null`) |
| Crop model | `PanelRegion.crop` (optional) and `PanelRegion.cropBox` (`crop ?: this`); schema v45 |
| Crop consumers | `PanelOverflowTransform` (`core/domain/.../PanelOverflowTransform.kt`) and `CbzPanelViewer` (`feature/reader-ui/.../CbzPanelViewer.kt`) read `cropBox` |
| Synthetic tests (run on iOS too) | `core/domain/src/commonTest/kotlin/com/riffle/core/domain/comic/panel/` — `PanelDetectorTest.kt`, `BalloonDetectorTest.kt`, `BalloonRegressionTest.kt` |
| Mask-fixture / real-image tests (JVM only) | `core/domain/src/jvmTest/kotlin/com/riffle/core/domain/comic/panel/PanelDetectorImageTest.kt`, resources in `core/domain/src/jvmTest/resources/panel-detection-fixtures/` (legacy Sanitized-Page-Mask fixtures, still valid for non-balloon stages) |
| Cache schema constant | `PANEL_CACHE_SCHEMA_VERSION` (currently 45) in `core/data/src/commonMain/kotlin/com/riffle/core/data/comic/panel/PanelCacheSchema.kt` |
| Reporter | `core/data/src/commonMain/kotlin/com/riffle/core/data/comic/panel/GitHubPanelReportRepository.kt` |
| Design / ADR | `docs/superpowers/specs/2026-12-18-balloon-aware-panel-crop-design.md`, `docs/adr/0062-panel-detection-reporting-system.md` |
| Run domain tests | `export JAVA_HOME="$(ls -d /Applications/Android\ Studio.app/Contents/jbr/Contents/Home 2>/dev/null \|\| /usr/libexec/java_home)"; ./gradlew :core:domain:jvmTest --tests "*Panel*" --tests "*Balloon*"` |
| iOS path of commonTest | `./gradlew :core:domain:iosSimulatorArm64Test` |

**Android + iOS parity (AGENTS.md):** detection, model, and consumer logic goes in `commonMain`; tests go in `commonTest` so `iosSimulatorArm64Test` exercises the same code. Never fork a private platform copy.

## Phase 1 — Fetch issues

```
gh issue list --repo pkmetski/riffle --label panel-view-issue --state open --json number,title,body,createdAt,labels
```

**Skip issues already in progress.** Do NOT pick any issue that already carries the `in-progress` label — it is being worked on (by you in another session or by someone else). Filter it out when selecting the next candidate:

```
gh issue list --repo pkmetski/riffle --label panel-view-issue --state open --search '-label:in-progress' --json number,title,body,createdAt,labels
```

**Claim the issue before starting work.** The moment you begin the cycle for an issue (2a), add the `in-progress` label so no other session picks it up:

```
gh issue edit <N> --repo pkmetski/riffle --add-label in-progress
```

Remove it again if you abandon the issue without closing it (e.g. you leave it open with a comment on what remains), so it returns to the candidate pool:

```
gh issue edit <N> --repo pkmetski/riffle --remove-label in-progress
```

**Sequencing and isolation rules:**

- **Investigation** — issues may be investigated in parallel, each in complete isolation. Do not let one issue's diagnosis bleed into another's.
- **Fixes are always applied in sequence** — finish the full cycle (2a-2h) for one issue before starting the next. Never apply two algorithm changes at once.
- **Cross-issue fixes** — if fixing one issue may incidentally fix another, do not close the second on theory. (1) Re-reproduce the second page through the updated algorithm, (2) confirm the reported failure is gone per the 2f gate, (3) verify no new regression. Only then close it citing the first fix.

## Phase 2 — For each issue

### 2a. Claim the issue, then fetch the ORIGINAL page privately

First, claim the issue so no parallel session picks it up:

```
gh issue edit <N> --repo pkmetski/riffle --add-label in-progress
```

The report does not contain an image or a mask gist. The issue body carries a source reference:

```
**Book ID:** `<bookId>`
**Page:** <pageIndex> (0-based index)
**Source ID:** `<opaque catalog item id>`
**Library type:** <type>
```

(Older reports, pre-2026-12-18, instead link a mask gist; those masks still reproduce non-balloon failures, but balloon bugs cannot be reproduced from them.)

1. Read **Book ID**, **Source ID**, **Library type**, **Page (0-based)** from the issue body.
2. Fetch the original page from the source backend. Komga: `GET /api/v1/books/<bookId>/pages/<pageIndex+1>` (pages are 1-based in the API; credentials are in memory — see the Komga test-server memory; ABS uses its equivalent item/ebook endpoint). Save to a scratch directory **outside the repo** (e.g. the session scratchpad).
3. If the source no longer holds the book, say so in a comment and degrade to whatever geometry the report text carries (Detected / Expected panel lists). If nothing usable remains, comment asking the reporter for a different page and skip.

Keep the page private and local. Never commit it, attach it to an issue, or upload it anywhere.

### 2b. Understand the expected outcome

Read the issue body carefully:
- How many panels does the user expect, and where (the "Expected panels (user-drawn)" list)?
- Is the problem a false Fallback, wrong count, wrong reading order, a crash, or a balloon cut off by the crop?
- Note the expected `PanelSource` (`Auto` for real detection, `Fallback` for whole-page).

### 2b-fidelity. MANDATORY fidelity gate — reproduce the reported output BEFORE writing any test

The issue's **"Detected panels"** list is the exact output the device produced. Your reproduction is trustworthy only when your pipeline reproduces that list **coordinate-for-coordinate (±2px)**.

There is now ONE luma path (the two-loader mask selection no longer applies):

1. Decode the privately fetched page at full resolution to float BT.601 luma (`0.299/0.587/0.114`, exactly as `AndroidPageImageDecoder` does) into a `PixelGrid`.
2. Run `PanelDetector.detect(grid, pageIndex, originalWidth = <true page width>, originalHeight = <true page height>)` — the real device path, which also runs balloon association.
3. Compare the resulting artwork boxes with the issue's "Detected panels". `detectedPanels` in reports are ARTWORK boxes (not crop boxes), so they stay comparable across reports.

- **Match** -> the repro is faithful; proceed.
- **Mismatch** -> STOP. Do not touch the algorithm. Find the divergence first:
  1. Confirm you fetched the right page (page index 0-based vs API 1-based; right book/source). If unsure, pull the device caches (`adb shell run-as com.riffle.app ls files/comic-panels/`) and match the issue's list against a cached page.
  2. Check the decode matches the device (full-res, BT.601, no resampling surprises; device uses `inSampleSize` scaling — mimic it if the scale differs).
  3. If the replication still mismatches, the installed APK diverges from the working tree or the cache is stale — resolve that before proceeding.

The #783/#784 fiasco (two failed fix rounds, wrong book verified on device) is what an unchecked repro costs.

### 2b-agreement. CRITICAL — run the CURRENT algorithm and compare against the user's report

After the fidelity gate, put the current working-tree output side-by-side with the TWO lists in the issue body: "Detected panels" (what the device produced) and "Expected panels (user-drawn)". Answer explicitly, in writing, before doing anything else:

1. **Does the current output AGREE with the reported-bad "Detected panels" list (±2px)?**
   - **Yes** -> the bug is LIVE. This holds even if the coordinates also match an existing test's *expected* values — that test pinned wrong behaviour (#787: the report matched the #784 fix's own "correct" assertion).
   - **No** -> do NOT conclude "already fixed" from this alone; go to step 2.
2. **Does the current output satisfy the user's expectation?** Check every user-drawn panel (position and extent, not just count). For a balloon report, also check `cropBox`: does the owner panel's crop include the whole balloon? "Different from the bad output" is not "matches what the user drew".
3. **Check the timeline.** Compare the issue's `created_at` with the commit/install time of any fix you believe covers it. A report filed after a fix was installed is evidence the fix did NOT resolve it.

**Never rationalize a disagreement away.** Closing as "already fixed" requires BOTH current output disagreeing with the reported-bad list AND matching the user-drawn expectation AND a consistent timeline.

### 2c. Write a failing regression test — GEOMETRY-FAITHFUL SYNTHETIC fixture, never the real page

The committed fixture is a procedurally generated grayscale `PixelGrid` built from the page's MEASURED geometry (panel boxes, gutters, frame lines, and — for balloons — a **dark-outlined oval of uniform fill** holding generic dark lettering blobs at the measured density). The `BalloonDetector` is hue-agnostic (keyed on the dark outline + fill uniformity + glyph count, not fill brightness), so reproduce the real balloon's **fill colour/luma and the colour of the panel behind it** when they matter — e.g. a white balloon on a coloured panel with white gutters was the #1455 failure the brightness-era detector missed. No copyrighted art, no real words. It must trip the exact trigger of the bug.

#### The synthetic image ALWAYS spans the WHOLE page

Every report produces a synthetic fixture that renders the **entire page**, never a lone panel or a partial crop — the raster must be the full page width × height (the `originalWidth`/`originalHeight` from the report), with every panel drawn onto it and gutters/background filling the rest. The detector is a whole-page pipeline (background estimate, border flood-fill, projection grid); a fixture that is only a sub-region of the page exercises the wrong code path and will not reproduce the failure.

**Which panels get drawn — pick the set that tiles the whole page:**

1. **User-drawn panels cover the entire page** → draw **exactly the "Expected panels (user-drawn)" set**. "Cover the entire page" means the user's boxes (plus gutters between them) account for the full page with no large undrawn artwork region left over.
2. **User-drawn panels do NOT cover the whole page** (the user only outlined the panel(s) they care about, leaving the rest of the page unaccounted for) → draw the **union of the user-drawn panels AND the algorithm's "Detected panels"**, so together they tile the complete page. Where a user-drawn box and a detected box describe the same panel, use the user-drawn geometry (it is the ground truth); add the detected boxes only to fill the regions the user left out.

Either way the end result is a single synthetic raster of the **whole page** populated with panels. If after unioning both lists there is still a bare region (neither list touches it), fill it with plausible synthetic artwork/gutter consistent with the measured layout so the page is complete — but never leave the page partially rendered.

This full-page composition rule applies to BOTH committed artifacts below — the procedural `commonTest` `PixelGrid` and the versioned `jvmTest` PNG are rendered from the same whole-page geometry.

**MANDATORY for EVERY issue — two coupled artifacts, both committed:**

1. **A procedural `commonTest` fixture** (in-memory `PixelGrid` built by a `page()` helper) that runs on iOS via `iosSimulatorArm64Test`.
2. **A committed, VERSIONED synthetic PNG** rendered from the *same* measured geometry, under `core/domain/src/jvmTest/resources/panel-detection-fixtures/`, plus a `jvmTest` loader test (`<Issue>ImageTest.kt`, in the style of `Issue1476ImageTest`) that decodes it to full-res BT.601 luma and runs the detector. The real copyrighted page is NEVER committed — only this synthetic render is. The PNG is part of the regression: it proves the fix holds on a real decoded raster, not only on an in-memory grid, and it is checked into git (versioned) so future changes are diffed against it.

**Both the procedural fixture AND the image loader test MUST assert that the specific EXPECTED panels are present** — not merely the panel count and not merely "source == Auto". Assert each expected panel's position and extent with a `hasPanel(x, y, w, h, tol)`-style check (one assertion per expected panel), so a detector change that returns the right *number* of panels in the wrong *places* still fails. Keep a tolerance (≈16–20px) to absorb decode/scale jitter; JPEG-free PNG rendering keeps the two fixtures within a few px of each other.

Put the commonTest in **`core/domain/src/commonTest/kotlin/com/riffle/core/domain/comic/panel/`**, in the style of `BalloonRegressionTest` (the #1455 regression) / `Issue1476RegressionTest`. Use `PanelDetectorTest.kt` / `BalloonDetectorTest.kt` / a new `<Issue>RegressionTest.kt`; reuse the existing synthetic-grid helpers rather than writing new ones. Use kotlin.test conventions (message LAST) and plain camelCase-or-simple backtick names with no commas or parentheses (Kotlin/Native rejects them).

A note on the detector path: clean straight gutters put the page on the **projection** path; slanted/irregular gutters hand it to the **connected-component** path. Build the synthetic on whichever path the real page used (confirm with the 2b-fidelity trace), so the fixture exercises the same code the device did and the fix is actually covered.

Assertions:

- **Non-balloon bug:** `source` (Auto vs Fallback), panel count, AND the position/extent of **each** expected panel via `hasPanel`, in BOTH the procedural and the image test.
- **Balloon-overflow bug (assert BOTH):**
  1. the owner panel's **artwork box is unchanged** (detection geometry untouched — otherwise the page risks Fallback), AND
  2. the owner's `cropBox` **grows to include the balloon** (e.g. `cropBox.x` about the balloon's measured left edge), AND the **non-owner panel's `crop == null`**.
- **No-overflow invariant:** balloons fully inside their panel leave every `crop == null`.

Run both tests. **They must fail (RED)** on the pre-fix code. If a test passes already, the synthetic fixture doesn't reproduce the real geometry — compare against your private page measurements and fix the fixture, not the assertion.

**No conditional skips** (`if (...) return`). A silent skip is worse than no test.

Legacy: if the failure is a non-balloon mask-level problem on an older report with a mask gist, the `PanelDetectorImageTest` (jvmTest, `loadMaskFixture`) pattern still applies, but prefer a synthetic commonTest fixture for anything new.

### 2c-visual. MANDATORY visual gate — present every generated page beside its original and confirm faithfulness BEFORE applying any fix

A synthetic fixture that reproduces the detector's coordinates (2b-fidelity) can still *look* nothing like the real page — wrong balloon fill, wrong panel-vs-background luma, a gutter where there is none — and then the fix is tuned against a lie. Before touching the algorithm (2d/2e), prove the generated raster is a faithful rendering of the real page, visually, side by side.

Do this for **every generated page produced for the issue** — the procedural `commonTest` `PixelGrid` AND the versioned `jvmTest` synthetic PNG (2c). Both must be shown, because they are rendered from the same geometry but can diverge.

1. **Render each generated fixture to a viewable PNG** in the scratch directory outside the repo (for the in-memory `PixelGrid`, dump its luma to a grayscale PNG; the versioned fixture PNG is already an image). Never write these renders into the repo.
2. **Place each generated page next to the privately fetched original** (same page, same scale) — a side-by-side composite, or the two files opened together — and present them (Read tool / inline) so the match can be judged by eye.
3. **Confirm each generated page is a faithful representation of its original**: panel boxes and gutters land in the same places; balloon ovals sit where the real balloons sit with the same fill-vs-panel luma relationship; nothing material is missing or invented. State the verdict in writing, per fixture.
4. **Mismatch -> STOP. Do not apply the fix.** Fix the *fixture* (not the assertion, not the algorithm) until the generated page faithfully matches the original, then re-run 2b-fidelity. Only once every generated page is confirmed faithful do you proceed to diagnosis (2d) and the fix (2e).

This gate is in addition to the coordinate-level fidelity gate (2b-fidelity): 2b-fidelity proves the *detector output* matches; 2c-visual proves the *image you fixed against* matches. Both must pass before any algorithm change.

### 2d. Diagnose the failure

Read `PanelDetector.kt` (and `BalloonDetector.kt` for balloon bugs) end-to-end before touching them. Failures are usually in:

- **Binarization** — wrong background estimate. Check `estimateBackground()` (85th percentile of border samples).
- **Projection grid** — `gridByProjection()` wrong cells when the gutter is too narrow (< 15 px) or a row band is "suspicious".
- **Flood fill / CC** — gutter not reachable from the border -> panels merge. Add `[DEBUG-panel]` logs around the BFS.
- **filterAndTighten / splitAtInternalGutters** — tiny gutter -> split fails; thick internal gutter -> false split.
- **Global sanity checks** — `applyGlobalSanityChecks()`; prefer a targeted fix over widening a global threshold.
- **Balloon detection / association** — see the next subsection.

Use the `PANEL_CACHE_SCHEMA_VERSION` history to understand what each past fix addressed. Don't reopen old bugs.

#### Balloon issues (crop cuts off a speech balloon)

A panel is its drawn border PLUS the balloons drawn outside it that belong to it.

- `BalloonDetector` finds balloons on the ORIGINAL luma grid: threshold bright (`~200`, stable 170-230), flood-fill from the page border, keep enclosed regions, fill holes (lettering), label; then conservative filters (area band, lettering density band, thin dark rim, roundness). The binarized mask CANNOT do this — it shreds a balloon's interior into ~1300 pockets — so never try to debug balloons on a mask.
- `associateBalloons` assigns each balloon to the panel with the **greatest overlap** with the balloon bbox (tail detection is deferred; add it only as a tie-breaker if a real case needs it). A balloon fully inside its owner's artwork is a no-op, so in-panel false positives are harmless; only overflowing detections can change a crop.
- The owner's `crop` = artwork box unioned with its owned overflowing balloon boxes, clamped to the page. The neighbour is never widened.
- **The crop box is display-only.** Detection, ordering, hit-testing (tap regions) and sanity geometry stay on the artwork box. Never widen the artwork box to fix a balloon bug.
- `PanelOverflowTransform` / `CbzPanelViewer` consume `cropBox`, including the SPLIT / SMART_SPLIT halves (sub-rectangles of the crop box with `crop == null`), so balloons stay whole in every overflow mode. A balloon fix must be checked with overflow OFF, SPLIT, and SMART_SPLIT.
- Anti-goals: a no-overflow page must have crops byte-identical to before; a false-positive balloon must not inflate a crop into whitespace/art; the feature must never trip `overlapRejectFraction` and drop a page to Fallback.

### 2e. Fix the algorithm

- Make the smallest change that passes the new test without breaking any existing test.
- New logic goes in `commonMain` (both platforms), never a private platform copy.
- If you add or tighten a `Config` parameter, document it inline (KDoc) or in the ADR parameter table.
- If the fix changes detection output for cached pages, bump the schema (see 2g-schema).

### 2f. Verify the fix against the page

**Required gate — complete ALL steps before announcing the issue fixed:**

1. **Re-run the private original page** through the fixed pipeline (the same luma decode as 2b-fidelity) and capture the panel artwork boxes and `cropBox`es. Look at the page (Read tool on your scratch copy) to judge plausibility.
2. **Run the synthetic regression test** and the surrounding suites.
3. **Analyse:** is the reported failure still present?
   - Still present -> NOT fixed; back to 2d.
   - Gone -> confirm the specific panel/balloon reported IS now right, no previously-correct panel disappeared, coordinates are geometrically plausible.

Device-scale caveat: the device decodes with `inSampleSize` (e.g. 2). If full-scale is green but device-scale is unknown, run the private page downscaled too, and add a synthetic downscaled test if behaviour differs.

**Do not announce fixed until 2f shows it is.**

### 2f-boundary. Threshold changes require boundary tests

If the fix adds or changes ANY numeric threshold (width fraction, gap size, shift floor, bright threshold, balloon area band, lettering-density band, rim thinness, roundness), add synthetic tests pinning BOTH sides of the boundary: one input just inside the trigger zone (fires) and one just outside (does not). The #786 regression shipped because the merge fix was tested only where it was intended to fire. Also enumerate other real layouts sharing the geometric signature; if two are indistinguishable geometrically, use a content-based discriminator (see `boundaryContinuesThroughColumn`), not a tighter threshold.

### 2g. Confirm GREEN

```
./gradlew :core:domain:jvmTest --tests "*Panel*" --tests "*Balloon*"
./gradlew :core:domain:iosSimulatorArm64Test
```

All tests must pass, including the new one and every pre-existing one. If a module or its first `commonTest` was added, make sure it is listed in `.github/workflows/ios.yml`. Per AGENTS.md also run `riffleChecks` and `:core:domain:ktlintCheck` (and the other compile gates) before pushing.

### 2g-device. Device verification — REQUIRED before close

JVM green is necessary but not sufficient. Needs explicit user permission to build/install (AGENTS.md); use your own AVD by serial, never other emulators.

1. Build (`:app:assembleDebug`), `adb install -r`, and invalidate the book's panel cache (schema bump, or `run-as com.riffle.app rm files/comic-panels/<file>.json`).
2. Open THE BOOK THE ISSUE CAME FROM **by its Source ID / Book ID** (do not assume — the #783/#784 round was "verified" in the wrong book), go to the reported **page (0-based index + 1 for display)**, and page through the reported page plus about 5 pages on each side in Panel View.
3. Pull the regenerated cache JSON and diff it against the expected panel list — authoritative over screenshots. Geometry-audit EVERY freshly detected page: no sliver panels (< 12% page width), no cross-row talls (h > 60% with w < 55%), no out-of-bounds boxes, plausible counts. For balloon fixes, also audit `crop`: it should be present only where a balloon genuinely overflows, and never wrongly grown on the +/-5 sweep pages.
4. Screenshot the reported panel(s) for visual confirmation. For balloon fixes confirm the whole balloon is visible in all three overflow modes (OFF, SPLIT, SMART_SPLIT).
5. If another book is affected by the changed code path, repeat the sweep there.

Verification exercises the pipeline (schema invalidation -> decode -> detect -> cache write). If the source book is unavailable, document the degraded mode: synthetic + private-page JVM tests stand as algorithm verification, and the device check reduces to confirming the schema bump invalidates old caches plus a sweep on any available book that exercises the changed path.

### 2g-schema. Bump the cache schema

Any change to detection OR to the stored panel shape (e.g. `crop`) requires bumping `PANEL_CACHE_SCHEMA_VERSION` (currently 45) in `core/data/src/commonMain/kotlin/com/riffle/core/data/comic/panel/PanelCacheSchema.kt`, with a history entry describing what stale caches hold. Both Android `JsonPanelStore` and iOS `IosJsonPanelStore` consume this one constant, so a single bump covers both. Without it devices keep serving old wrong panels and the fix looks broken. Merge-conflict note: if main also bumped, renumber to N+1.

### 2h. Close the issue — ONLY if actually fixed

**STOP before closing. Every item below must be YES. Otherwise leave the issue open, remove the `in-progress` label, comment what was attempted and what remains, and move on.**

**The only reason to close an issue is that it was actually fixed.** If the algorithm can't handle the layout, the fix regresses other tests, it's a known limitation, or you ran out of leads — do not close.

Pre-close checklist:
- [ ] **2c-visual passed**: every generated page (procedural `PixelGrid` render + versioned PNG) was shown side-by-side with its original and confirmed a faithful representation BEFORE the fix was applied.
- [ ] **2f passed**: the synthetic regression test is GREEN and the detector's output on the private page matches the user-drawn expectation (count, positions, source, and for balloons the owner's `cropBox`) — not merely "different from the bad output".
- [ ] **2g passed**: all panel/balloon tests pass on JVM AND `iosSimulatorArm64Test`, including pre-existing ones.
- [ ] **2g-device passed** (or explicitly documented as degraded) on the correct book.
- [ ] **The fix was applied in this session** — do not close an issue whose fix merged on a prior branch that you haven't re-verified against the current tree.
- [ ] You can name the specific assertion that would fail if the fix were reverted.

If device verification was skipped or degraded, say so in the closing comment.

**Never delete an issue, and never close it by hand.** The issue is closed by the merged PR through GitHub's standard `Closes #N` link — do NOT run `gh issue close` and NEVER run `gh issue delete`. The PR body carries one `Closes #N` line per issue it resolves; when the PR merges, GitHub auto-closes the linked issue(s), keeping the issue↔PR link visible in the history.

Comment with a fix summary first (no real book titles — opaque IDs only), leave the issue OPEN, and let the PR's `Closes #N` close it on merge. Reports no longer carry a gist — but if the issue is an OLD report that still links a mask gist, delete that gist first (the gist is private copyrighted art, not the issue):

```bash
gh issue comment <N> --repo pkmetski/riffle --body "Fixed in <branch>. Added regression test \`<test name>\` (commonTest, runs on iOS) that reproduces the failure on a geometry-faithful synthetic fixture; passes after the fix. Closing via PR #<PR> (\`Closes #<N>\`)."
gh gist delete <gist-id>        # ONLY for legacy reports that link a mask gist — never the issue itself
```

Then ensure the PR that carries the fix lists `Closes #N` (one line per issue this PR resolves) near the top of its body, per `AGENTS.md § Reference the source issue in the PR`. The merge closes the issue; the `in-progress` label is retired automatically when the issue closes. Do not remove `in-progress` by hand on a fixed issue — leave it so parallel sessions still see the issue as claimed until the PR merges.

## Common failure patterns and fixes

| Symptom | Likely cause | Fix direction |
|---|---|---|
| Fallback on a clearly-panelled page | Background estimate too dark -> gutter reads as content | Adjust border sampling or contrast threshold |
| Too many panels (page split in half) | Internal gutter threshold too aggressive | Raise `internalGutterMaxFraction` or `internalGutterFloodFillFraction` |
| Too few panels (adjacent panels merged) | Gutter not flood-fill-reachable | Check for a stray pixel closing the gutter; fix `splitAtInternalGutters` |
| Projection returns 1 huge cell instead of grid | All rows suspicious | Narrow the "suspicious" threshold or handle partial-width splash separately |
| Panel top/bottom cut off | Caption box touching border lets flood-fill in; thin margin below caption triggers a false split | Guard in `splitSinglePanelRecursively`: skip split if either sub-bbox < `minPanelDimensionFraction` |
| Wrong reading order | Panels not clustered into row bands | Check `PanelOrderer` y-overlap tolerance (50%) |
| Balloon cut off by the zoom crop | Balloon overflows the artwork box into a neighbour/gutter and isn't in the owner's `crop` | Check `BalloonDetector` found it (luma thresholds/filters) and `associateBalloons` picked the right owner; never widen the artwork box |
| Balloon whole in plain Panel View but clipped in SPLIT/SMART_SPLIT | A consumer reads artwork box instead of `cropBox` | Make `PanelOverflowTransform` / `CbzPanelViewer` use `cropBox` |
| A crop grew into whitespace/art | False-positive balloon | Tighten the lettering-density / rim / roundness filters and pin both sides with boundary tests |

## Red flags — stop and diagnose

- You are about to commit the real page, a crop of it, or a mask/thumbnail of it — STOP. Only synthetic fixtures are committed.
- You are writing a real book title in a commit, comment, or test name — use the opaque ID.
- You tried to detect balloons on the binarized mask — it cannot represent them; use the luma `PixelGrid`.
- You widened a panel's artwork box to fix a balloon — wrong layer; use `crop`/`cropBox` (artwork geometry feeds the Fallback sanity check).
- The new test was added only to `jvmTest` and has no `commonTest` counterpart — iOS never runs it; move/add it in `commonTest`.
- You wrote `if (!file.exists()) return` anywhere — delete it; silent skips hide regressions.
- New test passes immediately without a code change — the synthetic fixture doesn't reproduce the geometry; fix the fixture.
- The synthetic fixture renders only one panel or a sub-region instead of the full page — it exercises the wrong pipeline path; render the WHOLE page (user-drawn set if it tiles the page, else user-drawn ∪ detected) per 2c.
- Fixing this issue breaks an existing test — you are regressing a prior fix; scope the change more narrowly (never edit the old assertion to match).
- You are widening a global sanity-check threshold — prefer a targeted fix; widening hides future failures.
- You applied the fix before showing the generated page beside its original — STOP; run the 2c-visual gate and confirm faithfulness first.
- You are about to run `gh issue close` or `gh issue delete` — don't; the issue is closed by the merged PR's `Closes #N` link and is never deleted.
- You picked up an issue without adding the `in-progress` label — claim it (2a) before any work so parallel sessions don't double-pick it.
