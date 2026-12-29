package com.riffle.core.domain

import com.riffle.core.models.ServerType
import com.riffle.core.models.SourceType
import kotlin.test.Test
import kotlin.test.assertNull

/**
 * Pins that Kavita advertises NO remote favicon. Kavita renders its bundled logo
 * (`ic_source_kavita`) in every surface — the add-source picker and the source switcher — so a
 * configured Kavita source shows the same mark as the picker instead of the server's PWA favicon.
 * A non-null [WebSourceDescriptor.iconRemoteUrl] here would send [SourceIcon] back to fetching the
 * server icon in the switcher.
 */
class KavitaWebSourceDescriptorTest {
    private val kavita = WebSourceDescriptors.forTypeOrError(SourceType.KAVITA)

    @Test
    fun `kavita advertises no remote favicon so the bundled logo renders everywhere`() {
        assertNull(kavita.iconRemoteUrl("https://kavita.example.com", ServerType.AUDIOBOOKSHELF))
    }

    @Test
    fun `kavita advertises no remote favicon even with a trailing slash on the base url`() {
        assertNull(kavita.iconRemoteUrl("https://kavita.example.com/", ServerType.AUDIOBOOKSHELF))
    }
}
