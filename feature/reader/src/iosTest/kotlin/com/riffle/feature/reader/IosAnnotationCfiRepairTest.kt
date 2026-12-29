package com.riffle.feature.reader

import com.riffle.core.data.AnnotationStoreImpl
import com.riffle.core.database.AnnotationEntity
import com.riffle.core.database.RiffleDatabaseAccess
import com.riffle.core.database.SourceEntity
import com.riffle.core.database.deleteRiffleDatabase
import com.riffle.core.database.openRiffleDatabase
import com.riffle.core.domain.ApplicationScope
import com.riffle.core.domain.CfiSpineMap
import com.riffle.core.domain.DeviceIdStore
import com.riffle.core.domain.EmphasisPreferencesStore
import com.riffle.core.domain.HighlightColorPreferencesStore
import com.riffle.core.models.EmphasisStyle
import com.riffle.core.models.HighlightColor
import com.riffle.core.sync.AnnotationSyncStatusStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import platform.Foundation.NSUUID
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class IosAnnotationCfiRepairTest {

    private lateinit var db: RiffleDatabaseAccess
    private lateinit var databaseName: String
    private var now = 1_000L

    @BeforeTest
    fun open() {
        databaseName = "riffle-cfi-repair-test-${NSUUID().UUIDString}.db"
        db = openRiffleDatabase(databaseName)
    }

    @AfterTest
    fun close() {
        db.close()
        deleteRiffleDatabase(databaseName)
    }

    // The h2 opens with a self-closed anchor: an HTML parse nests <em> inside it, the file doesn't.
    private val chapter2 = """
        <?xml version="1.0" encoding="utf-8"?>
        <html xmlns="http://www.w3.org/1999/xhtml">
        <head><title>t</title></head>
        <body>
        <p>First paragraph.</p>
        <h2><a id="page_10"/><em>Book Two</em></h2>
        <p><b>Bold</b>tail text</p>
        </body>
        </html>
    """.trimIndent()

    private val spineMap = CfiSpineMap(
        readingOrderHrefs = listOf("OEBPS/ch1.xhtml", "OEBPS/ch2.xhtml"),
        opfSpineHrefs = listOf("OEBPS/cover.xhtml", "OEBPS/ch1.xhtml", "OEBPS/ch2.xhtml"),
    )

    private val store by lazy {
        AnnotationStoreImpl(
            dao = db.annotationDao(),
            deviceIdStore = object : DeviceIdStore {
                override suspend fun getOrCreate(): String = "ios-device"
            },
            clock = { now },
            idGenerator = { NSUUID().UUIDString },
        )
    }

    private fun session(scope: CoroutineScope) = AnnotationSession(
        scope = scope,
        annotationStore = store,
        annotationStatusStore = AnnotationSyncStatusStore(),
        highlightColorPreferencesStore = object : HighlightColorPreferencesStore {
            override fun lastUsedColor(sourceId: String, itemId: String): Flow<HighlightColor> =
                flowOf(HighlightColor.DEFAULT)
            override suspend fun setLastUsedColor(sourceId: String, itemId: String, value: HighlightColor) = Unit
        },
        emphasisPreferencesStore = object : EmphasisPreferencesStore {
            override fun lastUsedStyles(sourceId: String, itemId: String): Flow<Set<EmphasisStyle>> = flowOf(emptySet())
            override suspend fun setLastUsedStyles(sourceId: String, itemId: String, value: Set<EmphasisStyle>) = Unit
        },
        progressFlushScope = ProgressFlushScope(
            object : ApplicationScope {
                override val coroutineScope: CoroutineScope = scope
                override fun launchSurvivable(block: suspend CoroutineScope.() -> Unit): Job = scope.launch(block = block)
                override suspend fun <T> withSurvivable(block: suspend CoroutineScope.() -> T): T =
                    scope.async(block = block).await()
            },
        ),
        startLiveSync = { _, _, _ -> Job() },
        scheduleSync = { _, _, _ -> },
        syncOnOpen = { _, _, _ -> },
        syncOnClose = { _, _, _ -> },
        mergeAfterEdit = { _, _, _ -> },
        commitDraftWithNote = { },
    )

    private suspend fun insertSource() {
        db.sourceDao().upsert(
            SourceEntity(
                id = SOURCE_ID,
                url = "https://abs.example.invalid",
                isActive = true,
                insecureConnectionAllowed = false,
                username = "reader",
                serverType = "AUDIOBOOKSHELF",
                type = "ABS",
            ),
        )
    }

    @Test
    fun legacyHighlightAndItsEmphasisAreRewrittenInTheIosDatabase() = runTest {
        insertSource()
        val legacy = "epubcfi(/6/4!/4/4/2[page_10]/2,/1:0,/1:7)"
        val highlight = store.createHighlight(
            sourceId = SOURCE_ID, itemId = ITEM_ID, cfi = legacy, textSnippet = "Book Two",
            chapterHref = "OEBPS/ch2.xhtml", spineIndex = 1, originFontFamily = FONT,
        )
        val emphasis = store.createEmphasis(
            sourceId = SOURCE_ID, itemId = ITEM_ID, cfi = legacy, textSnippet = "Book Two",
            chapterHref = "OEBPS/ch2.xhtml", styles = setOf(EmphasisStyle.BOLD), spineIndex = 1, originFontFamily = FONT,
        )
        val standard = store.createHighlight(
            sourceId = SOURCE_ID, itemId = ITEM_ID, cfi = "epubcfi(/6/6!/4/6,/3:0,/3:4)", textSnippet = "tail",
            chapterHref = "OEBPS/ch2.xhtml", spineIndex = 1, originFontFamily = FONT,
        )
        now = 5_000L

        val rewritten = session(backgroundScope).repairStoredCfis(SOURCE_ID, ITEM_ID, spineMap) { chapter2 }

        val dao = db.annotationDao()
        assertEquals(4, rewritten)
        assertEquals("epubcfi(/6/6!/4/4/4,/1:0,/1:7)", dao.getById(highlight.id)?.cfi)
        assertEquals("epubcfi(/6/6!/4/4/4,/1:0,/1:7)", dao.getById(emphasis.id)?.cfi)
        assertEquals(5_000L, dao.getById(highlight.id)?.updatedAt)
        assertEquals("ios-device", dao.getById(highlight.id)?.lastModifiedByDeviceId)
        assertEquals("epubcfi(/6/6!/4/6,/3:0,/3:4)", dao.getById(standard.id)?.cfi)
        assertEquals(1_000L, dao.getById(standard.id)?.updatedAt)
    }

    @Test
    fun secondOpenFindsNothingToRepair() = runTest {
        insertSource()
        store.createHighlight(
            sourceId = SOURCE_ID, itemId = ITEM_ID, cfi = "epubcfi(/6/4!/4/4/2[page_10]/2,/1:0,/1:7)",
            textSnippet = "Book Two", chapterHref = "OEBPS/ch2.xhtml", spineIndex = 1, originFontFamily = FONT,
        )
        val session = session(backgroundScope)

        session.repairStoredCfis(SOURCE_ID, ITEM_ID, spineMap) { chapter2 }

        assertEquals(0, session.repairStoredCfis(SOURCE_ID, ITEM_ID, spineMap) { chapter2 })
    }

    @Test
    fun deletedAnnotationIsNotRewritten() = runTest {
        insertSource()
        val legacy = "epubcfi(/6/4!/4/4/2[page_10]/2,/1:0,/1:7)"
        val deleted = store.createHighlight(
            sourceId = SOURCE_ID, itemId = ITEM_ID, cfi = legacy, textSnippet = "Book Two",
            chapterHref = "OEBPS/ch2.xhtml", spineIndex = 1, originFontFamily = FONT,
        )
        store.delete(deleted.id)

        assertEquals(0, session(backgroundScope).repairStoredCfis(SOURCE_ID, ITEM_ID, spineMap) { chapter2 })
        assertEquals(legacy, db.annotationDao().getById(deleted.id)?.cfi)
        assertEquals(AnnotationEntity.TYPE_HIGHLIGHT, db.annotationDao().getById(deleted.id)?.type)
    }

    private companion object {
        const val SOURCE_ID = "abs-1"
        const val ITEM_ID = "item-1"
        const val FONT = "serif"
    }
}
