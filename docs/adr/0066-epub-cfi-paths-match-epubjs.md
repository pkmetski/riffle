# ADR 0066 — EPUB CFIs are numbered by the OPF spine and the XHTML DOM, as epub.js does

**Date:** 2026-12-29
**Status:** Accepted
**Amends:** [ADR 0013](0013-epub-cfi-translator-for-progress-sync.md), [ADR 0028](0028-annotations-anchor-on-abs-epub-cfi.md)

## Context

ADR 0013 defined the CFI exchanged with Audiobookshelf as "spine step + character-count path", and ADR 0028 made the same CFI the permanent anchor for annotations. The implementation disagreed with epub.js, the CFI code ABS's web reader runs, in three places (#1536):

1. **Spine step.** Riffle numbered `/6/N` by position in Readium's `readingOrder`. Readium leaves `linear="no"` itemrefs out of `readingOrder`, but a CFI spine step counts every OPF itemref. In a book whose cover is `linear="no"`, every Riffle CFI pointed one chapter early, and every epub.js CFI opened one chapter late.
2. **Element steps.** The chapter was parsed as HTML. HTML treats a self-closed `<a id="x"/>` as an open tag that swallows the content after it, so element indices after such an anchor differed from the file.
3. **Text steps.** An odd step `2k+1` is the slot after the k-th element child, and its offset counts every character in that slot. Riffle numbered only the non-blank text nodes, so text after an inline element got the wrong step.

When an inbound CFI failed to resolve, the reader fell back to the book-wide `ebookProgress`, which each client measures on its own scale, and then pushed that wrong place back over the server's.

## Decision

**epub.js 0.3.x is the reference, not an abstract reading of the CFI spec.** ABS is the only peer that speaks `CfiDialect.EPUB_JS`. Compatibility is checked against CFIs epub.js itself writes and reads, which are kept as test vectors in `CfiChapterDocumentTest`.

- **Spine steps** come from the OPF spine, `linear="no"` items included (`CfiSpineMap`, `readOpfSpineHrefs`). An itemref missing from the manifest keeps its slot. Every path uses this one numbering: the live reader on both platforms, `EbookCfiTranslatorImpl` (Android), `IosEbookCfiTranslator`, and annotation anchors.
- **In-chapter paths** come from `CfiChapterDocument`. It parses XHTML chapters as XML (ksoup's XML parser, on JVM and Kotlin/Native) and plain HTML chapters as HTML, numbers elements and text slots as epub.js does, and maps them to and from Riffle's readable-character offsets.
- **Reads are dual.** A path is read as standard first, then as Riffle's legacy numbering. When both resolve to different places, the caller's expected position (a highlight's quote, an annotation's stored progression) decides. If neither resolves, the reader opens at the deepest element that does, then the chapter start.
- **Writes are always standard.**
- When an inbound CFI names a chapter, the reader opens in that chapter. It never falls back to the book-wide `ebookProgress`; that fallback stays only for an empty or non-CFI location.

### Repairing stored annotations

Annotations written before this change are rewritten in place, on open, on both platforms. A rewrite happens only when the old reading is confirmed:

- **Spine step.** A CFI whose step is exactly the old reading-order step for its chapter gets the OPF step. CFIs that already carry the OPF step are left alone.
- **In-chapter path.** A legacy path is rewritten only if its legacy reading matches the stored quote (highlights) or the stored progression (other types). Annotations sharing one CFI are rewritten together, so emphasis rows stay attached to their highlight.
- **Otherwise** the row is untouched and keeps resolving through the dual read.

A rewrite bumps `updatedAt` and `lastModifiedByDeviceId` like any other edit, so it syncs.

### Dialect scope

Only `CfiDialect.EPUB_JS` peers (ABS) exchange CFIs.

- **Komga and Kavita** (`PAGE_NUMBER`) store an opaque page number. `CatalogProgressRemotes` bypasses the translator for them, and the reader never parses their location as a CFI, so this change does not touch them.
- **Annotation anchors** are Riffle's own CFIs whatever the source, so the repair runs for every book.

## Consequences

- A position or highlight written by Riffle opens at the same place in the ABS web reader, and the reverse.
- Legacy CFIs keep working indefinitely through the dual read. The repair only shortens the time spent on the legacy path.
- A future change to the CFI writer must keep the epub.js vectors in `CfiChapterDocumentTest` green. They are the contract, and regenerating them means running epub.js, not editing the expected strings.
