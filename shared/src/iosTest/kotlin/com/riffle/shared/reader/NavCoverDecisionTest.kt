package com.riffle.shared.reader

import com.riffle.feature.reader.NavigatorNavigationTarget
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Tests for [shouldCoverNavJump] (U-19). Android counterpart: the `navigating` cover logic in
 * `app/.../EpubReaderScreen.kt`, driven by the same cross-resource href comparison.
 */
class NavCoverDecisionTest {

    @Test
    fun coversCrossResourceHrefJump() {
        assertTrue(
            shouldCoverNavJump(
                beforeHref = "chapter1.xhtml",
                target = NavigatorNavigationTarget.ToHref("chapter2.xhtml"),
            ),
        )
    }

    @Test
    fun doesNotCoverSameResourceJump() {
        assertFalse(
            shouldCoverNavJump(
                beforeHref = "chapter1.xhtml#frag-a",
                target = NavigatorNavigationTarget.ToHref("chapter1.xhtml", fragment = "frag-b"),
            ),
        )
    }

    @Test
    fun doesNotCoverLocatorTargetedJump() {
        assertFalse(
            shouldCoverNavJump(
                beforeHref = "chapter1.xhtml",
                target = NavigatorNavigationTarget.ToLocatorJson("{\"href\":\"chapter2.xhtml\"}"),
            ),
        )
    }

    @Test
    fun doesNotCoverWhenCurrentPositionUnknown() {
        assertFalse(
            shouldCoverNavJump(
                beforeHref = null,
                target = NavigatorNavigationTarget.ToHref("chapter2.xhtml"),
            ),
        )
    }
}
