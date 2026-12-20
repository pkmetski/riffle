package com.riffle.core.domain.comic.panel

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class PanelRegionTest {
    @Test fun `cropBox falls back to self when crop null`() {
        val p = PanelRegion(10, 20, 30, 40)
        assertEquals(p, p.cropBox)
    }

    @Test fun `crop box round trips through json`() {
        val p = PanelRegion(10, 20, 30, 40, crop = PanelRegion(5, 20, 40, 40))
        val json = Json.encodeToString(PanelRegion.serializer(), p)
        assertEquals(p, Json.decodeFromString(PanelRegion.serializer(), json))
        assertEquals(PanelRegion(5, 20, 40, 40), p.cropBox)
    }

    @Test fun `nested crop with its own crop is rejected`() {
        val nested = PanelRegion(5, 20, 40, 40, crop = PanelRegion(6, 20, 30, 40))
        assertFailsWith<IllegalArgumentException> {
            PanelRegion(10, 20, 30, 40, crop = nested)
        }
    }
}
