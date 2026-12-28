package com.riffle.core.catalog.kavita

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.Serializable

/**
 * Subset of Kavita's REST DTOs — only the fields Riffle reads. `ignoreUnknownKeys` in [KavitaJson]
 * lets the server evolve without breaking parse. Kavita identifiers are integers server-side;
 * Riffle's catalog model uses String ids, so the catalog stringifies them at the boundary.
 */
@Serializable
internal data class KavitaLibraryDto(
    val id: Int,
    val name: String = "",
    val type: Int = 0,
)

@Serializable
internal data class KavitaSeriesDto(
    val id: Int,
    val name: String = "",
    val originalName: String = "",
    val sortName: String = "",
    val localizedName: String = "",
    val libraryId: Int = 0,
    /** Kavita MangaFormat: 0=Image, 1=Archive, 2=Unknown, 3=Epub, 4=Pdf. */
    val format: Int = 2,
    val pages: Int = 0,
    val pagesRead: Int = 0,
    val created: String? = null,
    val lastChapterAddedUtc: String? = null,
)

@Serializable
internal data class KavitaVolumeDto(
    val id: Int,
    val minNumber: Float = 0f,
    val name: String = "",
    val chapters: List<KavitaChapterDto> = emptyList(),
)

@Serializable
internal data class KavitaChapterDto(
    val id: Int,
    val title: String = "",
    val range: String = "",
    val number: String = "",
    val minNumber: Float = 0f,
    val pages: Int = 0,
    val isSpecial: Boolean = false,
    val createdUtc: String? = null,
    val lastModifiedUtc: String? = null,
    val files: List<KavitaFileDto> = emptyList(),
    val summary: String? = null,
)

@Serializable
internal data class KavitaFileDto(
    val id: Int = 0,
    val filePath: String = "",
    val pages: Int = 0,
    val bytes: Long = 0,
    /** Kavita MangaFormat of the backing file. */
    val format: Int = 2,
)

/** `GET /api/Reader/chapter-info` — resolves a chapter's parent ids and format in one call. */
@Serializable
internal data class KavitaChapterInfoDto(
    val volumeId: Int = 0,
    val seriesId: Int = 0,
    val libraryId: Int = 0,
    val pages: Int = 0,
    val seriesFormat: Int = 2,
    val seriesName: String = "",
    val chapterTitle: String = "",
    val fileName: String = "",
)

/** `GET /api/Reader/get-progress` / body for `POST /api/Reader/progress`. [pageNum] is 0-indexed. */
@Serializable
internal data class KavitaProgressDto(
    val volumeId: Int = 0,
    val chapterId: Int = 0,
    val pageNum: Int = 0,
    val seriesId: Int = 0,
    val libraryId: Int = 0,
    val bookScrollId: String? = null,
    val lastModifiedUtc: String? = null,
)

/** `GET /api/Account` subset — Kavita user id, used to detect reading-list ownership + sync namespace. */
@Serializable
internal data class KavitaAccountDto(
    val id: Int = 0,
    val username: String = "",
)

// region FilterV2 (browse)

/**
 * Minimal Kavita FilterV2 request for `POST /api/Series/v2`. Only the library-equality statement is
 * used by Riffle's library browse. Field 19 = Libraries; comparison 0 = Equal; combination 1 = And.
 */
@Serializable
internal data class KavitaFilterV2Dto(
    val statements: List<KavitaFilterStatementDto> = emptyList(),
    val combination: Int = 1,
    val limitTo: Int = 0,
    val sortOptions: KavitaSortOptionsDto? = null,
)

@Serializable
internal data class KavitaFilterStatementDto(
    val comparison: Int,
    val field: Int,
    val value: String,
)

@Serializable
internal data class KavitaSortOptionsDto(
    val sortField: Int,
    val isAscending: Boolean = true,
)

internal object KavitaFilterFields {
    const val LIBRARIES = 19
    const val SEARCH = 25
}

internal object KavitaFilterComparison {
    const val EQUAL = 0
    const val CONTAINS = 4
}

