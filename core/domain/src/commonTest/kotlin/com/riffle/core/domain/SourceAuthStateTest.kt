package com.riffle.core.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SourceAuthStateTest {

    @Test
    fun startsEmpty() {
        val state = SourceAuthState()
        assertTrue(state.sourcesNeedingReauth.value.isEmpty())
        assertFalse(state.needsReauth("s1"))
    }

    @Test
    fun markAddsSource() {
        val state = SourceAuthState()
        state.markNeedsReauth("s1")
        assertTrue(state.needsReauth("s1"))
        assertEquals(setOf("s1"), state.sourcesNeedingReauth.value)
    }

    @Test
    fun markIsIdempotent() {
        val state = SourceAuthState()
        state.markNeedsReauth("s1")
        state.markNeedsReauth("s1")
        assertEquals(setOf("s1"), state.sourcesNeedingReauth.value)
    }

    @Test
    fun markAccumulatesDistinctSources() {
        val state = SourceAuthState()
        state.markNeedsReauth("s1")
        state.markNeedsReauth("s2")
        assertEquals(setOf("s1", "s2"), state.sourcesNeedingReauth.value)
    }

    @Test
    fun clearRemovesOnlyThatSource() {
        val state = SourceAuthState()
        state.markNeedsReauth("s1")
        state.markNeedsReauth("s2")
        state.clearNeedsReauth("s1")
        assertFalse(state.needsReauth("s1"))
        assertTrue(state.needsReauth("s2"))
        assertEquals(setOf("s2"), state.sourcesNeedingReauth.value)
    }

    @Test
    fun clearUnmarkedSourceIsNoOp() {
        val state = SourceAuthState()
        state.markNeedsReauth("s1")
        state.clearNeedsReauth("ghost")
        assertEquals(setOf("s1"), state.sourcesNeedingReauth.value)
    }
}
