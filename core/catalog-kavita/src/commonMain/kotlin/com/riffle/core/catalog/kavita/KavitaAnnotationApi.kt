package com.riffle.core.catalog.kavita

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.encodeToString

/**
 * Narrow, Riffle-neutral view of Kavita's native annotation + book-reader endpoints that the
 * annotation sync target needs. Wire DTOs stay internal to this module; this interface exposes only
 * the shapes the target reconciles against, which keeps it trivially fakeable in `commonTest`.
 */
interface KavitaAnnotationApi {

    /** `GET /api/Annotation/all?chapterId=N` — every annotation the caller owns on this chapter. */
    suspend fun listForChapter(chapterId: Int): List<KavitaAnnotation>

    /** `POST /api/Annotation/create` — returns the created annotation (with its server id). */
    suspend fun create(request: KavitaAnnotationWrite): KavitaAnnotation

    /** `POST /api/Annotation/update` — updates slot/comment/spoiler on an existing annotation. */
    suspend fun update(request: KavitaAnnotationWrite)

    /** `DELETE /api/Annotation?annotationId=N`. MUST NOT throw on a 404-equivalent. */
    suspend fun delete(annotationId: Int)

    /** `GET /api/Reader/chapter-info?chapterId=N` — the ids Kavita requires on every create. */
    suspend fun chapterContext(chapterId: Int): KavitaChapterContext

    /** `GET /api/Book/{chapterId}/book-page?page=N` — the server-transformed HTML for one page. */
    suspend fun bookPageHtml(chapterId: Int, page: Int): String
}

/** A native Kavita annotation as read back from the server. */
data class KavitaAnnotation(
    val id: Int,
    val startXPath: String,
    val endXPath: String,
    val selectedText: String,
    val comment: String?,
    val context: String?,
    val highlightCount: Int,
    val pageNumber: Int,
    val slotIndex: Int,
    val createdUtc: String?,
    val lastModifiedUtc: String?,
)

/** The parent ids + page count Kavita requires to create/update an annotation on a chapter. */
data class KavitaChapterContext(
    val chapterId: Int,
    val volumeId: Int,
    val seriesId: Int,
    val libraryId: Int,
    val pages: Int,
)

/** A create-or-update request. [id] is 0 for a create, the server id for an update. */
data class KavitaAnnotationWrite(
    val id: Int,
    val chapter: KavitaChapterContext,
    val ownerUserId: Int,
    val startXPath: String,
    val endXPath: String,
    val selectedText: String,
    val highlightCount: Int,
    val pageNumber: Int,
    val slotIndex: Int,
    val comment: String?,
    val context: String?,
)

/** Ktor-backed [KavitaAnnotationApi]. Idempotent delete (404 swallowed) per the port contract. */
class KavitaHttpAnnotationApi(
    private val http: KavitaHttpClient,
    private val baseUrl: String,
) : KavitaAnnotationApi {

    private fun base() = baseUrl.trimEnd('/')

    override suspend fun listForChapter(chapterId: Int): List<KavitaAnnotation> {
        val body = http.getString("${base()}/api/Annotation/all?chapterId=$chapterId")
        val dtos = KavitaJson.decodeFromString(ListSerializer(KavitaAnnotationDto.serializer()), body)
        return dtos.map { it.toModel() }
    }

    override suspend fun create(request: KavitaAnnotationWrite): KavitaAnnotation {
        val body = http.postJson("${base()}/api/Annotation/create", KavitaJson.encodeToString(request.toDto()))
        return KavitaJson.decodeFromString(KavitaAnnotationDto.serializer(), body).toModel()
    }

    override suspend fun update(request: KavitaAnnotationWrite) {
        http.postJsonDiscard("${base()}/api/Annotation/update", KavitaJson.encodeToString(request.toDto()))
    }

    override suspend fun delete(annotationId: Int) {
        try {
            http.delete("${base()}/api/Annotation?annotationId=$annotationId")
        } catch (e: KavitaHttpException) {
            if (e.code != 404) throw e
        }
    }

    override suspend fun chapterContext(chapterId: Int): KavitaChapterContext {
        val body = http.getString("${base()}/api/Reader/chapter-info?chapterId=$chapterId")
        val dto = KavitaJson.decodeFromString(KavitaChapterInfoDto.serializer(), body)
        return KavitaChapterContext(
            chapterId = chapterId,
            volumeId = dto.volumeId,
            seriesId = dto.seriesId,
            libraryId = dto.libraryId,
            pages = dto.pages,
        )
    }

    override suspend fun bookPageHtml(chapterId: Int, page: Int): String =
        http.getString("${base()}/api/Book/$chapterId/book-page?page=$page")
}

private fun KavitaAnnotationDto.toModel() = KavitaAnnotation(
    id = id,
    startXPath = xPath,
    endXPath = endingXPath.ifEmpty { xPath },
    selectedText = selectedText,
    comment = comment,
    context = context,
    highlightCount = highlightCount,
    pageNumber = pageNumber,
    slotIndex = selectedSlotIndex,
    createdUtc = createdUtc,
    lastModifiedUtc = lastModifiedUtc,
)

private fun KavitaAnnotationWrite.toDto() = KavitaAnnotationDto(
    id = id,
    xPath = startXPath,
    endingXPath = endXPath,
    selectedText = selectedText,
    comment = comment,
    context = context,
    highlightCount = highlightCount,
    pageNumber = pageNumber,
    selectedSlotIndex = slotIndex,
    chapterId = chapter.chapterId,
    volumeId = chapter.volumeId,
    seriesId = chapter.seriesId,
    libraryId = chapter.libraryId,
    ownerUserId = ownerUserId,
)
