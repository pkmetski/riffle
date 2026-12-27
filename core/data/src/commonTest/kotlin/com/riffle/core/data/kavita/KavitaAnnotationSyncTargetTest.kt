package com.riffle.core.data.kavita

import com.riffle.core.catalog.kavita.KavitaAnnotation
import com.riffle.core.catalog.kavita.KavitaAnnotationApi
import com.riffle.core.catalog.kavita.KavitaAnnotationWrite
import com.riffle.core.catalog.kavita.KavitaChapterContext
import com.riffle.core.data.AnnotationFileHeaderCodec
import com.riffle.core.data.AnnotationW3CCodec
import com.riffle.core.database.AnnotationEntity
import com.riffle.core.models.AnnotationFileHeader
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KavitaAnnotationSyncTargetTest {

    private val chapterId = 2833
    private val itemId = chapterId.toString()
    private val namespace = "kavita_2"
    private val ownerUserId = 2

    // A Kavita book-page fragment whose text the converter can locate.
    private val page0 =
        """
        <div class=" calibre">
            <style>@page{margin:0}</style>
            <p id="p1">Hello brave new world of reading on Kavita today.</p>
            <p>A second paragraph with distinct words like aardvark here.</p>
        </div>
        """.trimIndent()

    private fun api(initial: List<KavitaAnnotation> = emptyList()) = FakeKavitaAnnotationApi(
        pages = mapOf(0 to page0),
        context = KavitaChapterContext(chapterId, volumeId = 555, seriesId = 451, libraryId = 1, pages = 1),
        initial = initial,
    )

    private fun target(api: KavitaAnnotationApi) =
        KavitaAnnotationSyncTarget(api = api, ownerUserId = ownerUserId, accountNamespace = namespace, clock = { 1_000L })

    private fun w3cFile(vararg entities: AnnotationEntity): String =
        AnnotationFileHeaderCodec.buildFileBody(
            AnnotationFileHeader(deviceId = "device-A", bookTitle = null),
            entities.map { AnnotationW3CCodec.annotationEntityToW3C(it) },
        )

    private fun highlight(
        id: String,
        snippet: String,
        before: String = "",
        after: String = "",
        color: String = "yellow",
        note: String? = null,
        deleted: Boolean = false,
        progression: Double = 0.0,
    ) = AnnotationEntity(
        id = id,
        sourceId = "src",
        itemId = itemId,
        type = AnnotationEntity.TYPE_HIGHLIGHT,
        cfi = "epubcfi(/6/2!/4/2/1:0)",
        color = color,
        note = note,
        textSnippet = snippet,
        textBefore = before,
        textAfter = after,
        chapterHref = "OEBPS/ch1.xhtml",
        spineIndex = 1,
        progression = progression,
        createdAt = 100L,
        updatedAt = 200L,
        originDeviceId = "device-A",
        lastModifiedByDeviceId = "device-A",
        deleted = deleted,
    )

    @Test
    fun writeCreatesNativeAnnotationWithLocatedXPathAndEmbeddedIdentity() = runTest {
        val fake = api()
        val file = w3cFile(highlight("riffle-1", "brave new world", before = "Hello ", after = " of"))
        target(fake).write(namespace, itemId, "annotations-device-A.jsonld", file)

        assertEquals(1, fake.store.size)
        val created = fake.store.values.first()
        assertEquals("id(\"p1\")", created.startXPath)
        assertEquals("brave new world", created.selectedText)
        assertEquals(0, created.slotIndex)
        assertTrue(created.context!!.startsWith("riffle-anchor:"), "context=${created.context}")
    }

    @Test
    fun readMapsNativeAnnotationBackToW3CHighlight() = runTest {
        val native = KavitaAnnotation(
            id = 7,
            startXPath = "id(\"p1\")",
            endXPath = "id(\"p1\")",
            selectedText = "brave new world",
            comment = "a note",
            context = null,
            highlightCount = 15,
            pageNumber = 0,
            slotIndex = 2,
            createdUtc = "2026-12-27T10:00:00",
            lastModifiedUtc = "2026-12-27T11:00:00",
        )
        val file = target(api(listOf(native))).read(namespace, itemId, "annotations-kavita.jsonld")
        assertTrue(file != null)
        val parsed = AnnotationW3CCodec.w3cFileToAnnotations(file)
        assertEquals(1, parsed.size)
        assertEquals("kavita-7", parsed.first().id)
        assertEquals("brave new world", parsed.first().textSnippet)
        assertEquals("blue", parsed.first().color) // slot 2 → blue
        assertEquals("a note", parsed.first().note)
    }

    @Test
    fun riffleOriginRoundTripIsLossless() = runTest {
        val fake = api()
        val tgt = target(fake)
        val original = highlight("riffle-42", "brave new world", before = "Hello ", after = " of", color = "green", note = "keep")
        tgt.write(namespace, itemId, "annotations-device-A.jsonld", w3cFile(original))

        val file = tgt.read(namespace, itemId, "annotations-kavita.jsonld")
        val recovered = AnnotationW3CCodec.w3cFileToAnnotations(file!!).first()
        assertEquals("riffle-42", recovered.id) // identity restored from embedded context
        assertEquals("brave new world", recovered.textSnippet)
        assertEquals("green", recovered.color)
        assertEquals("keep", recovered.note)
        assertEquals("OEBPS/ch1.xhtml", recovered.chapterHref) // anchor restored verbatim
        assertEquals(1, recovered.spineIndex)
    }

    @Test
    fun writeDeletesNativeForTombstone() = runTest {
        val native = KavitaAnnotation(
            id = 9, startXPath = "id(\"p1\")", endXPath = "id(\"p1\")", selectedText = "brave new world",
            comment = null, context = "riffle-anchor:{\"rid\":\"riffle-9\",\"cfi\":\"\",\"href\":\"\",\"si\":0,\"pr\":0.0}",
            highlightCount = 15, pageNumber = 0, slotIndex = 0, createdUtc = null, lastModifiedUtc = null,
        )
        val fake = api(listOf(native))
        target(fake).write(namespace, itemId, "annotations-device-A.jsonld", w3cFile(highlight("riffle-9", "brave new world", deleted = true)))
        assertTrue(fake.store.isEmpty(), "tombstone should delete the native annotation")
    }

    @Test
    fun writeLeavesUnknownNativesUntouched() = runTest {
        val peer = KavitaAnnotation(
            id = 5, startXPath = "id(\"p1\")", endXPath = "id(\"p1\")", selectedText = "aardvark",
            comment = null, context = null, highlightCount = 8, pageNumber = 0, slotIndex = 0,
            createdUtc = null, lastModifiedUtc = null,
        )
        val fake = api(listOf(peer))
        target(fake).write(namespace, itemId, "annotations-device-A.jsonld", w3cFile(highlight("riffle-new", "brave new world", before = "Hello ")))
        // The peer annotation (not in the pushed snapshot) survives; the new one is added.
        assertTrue(fake.store.containsKey(5))
        assertEquals(2, fake.store.size)
    }

    @Test
    fun listReturnsSyntheticFilenameOnlyWhenAnnotationsExist() = runTest {
        assertEquals(emptyList(), target(api()).list(namespace, itemId))
        val native = KavitaAnnotation(1, "id(\"p1\")", "id(\"p1\")", "x", null, null, 1, 0, 0, null, null)
        assertEquals(listOf("annotations-kavita.jsonld"), target(api(listOf(native))).list(namespace, itemId))
    }

    @Test
    fun foreignNamespaceThrows() = runTest {
        assertFailsWith<IllegalArgumentException> {
            target(api()).list("kavita_999", itemId)
        }
    }

    @Test
    fun readReturnsNullWhenNoNativeAnnotations() = runTest {
        assertNull(target(api()).read(namespace, itemId, "annotations-kavita.jsonld"))
    }
}

