package com.riffle.core.domain

import com.riffle.core.models.ServerType
import com.riffle.core.models.SourceType
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Pins Kavita's favicon URL. Kavita's web root does NOT serve `/favicon.ico` (404) — its PWA icons
 * live under `/assets/icons/`. The earlier `/favicon.ico` form dead-ended, so the switcher could
 * never load the real server icon (only the bundled monogram fallback).
 */
class KavitaWebSourceDescriptorTest {
    private val kavita = WebSourceDescriptors.forTypeOrError(SourceType.KAVITA)

    @Test
    fun `icon url points at the kavita PWA favicon asset not the missing web-root favicon`() {
        assertEquals(
            "https://kavita.example.com/assets/icons/favicon.ico",
            kavita.iconRemoteUrl("https://kavita.example.com", ServerType.AUDIOBOOKSHELF),
        )
    }

    @Test
    fun `icon url trims a trailing slash on the base url`() {
        assertEquals(
            "https://kavita.example.com/assets/icons/favicon.ico",
            kavita.iconRemoteUrl("https://kavita.example.com/", ServerType.AUDIOBOOKSHELF),
        )
    }
}
