package com.riffle.core.common

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SearchQueryMatcherTest {

    private fun matches(query: String, vararg fields: String?): Boolean =
        SearchQueryMatcher.matches(query, fields.asList())

    @Test
    fun allWordsMustMatchAcrossFields() {
        // "harry potter" must match even when the words live in different fields and are not adjacent.
        assertTrue(matches("harry potter", "Harry J. Potter and the Thing", "J.K. Rowling"))
        assertTrue(matches("rowling harry", "Harry J. Potter and the Thing", "J.K. Rowling"))
    }

    @Test
    fun aMissingWordFailsTheMatch() {
        // Previously an ANY-word search would have accepted this; all-words must reject it.
        assertFalse(matches("harry dragons", "Harry J. Potter and the Thing", "J.K. Rowling"))
    }

    @Test
    fun wholePhraseNoLongerRequiredToBeContiguous() {
        // The old whole-phrase contains() match would have failed this; all-words accepts it.
        assertFalse("Harry J. Potter".contains("harry potter", ignoreCase = true))
        assertTrue(matches("harry potter", "Harry J. Potter", "Someone"))
    }

    @Test
    fun matchingIsCaseInsensitive() {
        assertTrue(matches("HARRY potter", "harry potter", "author"))
    }

    @Test
    fun blankAndNullFieldsAreIgnored() {
        assertTrue(matches("dune", null, "   ", "Dune"))
        assertFalse(matches("dune", null, "   ", "Foundation"))
    }

    @Test
    fun emptyQueryMatchesEverything() {
        assertTrue(matches("", "anything"))
        assertTrue(matches("   ", "anything"))
    }

    @Test
    fun noUsableFieldsNeverMatchesANonEmptyQuery() {
        assertFalse(matches("dune", null, "", "   "))
    }

    @Test
    fun wordMayMatchSeriesOrDescriptionField() {
        // title, author, series, description — a word found in series or description still matches.
        assertTrue(matches("foundation empire", "Second Foundation", "Asimov", "Galactic Empire", null))
        assertTrue(matches("robots dawn", "The Caves of Steel", "Asimov", null, "A tale of robots at the dawn of the empire"))
    }

    @Test
    fun wordsSplitsOnRunsOfWhitespace() {
        assertEquals(listOf("a", "b", "c"), SearchQueryMatcher.words("  a   b\tc "))
    }
}
