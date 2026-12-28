# ADR 0066 — Continuous-mode CSS injection host divergences

## Status

Accepted — 2026-12-28, alongside #1510 (epic #1506, slice E4: lift continuous decoration dispatch
and the CSS/JS builders to `commonMain`).

## Context

Continuous reading mode renders each chapter in its own WebView (`android.webkit.WebView` on
Android, `WKWebView` on iOS) and injects ReadiumCSS plus the user's typography preferences as
`--USER__*` custom properties on `<html>`. Before #1510 the CSS/JS string construction was forked:
Android built it in `ContinuousStyleInjector`, iOS in the Swift `IosContinuousCssInjector`. The two
drifted (ADR-worthy bugs in the same family as the 2026-09-19 parity pass).

#1510 lifted the *pure string builders* to `feature:reader` commonMain
(`ContinuousStyleBuilders`, `ContinuousAnnotationJs`) and the *decoration dispatch* to
`ContinuousDecorationDispatcher`, so both hosts run the same code. During the lift a small number of
differences turned out to be **genuine rendering-engine divergences**, not drift. This ADR records
them so a future reader does not "unify" them back into a bug.

## Decision

The shared builders are parameterised by a normalised `ContinuousUserStyle` + explicit flags, and
each host maps its own preference object onto that model, reproducing its exact prior output. The
following stay host-specific **by construction**, and are the only sanctioned divergences:

1. **`!important` on custom-property HTML attributes.** Android emits
   `--USER__x: v !important;`; iOS emits `--USER__x: v;` (no `!important`). WebKit's HTML-attribute
   parser and its CSSOM (`setAttribute`) parser treat `!important` on a custom property
   inconsistently, so on iOS the inline style (which already wins the cascade) is used without it.
   Encoded as the `emitImportant` flag on `ContinuousStyleBuilders.buildUserStyleAttr`.

2. **Live typography updates.** Android re-sets the whole style attribute
   (`buildStyleSetAttributeJs`) and, for a theme switch, toggles `visibility` to avoid a flash
   (`buildStyleInjectionJs`). iOS uses the three-argument
   `element.style.setProperty(k, v, 'important')` / `removeProperty(k)` form
   (`IosContinuousCssInjector.buildStyleSetJs`), because WebKit silently drops `!important` when it
   rides inside a `setAttribute('style', …)` value, and only the per-property form makes
   ReadiumCSS's `[style*="--USER__…"]` selectors match on a live update. iOS additionally keeps the
   named-font quoted-concatenation form `'"' + 'Name' + '"'` (pinned by
   `IosContinuousCssInjectorTests`) — a WebKit serialization workaround. The live-update JS therefore
   stays host-specific; only the static attribute, the bundled `@font-face` block and the DOM-ready
   script are shared.

3. **Head assembly in `injectInto`.** The viewport meta (WKWebView's 980px default virtual
   viewport), the image-overflow cap, the ReadiumCSS link base URL
   (`https://readium_package/…` vs `riffle-epub://…`), and where in `<head>` the links/overrides go
   are host-specific. `injectInto` stays per-host and calls the shared builders for every string it
   inserts.

4. **Number formatting.** Margins and font-size percentages are formatted by each host's own numeric
   rules (`"1.0"` on Android vs `"1"` on iOS; `roundToInt` vs the Swift truncating form) before they
   enter the shared `ContinuousUserStyle`, because the preference types and their historical wire
   formats differ. The shared builder treats them as opaque strings.

Everything else — the `--USER__*` variable set and ordering, the scroll-on/advanced-on flags, the
`fontOverride`/`fontFamily` pairing, the bundled `@font-face` declarations, the DOM-ready script, the
chapter-slicing JS, every annotation/search/readaloud highlight JS builder, and the decoration
dispatch (which marks apply to which slice, the per-WebView dedup #1497) — is shared in `commonMain`
and verified on the iOS code path by `commonTest` (`ContinuousStyleBuildersTest`,
`ContinuousAnnotationJsTest`, `ContinuousDecorationDispatcherTest`, run on `iosSimulatorArm64Test`).

## Consequences

- The two platforms can no longer drift on the shared builders; a change lands once.
- The four divergences above are intentional. Removing one re-introduces a rendering bug on the
  affected engine, so each is covered by a host test (`ContinuousStyleInjectorTest` on Android,
  `IosContinuousCssInjectorTests` on iOS) that pins the host-specific output.
- Future continuous-mode CSS/JS work adds to the shared builders first; a host fork requires
  extending this ADR with the engine-level reason.
