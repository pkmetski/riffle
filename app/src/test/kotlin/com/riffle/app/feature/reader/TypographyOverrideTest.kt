package com.riffle.app.feature.reader

import com.riffle.core.domain.FormattingPreferences
import com.riffle.feature.reader.EXCLUDED_FROM_TYPOGRAPHY_OVERRIDES
import com.riffle.feature.reader.TYPOGRAPHY_OVERRIDES
import java.lang.reflect.Modifier
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * JVM-only half of the typography classification contract. It reflects over
 * [FormattingPreferences]'s declared fields to prove every field is classified in either
 * [TYPOGRAPHY_OVERRIDES] or [EXCLUDED_FROM_TYPOGRAPHY_OVERRIDES]. Kotlin/Native has no
 * data-class field reflection, so this auto-discovery stays on the JVM; the maps' internal
 * consistency (no field is both classified, every exclusion has a reason) runs on both
 * platforms in `feature:reader`'s `TypographyOverrideClassificationTest`.
 */
class TypographyOverrideTest {

    // Reflective field discovery via java.lang.reflect — avoids the kotlin-reflect dependency.
    // For a Kotlin data class, the constructor parameters become instance fields with matching
    // names. We filter out companion-object constants (static fields), synthetics, and the
    // generated `Companion` reference field.
    private val formattingPreferenceFieldNames: Set<String> =
        FormattingPreferences::class.java.declaredFields
            .filterNot { it.isSynthetic }
            .filterNot { Modifier.isStatic(it.modifiers) }
            .map { it.name }
            .toSet()

    // Contract: when a new field is added to FormattingPreferences, the maintainer must
    // classify it as either an overridable typography knob (TYPOGRAPHY_OVERRIDES) or as
    // deliberately excluded with a reason (EXCLUDED_FROM_TYPOGRAPHY_OVERRIDES). Forgetting
    // to classify a field means the typography-override system silently doesn't apply to it
    // and the bug we just fixed (line-spacing not applying on certain books) would silently
    // recur for the new field. This test fails loudly on omission.
    @Test
    fun every_formatting_preferences_field_is_either_overridable_or_excluded() {
        val classified = TYPOGRAPHY_OVERRIDES.keys + EXCLUDED_FROM_TYPOGRAPHY_OVERRIDES.keys
        val unclassified = formattingPreferenceFieldNames - classified
        assertEquals(
            "Every FormattingPreferences field must be classified in TYPOGRAPHY_OVERRIDES " +
                "or EXCLUDED_FROM_TYPOGRAPHY_OVERRIDES. Missing classifications: $unclassified",
            emptySet<String>(),
            unclassified,
        )
    }

    @Test
    fun classification_maps_only_reference_real_formatting_preferences_fields() {
        val classified = TYPOGRAPHY_OVERRIDES.keys + EXCLUDED_FROM_TYPOGRAPHY_OVERRIDES.keys
        val mystery = classified - formattingPreferenceFieldNames
        assertEquals(
            "Classification maps reference non-existent fields: $mystery (likely a typo or " +
                "a field that was removed from FormattingPreferences).",
            emptySet<String>(),
            mystery,
        )
    }
}
