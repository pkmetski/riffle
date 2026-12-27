package com.riffle.core.models

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.Test
import com.riffle.core.models.SourceType

class SourceTypeTest {
    @Test fun `SourceType has ABS LOCAL_FILES CHITANKA GUTENBERG KOMGA KAVITA RADIO_ES and OREILLY entries`() {
        assertEquals(8, SourceType.entries.size)
        assertEquals(SourceType.ABS, SourceType.valueOf("ABS"))
        assertEquals(SourceType.LOCAL_FILES, SourceType.valueOf("LOCAL_FILES"))
        assertEquals(SourceType.CHITANKA, SourceType.valueOf("CHITANKA"))
        assertEquals(SourceType.GUTENBERG, SourceType.valueOf("GUTENBERG"))
        assertEquals(SourceType.KOMGA, SourceType.valueOf("KOMGA"))
        assertEquals(SourceType.KAVITA, SourceType.valueOf("KAVITA"))
        assertEquals(SourceType.RADIO_ES, SourceType.valueOf("RADIO_ES"))
        assertEquals(SourceType.OREILLY, SourceType.valueOf("OREILLY"))
    }

    @Test fun `isUnboundedCatalog identifies the network-only catalogues`() {
        assertFalse(SourceType.ABS.isUnboundedCatalog)
        assertFalse(SourceType.LOCAL_FILES.isUnboundedCatalog)
        assertTrue(SourceType.CHITANKA.isUnboundedCatalog)
        assertTrue(SourceType.GUTENBERG.isUnboundedCatalog)
        assertFalse(SourceType.KOMGA.isUnboundedCatalog)
        assertFalse(SourceType.KAVITA.isUnboundedCatalog)
        assertTrue(SourceType.RADIO_ES.isUnboundedCatalog)
        assertTrue(SourceType.OREILLY.isUnboundedCatalog)
    }
}