// Mirrors Kavita's API `SortField` enum (API/DTOs/Filtering/v2/SortField.cs). Verified against a
// live v0.9.x server: field 3 is LastModifiedDate (series record touched), field 4 is
// LastChapterAdded (newest volume/chapter added to the series) — the value Kavita's own
// "Recently Added" uses. An earlier revision mislabeled 3 as "last chapter added".
internal object KavitaSortField {
    const val SORT_NAME = 1
    const val CREATED = 2
    const val LAST_MODIFIED = 3
    const val LAST_CHAPTER_ADDED = 4
    const val RELEASE_YEAR = 6
}

// endregion

// region Reading lists (back the shared "To Read")

@Serializable
internal data class KavitaReadingListDto(
    val id: Int,
    val title: String = "",
    val summary: String = "",
    val promoted: Boolean = false,
    val itemCount: Int = 0,
    val ownerUserName: String = "",
)

@Serializable
internal data class KavitaReadingListItemDto(
    val id: Int,
    val order: Int = 0,
    val chapterId: Int = 0,
    val seriesId: Int = 0,
    val volumeId: Int = 0,
    val readingListId: Int = 0,
)

@Serializable
internal data class KavitaCreateReadingListDto(
    val title: String,
)

/**
 * Kavita's `HasAccessToAllVolumes` dereferences `volumeIds` and `chapterIds` server-side and 500s
 * on a missing array ("Value cannot be null (Parameter 'source')"). [KavitaJson] does not encode
 * defaults, so the empty lists must be forced onto the wire or the add silently fails.
 */
@Serializable
internal data class KavitaUpdateReadingListByMultipleDto(
    val readingListId: Int,
    val seriesId: Int,
    @EncodeDefault(EncodeDefault.Mode.ALWAYS)
    val volumeIds: List<Int> = emptyList(),
    @EncodeDefault(EncodeDefault.Mode.ALWAYS)
    val chapterIds: List<Int> = emptyList(),
)

/** `POST /api/ReadingList/delete-item` — only [readingListId] + [readingListItemId] matter for delete. */
@Serializable
internal data class KavitaUpdateReadingListItemRemoveDto(
    val readingListId: Int,
    val readingListItemId: Int,
    val fromPosition: Int = 0,
    val toPosition: Int = 0,
)

// endregion

// region Annotations (native)

/**
 * Kavita native annotation. Kavita is XPath-native (no CFI): a highlight is a text range anchored by
 * [xPath]..[endingXPath] with the literal [selectedText], a color [selectedSlotIndex] (0-4), and an
 * optional note in [comment]/[commentHtml]. [pageNumber] is the 0-indexed page within the chapter.
 * Create requires [selectedText] non-blank and [highlightCount] >= 1; the server derives
 * series/volume/library from [chapterId] but still requires them present on the wire.
 */
@Serializable
internal data class KavitaAnnotationDto(
    val id: Int = 0,
    val xPath: String,
    val endingXPath: String = "",
    val selectedText: String = "",
    val comment: String? = null,
    val commentHtml: String? = null,
    val commentPlainText: String? = null,
    val chapterTitle: String? = null,
    val context: String? = null,
    val highlightCount: Int = 0,
    val containsSpoiler: Boolean = false,
    val pageNumber: Int = 0,
    val selectedSlotIndex: Int = 0,
    val seriesName: String = "",
    val libraryName: String = "",
    val chapterId: Int,
    val volumeId: Int,
    val seriesId: Int,
    val libraryId: Int,
    val ownerUserId: Int,
    val ownerUsername: String = "",
    val createdUtc: String? = null,
    val lastModifiedUtc: String? = null,
)

/** Request body for `POST /api/Annotation/all-filtered`. An empty filter returns the caller's set. */
@Serializable
internal data class KavitaAnnotationFilterDto(
    val statements: List<KavitaFilterStatementDto> = emptyList(),
    val combination: Int = 1,
    val limitTo: Int = 0,
)

// endregion
