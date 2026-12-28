package com.riffle.feature.designsystem

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CoverFallbackTest {
    @Test
    fun httpErrorWithFallbackUsesFallback() {
        assertTrue(shouldUseFallback(CoverLoadError.Http(404), hasFallback = true))
    }

    @Test
    fun httpErrorWithoutFallbackDoesNot() {
        assertFalse(shouldUseFallback(CoverLoadError.Http(404), hasFallback = false))
    }

    @Test
    fun httpGoneUsesFallback() {
        assertTrue(shouldUseFallback(CoverLoadError.Http(410), hasFallback = true))
    }

    @Test
    fun httpServerErrorKeepsPlaceholder() {
        assertFalse(shouldUseFallback(CoverLoadError.Http(503), hasFallback = true))
    }

    @Test
    fun httpAuthErrorKeepsPlaceholder() {
        assertFalse(shouldUseFallback(CoverLoadError.Http(401), hasFallback = true))
    }

    @Test
    fun httpRateLimitKeepsPlaceholder() {
        assertFalse(shouldUseFallback(CoverLoadError.Http(429), hasFallback = true))
    }

    @Test
    fun httpUnknownCodeKeepsPlaceholder() {
        assertFalse(shouldUseFallback(CoverLoadError.Http(null), hasFallback = true))
    }

    @Test
    fun transportErrorKeepsPlaceholder() {
        assertFalse(shouldUseFallback(CoverLoadError.Transport, hasFallback = true))
    }

    @Test
    fun unknownErrorKeepsPlaceholder() {
        assertFalse(shouldUseFallback(CoverLoadError.Unknown, hasFallback = true))
    }
}
