# ADR 0066 — Comic Look (vintage-print stylization for Comic Book Archive)

[ADR 0050](0050-comic-book-archive-cbz-support.md) shipped the [Comic Reader] as a faithful page-image viewer, and [ADR 0055](0055-panel-view-for-comic-book-archive.md) added [Panel View] on top. Both render the archive's images as-is. We add **[Comic Look]** — an opt-in, render-time vintage-print stylization ("classic comic book look") applied over the existing art: a monochrome halftone dot screen on cream paper, at a selectable intensity. It never alters the archive, the decoded page bytes, or the canonical page position. The defining requirement is **zoom consistency**: the pattern must stay coherent between fit-whole and zoomed views, and must become *more* pronounced as the reader zooms in — the dots belong to the page, not the screen.

## Four architectural moves

### 1. One effect at a selectable intensity — not a tunable image editor

Comic Look is a single monochrome halftone dot screen on cream paper, exposed through one **Off / Low / Medium / High** control (the only page-effect picker; there is no separate pattern selector). The four values map to a blend strength — how strongly the styled page is composited over the original:

- **Off** (default) — the ADR 0050 baseline, unchanged (strength 0).
- **Low / Medium / High** — rising blend (≈5% / 12% / 20%). Kept gentle on purpose: the halftone is a coarse reconstruction, so a heavy blend dots over text and fine linework and destroys legibility.

Intensity is the *only* user-facing control — there is no dot-size slider, and the stored model carries a `ComicLook` enum (now just `Off`/`Halftone`) kept in lock-step with the intensity by the UI, so picking any intensity turns the one look on and picking Off turns it off. The blend is additionally **gated per-pixel by distance from paper-white** (`inkWeight`): near-white gutters, margins and page borders keep the untouched original, so the stylization sits inside the inked art and never bleeds a cream tint or stray dots onto what should be clean white — this both fixes the "applied-on-top, fake" look and keeps higher intensities legible.

An earlier iteration shipped multiple fixed presets (Ben-Day CMYK rosette, aged Newsprint with grain) and **no** intensity control; both were **rejected in practice** — at the faint default tuning the presets were indistinguishable from each other, and the newsstand/newsprint variants read as a generic photo filter rather than *pulp print*. The single halftone-plus-intensity model is what remains.

The one internal parameter that *must* vary is **dot pitch**, which is derived as a fraction of each page's long edge rather than an absolute pixel count. A fixed pixel pitch would render fine on a 1200 px scan and chunky on a 4000 px scan; scaling to the page's own dimensions keeps the visual coarseness consistent across books.

### 2. Bake into the page bitmap in image space — not a screen-space shader

This is the move the zoom requirement forces, and the one a future reader will question.

Comic Look is applied **once, to the decoded page bitmap, at its own resolution**, before the bitmap is cached and displayed. The reader's existing pinch-zoom and Panel-View transforms are `graphicsLayer` scale/translate over that bitmap (see the pipeline in `feature:reader-ui`), so magnifying a page magnifies the baked dots — the pattern is fixed to the page's pixels (**image space**) and grows with zoom. This is exactly the behaviour the requirement asks for.

The obvious alternative is a **screen-space GPU shader** (`RenderEffect` / `RuntimeShader` on Android, Skia `RuntimeEffect` on iOS) computing halftone per frame. It was **rejected for v1**:

- **`minSdk` is 24.** `RuntimeShader`/AGSL requires API 33 and `RenderEffect` requires API 31; plain `ColorFilter`/`ColorMatrix` (available on 24) cannot do halftone because halftone needs *spatial* sampling, not per-pixel colour math. A shader path would therefore **still require a full CPU bake as the fallback** for every device on API 24–32 — i.e. we would build and maintain two renderers for one feature.
- **Screen-space is the wrong default anyway.** A naive screen-space screen re-screens at the viewport every frame, so zooming reveals no additional pattern — the opposite of the requirement. Getting image-space behaviour out of a shader means threading the live zoom scale and image dimensions into it and keeping it in sync with *both* the pinch-zoom transform and the Panel-View transform — more moving parts for the same visible result the bake gives for free.
- **Panel View falls out for free.** Because the look lives in the bitmap, Panel View crops inherit it with no extra code; toggling Panel View never changes the art style.

