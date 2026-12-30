package com.riffle.core.domain.comic.panel

/**
 * A pluggable panel-segmentation approach. [PanelDetector] is a thin orchestrator that preprocesses
 * the page once, runs its strategies (primary first, recovery as a fallback) and normalises their
 * output (balloon association, whole-page fallback). Each strategy lives in its own file so the
 * detection logic no longer accretes in a single monolith.
 *
 * A strategy consumes the shared [PanelStrategyInput] (the trimmed content mask, the flood-fill
 * gutter, the original luma grid and page dimensions) and returns a fully-formed [PagePanels] in
 * ORIGINAL page coordinates, or null when it does not apply. Scaling and the strategy's own sanity
 * checks stay inside the strategy — the projection and connected-component paths sanity-check
 * differently, so there is no single post-step to hoist out — while the orchestrator owns only the
 * cross-strategy concerns (preprocessing, selection, balloons, fallback).
 */
internal interface PanelDetectionStrategy {

    /** Human-readable name for diagnostics. */
    val name: String

    /**
     * Whether this strategy should be consulted for [input], given the [current] best segmentation
     * (the base strategy's result, or a better candidate a strategy earlier in the list already
     * produced; null only when the base strategy itself returned null). The base strategy — first in
     * [PanelDetector]'s list — always applies and provides the baseline; every later strategy gates
     * itself here, so the trigger predicate lives in the strategy rather than the orchestrator and a
     * new mechanism (epic #1545) is added as a peer that abstains by default.
     */
    fun appliesTo(input: PanelStrategyInput, current: PagePanels?): Boolean

    /**
     * @return a page segmentation in original coordinates (never balloon-associated — the
     * orchestrator does that), or null if this strategy does not apply / cannot segment the page.
     */
    fun segment(input: PanelStrategyInput): PagePanels?
}

/** Inputs shared by every [PanelDetectionStrategy]; prepared once by [PanelDetector]. */
internal class PanelStrategyInput(
    /** Content mask with the outer margin trimmed. */
    val cropped: CroppedMask,
    /** Flood-fill gutter over [cropped]: true = background reachable from the page border. */
    val gutter: BooleanArray,
    /** Original luma grid, or null when detecting from a pre-binarized mask (no balloon/energy data). */
    val grid: PixelGrid?,
    val pageIndex: Int,
    val originalWidth: Int,
    val originalHeight: Int,
    /** Mask dimensions (the binarizer may downscale relative to the original page). */
    val downscaledWidth: Int,
    val downscaledHeight: Int,
    val config: PanelDetectionConfig,
)
