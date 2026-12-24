package com.riffle.feature.reader

import com.riffle.core.database.AnnotationEntity
import com.riffle.core.domain.AnnotationStore
import com.riffle.core.domain.ReaderOrientation
import com.riffle.core.models.Annotation
import com.riffle.core.models.EmbeddedFigure
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class BookmarksControllerTest {

    private class FakeAnnotationStore : AnnotationStore {
        val bookmarks = MutableStateFlow<List<Annotation>>(emptyList())
        val deleted = mutableListOf<String>()
        val created = mutableListOf<Annotation>()
        val renamed = mutableMapOf<String, String>()

        override fun observeBookmarks(sourceId: String, itemId: String): Flow<List<Annotation>> = bookmarks
        override fun observeHighlights(sourceId: String, itemId: String): Flow<List<Annotation>> =
            MutableStateFlow(emptyList())
        override fun observeAnnotations(sourceId: String, itemId: String): Flow<List<Annotation>> =
            MutableStateFlow(emptyList())
        override fun observeAnnotationsForSource(sourceId: String): Flow<List<Annotation>> =
            MutableStateFlow(emptyList())

        override suspend fun createHighlight(
            sourceId: String, itemId: String, cfi: String, textSnippet: String,
            chapterHref: String, textBefore: String, textAfter: String, color: String,
            spineIndex: Int, progression: Double,
            embeddedFigures: List<EmbeddedFigure>?,
            originFontFamily: String,
            textSnippetHtml: String?,
        ): Annotation {
            val a = Annotation(
                id = "highlight-${created.size}",
                sourceId = sourceId, itemId = itemId,
                type = AnnotationEntity.TYPE_HIGHLIGHT,
                cfi = cfi, color = color, note = null,
                textSnippet = textSnippet, textBefore = textBefore, textAfter = textAfter,
                chapterHref = chapterHref, spineIndex = spineIndex, progression = progression,
                bookmarkTitle = "", createdAt = 0L, updatedAt = 0L,
                embeddedFigures = embeddedFigures,
            )
            created.add(a)
            return a
        }

        override suspend fun createBookmark(
            sourceId: String, itemId: String, cfi: String, textSnippet: String,
            chapterHref: String, spineIndex: Int, progression: Double, bookmarkTitle: String,
            originFontFamily: String, fragmentAnchor: String?,
        ): Annotation {
            val a = Annotation(
                id = "bm-${created.size}",
                sourceId = sourceId, itemId = itemId,
                type = AnnotationEntity.TYPE_BOOKMARK,
                cfi = cfi, color = "yellow", note = null,
                textSnippet = textSnippet, textBefore = "", textAfter = "",
                chapterHref = chapterHref, spineIndex = spineIndex, progression = progression,
                bookmarkTitle = bookmarkTitle, createdAt = 0L, updatedAt = 0L,
            )
            created.add(a)
            bookmarks.value = bookmarks.value + a
            return a
        }

        override suspend fun createImageAnnotation(
            sourceId: String, itemId: String, cfi: String, textSnippet: String,
            chapterHref: String, spineIndex: Int, progression: Double,
            imageHref: String?, imageSvg: String?, imageBytes: String?, color: String,
        ): Annotation {
            val a = Annotation(
                id = "img-${created.size}",
                sourceId = sourceId, itemId = itemId,
                type = AnnotationEntity.TYPE_IMAGE,
                cfi = cfi, color = color, note = null,
                textSnippet = textSnippet, textBefore = "", textAfter = "",
                chapterHref = chapterHref, spineIndex = spineIndex, progression = progression,
                bookmarkTitle = "", createdAt = 0L, updatedAt = 0L,
                imageHref = imageHref, imageSvg = imageSvg,
            )
            created.add(a)
            return a
        }

        override suspend fun upgradeImageToCaptionHighlight(
            id: String, cfi: String, textSnippet: String, textBefore: String, textAfter: String,
            figure: EmbeddedFigure,
        ): Annotation? = null

        override suspend fun mergeFiguresIntoHighlight(
            id: String, newFigures: List<EmbeddedFigure>,
        ): Annotation? = null

        override suspend fun delete(id: String) {
            deleted.add(id)
            bookmarks.value = bookmarks.value.filter { it.id != id }
        }

        override suspend fun recolor(id: String, color: String) = Unit
        override suspend fun updateNote(id: String, note: String?) = Unit
        override suspend fun renameBookmark(id: String, title: String) { renamed[id] = title }
        override suspend fun findByItemAndCfi(sourceId: String, itemId: String, cfi: String): Annotation? = null
        override suspend fun findImageAnnotationForFigure(
            sourceId: String, itemId: String, chapterHref: String, imageHref: String?, imageSvg: String?,
        ): Annotation? = null
        override suspend fun backfillNullOriginFontFamily(
            sourceId: String, itemId: String, fontFamily: String,
        ): Int = 0

        override suspend fun healSentinelOriginFontFamily(
            sourceId: String, itemId: String, sentinel: String, fontFamily: String,
        ): Int = 0
    }

    private fun makeAnnotation(
        id: String = "a1",
        type: String = AnnotationEntity.TYPE_BOOKMARK,
        sourceId: String = "srv",
        itemId: String = "item1",
        cfi: String = "epubcfi(/6/2)",
        chapterHref: String = "chapter1.xhtml",
        progression: Double = 0.0,
    ) = Annotation(
        id = id,
        sourceId = sourceId,
        itemId = itemId,
        type = type,
        cfi = cfi,
        color = "yellow",
        note = null,
        textSnippet = "",
        textBefore = "",
        textAfter = "",
        chapterHref = chapterHref,
        spineIndex = 0,
        progression = progression,
        bookmarkTitle = "Bookmark",
        createdAt = 0L,
        updatedAt = 0L,
    )

    private fun makeController(
        store: FakeAnnotationStore = FakeAnnotationStore(),
        onScheduleSync: () -> Unit = {},
    ): Pair<BookmarksController, FakeAnnotationStore> {
        val dispatcher = UnconfinedTestDispatcher()
        val scope = CoroutineScope(dispatcher)
        val controller = BookmarksController(
            scope = scope,
            annotationStore = store,
            onScheduleSync = onScheduleSync,
        )
        return controller to store
    }

    private fun buildLocatorJson(href: String, progression: Double): String =
        """{"href":"$href","type":"application/xhtml+xml","locations":{"progression":$progression}}"""

    @Test
    fun `bookmarkPositions reactively follows annotationStore observeBookmarks`() = runTest {
        val (controller, store) = makeController()
        val bm = makeAnnotation(chapterHref = "ch1.xhtml", progression = 0.1)
        controller.bind("srv", "item1", MutableStateFlow(null), MutableStateFlow(emptyList<String>() to emptyList()), MutableStateFlow(emptyMap<String, Double>()))

        store.bookmarks.value = listOf(bm)

        val positions = controller.bookmarkPositions.first()
        assertEquals(1, positions.size)
        assertEquals("ch1.xhtml", positions[0].chapterHref)
        assertEquals(0.1, positions[0].progression, 0.001)
    }

    @Test
    fun `isCurrentPageBookmarked reflects bookmark presence at current href and progression`() = runTest {
        val (controller, store) = makeController()
        val currentLocator = MutableStateFlow<String?>(null)
        controller.bind("srv", "item1", currentLocator, MutableStateFlow(emptyList<String>() to emptyList()), MutableStateFlow(emptyMap()))

        assertFalse(controller.isCurrentPageBookmarked.value)

        store.bookmarks.value = listOf(makeAnnotation(chapterHref = "chapter1.xhtml", progression = 0.1))

        currentLocator.value = buildLocatorJson("chapter1.xhtml", 0.1)
        assertTrue(controller.isCurrentPageBookmarked.value)

        currentLocator.value = buildLocatorJson("chapter2.xhtml", 0.0)
        assertFalse(controller.isCurrentPageBookmarked.value)
    }

    @Test
    fun `isCurrentPageBookmarked uses progression window tolerance`() = runTest {
        val (controller, store) = makeController()
        val currentLocator = MutableStateFlow<String?>(null)
        controller.bind("srv", "item1", currentLocator, MutableStateFlow(emptyList<String>() to emptyList()), MutableStateFlow(emptyMap()))

        store.bookmarks.value = listOf(makeAnnotation(chapterHref = "ch1.xhtml", progression = 0.5))
        currentLocator.value = buildLocatorJson("ch1.xhtml", 0.52)
        assertTrue(controller.isCurrentPageBookmarked.value)

        currentLocator.value = buildLocatorJson("ch1.xhtml", 0.6)
        assertFalse(controller.isCurrentPageBookmarked.value)
    }

    @Test
    fun `continuous indicator uses the widened 33 percent window after onOrientationChanged`() = runTest {
        val (controller, store) = makeController()
        val currentLocator = MutableStateFlow<String?>(null)
        controller.bind("srv", "item1", currentLocator, MutableStateFlow(emptyList<String>() to emptyList()), MutableStateFlow(emptyMap()))
        controller.onOrientationChanged(ReaderOrientation.Continuous)

        store.bookmarks.value = listOf(makeAnnotation(chapterHref = "ch1.xhtml", progression = 0.0))
        currentLocator.value = buildLocatorJson("ch1.xhtml", 0.2585)
        assertTrue(
            controller.isCurrentPageBookmarked.value,
            "indicator must be ON when the bookmark anchor is at the viewport top edge",
        )

        currentLocator.value = buildLocatorJson("ch1.xhtml", 0.60)
        assertFalse(controller.isCurrentPageBookmarked.value)
    }

    @Test
    fun `onOrientationChanged toggles eps without rebinding`() = runTest {
        val (controller, store) = makeController()
        val currentLocator = MutableStateFlow<String?>(null)
        controller.bind("srv", "item1", currentLocator, MutableStateFlow(emptyList<String>() to emptyList()), MutableStateFlow(emptyMap()))
        controller.onOrientationChanged(ReaderOrientation.Horizontal)

        store.bookmarks.value = listOf(makeAnnotation(chapterHref = "ch1.xhtml", progression = 0.5))
        currentLocator.value = buildLocatorJson("ch1.xhtml", 0.70)
        assertFalse(controller.isCurrentPageBookmarked.value)

        controller.onOrientationChanged(ReaderOrientation.Continuous)
        assertTrue(controller.isCurrentPageBookmarked.value)
    }

    @Test
    fun `renameBookmark updates store and calls sync`() = runTest {
        var syncCalled = false
        val (controller, store) = makeController(onScheduleSync = { syncCalled = true })
        controller.bind("srv", "item1", MutableStateFlow(null), MutableStateFlow(emptyList<String>() to emptyList()), MutableStateFlow(emptyMap<String, Double>()))

        controller.renameBookmark("bm-1", "New Title")

        assertEquals("New Title", store.renamed["bm-1"])
        assertTrue(syncCalled)
    }

    @Test
    fun `bind clears state from previous book`() = runTest {
        val (controller, store) = makeController()
        store.bookmarks.value = listOf(makeAnnotation())
        controller.bind("srv", "item1", MutableStateFlow(null), MutableStateFlow(emptyList<String>() to emptyList()), MutableStateFlow(emptyMap<String, Double>()))

        assertEquals(1, controller.bookmarkPositions.value.size)

        store.bookmarks.value = emptyList()
        controller.bind("srv", "item2", MutableStateFlow(null), MutableStateFlow(emptyList<String>() to emptyList()), MutableStateFlow(emptyMap()))

        assertEquals(0, controller.bookmarkPositions.value.size)
    }

    @Test
    fun `paginated eps narrows to half-a-page when spine position counts are known`() = runTest {
        val (controller, store) = makeController()
        val currentLocator = MutableStateFlow<String?>(null)
        val positions = MutableStateFlow(
            listOf("ch1.xhtml") to listOf(60),
        )
        controller.bind("srv", "item1", currentLocator, positions, MutableStateFlow(emptyMap()))
        controller.onOrientationChanged(ReaderOrientation.Horizontal)

        store.bookmarks.value = listOf(makeAnnotation(chapterHref = "ch1.xhtml", progression = 0.5))

        currentLocator.value = buildLocatorJson("ch1.xhtml", 0.503)
        assertTrue(controller.isCurrentPageBookmarked.value, "indicator ON for the same page (0.003 delta, half-page = 0.0083)")

        currentLocator.value = buildLocatorJson("ch1.xhtml", 0.55)
        assertFalse(controller.isCurrentPageBookmarked.value, "indicator OFF for 3 pages away (0.05 delta on a 60-page chapter)")
    }

    @Test
    fun `paginated eps falls back to 5 percent when spine position counts are not yet available`() = runTest {
        val (controller, store) = makeController()
        val currentLocator = MutableStateFlow<String?>(null)
        controller.bind(
            "srv", "item1", currentLocator,
            MutableStateFlow(emptyList<String>() to emptyList()),
            MutableStateFlow(emptyMap()),
        )
        controller.onOrientationChanged(ReaderOrientation.Horizontal)

        store.bookmarks.value = listOf(makeAnnotation(chapterHref = "ch1.xhtml", progression = 0.5))
        currentLocator.value = buildLocatorJson("ch1.xhtml", 0.52)
        assertTrue(controller.isCurrentPageBookmarked.value, "indicator ON within the 5% fallback (0.02 delta)")
    }

    @Test
    fun `continuous eps is one-viewport wide when spine position counts are known`() = runTest {
        val (controller, store) = makeController()
        val currentLocator = MutableStateFlow<String?>(null)
        val positions = MutableStateFlow(listOf("ch1.xhtml") to listOf(40))
        controller.bind("srv", "item1", currentLocator, positions, MutableStateFlow(emptyMap()))
        controller.onOrientationChanged(ReaderOrientation.Continuous)

        store.bookmarks.value = listOf(makeAnnotation(chapterHref = "ch1.xhtml", progression = 0.5))

        currentLocator.value = buildLocatorJson("ch1.xhtml", 0.520)
        assertTrue(controller.isCurrentPageBookmarked.value, "indicator ON at 0.020 midpoint delta on a 40-position chapter")

        currentLocator.value = buildLocatorJson("ch1.xhtml", 0.60)
        assertFalse(controller.isCurrentPageBookmarked.value, "indicator OFF at 0.10 midpoint delta on a 40-position chapter")
    }

    @Test
    fun `bookmarkEpsFor returns half-a-page for paginated chapters with known position counts`() = runTest {
        val (controller, _) = makeController()
        val positions = MutableStateFlow(
            listOf("ch1.xhtml", "ch2.xhtml") to listOf(60, 20),
        )
        controller.bind("srv", "item1", MutableStateFlow(null), positions, MutableStateFlow(emptyMap()))
        controller.onOrientationChanged(ReaderOrientation.Horizontal)

        assertEquals(1.0 / 120.0, controller.bookmarkEpsFor("ch1.xhtml"), 1e-9, "60-page chapter: half-a-page = 1/120")
        assertEquals(1.0 / 40.0, controller.bookmarkEpsFor("ch2.xhtml"), 1e-9, "20-page chapter: half-a-page = 1/40")
        assertEquals(0.05, controller.bookmarkEpsFor("ch99.xhtml"), 1e-9, "unknown chapter falls back to 5%")
    }

    @Test
    fun `live viewport fraction takes precedence over spine position counts`() = runTest {
        val (controller, store) = makeController()
        val currentLocator = MutableStateFlow<String?>(null)
        val positions = MutableStateFlow(listOf("ch1.xhtml") to listOf(30))
        val fractions = MutableStateFlow(mapOf("ch1.xhtml" to 0.20))
        controller.bind("srv", "item1", currentLocator, positions, fractions)
        controller.onOrientationChanged(ReaderOrientation.Continuous)

        store.bookmarks.value = listOf(makeAnnotation(chapterHref = "ch1.xhtml", progression = 0.5))

        currentLocator.value = buildLocatorJson("ch1.xhtml", 0.69)
        assertTrue(
            controller.isCurrentPageBookmarked.value,
            "indicator ON at 0.19 delta when fraction=0.20 (continuous eps=0.20)",
        )

        currentLocator.value = buildLocatorJson("ch1.xhtml", 0.71)
        assertFalse(
            controller.isCurrentPageBookmarked.value,
            "indicator OFF at 0.21 delta when fraction=0.20 (continuous eps=0.20)",
        )
    }

    @Test
    fun `continuous indicator lights at the alignToTop bookmark-nav arrival boundary`() = runTest {
        val (controller, store) = makeController()
        val currentLocator = MutableStateFlow<String?>(null)
        val fractions = MutableStateFlow(mapOf("ch1.xhtml" to 0.10))
        controller.bind(
            "srv", "item1", currentLocator,
            MutableStateFlow(emptyList<String>() to emptyList()),
            fractions,
        )
        controller.onOrientationChanged(ReaderOrientation.Continuous)

        store.bookmarks.value = listOf(makeAnnotation(chapterHref = "ch1.xhtml", progression = 0.50))
        currentLocator.value = buildLocatorJson("ch1.xhtml", 0.60)
        assertTrue(
            controller.isCurrentPageBookmarked.value,
            "indicator MUST be ON at the alignToTop arrival boundary (delta == fraction)",
        )
    }

    @Test
    fun `bookmarkEpsFor falls back to positions when fraction is not yet measured`() = runTest {
        val (controller, _) = makeController()
        val positions = MutableStateFlow(listOf("ch1.xhtml") to listOf(60))
        controller.bind(
            "srv", "item1", MutableStateFlow(null), positions,
            MutableStateFlow(emptyMap()),
        )
        controller.onOrientationChanged(ReaderOrientation.Horizontal)

        assertEquals(
            1.0 / 120.0,
            controller.bookmarkEpsFor("ch1.xhtml"),
            1e-9,
            "empty fraction map → 0.5/positions still applies",
        )
    }

    @Test
    fun `live viewport fraction is chapter-scoped`() = runTest {
        val (controller, _) = makeController()
        val positions = MutableStateFlow(
            listOf("ch1.xhtml", "ch2.xhtml") to listOf(50, 50),
        )
        val fractions = MutableStateFlow(mapOf("ch1.xhtml" to 0.10))
        controller.bind("srv", "item1", MutableStateFlow(null), positions, fractions)
        controller.onOrientationChanged(ReaderOrientation.Continuous)

        assertEquals(0.10, controller.bookmarkEpsFor("ch1.xhtml"), 1e-9, "ch1 uses fraction (continuous eps = fraction)")
        assertEquals(0.02, controller.bookmarkEpsFor("ch2.xhtml"), 1e-9, "ch2 falls back to positions (continuous 1/50)")
    }

    @Test
    fun `zero or negative fraction is ignored`() = runTest {
        val (controller, _) = makeController()
        val positions = MutableStateFlow(listOf("ch1.xhtml") to listOf(40))
        val fractions = MutableStateFlow(mapOf("ch1.xhtml" to 0.0))
        controller.bind("srv", "item1", MutableStateFlow(null), positions, fractions)
        controller.onOrientationChanged(ReaderOrientation.Continuous)

        assertEquals(
            1.0 / 40.0,
            controller.bookmarkEpsFor("ch1.xhtml"),
            1e-9,
            "zero fraction is dropped, positions used instead (continuous eps = 1/positions)",
        )
    }

    @Test
    fun `bookmarkPositions are empty before bind is called`() = runTest {
        val dispatcher = UnconfinedTestDispatcher()
        val scope = CoroutineScope(dispatcher)
        val controller = BookmarksController(
            scope = scope,
            annotationStore = FakeAnnotationStore(),
            onScheduleSync = {},
        )
        assertEquals(emptyList<BookmarksController.BookmarkPosition>(), controller.bookmarkPositions.value)
    }

    @Test
    fun `existingBookmarkOnPage returns the bookmark whose progression is within eps`() = runTest {
        val (controller, store) = makeController()
        val positions = MutableStateFlow(listOf("ch1.xhtml") to listOf(60))
        controller.bind("srv", "item1", MutableStateFlow(null), positions, MutableStateFlow(emptyMap()))
        controller.onOrientationChanged(ReaderOrientation.Horizontal)

        store.bookmarks.value = listOf(makeAnnotation(id = "bm-x", chapterHref = "ch1.xhtml", progression = 0.5))

        // Within the half-page eps (1/120) → found.
        assertEquals("bm-x", controller.existingBookmarkOnPage("ch1.xhtml", 0.503)?.id)
        // Three pages away (0.05 delta) → not found, so the toggle creates a new bookmark.
        assertNull(controller.existingBookmarkOnPage("ch1.xhtml", 0.55))
        // Different chapter → not found.
        assertNull(controller.existingBookmarkOnPage("ch2.xhtml", 0.5))
    }

    @Test
    fun `existingBookmarkOnPage normalizes href before matching`() = runTest {
        val (controller, store) = makeController()
        controller.bind("srv", "item1", MutableStateFlow(null), MutableStateFlow(emptyList<String>() to emptyList()), MutableStateFlow(emptyMap()))

        store.bookmarks.value = listOf(makeAnnotation(id = "bm-y", chapterHref = "/OEBPS/ch1.xhtml", progression = 0.1))

        assertEquals("bm-y", controller.existingBookmarkOnPage("OEBPS/ch1.xhtml", 0.1)?.id)
    }
}