Cost of the bake (CPU, off the main thread) is real. It is bounded two ways: styling runs at a capped resolution (a stylization tolerates slight softening), and adjacent pages are prefetched and pre-styled the way ADR 0055 prefetches panel detection. A procedural shader for crisper dots at extreme Panel-View magnification on API 31+ devices is a **progressive-enhancement item on the roadmap**, not v1.

### 3. One shared renderer over ARGB pixels — platforms only move pixels

The stylization math lives in **`core:domain` `commonMain`** as a pure Kotlin renderer operating on an ARGB `IntArray` (plus width/height and the chosen look). It is deterministic and platform-neutral, so it is pinned by a single **`commonTest`** that runs on both the JVM and `iosSimulatorArm64` — satisfying the parity rule that the iOS counterpart must execute the iOS code path.

Each platform host does only the pixel I/O at its existing decode seam:

- **Android** — `Bitmap.getPixels(...)` → shared renderer → `Bitmap.setPixels(...)`, inside the current `decodeSampledBitmap` path, before the `LruCache` store.
- **iOS** — Skia `Image`/`Bitmap` `readPixels` → shared renderer → write back to the `ImageBitmap`, inside the current `iosDecodeDownsampled` path, before its cache store.

No stylization logic is duplicated per platform. This also keeps the look out of the **panel-detection** decode path, which is a separate luma pipeline — the detector must keep seeing the original art, never the halftoned version.

### 4. A persisted preference with per-book override — Comic Look is not transient

ADR 0050/0055 pinned pan, zoom, and panel index as **per-device transient** state. Comic Look is different in kind: it is a deliberate reading preference, like theme or [Panel Overflow], and is **persisted**, not reset each session.

It reuses [Panel Overflow]'s exact model:

- **Global default** (`Off`) set under **Settings → Comics**.
- **Per-book override** from the in-reader [Comic Formatting Sheet].
- Stored in the existing comic formatting-preferences model (`ComicFormattingPreferences` + `BookComicFormattingOverrides`, with the standard `applyTo` merge).
- **Per-device, never synced.** Comic Look has no bearing on canonical position, so it stays off the wire entirely; [Progress Sync] is untouched.

A global-only preference (no per-book override) and a per-device-transient model were both considered and rejected — the first can't let one book wear Ben-Day while the rest stay clean; the second forgets the choice on every reopen, treating a reading preference as a momentary toy.

## Scope of v1

- **One halftone look at four intensities**: Off (default), Low, Medium, High. Fixed tuning apart from the intensity blend; no dot-size control.
- Applies to **CBZ** page images in whole-page mode **and** [Panel View]. CBR picks it up automatically when the RAR format lands (same page-image pipeline). **PDF and EPUB are out of scope** (different renderers; EPUB is reflowable text, not a page image).
- Baked at decode, cached, prefetched; pages appear already styled with no raw-then-styled flash.
- **Reduce Motion / theme**: Comic Look is a static image treatment with no animation, so Reduce Motion does not apply; the reader's letterbox background colour is unaffected — the look treats the page image only.

## Amendments to existing ADRs and glossary

- **[ADR 0050]**: "default page fit is Fit Whole … nothing configurable" stands for geometry; Comic Look is a page-image *treatment*, not a layout preference, and like [Panel Overflow] it does not reopen a general comic Formatting Preferences surface beyond the existing [Comic Formatting Sheet].
- **[Comic Book Archive]** glossary entry: cross-linked to [Comic Look].
- **[Comic Look]** glossary entry added.
- The per-device transient list (pan/zoom/panel index) is **not** extended — Comic Look is a persisted preference, recorded alongside [Panel Overflow].

## Deferred, on the roadmap

- **Procedural GPU shader** for resolution-independent dots at extreme Panel-View magnification on API 31+/Skia-capable devices — progressive enhancement over the bake, same visible model.
- **Additional presets** (e.g. silkscreen flats, duotone, Ben-Day CMYK) — purely additive to the `ComicLook` enum if real demand appears; v1 ships the single halftone look only.
- **Comic Look for PDF** — a separate project against the Pdfium renderer, mirroring how [Panel View] defers PDF.
- **User-tunable dot pitch** — a dot-size control was deliberately omitted; only the Off/Low/Medium/High intensity blend is user-facing in v1.
