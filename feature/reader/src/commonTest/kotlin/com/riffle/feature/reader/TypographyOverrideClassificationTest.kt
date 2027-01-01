package com.riffle.feature.reader

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Cross-platform half of the typography classification contract. The reflective "every
 * FormattingPreferences field is classified" completeness check lives in the JVM-only
 * `TypographyOverrideTest` (Kotlin/Native has no data-class field reflection); the maps'
 * internal consistency and the install-script shape are portable and pinned here so both
 * platforms run them.
 */
class TypographyOverrideClassificationTest {

    @Test
    fun no_field_is_both_overridden_and_excluded() {
        val both = TYPOGRAPHY_OVERRIDES.keys intersect EXCLUDED_FROM_TYPOGRAPHY_OVERRIDES.keys
        assertEquals(emptySet<String>(), both)
    }

    @Test
    fun every_excluded_field_has_a_non_blank_reason() {
        val blank = EXCLUDED_FROM_TYPOGRAPHY_OVERRIDES.filterValues { it.isBlank() }.keys
        assertEquals(
            emptySet<String>(),
            blank,
            "Excluded fields must document why they are excluded: $blank",
        )
    }

    // Injection JS must be idempotent — onPageLoaded fires more than once per page during
    // reflow, and naive injection would accumulate <style> tags.
    @Test
    fun injection_js_is_idempotent_via_stable_id() {
        val js = TYPOGRAPHY_OVERRIDE_INSTALL_SCRIPT
        assertTrue(js.contains("getElementById"), "Injection JS must check for an existing element by id before appending")
        assertTrue(js.contains("riffle-typography-override"), "Injection JS must use a stable id")
    }
}
