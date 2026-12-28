package com.riffle.core.catalog.kavita

import com.riffle.core.catalog.BookFormat
import com.riffle.core.catalog.Catalog
import com.riffle.core.catalog.CatalogFileHandle
import com.riffle.core.catalog.CatalogFileStream
import com.riffle.core.catalog.CatalogHealth
import com.riffle.core.catalog.CatalogItem
import com.riffle.core.catalog.CatalogPlaylist
import com.riffle.core.catalog.CatalogProgress
import com.riffle.core.catalog.CatalogRoot
import com.riffle.core.catalog.CatalogSeries
import com.riffle.core.catalog.CatalogSeriesEntry
import com.riffle.core.catalog.CbzPageStreamCapability
import com.riffle.core.catalog.CfiDialect
import com.riffle.core.catalog.DownloadsCapability
import com.riffle.core.catalog.FacetSelection
import com.riffle.core.catalog.OfflineBrowseCapability
import com.riffle.core.catalog.PlaylistsCapability
import com.riffle.core.catalog.ProgressPeerCapability
import com.riffle.core.catalog.ReadCapability
import com.riffle.core.catalog.SeriesCapability
import com.riffle.core.catalog.SortKey
import com.riffle.core.catalog.ToReadListCapability
import com.riffle.core.common.parseIso8601ToEpochMillis
import com.riffle.core.models.SourceType
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.contentLength
import io.ktor.http.encodeURLParameter
import io.ktor.http.isSuccess
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.serializer
import kotlin.time.measureTimedValue

/**
 * Kavita-backed [Catalog]. One instance per configured Kavita Source row. Reads over Kavita's REST
 * surface using a bearer JWT (exchanged from the user's API key — see [KavitaHttpClient]).
 *
 * Hierarchy mapping: Kavita is Library → Series → Volume → Chapter. Chapters are the readable leaves,
 * so each [CatalogItem] is a Kavita chapter (id = chapterId). Series grouping is surfaced via
 * [SeriesCapability], mirroring how [com.riffle.core.catalog.komga.KomgaCatalog] maps Komga books.
 *
 * Capability shape mirrors Komga: [ReadCapability], [DownloadsCapability], [ToReadListCapability],
 * [OfflineBrowseCapability] (markers), [SeriesCapability], [PlaylistsCapability] (Kavita Reading
 * Lists back the shared "To Read" list), [ProgressPeerCapability] ([CfiDialect.PAGE_NUMBER]), and
 * [CbzPageStreamCapability]. Native annotation sync is handled separately by the annotation-sync
 * target, not through a Catalog capability.
 */
