package com.riffle.core.domain.comic.panel

import kotlinx.serialization.Serializable

object PanelEngineVersion {
    const val CURRENT = "1.0.0"
}

/**
 * Full configuration for the on-device panel detection engine. All tunable thresholds
 * and algorithm parameters live here so they can be serialised from a remote definitions
 * file and updated independently of the app binary (ADR 0064).
 *
 * Defaults reproduce the behaviour of the original hardcoded constants.
 */
@Serializable
data class PanelDetectionConfig(
    /**
     * Minimum interpreter version required to execute this config. The app rejects
     * (and falls back to its bundled config) if its interpreter version is older.
     */
    val minInterpreterVersion: String = PanelEngineVersion.CURRENT,

    // ── Binarization ──────────────────────────────────────────────────────────

    /** Local adaptive threshold constant (was PanelMaskBinarizer.LOCAL_C). */
    val localAdaptiveConstant: Long = 10L,

    /**
     * A pixel is content if its luma differs from the page background by at least this
     * much [0, 255]. Also used by PanelMaskBinarizer as GLOBAL_CONTRAST_CUTOFF.
     */
    val backgroundContrastThreshold: Int = 50,

    /** Std-dev threshold for the texture classifier. Also used by PanelMaskBinarizer. */
    val textureStdDevThreshold: Double = 12.0,

    /** Half-side of the texture detection window (pixels). Also used by PanelMaskBinarizer. */
    val textureWindowRadius: Int = 2,

    // ── Margin trimming ───────────────────────────────────────────────────────

    /** A row/column with fewer than this many content pixels is considered outer margin. */
    val marginContentThreshold: Int = 6,

    /**
     * A panel bbox is shrunk by trimming trailing rows/columns with fewer than this many
     * content pixels.
     */
    val tightenContentThreshold: Int = 2,

    // ── Projection-based grid detector ────────────────────────────────────────

    /**
     * A row/column is a gutter band if its content-pixel count is at or below this
     * fraction of the maximum row/column content in the cropped page.
     */
    val projectionGutterFraction: Double = 0.15,

    /**
     * The projection detector rejects gutter/content bands thinner than this many pixels.
     */
    val projectionMinBandThickness: Int = 15,

    // ── Panel sanity checks ───────────────────────────────────────────────────

    /**
     * Reject any candidate whose bbox area is smaller than this fraction of the page.
     */
    val minPanelAreaFraction: Double = 0.02,

    /**
     * A single panel covering at least this fraction of the page is treated as a splash
     * or detection collapse → fallback to Fit Whole.
     */
    val wholePagePanelThreshold: Double = 0.95,

    /**
     * If any two panels overlap by more than this fraction of the smaller panel, treat as
     * detection confusion → fallback.
     */
    val overlapRejectFraction: Double = 0.25,

    /**
     * A panel must span at least this fraction of the page in either dimension.
     */
    val minPanelDimensionFraction: Double = 0.14,

    /** Total panel area must be at least this fraction of the page. */
    val minTotalCoverageFraction: Double = 0.3,

    /**
     * Reject detections whose summed panel area exceeds this fraction of the page.
     */
    val maxSummedCoverageFraction: Double = 1.05,

    // ── Duplicate removal ─────────────────────────────────────────────────────

    /**
     * When one bbox contains ≥ this fraction of the smaller overlapping bbox, treat them
     * as duplicates and keep only the smaller (tighter) one.
     */
    val dedupOverlapFraction: Double = 0.6,

    // ── Internal gutter splitting ─────────────────────────────────────────────

    /** Maximum recursion depth for splitSinglePanelRecursively. */
    val maxInternalGutterSplitDepth: Int = 3,

    /**
     * A row/column inside a CC bbox is a real internal gutter if at least this fraction
     * of its pixels are flood-fill gutter pixels.
     */
    val internalGutterFloodFillFraction: Double = 0.3,

    /**
     * mergeSharedBorderFalseGaps veto: a shared-border pair is kept separate (not merged as a
     * false split) when at least this fraction of the pair's shared-height rows have a
     * border-reachable flood-fill gutter pixel in the gap column — i.e. the gap is a genuine
     * inter-panel gutter, not interior whitespace. A false binarization split is interior to one
     * panel and scores near 0; a real gutter runs the full height and scores ~1.
     */
    val falseGapRealGutterRowFraction: Double = 0.6,

    /**
     * A horizontal split is vetoed when the bbox has no vertical gutter (single column) yet every
     * row of the chosen band still has at least this fraction of raw-luma dark pixels — i.e. no
     * near-background row exists. A genuine inter-panel gutter (even a diagonal or border-spanned
     * one) is mostly page background, so its lightest row has few dark pixels; a speech bubble
     * enclosed inside one panel has the panel's artwork flanking it, so every band row stays dark.
     * Only applied when no vertical gutter can separate that bridging artwork, so a real
     * stacked-panel split (clean gutter, near-zero dark rows) is never affected.
     */
    val internalGutterBridgeMinRowContentFraction: Double = 0.38,

    /**
     * Upper bound for the speech-bubble bridge veto. Above this dark fraction the band is bridged
     * by more than one panel-sized block of artwork (an interlocking multi-column layout where a
     * real gutter survives only in a narrow channel), which must be split vertically first rather
     * than merged. A speech bubble leaves a moderate light region, so its band sits in the window
     * between the floor and this ceiling.
     */
    val internalGutterBridgeMaxRowContentFraction: Double = 0.48,

    /** Raw luma at or below this is ink (dark) for the speech-bubble bridge veto. */
    val internalGutterBridgeDarkLuma: Int = 160,

    /**
     * An internal gutter run thicker than this fraction of the bbox's perpendicular
     * dimension is rejected as a false gutter.
     */
    val internalGutterMaxFraction: Double = 0.25,

    /**
     * Ignore internal gutters this close to the panel edge (fraction of panel dimension).
     */
    val internalGutterEdgeMargin: Double = 0.1,

    /** An internal gutter must be at least this many pixels thick to trigger a split. */
    val internalGutterMinThickness: Int = 4,

    /**
     * When scanning for internal gutters, sample only the inner
     * `(1 - 2 * this)` fraction on the perpendicular axis.
     */
    val internalGutterInnerSampleInset: Double = 0.1,

    /**
     * One-sided gutter rescue: a solid-silhouette panel abutting an OPEN (sparse) panel produces a
     * vertical flood-fill gutter run that swallows the open panel's border-reachable background and
     * so exceeds [internalGutterMaxFraction]. The run's edge next to the solid block is still the
     * true boundary. The split fires only when the solid side's mean content is at least this
     * fraction (a genuine silhouette block, far denser than an ordinary dark panel). The open side
     * needs no separate content floor: it is only reached for a band the projection already kept as
     * content (≥ [projectionGutterFraction] of the peak column), so it always carries real content.
     */
    val oneSidedGutterSolidBlockFraction: Double = 0.75,

    // ── Intra-figure false-split merge ────────────────────────────────────────

    /**
     * Re-unites two horizontally-adjacent panels in the same row band when the gap between them is
     * an intra-figure white gap (the space between two character silhouettes inside one borderless
     * panel) rather than a genuine inter-panel gutter.
     *
     * The signal is the gap's cleanest flood-fill-gutter column, measured over the overlap y-band. In
     * a borderless layout three regimes appear (fractions measured on the 2026-12 page-8/9/17/19
     * reports):
     *  - **Genuine OPEN gutter** (≥ [intraFigureMergeMaxFloodFraction]): a white channel reachable
     *    top-to-bottom from the border — 67–100% in the samples. Keep the split.
     *  - **Genuine ENCLOSED gutter** (≤ [intraFigureMergeMinFloodFraction]): a drawn gutter the
     *    flood-fill cannot reach — ≈0%. Keep the split (projection found it for a reason).
     *  - **Intra-figure gap** (between the two bounds): partially reachable because art bridges it
     *    somewhere down the column — 52–62% in the samples. Merge.
     *
     * A real same-row gutter that happens to land in the middle band (page-8 row 2 measured 60%) is
     * additionally protected by the gap-width floor below: its panels nearly touch (1px gap), while
     * an intra-figure gap is wide (13–103px).
     */
    val intraFigureMergeMinFloodFraction: Double = 0.30,
    val intraFigureMergeMaxFloodFraction: Double = 0.65,

    /**
     * Content (dark-pixel) fraction window at the gap's cleanest column, over the overlap y-band. An
     * intra-figure gap is partly filled by the two silhouettes' artwork, so it reads 22–31% content
     * in the samples. A clean inter-panel gutter — even one that is only partly flood-reachable
     * because a tall figure crosses it — stays near 0% (3–5% in the #759 column fragments), and a
     * drawn dark border reads very high (58% for the synthetic bordered-gutter fixture). Only the
     * middle band is a real over-split.
     */
    val intraFigureMergeMinContentFraction: Double = 0.15,
    val intraFigureMergeMaxContentFraction: Double = 0.45,

    /**
     * The intra-figure merge only joins panels within a single row band, never two page columns.
     * A pair whose union spans more than this fraction of the page height is a column pair (e.g. a
     * tall left panel beside a tall right column, #759) and is left untouched.
     */
    val intraFigureMergeMaxHeightFraction: Double = 0.40,

    /**
     * Gap-width window (as a fraction of page width) for the intra-figure merge. Below the floor the
     * gap is a thin CC-split seam between two real panels that happen to nearly touch (page-8 row 2,
     * #755 bottom, #767 middle); above the ceiling it is a real layout boundary. Only gaps inside
     * the window — the characteristic width of the white space between two silhouettes — are merged.
     */
    val intraFigureMergeMinGapFraction: Double = 0.01,
    val intraFigureMergeMaxGapFraction: Double = 0.15,

    // ── Energy-valley gutter confirmation (issue #788) ────────────────────────

    /**
     * A suspected column gutter (inferred from other non-suspicious row bands) is confirmed when
     * the minimum luma-gradient energy in the search window is below this fraction of the median
     * energy across all columns of that row band. Lower = stricter (requires a more pronounced
     * valley). A genuine blank gutter column has near-zero energy while dithered/art panel
     * columns are high. Diagonal-layout pages can produce moderate energy at the candidate position
     * (≈0.29 of median) even when no gutter is present → keep the threshold tight (< 0.25) to
     * leave enough separation above the diagonal-layout signal and below the real gutter signal.
     */
    val energyValleyDepthRatio: Double = 0.25,

    /**
     * Half-width of the search window around a candidate gutter x (as a fraction of the cropped
     * page width). The valley minimum is found within [candidateX ± width × this].
     *
     * Keep this tight: a large window allows the search to stray into white-space regions of a
     * genuine full-width panel and cause a false split. The gutter is never more than a few
     * percent of the width away from the candidate position derived from the non-suspicious row.
     */
    val energyValleyWindowFraction: Double = 0.05,

    /**
     * Minimum fraction of rows in the suspicious band that must have a **flood-fill gutter** pixel
     * at the candidate column before the energy-valley check is attempted. Flood-fill gutter pixels
     * are background pixels reachable from the page border — this excludes internal panel
     * white-space that is enclosed by panel content and not connected to any actual inter-panel gap.
     * A real bubble occludes only part of the gutter height; rows outside the bubble retain
     * border-connected background at the gutter column, so this fraction is non-trivial. A genuine
     * full-width panel's interior white-space is not reachable from the border, so the fraction is
     * near zero and the check is skipped — preventing false splits on splash rows and real pages
     * where a full-width panel happens to have a low-energy column at the candidate position.
     */
    val energyValleyMinPartialGutterFraction: Double = 0.15,

    /**
     * A **suspicious** row band (full-width, projection found no interior column gutter) that is at
     * least this fraction of the page height is treated as an under-segmented multi-panel region
     * rather than a genuine splash, and re-segmented with the recursive luma-energy X–Y cut
     * (`energyGuillotineBand`). A sealed-at-a-T-junction inter-panel gutter is invisible to both
     * flood-fill and projection, so such a region otherwise survives as one merged panel. Shorter
     * suspicious bands (plausible splash/banner rows) stay on the per-band `energyValleySplit` path.
     */
    val tallSuspiciousBandMinHeightFraction: Double = 0.5,

    /** The tall-suspicious-band energy guillotine fires only when no interior column is a
     * border-connected flood-fill gutter over at least this fraction of the band's rows. Above it,
     * the existing flood-fill splitter can already recover the vertical gutter and must not be
     * pre-empted; a sealed-at-a-T-junction gutter (#1529) scores far below it. */
    val tallSuspiciousBandMaxVertGutterCoverage: Double = 0.2,

    /** Energy-valley depth gate for `energyGuillotineBand`: a cut's gradient energy must be below
     * this fraction of the axis median. Looser than [energyValleyDepthRatio] because the staggered
     * painted gutters it targets are shallower than a clean flood-fillable gutter. */
    val energyGuillotineDepthRatio: Double = 0.45,

    /** Energy-valley flank gate for `energyGuillotineBand`: a cut must be at most this fraction of the
     * smaller of its two flank energies, so it is a sharp inter-panel gutter, not a gradual shift. */
    val energyGuillotineFlankRatio: Double = 0.5,

    /** Half-window (as a fraction of the cut-axis span) used to sample the flanks of an energy valley
     * in `energyGuillotineBand`. */
    val energyValleyFlankSpanFraction: Double = 0.08,

    // ── Merged-panel recovery strategy (full-bleed / solid-splash X-Y cut) ──────
    //
    // When the primary (projection + connected-component) pipeline UNDER-segments a page — one
    // panel swallows a large merged region because dark/full-bleed art bleeds across the thin
    // gutters — the [MergedPanelRecoveryStrategy] re-segments that page with a recursive X-Y cut
    // driven by separator signals that survive full-bleed art: full-span white (flood-fill) gutters
    // and content-density steps (a near-solid splash band abutting a sparser region). It runs only
    // on the anomaly and its result is adopted only when strictly better, so normal pages are
    // untouched.

    /** Recovery is attempted when a primary panel covers at least this fraction of the page area. */
    val mergedRecoveryTriggerAreaFraction: Double = 0.33,

    /**
     * The dominant panel must span at least this fraction of the page width AND height — a genuine
     * 2D merged block, not a legitimately full-width horizontal band (which recovery would wrongly
     * carve into a grid). The height floor is below half the page so a full-bleed middle row merged
     * downward into the upper half of a lower grid (≈48% of the page, #1560) still triggers recovery;
     * the energy guillotine passes a genuine splash of the same height through uncut, and recovery is
     * adopted only when strictly better, so the lower floor cannot over-segment a real splash.
     */
    val mergedRecoveryTriggerMinWidthFraction: Double = 0.55,
    val mergedRecoveryTriggerMinHeightFraction: Double = 0.45,

    /**
     * When the recovery strategy re-segments a merged block with the luma-energy guillotine, a
     * candidate cut must be a gutter-low seam across at least this fraction of the cut line (see
     * `seamCoverage`). It stops the guillotine cutting a whole span at a gutter that covers only part
     * of it — the left-column gutter of an interlocking layout, or a smooth patch inside a splash —
     * which would split a neighbouring tall panel or carve up a splash. The projection path leaves
     * this at 0 (it gates by band shape instead).
     */
    val recoveryEnergySeamCoverage: Double = 0.6,

    /**
     * Energy-valley depth gates for the recovery guillotine (CC-path merged blocks), tried in order.
     * The tight gate matches the projection path and recovers a clean-ish painted seam while keeping a
     * full-bleed panel whole (#1560). Only when the tight pass finds nothing adoptable does the looser
     * gate run, for a fully watercolour page whose seams are shallower (#1530 measures ≈0.52× the row
     * median). The looser gate is safe because it runs only as a fallback and is still fenced by the
     * continuous-tone guard, the full-span seam-coverage gate, the sealed-boundary requirement and
     * strictly-better adoption, so a shallow valley inside a genuine splash cannot be adopted.
     */
    val recoveryEnergyDepthRatioTight: Double = 0.45,
    val recoveryEnergyDepthRatio: Double = 0.55,

    /** A row/column is a white-gutter line when this fraction of it is flood-fill gutter. */
    val recoveryGutterLineFraction: Double = 0.60,

    /** Minimum thickness (px) of a white-gutter run to be a separator. */
    val recoveryGutterMinThickness: Int = 6,

    /** The band above a density-step boundary is "solid" at or above this content fraction. */
    val solidSplashBandMinFraction: Double = 0.86,

    /** Height of the above/below density-step sampling windows, as a fraction of page height. */
    val solidSplashBandMinHeightFraction: Double = 0.06,

    /** The band below a density-step boundary must be sparser than this content fraction. */
    val solidSplashBelowMaxFraction: Double = 0.68,

    /** The above→below content-fraction drop must be at least this to count as a boundary. */
    val solidSplashMinDrop: Double = 0.22,

    /** Recursion depth and minimum leaf size for the recovery X-Y cut. */
    val recoveryMaxDepth: Int = 6,

    /** A capped-finger horizontal boundary needs at least this many gutter columns capping together. */
    val recoveryMinCapColumns: Int = 2,

    /** Cap rows within this fraction of the band height cluster into one boundary. */
    val recoveryCapClusterFraction: Double = 0.03,

    /** Content must persist this fraction of band height below a cap for it to be a real boundary. */
    val recoveryCapPersistFraction: Double = 0.12,

    /** Window (fraction of band height) used to test gutter above vs content below a termination row. */
    val recoveryTermWindowFraction: Double = 0.14,

    /** A column counts as an internal gutter line when at least this fraction of the band is gutter. */
    val recoveryGutterColMinFraction: Double = 0.2,

    /** At a termination row the gutter side must be at least this fraction gutter over the window. */
    val recoveryTermAboveFraction: Double = 0.45,

    /** …and the capped side at most this fraction gutter over the window. */
    val recoveryTermBelowFraction: Double = 0.12,

    /** Recovery abstains if any recovered panel is thinner than this fraction of the page side. */
    val recoveryMinPanelSideFraction: Double = 0.06,

    /** Recovery abstains if it would emit more than this many panels (spurious fine grid). */
    val recoveryMaxPanels: Int = 12,

    // ── Speech-balloon detection (hue-agnostic; keyed on the dark outline) ──────
    //
    // A balloon is a uniform-fill region (any colour) sealed by a dark ink outline
    // and holding glyph-row lettering. Keying on the outline rather than on fill
    // brightness detects white AND coloured balloons, and a balloon that overflows
    // into a white gutter is still sealed by its own outline (the brightness-based
    // predecessor lost exactly those overflowing balloons to the gutter/margin network).

    /** A pixel is ink (outline/lettering) when its luma is strictly below this value. */
    val balloonDarkThreshold: Int = 115,

    // Looser than the glyph ink so an anti-aliased/faded grey outline still seals (#1517); it only
    // thickens the wall, never the glyph count or fill-uniformity measure.
    /** A pixel counts toward the sealing wall when its luma is strictly below this value. */
    val balloonOutlineThreshold: Int = 140,

    /** Dilation (px) applied to the ink mask to bridge thin gaps in a balloon outline. */
    val balloonDarkDilation: Int = 1,

    /** A balloon's sealed fill must cover between these fractions of the page. */
    val balloonMinAreaFraction: Double = 0.0015,
    val balloonMaxAreaFraction: Double = 0.05,

    /** Max standard deviation of fill luma — a balloon fill is flat; artwork is textured. */
    val balloonFillUniformityMaxStd: Double = 14.0,

    /** A balloon must hold at least this many glyph-sized ink components (lettering). */
    val balloonMinGlyphs: Int = 10,

    /** Ink component pixel-area bounds that count as a glyph (excludes the outline and specks). */
    val balloonGlyphMinArea: Int = 4,
    val balloonGlyphMaxArea: Int = 400,

    // The glyph-area bounds and dilation above are tuned in pixels at this page long edge.
    // The device decodes at a larger long edge, so both scale up with the page to stay
    // resolution-independent; they never scale below the reference (small pages are left as-is).
    val balloonReferenceLongEdge: Int = 1000,
)
