package com.riffle.feature.reader.ui

import com.riffle.core.domain.ReaderOrientation

/**
 * Whether the auto-scroll top-bar toggle should be shown. Shared by both hosts so the predicate
 * can't drift: the toggle is for scroll-based reading only, so it hides in Horizontal (paginated).
 *
 * Callers MUST pass the *effective* orientation (see `FormattingPreferences.effectiveOrientation`),
 * not the stored one — in landscape with force-paginated on, the effective orientation is
 * Horizontal even when the user stored Vertical/Continuous, and the toggle must hide there too.
 */
fun shouldShowAutoScrollToggle(
    showAutoScroll: Boolean,
    effectiveOrientation: ReaderOrientation,
): Boolean = showAutoScroll && effectiveOrientation != ReaderOrientation.Horizontal