class KavitaCatalog(
    private val config: KavitaCatalogConfig,
    private val http: KavitaHttpClient,
    private val bytesClient: HttpClient,
) : Catalog,
    ReadCapability,
    DownloadsCapability,
    ToReadListCapability,
    OfflineBrowseCapability,
    SeriesCapability,
    PlaylistsCapability,
    ProgressPeerCapability,
    CbzPageStreamCapability {

    override val sourceType: SourceType = SourceType.KAVITA

    override suspend fun listRoots(): List<CatalogRoot> {
        val body = http.getString(apiUrl("Library/libraries"))
        val libs = KavitaJson.decodeFromString(ListSerializer(serializer<KavitaLibraryDto>()), body)
        return libs.map { CatalogRoot(id = it.id.toString(), name = it.name, mediaType = "book") }
    }

    override suspend fun browse(
        rootId: String,
        sort: SortKey,
        page: Int,
        pageSize: Int,
        facet: FacetSelection?,
    ): List<CatalogItem> {
        // Kavita is a bounded, Room-mirrored catalog: interactive paging reads from Room, and
        // `pageSize == Int.MAX_VALUE` is the full-library sweep used by the mirror refresh. Kavita
        // has no bulk "all chapters in a library" endpoint, so we list the library's series then
        // expand each into its chapters (one volumes call per series). For a paged UI call we expand
        // only the requested slice of series.
        val series = if (pageSize == Int.MAX_VALUE) {
            fetchAllSeriesInLibrary(rootId, sort)
        } else {
            fetchSeriesPage(rootId, sort, page, pageSize)
        }
        return series.expandToChapters(rootId)
    }

    override suspend fun search(
        rootId: String,
        query: String,
        page: Int,
        pageSize: Int,
    ): List<CatalogItem> {
        if (query.isBlank()) return emptyList()
        val filter = KavitaFilterV2Dto(
            statements = listOf(
                KavitaFilterStatementDto(KavitaFilterComparison.EQUAL, KavitaFilterFields.LIBRARIES, rootId),
                KavitaFilterStatementDto(KavitaFilterComparison.CONTAINS, KavitaFilterFields.SEARCH, query.trim()),
            ),
        )
        val series = postSeriesFilter(filter, page + 1, pageSize)
        return series.expandToChapters(rootId)
    }

    override suspend fun getItem(itemId: String): CatalogItem? {
        val info = fetchChapterInfo(itemId) ?: return null
        val chapter = fetchChapter(itemId) ?: return null
        return chapter.toCatalogItem(
            rootId = info.libraryId.toString(),
            seriesId = info.seriesId.toString(),
            seriesName = info.seriesName,
            format = bookFormatFor(info.seriesFormat).takeIf { it != BookFormat.Unsupported }
                ?: bookFormatFor(chapter.files.firstOrNull()?.format ?: 2),
        )
    }

    override suspend fun fetchFile(itemId: String, format: BookFormat): CatalogFileHandle {
        if (format == BookFormat.Audiobook || format == BookFormat.Unsupported) {
            throw KavitaHttpException(code = 415, url = itemId, message = "Unsupported format $format")
        }
        // The handle's bearer token is consumed later by an external downloader that cannot react to a
        // 401, so refresh a stale JWT up front rather than hand out one that is about to expire.
        http.ensureFreshToken()
        return CatalogFileHandle.Stream(
            url = apiUrl("Download/chapter?chapterId=${itemId.encodeURLParameter()}"),
            headers = mapOf(
                HttpHeaders.Authorization to "Bearer ${http.currentJwt()}",
                HttpHeaders.Accept to "application/octet-stream, application/epub+zip, application/pdf, application/x-cbz",
            ),
            format = format,
        )
    }

    override suspend fun <T> withFileStream(
        itemId: String,
        format: BookFormat,
        handleHint: String?,
        block: suspend (CatalogFileStream) -> T,
    ): T {
        if (format == BookFormat.Audiobook || format == BookFormat.Unsupported) {
            throw KavitaHttpException(code = 415, url = itemId, message = "Unsupported format $format")
        }
        val url = apiUrl("Download/chapter?chapterId=${itemId.encodeURLParameter()}")
        return streamDownload(url, allowReauth = true, block)
    }

    private suspend fun <T> streamDownload(
        url: String,
        allowReauth: Boolean,
        block: suspend (CatalogFileStream) -> T,
    ): T = bytesClient.prepareGet(url) {
        header(HttpHeaders.Authorization, "Bearer ${http.currentJwt()}")
        header(HttpHeaders.Accept, "application/octet-stream, application/epub+zip, application/pdf, application/x-cbz")
    }.execute { response ->
        if (response.status.value == 401 && allowReauth && http.reauthenticate()) {
            streamDownload(url, allowReauth = false, block)
        } else if (!response.status.isSuccess()) {
            throw KavitaHttpException(code = response.status.value, url = url, message = response.status.description)
        } else {
            val length = response.contentLength() ?: -1L
            val responseChannel = response.bodyAsChannel()
            val stream = object : CatalogFileStream {
                override val contentLength: Long = length
                override val channel: ByteReadChannel = responseChannel
            }
            block(stream)
        }
    }

    override suspend fun connectivityCheck(): CatalogHealth {
        val (health, elapsed) = measureTimedValue {
            runCatching { http.getString(apiUrl("Health")) }.isSuccess
        }
        val reachable = health || http.getStatus(apiUrl("Library/libraries")).let { it in 200..399 }
        return CatalogHealth(
            isReachable = reachable,
            // Server/server-info-slim is Admin-only (403 for a normal API-key user); the Plugin
            // surface exposes the bare version string to any authenticated key.
            serverVersion = runCatching { parsePluginVersion(http.getString(pluginVersionUrl())) }.getOrNull(),
            latencyMs = elapsed.inWholeMilliseconds,
            error = if (reachable) null else "Kavita is unreachable",
        )
    }

    // region CbzPageStreamCapability

    override suspend fun fetchCbzPageImage(itemId: String, pageIndex: Int, maxWidth: Int?): ByteArray {
        // Kavita's reader image endpoint is 0-indexed and takes the API key as a query parameter.
        val url = apiUrl(
            "Reader/image?chapterId=${itemId.encodeURLParameter()}" +
                "&page=$pageIndex" +
                "&apiKey=${config.apiKey.encodeURLParameter()}",
        )
        return http.getBytes(url)
    }

    override suspend fun fetchCbzPageCount(itemId: String): Int =
        fetchChapterInfo(itemId)?.pages ?: fetchChapter(itemId)?.pages ?: 0

    // endregion

    // region ProgressPeerCapability

    override val cfiDialect: CfiDialect = CfiDialect.PAGE_NUMBER

    override suspend fun pushEbookProgress(
        itemId: String,
        location: String,
        progress: Float,
        isFinished: Boolean?,
        lastUpdateEpochMs: Long,
    ): Long? {
        val oneIndexedPage = extractPageFromLocation(location)
        val info = fetchChapterInfo(itemId) ?: return null
        val totalPages = info.pages.takeIf { it > 0 }
        // Kavita has no "completed" flag separate from page position — a chapter is finished when
        // pageNum reaches the last page. Mark-finished pushes the final page; mark-unread pushes 0.
        val kavitaPageNum = when {
            isFinished == true && totalPages != null -> totalPages - 1
            isFinished == false -> 0
            oneIndexedPage != null -> (oneIndexedPage - 1).coerceAtLeast(0)
            else -> return null
        }
        val body = KavitaJson.encodeToString(
            KavitaProgressDto.serializer(),
            KavitaProgressDto(
                volumeId = info.volumeId,
                chapterId = itemId.toIntOrNull() ?: return null,
                pageNum = kavitaPageNum,
                seriesId = info.seriesId,
                libraryId = info.libraryId,
            ),
        )
        http.postJsonDiscard(apiUrl("Reader/progress"), body)
        return null
    }

    override suspend fun pullProgress(itemId: String): CatalogProgress? {
        val body = http.getString(apiUrl("Reader/get-progress?chapterId=${itemId.encodeURLParameter()}"))
        val dto = runCatching { KavitaJson.decodeFromString(KavitaProgressDto.serializer(), body) }.getOrNull()
            ?: return null
        val totalPages = fetchChapterInfo(itemId)?.pages?.takeIf { it > 0 }
        return dto.toCatalogProgress(itemId, totalPages)
    }

    override suspend fun pullAllProgress(): List<CatalogProgress> {
        // Kavita has no library-wide progress endpoint. Series/v2 returns per-series pagesRead, so
        // we sweep each library's series, keep those with any read progress, and resolve their
        // chapters' per-chapter progress. The in-progress set is small, so the extra per-series
        // volume + per-chapter progress calls stay bounded. Best-effort: a failure on one series
        // skips it rather than aborting the sweep (same shape as KomgaCatalog.pullAllProgress).
        val out = mutableListOf<CatalogProgress>()
        val libraries = runCatching {
            KavitaJson.decodeFromString(
                ListSerializer(serializer<KavitaLibraryDto>()),
                http.getString(apiUrl("Library/libraries")),
            )
        }.getOrNull() ?: return out
        for (lib in libraries) {
            val series = runCatching { fetchAllSeriesInLibrary(lib.id.toString(), SortKey.TITLE) }.getOrDefault(emptyList())
            for (s in series) {
                if (s.pagesRead <= 0 && s.pages <= 0) continue
                if (s.pagesRead <= 0) continue
                val chapters = runCatching { fetchChaptersForSeries(s.id.toString()) }.getOrDefault(emptyList())
                for (ch in chapters) {
                    val prog = runCatching {
                        val body = http.getString(apiUrl("Reader/get-progress?chapterId=${ch.id}"))
                        KavitaJson.decodeFromString(KavitaProgressDto.serializer(), body)
                    }.getOrNull() ?: continue
                    // toCatalogProgress returns null for a genuinely-unread chapter but keeps a
                    // finished single-page book (pageNum 0, totalPages 1) — matching pullProgress.
                    prog.toCatalogProgress(ch.id.toString(), ch.pages.takeIf { it > 0 })?.let { out += it }
                }
            }
        }
        return out
    }

    private fun KavitaProgressDto.toCatalogProgress(itemId: String, totalPages: Int?): CatalogProgress? {
        val page = pageProgressFor(pageNum, totalPages) ?: return null
        val lastUpdate = parseIso8601ToEpochMillis(lastModifiedUtc ?: "") ?: 0L
        return CatalogProgress(
            itemId = itemId,
            ebookLocation = locatorJsonForPage(pageNum + 1, totalPages),
            ebookProgress = page.fraction,
            audioCurrentTime = 0.0,
            audioDuration = 0.0,
            isFinished = page.isFinished,
            finishedAt = if (page.isFinished) lastUpdate.takeIf { it > 0L } else null,
            lastUpdate = lastUpdate,
        )
    }

    // endregion

    // region SeriesCapability

    override suspend fun listSeries(rootId: String): List<CatalogSeries> {
        val series = fetchAllSeriesInLibrary(rootId, SortKey.TITLE)
        return series.mapConcurrent(KAVITA_EXPAND_CONCURRENCY) { s ->
            val chapters = runCatching { fetchChaptersForSeries(s.id.toString()) }.getOrDefault(emptyList())
            CatalogSeries(
                id = s.id.toString(),
                rootId = rootId,
                name = s.name.ifBlank { s.originalName },
                coverUrl = coverUrlForSeries(s.id),
                bookCount = chapters.size,
                items = chapters.map { ch ->
                    CatalogSeriesEntry(itemId = ch.id.toString(), sequence = ch.number.takeIf { it.isNotBlank() })
                },
            )
        }
    }

    override suspend fun listItemsInSeries(rootId: String, seriesId: String): List<CatalogItem> {
        val series = runCatching {
            KavitaJson.decodeFromString(
                KavitaSeriesDto.serializer(),
                http.getString(apiUrl("Series/${seriesId.encodeURLParameter()}")),
            )
        }.getOrNull()
        return chaptersAsItems(rootId, series ?: KavitaSeriesDto(id = seriesId.toIntOrNull() ?: 0, libraryId = rootId.toIntOrNull() ?: 0))
    }

    // endregion

    // region PlaylistsCapability (Kavita Reading Lists back the shared "To Read")

    override suspend fun listPlaylists(rootId: String): List<CatalogPlaylist> =
        fetchAllReadingLists().map { rl ->
            CatalogPlaylist(id = rl.id.toString(), rootId = rootId, name = rl.title, bookCount = 0, itemIds = emptyList())
        }

    override suspend fun findPlaylist(rootId: String, name: String): CatalogPlaylist? {
        val list = fetchAllReadingLists().firstOrNull { it.title == name } ?: return null
        val itemIds = fetchReadingListItemIds(list.id)
        return CatalogPlaylist(id = list.id.toString(), rootId = rootId, name = list.title, bookCount = itemIds.size, itemIds = itemIds)
    }

    override suspend fun createPlaylist(rootId: String, name: String, initialItemId: String?): CatalogPlaylist {
        val existing = fetchAllReadingLists().firstOrNull { it.title == name }
        val listId = existing?.id ?: run {
            val body = KavitaJson.encodeToString(KavitaCreateReadingListDto.serializer(), KavitaCreateReadingListDto(title = name))
            val resp = http.postJson(apiUrl("ReadingList/create"), body)
            KavitaJson.decodeFromString(KavitaReadingListDto.serializer(), resp).id
        }
        if (initialItemId != null) addItemToPlaylist(listId.toString(), initialItemId)
        val itemIds = fetchReadingListItemIds(listId)
        return CatalogPlaylist(id = listId.toString(), rootId = rootId, name = name, bookCount = itemIds.size, itemIds = itemIds)
    }

    override suspend fun addItemToPlaylist(playlistId: String, itemId: String) {
        // Kavita's update-by-multiple requires the seriesId alongside the chapter ids; resolve it
        // from the chapter so a single itemId (chapterId) is enough at the call site.
        val seriesId = fetchChapterInfo(itemId)?.seriesId ?: return
        val body = KavitaJson.encodeToString(
            KavitaUpdateReadingListByMultipleDto.serializer(),
            KavitaUpdateReadingListByMultipleDto(
                readingListId = playlistId.toIntOrNull() ?: return,
                seriesId = seriesId,
                chapterIds = listOf(itemId.toIntOrNull() ?: return),
            ),
        )
        http.postJsonDiscard(apiUrl("ReadingList/update-by-multiple"), body)
    }

    override suspend fun removeItemFromPlaylist(playlistId: String, itemId: String) {
        val items = fetchReadingListItems(playlistId.toIntOrNull() ?: return)
        val target = items.firstOrNull { it.chapterId.toString() == itemId } ?: return
        val body = KavitaJson.encodeToString(
            KavitaUpdateReadingListItemRemoveDto.serializer(),
            KavitaUpdateReadingListItemRemoveDto(
                readingListId = playlistId.toIntOrNull() ?: return,
                readingListItemId = target.id,
            ),
        )
        http.postJsonDiscard(apiUrl("ReadingList/delete-item"), body)
    }

    // endregion

    // region internal fetch helpers

    private suspend fun fetchSeriesPage(rootId: String, sort: SortKey, page: Int, size: Int): List<KavitaSeriesDto> {
        val filter = KavitaFilterV2Dto(
            statements = listOf(KavitaFilterStatementDto(KavitaFilterComparison.EQUAL, KavitaFilterFields.LIBRARIES, rootId)),
            sortOptions = KavitaSortOptionsDto(sortField = sortFieldFor(sort), isAscending = sort != SortKey.ADDED_AT && sort != SortKey.RECENTLY_OPENED),
        )
        return postSeriesFilter(filter, page + 1, size)
    }

    private suspend fun fetchAllSeriesInLibrary(rootId: String, sort: SortKey): List<KavitaSeriesDto> {
        val out = mutableListOf<KavitaSeriesDto>()
        var pageNumber = 1
        while (true) {
            val chunk = fetchSeriesPage(rootId, sort, pageNumber - 1, KAVITA_MAX_PAGE_SIZE)
            out += chunk
            if (chunk.size < KAVITA_MAX_PAGE_SIZE) break
            pageNumber++
        }
        return out
    }

    private suspend fun postSeriesFilter(filter: KavitaFilterV2Dto, pageNumber: Int, pageSize: Int): List<KavitaSeriesDto> {
        val url = apiUrl("Series/v2?PageNumber=$pageNumber&PageSize=$pageSize")
        val body = KavitaJson.encodeToString(KavitaFilterV2Dto.serializer(), filter)
        val resp = http.postJson(url, body)
        return runCatching {
            KavitaJson.decodeFromString(ListSerializer(serializer<KavitaSeriesDto>()), resp)
        }.getOrDefault(emptyList())
    }

    private suspend fun fetchChaptersForSeries(seriesId: String): List<KavitaChapterDto> {
        val body = http.getString(apiUrl("Series/volumes?seriesId=${seriesId.encodeURLParameter()}"))
        val volumes = runCatching {
            KavitaJson.decodeFromString(ListSerializer(serializer<KavitaVolumeDto>()), body)
        }.getOrDefault(emptyList())
        return volumes.flatMap { it.chapters }
    }

    private suspend fun List<KavitaSeriesDto>.expandToChapters(rootId: String): List<CatalogItem> =
        mapConcurrent(KAVITA_EXPAND_CONCURRENCY) { s -> chaptersAsItems(rootId, s) }.flatten()

    private suspend fun chaptersAsItems(rootId: String, series: KavitaSeriesDto): List<CatalogItem> {
        val chapters = runCatching { fetchChaptersForSeries(series.id.toString()) }.getOrDefault(emptyList())
        val seriesName = series.name.ifBlank { series.originalName }
        val singleChapter = chapters.size == 1
        return chapters.map { ch ->
            ch.toCatalogItem(
                rootId = rootId,
                seriesId = series.id.toString(),
                seriesName = seriesName,
                format = bookFormatFor(series.format).takeIf { it != BookFormat.Unsupported }
                    ?: bookFormatFor(ch.files.firstOrNull()?.format ?: 2),
                titleOverride = displayTitleFor(seriesName, ch.title, ch.range, ch.number, singleChapter),
            )
        }
    }

    private suspend fun fetchChapterInfo(chapterId: String): KavitaChapterInfoDto? {
        val body = runCatching {
            http.getString(apiUrl("Reader/chapter-info?chapterId=${chapterId.encodeURLParameter()}"))
        }.getOrNull() ?: return null
        return runCatching { KavitaJson.decodeFromString(KavitaChapterInfoDto.serializer(), body) }.getOrNull()
    }

    private suspend fun fetchChapter(chapterId: String): KavitaChapterDto? {
        val body = runCatching {
            http.getString(apiUrl("Chapter?chapterId=${chapterId.encodeURLParameter()}"))
        }.getOrNull() ?: return null
        return runCatching { KavitaJson.decodeFromString(KavitaChapterDto.serializer(), body) }.getOrNull()
    }

    private suspend fun fetchAllReadingLists(): List<KavitaReadingListDto> {
        val out = mutableListOf<KavitaReadingListDto>()
        var pageNumber = 1
        while (true) {
            val resp = http.postJson(apiUrl("ReadingList/lists?PageNumber=$pageNumber&PageSize=$KAVITA_MAX_PAGE_SIZE"), "{}")
            val chunk = runCatching {
                KavitaJson.decodeFromString(ListSerializer(serializer<KavitaReadingListDto>()), resp)
            }.getOrDefault(emptyList())
            out += chunk
            if (chunk.size < KAVITA_MAX_PAGE_SIZE) break
            pageNumber++
        }
        return out
    }

    private suspend fun fetchReadingListItems(readingListId: Int): List<KavitaReadingListItemDto> {
        val resp = http.getString(apiUrl("ReadingList/items?readingListId=$readingListId"))
        return runCatching {
            KavitaJson.decodeFromString(ListSerializer(serializer<KavitaReadingListItemDto>()), resp)
        }.getOrDefault(emptyList())
    }

    private suspend fun fetchReadingListItemIds(readingListId: Int): List<String> =
        fetchReadingListItems(readingListId).map { it.chapterId.toString() }

    private fun KavitaChapterDto.toCatalogItem(
        rootId: String,
        seriesId: String,
        seriesName: String,
        format: BookFormat,
        titleOverride: String? = null,
    ): CatalogItem = CatalogItem(
        id = id.toString(),
        rootId = rootId,
        title = titleOverride ?: title.ifBlank { range }.ifBlank { seriesName },
        author = "",
        coverUrl = coverUrlForChapter(id),
        ebookFormat = format,
        hasAudio = false,
        audioDurationSec = 0.0,
        description = summary?.takeIf { it.isNotBlank() },
        seriesName = seriesName.takeIf { it.isNotBlank() },
        seriesSequence = number.takeIf { it.isNotBlank() && it != "-100000" },
        addedAt = parseIso8601ToEpochMillis(createdUtc ?: ""),
        pageCount = pages.takeIf { it > 0 },
        readingProgress = null,
        updatedAt = parseIso8601ToEpochMillis(lastModifiedUtc ?: ""),
    )

    private fun coverUrlForSeries(seriesId: Int): String =
        apiUrl("Image/series-cover?seriesId=$seriesId&apiKey=${config.apiKey.encodeURLParameter()}")

    private fun coverUrlForChapter(chapterId: Int): String =
        apiUrl("Image/chapter-cover?chapterId=$chapterId&apiKey=${config.apiKey.encodeURLParameter()}")

    internal fun apiUrl(path: String): String = "${config.baseUrl.trimEnd('/')}/api/$path"

    internal fun pluginVersionUrl(): String = apiUrl(
        "Plugin/version?apiKey=${config.apiKey.encodeURLParameter()}&pluginName=${KAVITA_PLUGIN_NAME.encodeURLParameter()}",
    )

    private suspend fun <T, R> List<T>.mapConcurrent(concurrency: Int, block: suspend (T) -> R): List<R> =
        coroutineScope {
            val gate = Semaphore(concurrency)
            map { item -> async { gate.withPermit { block(item) } } }.awaitAll()
        }

    // endregion

    companion object {
        internal const val KAVITA_MAX_PAGE_SIZE = 100

        /** Max in-flight per-series `Series/volumes` expansions. Bounds the N+1 fan-out so a
         *  300-series library loads in a few seconds instead of a minute of serial round-trips. */
        internal const val KAVITA_EXPAND_CONCURRENCY = 8

        /** Kavita's sentinel "no number" value for specials/loose chapters. */
        internal const val KAVITA_SPECIAL_NUMBER = "-100000"

        /**
         * Display title for a chapter item. A single-chapter (ebook) series shows the plain series
         * name. A multi-chapter (comic/manga) series names each issue so distinct issues never
         * collapse under the shared library title-dedup — Kavita reports every comic chapter's
         * title as a bare issue number ("1", "2", …) that would otherwise collide across series.
         */
        internal fun displayTitleFor(
            seriesName: String,
            chapterTitle: String,
            range: String,
            number: String,
            singleChapter: Boolean,
        ): String {
            if (singleChapter) return seriesName
            val base = seriesName.trim()
            val issue = number.takeIf { it.isNotBlank() && it != KAVITA_SPECIAL_NUMBER }
            val label = chapterTitle.ifBlank { range }.trim()
                .takeUnless { it == KAVITA_SPECIAL_NUMBER }
                .orEmpty()
            return when {
                base.isBlank() -> label.ifBlank { seriesName }
                issue != null && (label.isBlank() || label == issue) -> "$base #$issue"
                label.isNotBlank() -> "$base — $label"
                else -> base
            }
        }

        /** Derived page progress for a Kavita 0-indexed [pageNum]; null when the chapter is not
         *  started (pageNum 0 and not a 1-page finished book), so opening a book never marks it
         *  in-progress. Mirrors the `pageNum <= 0` skip in [pullAllProgress]. */
        internal fun pageProgressFor(pageNum: Int, totalPages: Int?): KavitaPageProgress? {
            val oneIndexed = pageNum + 1
            val isFinished = totalPages != null && oneIndexed >= totalPages
            if (pageNum <= 0 && !isFinished) return null
            val fraction = when {
                isFinished -> 1f
                totalPages != null -> (oneIndexed.toFloat() / totalPages.toFloat()).coerceIn(0f, 1f)
                else -> 0f
            }
            return KavitaPageProgress(fraction = fraction, isFinished = isFinished)
        }

        /** Kavita MangaFormat: 0=Image, 1=Archive, 2=Unknown, 3=Epub, 4=Pdf. */
        internal fun bookFormatFor(format: Int): BookFormat = when (format) {
            3 -> BookFormat.Epub
            4 -> BookFormat.Pdf
            0, 1 -> BookFormat.Cbz
            else -> BookFormat.Unsupported
        }

        internal fun sortFieldFor(sort: SortKey): Int = when (sort) {
            SortKey.TITLE, SortKey.AUTHOR -> KavitaSortField.SORT_NAME
            // "Recently Added" must surface a series when its newest volume was added — matching ABS's
            // per-item addedAt ordering and Kavita's own web UI — not when the series record was first
            // created. A long-standing series that just got a new book therefore rises to the top.
            SortKey.ADDED_AT -> KavitaSortField.LAST_CHAPTER_ADDED
            SortKey.PUBLISHED_YEAR -> KavitaSortField.RELEASE_YEAR
            SortKey.RECENTLY_OPENED -> KavitaSortField.LAST_MODIFIED
        }

        /**
         * Parse the 1-indexed page number out of the reader's persisted position. Handles a bare
         * integer, a Readium Locator JSON `locations.position`, or a `page=N` fragment. Returns null
         * for an epub.js CFI or unparseable input (push no-op — graceful degrade).
         */
        internal fun extractPageFromLocation(location: String): Int? {
            val trimmed = location.trim()
            if (trimmed.isEmpty()) return null
            trimmed.toIntOrNull()?.let { return it.takeIf { p -> p > 0 } }
            if (!trimmed.startsWith("{")) return null
            val root = runCatching { KavitaJson.parseToJsonElement(trimmed) as? kotlinx.serialization.json.JsonObject }
                .getOrNull() ?: return null
            val locations = root["locations"] as? kotlinx.serialization.json.JsonObject ?: return null
            (locations["position"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull()
                ?.let { return it.takeIf { p -> p > 0 } }
            val fragments = locations["fragments"] as? kotlinx.serialization.json.JsonArray ?: return null
            for (el in fragments) {
                val s = (el as? kotlinx.serialization.json.JsonPrimitive)?.content ?: continue
                val eq = s.indexOf('=')
                if (eq > 0 && s.substring(0, eq).equals("page", ignoreCase = true)) {
                    s.substring(eq + 1).toIntOrNull()?.let { return it.takeIf { p -> p > 0 } }
                }
            }
            return null
        }

        /** Build a minimal Readium Locator JSON positioning at 1-indexed [page] of [totalPages]. */
        internal fun locatorJsonForPage(page: Int, totalPages: Int?): String {
            val progression = if (totalPages != null && totalPages > 0) {
                (page.toDouble() / totalPages.toDouble()).coerceIn(0.0, 1.0)
            } else {
                0.0
            }
            return buildString {
                append('{')
                append("\"href\":\"publication.epub\",")
                append("\"type\":\"application/epub+zip\",")
                append("\"locations\":{")
                append("\"position\":").append(page).append(',')
                append("\"fragments\":[\"page=").append(page).append("\"],")
                append("\"progression\":").append(progression).append(',')
                append("\"totalProgression\":").append(progression)
                append('}')
                append('}')
            }
        }

        /** Parse `GET /api/Plugin/version` — a bare version string, JSON-quoted under an
         *  `Accept: application/json` request (`"0.9.2.0"`) or plain text otherwise. */
        internal fun parsePluginVersion(body: String): String? {
            val trimmed = body.trim()
            val unquoted = runCatching { KavitaJson.decodeFromString(serializer<String>(), trimmed) }.getOrNull()
                ?: trimmed.trim('"')
            return unquoted.takeIf { it.isNotBlank() }
        }
    }
}

/** Derived page progress for a Kavita chapter — see [KavitaCatalog.pageProgressFor]. */
internal data class KavitaPageProgress(val fraction: Float, val isFinished: Boolean)
