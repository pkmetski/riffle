# ADR 0028 — Annotations anchor on ABS-EPUB CFI, ABS-side only

**Status:** Accepted

## Context

Highlights, Notes, and Bookmarks (collectively [Annotation]s) need a position anchor that is stable across font/screen changes, survives EPUB re-uploads as best it can, and round-trips losslessly for future sync. Reflowable EPUBs have no fixed pages, so a page number is not a usable anchor. A complication is that a Confirmed-matched Readaloud exists as **two different EPUB files** — the ABS EPUB and the Storyteller EPUB — with different internal structure and therefore different CFIs (see [ADR 0023](0023-three-peer-unified-canonical-progress-sync.md), [ADR 0027](0027-storyteller-synced-bundle-is-the-readaloud-audio-source.md)). The translation between them is best-effort.

## Decision

Every Annotation anchors on an **EPUB CFI** — a CFI *range* for Highlights/Notes, a CFI *point* (the reader's top-of-viewport `currentLocator`) for Bookmarks — plus a stored text snippet and chapter href as a human-readable fallback and re-anchoring aid. The CFI is the load-bearing, irreversible anchor.

The **ABS EPUB is the canonical coordinate system** and the ABS Library Item is the key. Storyteller is only a [Readaloud] provider, so:

- A Storyteller-only (unmatched) book carries **no** Annotations.
- Annotations are created and displayed **only while reading the ABS side** in v1. The Readaloud (Storyteller) side stays pure playback.

CFI is the same coordinate family ABS already stores in `mediaProgress.ebookLocation` and that [ADR 0013](0013-epub-cfi-translator-for-progress-sync.md)'s `EpubCfiTranslator` operates on — so a future native ABS annotation API maps mechanically.

## Considered options

- **Per-logical-book, crossing the ABS↔Storyteller match via ADR 0023's cross-EPUB index.** Rejected as the *storage* model: the index is best-effort, and anchoring synced data (which must round-trip exactly, forever) on a lossy translation would permanently misplace highlights. Crossing the match to *display* ABS-anchored annotations on the Readaloud side is left as a deferred enhancement, where the lossiness is ephemeral and confined to a second-class surface.
- **Per-EPUB keying** (annotations scoped to whichever publication they were made in, never crossing). Rejected because, with ABS as the canonical home, keying by the ABS item gives the same exactness while letting annotations belong to the logical book.
- **Page-number anchors.** Rejected for EPUB — pages aren't stable under reflow. (Page anchors remain the natural choice if/when PDF annotations are added.)

## Consequences

- Annotations require an ABS EPUB; the affordance is absent on Storyteller-only books and on the Readaloud reading side in v1.
- Synced annotation data is always exact ABS-EPUB CFI; no best-effort translation ever enters the stored/synced record.
- EPUB only in v1. PDF (page + rect anchors, a different anchor type the W3C format can also carry) is out of scope.

## Amendment (2026-06-17): colour palette + rendering (#70)

The highlight colour is one of four tokens — `yellow` (default), `green`, `blue`, `red` —
modelled by `HighlightColor` (`core/domain`). Tokens are stored verbatim in
`AnnotationEntity.color`; an unknown/missing token resolves to yellow (sync forward-compat),
and the legacy `pink` token (the fourth swatch before its palette rework) resolves to `red`.
The four hues match the readaloud palette for visual consistency but are a separate, smaller
vocabulary (yellow default) decoupled from `ReadaloudHighlightColor`.

## Amendment (2026-07-01): unified palette + pink → red rework

`HighlightColor` is the single source of truth for BOTH hue and opacity across every reader
highlight — user annotations, the readaloud "now speaking" marker, the swatches in Settings,
and the annotation actions popup. `argb` is the FINAL rendered ARGB (colour + baked-in alpha,
`0x80` at time of writing); every consumer uses it verbatim, no per-theme override, no
runtime alpha multiplication. Changing hue or opacity is a single-file edit on `HighlightColor`
and it propagates to picker preview + rendered page in the same tick. The separate
`ReadaloudHighlightColor` enum is gone; `ReadaloudPreferences.highlightColor` holds a
`HighlightColor` directly.

The fourth swatch also changed from `pink` (rose-400, `#FB7185`) to `red` (red-500, `#EF4444`).
Any locally-stored `AnnotationEntity.color = 'pink'` row falls through
`HighlightColor.fromToken`'s unknown-name path to the YELLOW default — same treatment as any
stale token, no bespoke migration or alias. The readaloud palette also dropped `PURPLE`; a
persisted `PINK` or `PURPLE` enum name falls through `PrefCodecs.enum`'s unknown-name path to
the BLUE default. Consistent policy across both surfaces: fallback-to-default on read.

Rendering uses the shared `HighlightTintStyle` decoration with `HighlightColor.argb` piped through
verbatim — the tint's alpha channel is the palette's baked-in opacity (see the 2026-07-01
amendment above). Recolour updates the row in place (bumping `updatedAt`); delete sets the
`deleted` tombstone (bumping `updatedAt`) and tombstoned rows are excluded from the live query, so
they never render.

## Amendment (2026-12-29): anchors use standard CFIs and are repaired on open (#1536)

New anchors use OPF spine steps and epub.js in-chapter paths. A stored anchor is rewritten in place only when its legacy reading matches the stored quote (highlights) or stored progression (other types). All other anchors keep resolving through the legacy reading. The rule applies to every source, since anchors are Riffle's own CFIs. See [ADR 0066](0066-epub-cfi-paths-match-epubjs.md).
