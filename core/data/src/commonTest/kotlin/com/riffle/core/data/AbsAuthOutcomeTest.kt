package com.riffle.core.data

import com.riffle.core.domain.SourceAuthState
import com.riffle.core.network.NetworkResult
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AbsAuthOutcomeTest {

    @Test
    fun authMarksSource() {
        val state = SourceAuthState()
        state.applyAbsAuthOutcome("s1", NetworkResult.Auth)
        assertTrue(state.needsReauth("s1"), "a 401 (NetworkResult.Auth) must mark the source needing reauth")
    }

    @Test
    fun successClearsSource() {
        val state = SourceAuthState()
        state.markNeedsReauth("s1")
        state.applyAbsAuthOutcome("s1", NetworkResult.Success(Unit))
        assertFalse(state.needsReauth("s1"), "a successful call must clear the reauth mark")
    }

    @Test
    fun offlineLeavesMarkUntouched() {
        val state = SourceAuthState()
        state.markNeedsReauth("s1")
        state.applyAbsAuthOutcome("s1", NetworkResult.Offline(RuntimeException("timeout")))
        assertTrue(state.needsReauth("s1"), "a plain network error must not clear an existing reauth mark")
    }

    @Test
    fun offlineDoesNotMarkWhenUnmarked() {
        val state = SourceAuthState()
        state.applyAbsAuthOutcome("s1", NetworkResult.Offline(RuntimeException("timeout")))
        assertFalse(state.needsReauth("s1"), "a plain network error must not mark the source needing reauth")
    }
}
