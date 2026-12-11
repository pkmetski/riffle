package com.riffle.core.domain.cadence

import com.riffle.core.domain.autoscroll.AutoScrollState

/**
 * Mutual-exclusion arbiter for the reader's three "keep advancing on your own" features:
 * Auto-Scroll, Cadence, and Readaloud. At most one keeps advancing at a time.
 *
 * Both readers call [runArbiterOnStart] immediately before dispatching a Start to feature X's own
 * controller; it parks every *other* feature that currently occupies the advance slot. It fans out
 * to all occupants rather than one winner, because more than one feature can be non-Idle at once
 * (e.g. a Cadence paused by a now-playing Readaloud).
 *
 * The older single-winner helpers below ([currentRunningFeature], [onStart], [runArbiter]) are
 * retained as lower-level building blocks and tests; the hosts use the fan-out entry point.
 *
 * Pure — no state stored here; the caller is the source of truth and passes in each feature's live
 * state. This keeps the arbiter trivially testable and puts the transition in one place instead of
 * racing three feature-local reducers.
 */
enum class Feature { None, AutoScroll, Cadence, Readaloud }

data class ArbiterAction(
    val pauseAutoScroll: Boolean = false,
    val pauseCadence: Boolean = false,
    val pauseReadaloud: Boolean = false,
) {
    val isNoop: Boolean get() = !pauseAutoScroll && !pauseCadence && !pauseReadaloud
    companion object { val Noop = ArbiterAction() }
}

/**
 * Compute which currently-running features to pause when [starting] is about to activate.
 * Returns [ArbiterAction.Noop] when [starting] is [Feature.None] or the current state already
 * has that feature active.
 */
/**
 * Which feature counts as running, given each one's live state.
 *
 * The at-most-one invariant is guaranteed by the arbiter itself — the last successful start would
 * have parked any prior feature. In the event of a race the highest-priority winner is picked
 * (Cadence > AutoScroll > Readaloud) so the pause fan-out is deterministic.
 */
fun currentRunningFeature(
    cadenceRunning: Boolean,
    autoScrollRunning: Boolean,
    readaloudPlaying: Boolean,
): Feature = when {
    cadenceRunning -> Feature.Cadence
    autoScrollRunning -> Feature.AutoScroll
    readaloudPlaying -> Feature.Readaloud
    else -> Feature.None
}

/**
 * The pauses to issue when [starting] activates: park EVERY *other* feature that currently occupies
 * the advance slot, not just one. This is the entry point both readers use (via [runArbiterOnStart]).
 *
 * Occupancy, per feature:
 *  - **Auto-Scroll / Cadence** occupy the slot whenever they are not `Idle`. A *Paused* session
 *    still owns it: neither has a cross-feature auto-resume, so a paused session lingers (its HUD
 *    pill stays, it can be resumed into a double-run) until something parks it. Treating only
 *    `Running` as occupied was the reported "cadence paused + auto-scroll started → both run" bug.
 *  - **Readaloud** occupies it only while actually [readaloudPlaying]. A paused audio session that
 *    later resumes re-runs its own playback-state collector, which parks the others itself
 *    (ADR 0044), so the arbiter need not pre-park it.
 *
 * Fanning out to all occupants — rather than picking a single priority winner — is required because
 * more than one feature can be non-Idle at once (e.g. a Cadence paused by a now-playing Readaloud).
 * Picking one winner would leave the others running alongside [starting].
 */
fun pauseFanOutOnStart(
    starting: Feature,
    cadence: CadenceState,
    autoScroll: AutoScrollState,
    readaloudPlaying: Boolean,
): ArbiterAction = ArbiterAction(
    pauseAutoScroll = starting != Feature.AutoScroll && autoScroll !is AutoScrollState.Idle,
    pauseCadence = starting != Feature.Cadence && cadence !is CadenceState.Idle,
    pauseReadaloud = starting != Feature.Readaloud && readaloudPlaying,
)

/**
 * Apply [pauseFanOutOnStart]'s fan-out: park every occupied feature other than [starting]. Both
 * readers call this immediately before dispatching a Start to [starting]'s own controller, so "who
 * parks whom" is one decision in one place. Cadence and Auto-Scroll are *stopped* (they have no
 * cross-feature auto-resume); Readaloud is *paused* (its audio resumes from where it was). A host
 * missing one of the features leaves its handler at the default no-op.
 */
fun runArbiterOnStart(
    starting: Feature,
    cadence: CadenceState,
    autoScroll: AutoScrollState,
    readaloudPlaying: Boolean,
    stopAutoScroll: () -> Unit = {},
    stopCadence: () -> Unit = {},
    pauseReadaloud: () -> Unit = {},
) {
    val action = pauseFanOutOnStart(starting, cadence, autoScroll, readaloudPlaying)
    if (action.pauseAutoScroll) stopAutoScroll()
    if (action.pauseReadaloud) pauseReadaloud()
    if (action.pauseCadence) stopCadence()
}

/**
 * The cause Cadence's pause should carry when [starting] parks it. Cadence keeps the cause so a
 * scoped resume can tell "the user paused me from the pill" from "auto-scroll took over".
 */
fun cadencePauseCauseFor(starting: Feature): PauseCause = when (starting) {
    Feature.AutoScroll -> PauseCause.AutoScrollStarted
    Feature.Readaloud -> PauseCause.ReadaloudStarted
    else -> PauseCause.PanelOpen
}

/**
 * Apply [onStart]'s fan-out. Both readers call this immediately before dispatching a Start to
 * [starting]'s own controller, so "starting X parks Y" is one decision in one place rather than
 * a per-host `if` ladder that can drift — the reason iOS gets mutual exclusion for free the
 * moment its auto-scroll and Cadence both exist.
 *
 * A host that does not have one of the features leaves its handler at the default no-op.
 */
fun runArbiter(
    currentRunning: Feature,
    starting: Feature,
    stopAutoScroll: () -> Unit = {},
    pauseCadence: (PauseCause) -> Unit = {},
    pauseReadaloud: () -> Unit = {},
) {
    val action = onStart(currentRunning, starting)
    if (action.pauseAutoScroll) stopAutoScroll()
    if (action.pauseReadaloud) pauseReadaloud()
    if (action.pauseCadence) pauseCadence(cadencePauseCauseFor(starting))
}

fun onStart(currentRunning: Feature, starting: Feature): ArbiterAction = when (starting) {
    Feature.None -> ArbiterAction.Noop
    currentRunning -> ArbiterAction.Noop
    Feature.AutoScroll -> ArbiterAction(
        pauseCadence = currentRunning == Feature.Cadence,
        pauseReadaloud = currentRunning == Feature.Readaloud,
    )
    Feature.Cadence -> ArbiterAction(
        pauseAutoScroll = currentRunning == Feature.AutoScroll,
        pauseReadaloud = currentRunning == Feature.Readaloud,
    )
    Feature.Readaloud -> ArbiterAction(
        pauseAutoScroll = currentRunning == Feature.AutoScroll,
        pauseCadence = currentRunning == Feature.Cadence,
    )
}
