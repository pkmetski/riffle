package com.riffle.core.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.riffle.core.domain.ReaderTheme
import com.riffle.core.domain.comic.ComicEffectIntensity
import com.riffle.core.domain.comic.ComicFormattingPreferences
import com.riffle.core.domain.comic.ComicLook
import com.riffle.core.domain.comic.PanelOverflowBehavior
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class ComicFormattingPreferencesStoreImplTest {

    @get:Rule val tmp = TemporaryFolder()
    private val testScope = TestScope(UnconfinedTestDispatcher())

    private fun newStore() = ComicFormattingPreferencesStoreImpl(
        AndroidKeyValueStore(
            PreferenceDataStoreFactory.create(
                scope = testScope.backgroundScope,
                produceFile = { tmp.newFile("comic-formatting.preferences_pb") },
            ),
        ),
    )

    @Test fun `defaults are panelViewOn=false and panelOverflow=SPLIT`() = testScope.runTest {
        val prefs = newStore().preferences.first()
        assertEquals(false, prefs.panelViewOn)
        assertEquals(PanelOverflowBehavior.SPLIT, prefs.panelOverflow)
        assertEquals(250, prefs.panelAnimationSpeedMs)
        assertEquals(ReaderTheme.Dark, prefs.backgroundTheme)
    }

    @Test fun `backgroundTheme round-trips non-default value`() = testScope.runTest {
        val store = newStore()
        store.update(ComicFormattingPreferences(backgroundTheme = ReaderTheme.Sepia))
        assertEquals(ReaderTheme.Sepia, store.preferences.first().backgroundTheme)
    }

    @Test fun `backgroundTheme Auto round-trips`() = testScope.runTest {
        val store = newStore()
        store.update(ComicFormattingPreferences(backgroundTheme = ReaderTheme.Auto))
        assertEquals(ReaderTheme.Auto, store.preferences.first().backgroundTheme)
    }

    @Test fun `backgroundTheme default Dark is stored as absent and reads back as Dark`() = testScope.runTest {
        val store = newStore()
        store.update(ComicFormattingPreferences(backgroundTheme = ReaderTheme.Sepia))
        store.update(ComicFormattingPreferences(backgroundTheme = ReaderTheme.Dark))
        assertEquals(ReaderTheme.Dark, store.preferences.first().backgroundTheme)
    }

    @Test fun `backgroundTheme DarkDim is stored and read back as Dark for comics`() = testScope.runTest {
        val store = newStore()
        store.update(ComicFormattingPreferences(backgroundTheme = ReaderTheme.DarkDim))
        assertEquals(ReaderTheme.Dark, store.preferences.first().backgroundTheme)
    }

    @Test fun `panelViewOn round-trips`() = testScope.runTest {
        val store = newStore()
        store.update(ComicFormattingPreferences(panelViewOn = true, panelOverflow = PanelOverflowBehavior.SPLIT))
        assertEquals(true, store.preferences.first().panelViewOn)
        store.update(ComicFormattingPreferences(panelViewOn = false, panelOverflow = PanelOverflowBehavior.SPLIT))
        assertEquals(false, store.preferences.first().panelViewOn)
    }

    @Test fun `panelOverflow SMART_SPLIT round-trips`() = testScope.runTest {
        val store = newStore()
        store.update(ComicFormattingPreferences(panelViewOn = false, panelOverflow = PanelOverflowBehavior.SMART_SPLIT))
        assertEquals(PanelOverflowBehavior.SMART_SPLIT, store.preferences.first().panelOverflow)
    }

    @Test fun `panelOverflow SPLIT is stored as absent and reads back as SPLIT`() = testScope.runTest {
        val store = newStore()
        // Write SMART_SPLIT first so there is something to clear.
        store.update(ComicFormattingPreferences(panelViewOn = false, panelOverflow = PanelOverflowBehavior.SMART_SPLIT))
        store.update(ComicFormattingPreferences(panelViewOn = false, panelOverflow = PanelOverflowBehavior.SPLIT))
        assertEquals(PanelOverflowBehavior.SPLIT, store.preferences.first().panelOverflow)
    }

    @Test fun `panelOverflow OFF round-trips`() = testScope.runTest {
        val store = newStore()
        store.update(ComicFormattingPreferences(panelViewOn = false, panelOverflow = PanelOverflowBehavior.OFF))
        assertEquals(PanelOverflowBehavior.OFF, store.preferences.first().panelOverflow)
    }

    @Test fun `panelAnimationSpeedMs round-trips non-default value`() = testScope.runTest {
        val store = newStore()
        store.update(ComicFormattingPreferences(panelAnimationSpeedMs = 400))
        assertEquals(400, store.preferences.first().panelAnimationSpeedMs)
    }

    @Test fun `panelAnimationSpeedMs 0 round-trips (disabled)`() = testScope.runTest {
        val store = newStore()
        store.update(ComicFormattingPreferences(panelAnimationSpeedMs = 0))
        assertEquals(0, store.preferences.first().panelAnimationSpeedMs)
    }

    @Test fun `panelAnimationSpeedMs default 250 is stored as absent and reads back as 250`() = testScope.runTest {
        val store = newStore()
        store.update(ComicFormattingPreferences(panelAnimationSpeedMs = 400))
        store.update(ComicFormattingPreferences(panelAnimationSpeedMs = 250))
        assertEquals(250, store.preferences.first().panelAnimationSpeedMs)
    }

    @Test fun `comicLook defaults to OFF`() = testScope.runTest {
        assertEquals(ComicLook.OFF, newStore().preferences.first().comicLook)
    }

    @Test fun `comicLook round-trips non-default value`() = testScope.runTest {
        val store = newStore()
        store.update(ComicFormattingPreferences(comicLook = ComicLook.HALFTONE))
        assertEquals(ComicLook.HALFTONE, store.preferences.first().comicLook)
    }

    @Test fun `comicLook default OFF is stored as absent and reads back as OFF`() = testScope.runTest {
        val store = newStore()
        store.update(ComicFormattingPreferences(comicLook = ComicLook.HALFTONE))
        store.update(ComicFormattingPreferences(comicLook = ComicLook.OFF))
        assertEquals(ComicLook.OFF, store.preferences.first().comicLook)
    }

    @Test fun `comicEffectIntensity defaults to OFF`() = testScope.runTest {
        assertEquals(ComicEffectIntensity.OFF, newStore().preferences.first().comicEffectIntensity)
    }

    @Test fun `comicEffectIntensity round-trips non-default value`() = testScope.runTest {
        val store = newStore()
        store.update(ComicFormattingPreferences(comicEffectIntensity = ComicEffectIntensity.HIGH))
        assertEquals(ComicEffectIntensity.HIGH, store.preferences.first().comicEffectIntensity)
    }

    @Test fun `comicEffectIntensity default OFF is stored as absent and reads back as OFF`() = testScope.runTest {
        val store = newStore()
        store.update(ComicFormattingPreferences(comicEffectIntensity = ComicEffectIntensity.MEDIUM))
        store.update(ComicFormattingPreferences(comicEffectIntensity = ComicEffectIntensity.OFF))
        assertEquals(ComicEffectIntensity.OFF, store.preferences.first().comicEffectIntensity)
    }
}
