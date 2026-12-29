package com.riffle.core.data

import com.riffle.core.database.BookComicFormattingPreferencesDao
import com.riffle.core.database.BookComicFormattingPreferencesEntity
import com.riffle.core.domain.ReaderTheme
import com.riffle.core.domain.comic.BookComicFormattingOverrides
import com.riffle.core.domain.comic.ComicEffectIntensity
import com.riffle.core.domain.comic.ComicLook
import com.riffle.core.domain.comic.PanelOverflowBehavior
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BookComicFormattingPreferencesStoreImplTest {

    private fun storeWith(entity: BookComicFormattingPreferencesEntity?): BookComicFormattingPreferencesStoreImpl {
        val dao = object : BookComicFormattingPreferencesDao {
            override suspend fun upsert(entity: BookComicFormattingPreferencesEntity) {}
            override suspend fun getByItemId(sourceId: String, itemId: String) = entity
            override suspend fun deleteByItemId(sourceId: String, itemId: String) {}
        }
        return BookComicFormattingPreferencesStoreImpl(dao)
    }

    @Test fun unknownPanelOverflowNameMapsToNullForwardCompatGuard() = runTest {
        val entity = BookComicFormattingPreferencesEntity(
            sourceId = "src", itemId = "item",
            backgroundTheme = null,
            panelViewOn = true, panelOverflow = "UNKNOWN_FUTURE_VALUE",
            panelAnimationSpeedMs = null,
        )
        val result = storeWith(entity).overrides("src::item").first()
        assertNull(result.panelOverflow, "Unknown enum name must not crash; maps to null")
        assertEquals(true, result.panelViewOn)
    }

    @Test fun `known panelOverflow SPLIT is parsed correctly`() = runTest {
        val entity = BookComicFormattingPreferencesEntity(
            sourceId = "src", itemId = "item",
            backgroundTheme = null,
            panelViewOn = null, panelOverflow = "SPLIT",
            panelAnimationSpeedMs = null,
        )
        val result = storeWith(entity).overrides("src::item").first()
        assertEquals(PanelOverflowBehavior.SPLIT, result.panelOverflow)
        assertNull(result.panelViewOn)
    }

    @Test fun `known panelOverflow SMART_SPLIT is parsed correctly`() = runTest {
        val entity = BookComicFormattingPreferencesEntity(
            sourceId = "src", itemId = "item",
            backgroundTheme = null,
            panelViewOn = true, panelOverflow = "SMART_SPLIT",
            panelAnimationSpeedMs = null,
        )
        val result = storeWith(entity).overrides("src::item").first()
        assertEquals(PanelOverflowBehavior.SMART_SPLIT, result.panelOverflow)
    }

    @Test fun `null entity returns empty overrides`() = runTest {
        val result = storeWith(null).overrides("src::item").first()
        assertNull(result.panelViewOn)
        assertNull(result.panelOverflow)
        assertNull(result.panelAnimationSpeedMs)
    }

    @Test fun `panelAnimationSpeedMs is round-tripped through entity`() = runTest {
        val entity = BookComicFormattingPreferencesEntity(
            sourceId = "src", itemId = "item",
            backgroundTheme = null,
            panelViewOn = true, panelOverflow = null,
            panelAnimationSpeedMs = 400,
        )
        val result = storeWith(entity).overrides("src::item").first()
        assertEquals(400, result.panelAnimationSpeedMs)
    }

    @Test fun `null panelAnimationSpeedMs in entity maps to null override -- follows global`() = runTest {
        val entity = BookComicFormattingPreferencesEntity(
            sourceId = "src", itemId = "item",
            backgroundTheme = null,
            panelViewOn = true, panelOverflow = null,
            panelAnimationSpeedMs = null,
        )
        val result = storeWith(entity).overrides("src::item").first()
        assertNull(result.panelAnimationSpeedMs)
    }

    @Test fun `known backgroundTheme is parsed correctly`() = runTest {
        val entity = BookComicFormattingPreferencesEntity(
            sourceId = "src", itemId = "item",
            backgroundTheme = "Sepia",
            panelViewOn = null, panelOverflow = null,
            panelAnimationSpeedMs = null,
        )
        val result = storeWith(entity).overrides("src::item").first()
        assertEquals(ReaderTheme.Sepia, result.backgroundTheme)
    }

    @Test fun `known backgroundTheme Auto is parsed correctly`() = runTest {
        val entity = BookComicFormattingPreferencesEntity(
            sourceId = "src", itemId = "item",
            backgroundTheme = "Auto",
            panelViewOn = null, panelOverflow = null,
            panelAnimationSpeedMs = null,
        )
        val result = storeWith(entity).overrides("src::item").first()
        assertEquals(ReaderTheme.Auto, result.backgroundTheme)
    }

    @Test fun `known backgroundTheme DarkDim is parsed as Dark for comics`() = runTest {
        val entity = BookComicFormattingPreferencesEntity(
            sourceId = "src", itemId = "item",
            backgroundTheme = "DarkDim",
            panelViewOn = null, panelOverflow = null,
            panelAnimationSpeedMs = null,
        )
        val result = storeWith(entity).overrides("src::item").first()
        assertEquals(ReaderTheme.Dark, result.backgroundTheme)
    }

    @Test fun unknownBackgroundThemeMapsToNullForwardCompatGuard() = runTest {
        val entity = BookComicFormattingPreferencesEntity(
            sourceId = "src", itemId = "item",
            backgroundTheme = "UNKNOWN_FUTURE_VALUE",
            panelViewOn = null, panelOverflow = null,
            panelAnimationSpeedMs = null,
        )
        val result = storeWith(entity).overrides("src::item").first()
        assertNull(result.backgroundTheme, "Unknown enum name must not crash; maps to null")
    }

    @Test fun `save writes backgroundTheme override into entity`() = runTest {
        var saved: BookComicFormattingPreferencesEntity? = null
        val dao = object : BookComicFormattingPreferencesDao {
            override suspend fun upsert(entity: BookComicFormattingPreferencesEntity) {
                saved = entity
            }
            override suspend fun getByItemId(sourceId: String, itemId: String) = null
            override suspend fun deleteByItemId(sourceId: String, itemId: String) {}
        }

        BookComicFormattingPreferencesStoreImpl(dao).save(
            "src::item",
            BookComicFormattingOverrides(backgroundTheme = ReaderTheme.Light),
        )

        assertEquals("Light", saved?.backgroundTheme)
    }

    @Test fun `save writes Dark when backgroundTheme override is DarkDim`() = runTest {
        var saved: BookComicFormattingPreferencesEntity? = null
        val dao = object : BookComicFormattingPreferencesDao {
            override suspend fun upsert(entity: BookComicFormattingPreferencesEntity) {
                saved = entity
            }
            override suspend fun getByItemId(sourceId: String, itemId: String) = null
            override suspend fun deleteByItemId(sourceId: String, itemId: String) {}
        }

        BookComicFormattingPreferencesStoreImpl(dao).save(
            "src::item",
            BookComicFormattingOverrides(backgroundTheme = ReaderTheme.DarkDim),
        )

        assertEquals("Dark", saved?.backgroundTheme)
    }

    @Test fun showPageProgressIsRoundTrippedThroughEntity() = runTest {
        val entity = BookComicFormattingPreferencesEntity(
            sourceId = "src", itemId = "item",
            backgroundTheme = null,
            panelViewOn = null, panelOverflow = null,
            panelAnimationSpeedMs = null,
            showChapterMap = null,
            showPageProgress = true,
        )
        val result = storeWith(entity).overrides("src::item").first()
        assertEquals(true, result.showPageProgress)
        assertNull(result.showChapterMap)
    }

    @Test fun showChapterMapIsRoundTrippedThroughEntity() = runTest {
        val entity = BookComicFormattingPreferencesEntity(
            sourceId = "src", itemId = "item",
            backgroundTheme = null,
            panelViewOn = null, panelOverflow = null,
            panelAnimationSpeedMs = null,
            showChapterMap = true,
            showPageProgress = null,
        )
        val result = storeWith(entity).overrides("src::item").first()
        assertEquals(true, result.showChapterMap)
        assertNull(result.showPageProgress)
    }

    @Test fun saveWritesShowPageProgressOverrideIntoEntity() = runTest {
        var saved: BookComicFormattingPreferencesEntity? = null
        val dao = object : BookComicFormattingPreferencesDao {
            override suspend fun upsert(entity: BookComicFormattingPreferencesEntity) {
                saved = entity
            }
            override suspend fun getByItemId(sourceId: String, itemId: String) = null
            override suspend fun deleteByItemId(sourceId: String, itemId: String) {}
        }

        BookComicFormattingPreferencesStoreImpl(dao).save(
            "src::item",
            BookComicFormattingOverrides(showPageProgress = true),
        )

        assertEquals(true, saved?.showPageProgress)
        assertNull(saved?.showChapterMap)
    }

    @Test fun saveWritesShowChapterMapOverrideIntoEntity() = runTest {
        var saved: BookComicFormattingPreferencesEntity? = null
        val dao = object : BookComicFormattingPreferencesDao {
            override suspend fun upsert(entity: BookComicFormattingPreferencesEntity) {
                saved = entity
            }
            override suspend fun getByItemId(sourceId: String, itemId: String) = null
            override suspend fun deleteByItemId(sourceId: String, itemId: String) {}
        }

        BookComicFormattingPreferencesStoreImpl(dao).save(
            "src::item",
            BookComicFormattingOverrides(showChapterMap = true),
        )

        assertEquals(true, saved?.showChapterMap)
        assertNull(saved?.showPageProgress)
    }

    @Test fun comicLookIsRoundTrippedThroughEntity() = runTest {
        val entity = BookComicFormattingPreferencesEntity(
            sourceId = "src", itemId = "item",
            backgroundTheme = null,
            panelViewOn = null, panelOverflow = null,
            panelAnimationSpeedMs = null,
            comicLook = "HALFTONE",
        )
        val result = storeWith(entity).overrides("src::item").first()
        assertEquals(ComicLook.HALFTONE, result.comicLook)
    }

    @Test fun unknownComicLookNameMapsToNullForwardCompatGuard() = runTest {
        val entity = BookComicFormattingPreferencesEntity(
            sourceId = "src", itemId = "item",
            backgroundTheme = null,
            panelViewOn = null, panelOverflow = null,
            panelAnimationSpeedMs = null,
            comicLook = "UNKNOWN_FUTURE_VALUE",
        )
        val result = storeWith(entity).overrides("src::item").first()
        assertNull(result.comicLook, "Unknown enum name must not crash; maps to null")
    }

    @Test fun saveWritesComicLookOverrideIntoEntity() = runTest {
        var saved: BookComicFormattingPreferencesEntity? = null
        val dao = object : BookComicFormattingPreferencesDao {
            override suspend fun upsert(entity: BookComicFormattingPreferencesEntity) {
                saved = entity
            }
            override suspend fun getByItemId(sourceId: String, itemId: String) = null
            override suspend fun deleteByItemId(sourceId: String, itemId: String) {}
        }

        BookComicFormattingPreferencesStoreImpl(dao).save(
            "src::item",
            BookComicFormattingOverrides(comicLook = ComicLook.HALFTONE),
        )

        assertEquals("HALFTONE", saved?.comicLook)
    }

    @Test fun comicEffectIntensityIsRoundTrippedThroughEntity() = runTest {
        val entity = BookComicFormattingPreferencesEntity(
            sourceId = "src", itemId = "item",
            backgroundTheme = null,
            panelViewOn = null, panelOverflow = null,
            panelAnimationSpeedMs = null,
            comicEffectIntensity = "HIGH",
        )
        val result = storeWith(entity).overrides("src::item").first()
        assertEquals(ComicEffectIntensity.HIGH, result.comicEffectIntensity)
    }

    @Test fun unknownComicEffectIntensityNameMapsToNullForwardCompatGuard() = runTest {
        val entity = BookComicFormattingPreferencesEntity(
            sourceId = "src", itemId = "item",
            backgroundTheme = null,
            panelViewOn = null, panelOverflow = null,
            panelAnimationSpeedMs = null,
            comicEffectIntensity = "UNKNOWN_FUTURE_VALUE",
        )
        val result = storeWith(entity).overrides("src::item").first()
        assertNull(result.comicEffectIntensity, "Unknown enum name must not crash; maps to null")
    }

    @Test fun saveWritesComicEffectIntensityOverrideIntoEntity() = runTest {
        var saved: BookComicFormattingPreferencesEntity? = null
        val dao = object : BookComicFormattingPreferencesDao {
            override suspend fun upsert(entity: BookComicFormattingPreferencesEntity) {
                saved = entity
            }
            override suspend fun getByItemId(sourceId: String, itemId: String) = null
            override suspend fun deleteByItemId(sourceId: String, itemId: String) {}
        }

        BookComicFormattingPreferencesStoreImpl(dao).save(
            "src::item",
            BookComicFormattingOverrides(comicEffectIntensity = ComicEffectIntensity.MEDIUM),
        )

        assertEquals("MEDIUM", saved?.comicEffectIntensity)
    }
}
