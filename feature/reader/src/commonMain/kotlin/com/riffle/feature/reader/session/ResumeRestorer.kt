package com.riffle.feature.reader.session

import com.riffle.feature.reader.NavigatorPosition

/**
 * Owns the background-return restore loop: the [pendingReturnLocator] anchor and its
 * [returnRestoreAttempts] retry budget. On each onPositionChanged the intake calls
 * [onPositionEmitted]; if a spurious chapter-top emission arrives while a restore is in flight,
 * the origin position is re-fired through [refire] until either the reader settles at the origin,
 * the user navigates away, or the budget runs out.
 *
 * Split out of [PositionOrchestrator] as part of #376 to isolate the retry state machine from the
 * canonical position stream and from remote-win jump policy. Lifted to commonMain (#1410) over the
 * platform-neutral [NavigatorPosition] currency so both hosts share one retry watcher; each host
 * converts its own navigator locator at the boundary.
 */
class ResumeRestorer(
    private val refire: (NavigatorPosition) -> Unit,
) {

    /**
     * The position to restore on onReaderResumed. Armed in onReaderClosed from the last known
     * position; the footnote-popup URL-tap path pre-arms it earlier via [setReturnAnchor].
     */
    private var pendingReturnLocator: NavigatorPosition? = null

    /**
     * How many remaining onPositionChanged → chapter-top emissions to suppress while restoring
     * after a background return.
     */
    private var returnRestoreAttempts = 0

    /**
     * True once the user has physically touched the screen since the last [armReturnRestore]. Any
     * position emission after that is user-driven (a scroll, a tap-nav) and must NOT be treated as
     * a spurious Readium reflow — even if it would satisfy the chapter-top pattern below. The
     * retry watcher exists to fight Readium's post-resume column-snap, which fires *before* any
     * touch reaches the WebView; once the user has taken over, the watcher's job is done.
     */
    private var userInteractedSinceArm = false

    /**
     * Retry watcher — invoked from the position intake before it updates the position streams.
     *
     * Defensive re-restore: Readium's post-resume column-snap can emit a chapter-top position
     * AFTER the resume navigateTo, sometimes more than once — including a delayed clobber that
     * arrives AFTER a first emission has already landed at the captured origin. Stay armed
     * (within the attempt budget) as long as we're parked at-or-near the origin; only disarm when
     * the user clearly navigates AWAY (different href, or progression past origin). An emission
     * AT origin means this round took, not that future emissions can't re-clobber us, so don't
     * clear pending on equality.
     */
    fun onPositionEmitted(position: NavigatorPosition) {
        val remaining = returnRestoreAttempts
        if (remaining <= 0) return
        if (userInteractedSinceArm) {
            returnRestoreAttempts = 0
            return
        }
        val pending = pendingReturnLocator
        if (pending == null) {
            returnRestoreAttempts = 0
            return
        }
        val originHref = pending.href
        val originProg = pending.progression
        val incomingHref = position.href
        val incomingProg = position.progression
        when {
            incomingHref == originHref && incomingProg < originProg - 0.01f -> {
                returnRestoreAttempts = remaining - 1
                refire(pending)
            }
            incomingHref != originHref || incomingProg > originProg + 0.01f -> {
                returnRestoreAttempts = 0
                pendingReturnLocator = null
            }
        }
    }

    /**
     * Sets the pending return anchor. Does NOT overwrite an existing non-null value — the
     * footnote-popup URL-tap path pre-arms with the pre-popup origin, and onReaderClosed must
     * not clobber that with the popup-nudged lastLocator.
     */
    fun setReturnAnchor(position: NavigatorPosition?) {
        if (pendingReturnLocator == null) pendingReturnLocator = position
    }

    /**
     * Forcibly overwrites the return anchor. Used by captureFootnotePopupLinkOrigin which
     * explicitly captures the pre-popup origin.
     */
    fun forceSetReturnAnchor(position: NavigatorPosition?) {
        pendingReturnLocator = position
    }

    /** Consume the pending return anchor and clear it. Returns null if none was set. */
    fun consumeReturnAnchor(): NavigatorPosition? {
        val current = pendingReturnLocator
        pendingReturnLocator = null
        return current
    }

    /** Read the pending return anchor without clearing it. */
    fun peekReturnAnchor(): NavigatorPosition? = pendingReturnLocator

    /**
     * Arms the resume restore: stores [origin] as the pending return position (so
     * [onPositionEmitted] can access it) and fires it through [refire] so the navigator jumps
     * there. Budget = 5.
     */
    fun armReturnRestore(origin: NavigatorPosition) {
        pendingReturnLocator = origin
        returnRestoreAttempts = 5
        userInteractedSinceArm = false
        refire(origin)
    }

    /**
     * Called when the user physically touches the reader surface. Disarms the retry watcher for
     * the rest of this resume cycle so a user's backward scroll — indistinguishable at the
     * position-stream level from a Readium chapter-top clobber — is never re-fired forward.
     *
     * Also clears [pendingReturnLocator]: once the user has taken over, the restore is fully done
     * and the anchor must be freed so the next [ReaderSessionLifecycle]-driven [setReturnAnchor]
     * (which honours a no-overwrite contract) can capture this session's fresh position instead of
     * the now-stale arm target.
     */
    fun onUserInteracted() {
        userInteractedSinceArm = true
        pendingReturnLocator = null
        returnRestoreAttempts = 0
    }

    /** Drop any pending restore: a newer server position has replaced the pre-background page. */
    fun cancel() {
        pendingReturnLocator = null
        returnRestoreAttempts = 0
    }

    /** Reset all per-book state. Called from [PositionOrchestrator.bindBook]. */
    fun reset() {
        pendingReturnLocator = null
        returnRestoreAttempts = 0
        userInteractedSinceArm = false
    }
}
