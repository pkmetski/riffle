package com.riffle.shared.reader

import com.riffle.feature.reader.NavigatorNavigationTarget

/**
 * Whether a programmatic navigation should drape the [TestTags.READER_NAV_COVER] mask over the
 * reader while the destination loads (U-19).
 *
 * Covers only a cross-resource href jump — TOC taps, chapter-map segments, search hits, back-links
 * — where the load/snap flash is visible. A same-resource jump is instant, and a locator-targeted
 * jump (background position sync / resume) must not cover, mirroring Android.
 */
internal fun shouldCoverNavJump(
    beforeHref: String?,
    target: NavigatorNavigationTarget,
): Boolean {
    val targetHref = (target as? NavigatorNavigationTarget.ToHref)?.href?.substringBefore('#')
    val currentHref = beforeHref?.substringBefore('#')
    return targetHref != null && currentHref != null && targetHref != currentHref
}
