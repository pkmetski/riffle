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
    fun transportErrorKeepsPlaceholder() {
        assertFalse(shouldUseFallback(CoverLoadError.Transport, hasFallback = true))
    }

    @Test
    fun unknownErrorKeepsPlaceholder() {
        assertFalse(shouldUseFallback(CoverLoadError.Unknown, hasFallback = true))
    }
}