private class FakeKavitaAnnotationApi(
    private val pages: Map<Int, String>,
    private val context: KavitaChapterContext,
    initial: List<KavitaAnnotation>,
) : KavitaAnnotationApi {
    val store: MutableMap<Int, KavitaAnnotation> = initial.associateBy { it.id }.toMutableMap()
    private var nextId = (store.keys.maxOrNull() ?: 0) + 1

    override suspend fun listForChapter(chapterId: Int): List<KavitaAnnotation> = store.values.toList()

    override suspend fun create(request: KavitaAnnotationWrite): KavitaAnnotation {
        val created = KavitaAnnotation(
            id = nextId++,
            startXPath = request.startXPath,
            endXPath = request.endXPath,
            selectedText = request.selectedText,
            comment = request.comment,
            context = request.context,
            highlightCount = request.highlightCount,
            pageNumber = request.pageNumber,
            slotIndex = request.slotIndex,
            createdUtc = null,
            lastModifiedUtc = null,
        )
        store[created.id] = created
        return created
    }

    override suspend fun update(request: KavitaAnnotationWrite) {
        val existing = store[request.id] ?: return
        store[request.id] = existing.copy(
            slotIndex = request.slotIndex,
            comment = request.comment,
            context = request.context,
        )
    }

    override suspend fun delete(annotationId: Int) {
        store.remove(annotationId)
    }

    override suspend fun chapterContext(chapterId: Int): KavitaChapterContext = context

    override suspend fun bookPageHtml(chapterId: Int, page: Int): String =
        pages[page] ?: error("no page $page")
}
