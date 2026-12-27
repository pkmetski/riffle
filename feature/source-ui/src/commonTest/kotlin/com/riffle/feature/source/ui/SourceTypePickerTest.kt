package com.riffle.feature.source.ui

import com.riffle.core.models.SourceType
import com.riffle.feature.source.ui.generated.resources.Res
import com.riffle.feature.source.ui.generated.resources.source_audiobookshelf_name
import com.riffle.feature.source.ui.generated.resources.source_chitanka_name
import com.riffle.feature.source.ui.generated.resources.source_project_gutenberg_name
import com.riffle.feature.source.ui.generated.resources.source_radio_es_name
import com.riffle.feature.source.ui.generated.resources.ui_local_files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Pins the SourceType picker's data model. Post-ADR-0053 the cards are derived by iterating
 * `WebSourceDescriptors.all` and hiding `descriptor.isSingleton` types whose entry is present in
 * the `installedTypes` set. Card type is the concrete [SourceType] enum entry; the picker screen
 * routes `onPick(type)` to the correct add-route.
 */
class SourceTypePickerTest {

    @Test
    fun `cards are ordered ABS LocalFiles Chitanka Gutenberg Komga Kavita RadioEs`() {
        val cards = sourceTypeCards()
        assertEquals(7, cards.size)
        assertEquals(SourceType.ABS, cards[0].type)
        assertEquals(SourceType.LOCAL_FILES, cards[1].type)
        assertEquals(SourceType.CHITANKA, cards[2].type)
        assertEquals(SourceType.GUTENBERG, cards[3].type)
        assertEquals(SourceType.KOMGA, cards[4].type)
        assertEquals(SourceType.KAVITA, cards[5].type)
        assertEquals(SourceType.RADIO_ES, cards[6].type)
    }

    @Test
    fun `Gutenberg card is enabled and not coming soon`() {
        val gb = sourceTypeCards().first { it.type == SourceType.GUTENBERG }
        assertTrue(gb.enabled)
        assertFalse(gb.comingSoon)
        assertEquals(Res.string.source_project_gutenberg_name, gb.titleRes)
    }

    // Same singleton rationale as Chitanka — a credential-less public catalogue has nothing to
    // disambiguate a second row.
    @Test
    fun `Gutenberg card is hidden once a Gutenberg source exists`() {
        val cards = sourceTypeCards(installedTypes = setOf(SourceType.GUTENBERG))
        assertTrue(cards.none { it.type == SourceType.GUTENBERG })
        assertTrue(cards.any { it.type == SourceType.ABS })
    }

    @Test
    fun `Chitanka card is enabled and not coming soon`() {
        val ch = sourceTypeCards().first { it.type == SourceType.CHITANKA }
        assertTrue(ch.enabled)
        assertFalse(ch.comingSoon)
        assertEquals(Res.string.source_chitanka_name, ch.titleRes)
    }

    @Test
    fun `ABS card is enabled and not coming soon`() {
        val abs = sourceTypeCards().first { it.type == SourceType.ABS }
        assertTrue(abs.enabled)
        assertFalse(abs.comingSoon)
        assertEquals(Res.string.source_audiobookshelf_name, abs.titleRes)
    }

    @Test
    fun `LocalFiles card is enabled`() {
        val lf = sourceTypeCards().first { it.type == SourceType.LOCAL_FILES }
        assertTrue(lf.enabled)
        assertFalse(lf.comingSoon)
        assertEquals(Res.string.ui_local_files, lf.titleRes)
    }

    // LocalFiles is a device singleton — once installed, the Add-Source picker must not offer
    // to "add" a second one. Adding another folder to the existing source is a dedicated action
    // in Settings. If this predicate ever flips, the picker will start creating duplicate rows
    // (or silently no-op'ing) instead of guiding the user to the right entry point.
    @Test
    fun `LocalFiles card is hidden once a LocalFiles source exists`() {
        val cards = sourceTypeCards(installedTypes = setOf(SourceType.LOCAL_FILES))
        assertTrue(cards.none { it.type == SourceType.LOCAL_FILES })
        assertTrue(cards.any { it.type == SourceType.ABS })
    }

    // Chitanka is a device singleton — no credentials to disambiguate a second row from the
    // first, so a duplicate would be either a silent no-op or a confusing duplicate library
    // entry. If this predicate ever flips, the picker will start offering to add duplicates.
    @Test
    fun `Chitanka card is hidden once a Chitanka source exists`() {
        val cards = sourceTypeCards(installedTypes = setOf(SourceType.CHITANKA))
        assertTrue(cards.none { it.type == SourceType.CHITANKA })
        assertTrue(cards.any { it.type == SourceType.ABS })
        assertTrue(cards.any { it.type == SourceType.LOCAL_FILES })
    }

    // ABS is not a singleton — a second ABS server is a first-class use case. Even with an ABS
    // source installed, the picker still shows the ABS card.
    @Test
    fun absCardIsShownEvenWhenAbsSourceExistsMultiServer() {
        val cards = sourceTypeCards(installedTypes = setOf(SourceType.ABS))
        assertTrue(cards.any { it.type == SourceType.ABS })
    }

    @Test
    fun `RadioEs card is enabled and not coming soon`() {
        val re = sourceTypeCards().first { it.type == SourceType.RADIO_ES }
        assertTrue(re.enabled)
        assertFalse(re.comingSoon)
        assertEquals(Res.string.source_radio_es_name, re.titleRes)
    }

    @Test
    fun `RadioEs card is hidden once a RadioEs source exists`() {
        val cards = sourceTypeCards(installedTypes = setOf(SourceType.RADIO_ES))
        assertTrue(cards.none { it.type == SourceType.RADIO_ES })
        assertTrue(cards.any { it.type == SourceType.ABS })
    }

    // All credential-less singletons already installed: only ABS + Komga + Kavita (all
    // multi-instance, credentialed) remain addable.
    @Test
    fun `only ABS Komga and Kavita remain when all credential-less singletons are installed`() {
        val cards = sourceTypeCards(
            installedTypes = setOf(
                SourceType.LOCAL_FILES,
                SourceType.CHITANKA,
                SourceType.GUTENBERG,
                SourceType.RADIO_ES,
            ),
        )
        assertEquals(3, cards.size)
        assertEquals(SourceType.ABS, cards[0].type)
        assertEquals(SourceType.KOMGA, cards[1].type)
        assertEquals(SourceType.KAVITA, cards[2].type)
    }
}
