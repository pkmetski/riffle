package com.riffle.core.data

import com.riffle.core.catalog.CatalogRegistry
import com.riffle.core.catalog.ProgressPeerCapability
import com.riffle.core.catalog.abs.CatalogException
import com.riffle.core.common.Clock
import com.riffle.core.database.CollectionDao
import com.riffle.core.database.CollectionEntity
import com.riffle.core.database.CollectionItemEntity
import com.riffle.core.database.LibraryDao
import com.riffle.core.database.LibraryEntity
import com.riffle.core.database.LibraryItemDao
import com.riffle.core.database.LibraryItemEntity
import com.riffle.core.database.SeriesDao
import com.riffle.core.database.SeriesEntity
import com.riffle.core.database.SeriesItemEntity
import com.riffle.core.domain.LibraryMutator
import com.riffle.core.domain.LibraryObserver
import com.riffle.core.domain.LibraryRefreshResult
import com.riffle.core.domain.LibraryRefresher
import com.riffle.core.domain.SourceAuthState
import com.riffle.core.domain.SourceRepository
import com.riffle.core.logging.LogChannel
import com.riffle.core.logging.Logger
import com.riffle.core.models.Collection
import com.riffle.core.models.EbookFormat
import com.riffle.core.models.Library
import com.riffle.core.models.LibraryItem
import com.riffle.core.models.Series
import com.riffle.core.sync.DirtyProgressLedger
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/**
 * Slim Room/Catalog wrapper that satisfies the three segregated library role interfaces.
 * Cross-cutting choreography (readaloud matcher / Storyteller catalogue sync / reading-session
 * push) lives in use-cases under `com.riffle.core.domain.usecase`, NOT here.
 */
class LibraryRepositoryImpl constructor(
    private val catalogRegistry: CatalogRegistry,
    private val libraryDao: LibraryDao,
    private val libraryItemDao: LibraryItemDao,
    private val seriesDao: SeriesDao,
    private val collectionDao: CollectionDao,
    private val sourceRepository: SourceRepository,
    private val clock: Clock,
    private val logger: Logger,
    private val dirtyProgressLedger: DirtyProgressLedger,
    private val sourceAuthState: SourceAuthState,
) : LibraryObserver, LibraryMutator, LibraryRefresher {

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observeLibraries(): Flow<List<Library>> =
        sourceRepository.observeAll()
            .map { servers -> servers.firstOrNull { it.isActive }?.id }
            .distinctUntilChanged()
            .flatMapLatest { sourceId ->
                if (sourceId == null) {
                    flowOf(emptyList())
                } else {
                    libraryDao.observeBySourceId(sourceId).map { list -> list.map { it.toDomain() } }
                }
            }

    override fun observeLibraries(sourceId: String): Flow<List<Library>> =
        libraryDao.observeBySourceId(sourceId).map { list -> list.map { it.toDomain() } }

    // Id of the Source whose libraries the user is currently browsing. The nav drawer only ever
    // lists the active Source's libraries, so the visible library always belongs to it.
    private val activeServerId: Flow<String?> =
        sourceRepository.observeAll()
            .map { servers -> servers.firstOrNull { it.isActive }?.id }
            .distinctUntilChanged()

    // Library-scoped item flows resolve the active Source's id and pass it as the DAO's primary
    // scope. library_items is keyed by (sourceId, id) (ADR 0031), so the query itself enforces
    // source isolation — no post-query filter required. With no active Source the screen has
    // nothing to show, so we emit an empty list rather than mixing data across Sources.
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun scopedItemFlow(
        query: (String) -> Flow<List<LibraryItemEntity>>,
    ): Flow<List<LibraryItem>> =
        activeServerId.flatMapLatest { sourceId ->
            if (sourceId == null) {
                flowOf(emptyList())
            } else {
                query(sourceId).map { list -> list.map { it.toDomain() } }
            }
        }

    override fun observeLibraryItems(libraryId: String): Flow<List<LibraryItem>> =
        scopedItemFlow { sourceId -> libraryItemDao.observeByLibraryId(sourceId, libraryId) }

    override fun observeLibraryItemsForSource(sourceId: String, libraryId: String): Flow<List<LibraryItem>> =
        libraryItemDao.observeByLibraryId(sourceId, libraryId).map { list -> list.map { it.toDomain() } }

    override fun observeUngroupedLibraryItems(libraryId: String): Flow<List<LibraryItem>> =
        scopedItemFlow { sourceId -> libraryItemDao.observeUngroupedByLibraryId(sourceId, libraryId) }

    override fun observeInProgressItems(libraryId: String): Flow<List<LibraryItem>> =
        scopedItemFlow { sourceId -> libraryItemDao.observeInProgress(sourceId, libraryId) }

    override fun observeFinishedItems(libraryId: String): Flow<List<LibraryItem>> =
        scopedItemFlow { sourceId -> libraryItemDao.observeFinished(sourceId, libraryId) }

    override fun observeRecentlyAddedItems(libraryId: String): Flow<List<LibraryItem>> =
        scopedItemFlow { sourceId -> libraryItemDao.observeRecentlyAdded(sourceId, libraryId) }

    override fun observeAllBooks(libraryId: String): Flow<List<LibraryItem>> =
        scopedItemFlow { sourceId -> libraryItemDao.observeAllBooks(sourceId, libraryId) }

    override fun observeAllItemsForSource(sourceId: String): Flow<List<LibraryItem>> =
        libraryItemDao.observeBySource(sourceId).map { list -> list.map { it.toDomain() } }

    override fun observeSeries(libraryId: String): Flow<List<Series>> =
        seriesDao.observeByLibraryId(libraryId).map { list -> list.map { it.toDomain() } }

    override fun observeCollections(libraryId: String): Flow<List<Collection>> =
        collectionDao.observeByLibraryId(libraryId).map { list -> list.map { it.toDomain() } }

    override fun observeSeriesItems(seriesId: String): Flow<List<LibraryItem>> =
        scopedItemFlow { sourceId -> seriesDao.observeItemsBySeriesId(sourceId, seriesId) }

    override fun observeSeriesItemsForSource(sourceId: String, seriesId: String): Flow<List<LibraryItem>> =
        seriesDao.observeItemsBySeriesId(sourceId, seriesId).map { list -> list.map { it.toDomain() } }

    override fun observeContinueSeriesItems(libraryId: String): Flow<List<LibraryItem>> =
        scopedItemFlow { sourceId -> seriesDao.observeContinueSeriesItems(sourceId, libraryId) }

    override fun observeInProgressItemsAllSources(): Flow<List<LibraryItem>> =
        libraryItemDao.observeInProgressAllSources().map { list -> list.map { it.toDomain() } }

    override fun observeAllLibraryItemsAllSources(): Flow<List<LibraryItem>> =
        libraryItemDao.observeAllSources().map { list -> list.map { it.toDomain() } }

    override fun observeEpubItemsMissingLength(): Flow<List<LibraryItem>> =
        libraryItemDao.observeItemsMissingPageCount(EbookFormat.STORAGE_EPUB)
            .map { list -> list.map { it.toDomain() } }

    override fun observeContinueSeriesItemsAllSources(): Flow<List<LibraryItem>> =
        seriesDao.observeContinueSeriesAllSources().map { list -> list.map { it.toDomain() } }

    override fun observeCollectionItems(collectionId: String): Flow<List<LibraryItem>> =
        scopedItemFlow { sourceId -> collectionDao.observeItemsByCollectionId(sourceId, collectionId) }

    // Item ids are only unique within a Source (ADR 0031); reads/writes here target the active
    // Source's copy, mirroring how reading positions are keyed. No active Source → nothing to do.
    override suspend fun getItem(itemId: String): LibraryItem? {
        val sourceId = sourceRepository.getActive()?.id ?: return null
        return libraryItemDao.getById(sourceId, itemId)?.toDomain()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observeItem(itemId: String): Flow<LibraryItem?> =
        sourceRepository.observeAll()
            .map { servers -> servers.firstOrNull { it.isActive }?.id }
            .distinctUntilChanged()
            .flatMapLatest { sourceId ->
                if (sourceId == null) {
                    flowOf(null)
                } else {
                    libraryItemDao.observeById(sourceId, itemId).map { it?.toDomain() }
                }
            }

    override suspend fun getItem(sourceId: String, itemId: String): LibraryItem? =
        libraryItemDao.getById(sourceId, itemId)?.toDomain()

    override fun observeItem(sourceId: String, itemId: String): Flow<LibraryItem?> =
        libraryItemDao.observeById(sourceId, itemId).map { it?.toDomain() }

    // Library ids are only unique within a Source (issue #113); resolve against the active Source's
    // copy, mirroring how [getItem] keys item reads. No active Source → nothing to resolve.
    override suspend fun getLibrary(libraryId: String): Library? {
        val sourceId = sourceRepository.getActive()?.id ?: return null
        return libraryDao.getById(sourceId, libraryId)?.toDomain()
    }

    override suspend fun getSeriesIdForItem(sourceId: String, itemId: String): String? =
        seriesDao.findSeriesIdForItem(sourceId, itemId)

    override suspend fun markItemOpened(itemId: String) {
        val sourceId = sourceRepository.getActive()?.id ?: return
        libraryItemDao.updateLastOpenedAt(sourceId, itemId, clock.nowMs())
    }

    override suspend fun currentReadingProgress(itemId: String): Float? {
        val sourceId = sourceRepository.getActive()?.id ?: return null
        return libraryItemDao.getById(sourceId, itemId)?.readingProgress
    }

    override suspend fun currentReadingProgress(sourceId: String, itemId: String): Float? =
        libraryItemDao.getById(sourceId, itemId)?.readingProgress

    override suspend fun updateReadingProgress(itemId: String, progress: Float) {
        val sourceId = sourceRepository.getActive()?.id ?: return
        // Local reader-close write: stamp with the device clock so it wins over any stale in-flight
        // server pull (last-update-wins). The push to the source refreshes the server stamp too.
        libraryItemDao.updateReadingProgressStamped(sourceId, itemId, progress, clock.nowMs())
    }

    override suspend fun updateReadingProgress(sourceId: String, itemId: String, progress: Float) {
        libraryItemDao.updateReadingProgressStamped(sourceId, itemId, progress, clock.nowMs())
    }

    override suspend fun deleteItem(sourceId: String, itemId: String) {
        libraryItemDao.deleteById(sourceId, itemId)
    }

    override suspend fun refreshLibraries(): LibraryRefreshResult {
        val source = sourceRepository.getActive() ?: return LibraryRefreshResult.NoActiveServer
        val catalog = catalogRegistry.forSource(source) ?: return LibraryRefreshResult.NoActiveServer
        val roots = try {
            catalog.listRoots()
        } catch (t: Throwable) {
            if (t is CatalogException.Auth) sourceAuthState.markNeedsReauth(source.id)
            return LibraryRefreshResult.NetworkError(t)
        }
        sourceAuthState.clearNeedsReauth(source.id)
        val entities = roots
            .filter { it.mediaType == "book" }
            .map { LibraryEntity(id = it.id, name = it.name, mediaType = it.mediaType, sourceId = source.id) }
        libraryDao.replaceAllForSource(source.id, entities)
        return LibraryRefreshResult.Success
    }

    override suspend fun refreshLibraryItems(libraryId: String): LibraryRefreshResult {
        val source = sourceRepository.getActive() ?: return LibraryRefreshResult.NoActiveServer
        val catalog = catalogRegistry.forSource(source) ?: return LibraryRefreshResult.NoActiveServer
        // Unbounded remote catalogues (Chitanka, Gutenberg; future OPDS) do not populate a Room
        // mirror of library_items — ADR 0051 explicitly names them as network-only. If refresh
        // fires against one of these (e.g. LibraryItemsViewModel reached from a non-drawer route),
        // no-op the refresh instead of scraping /new into Room and letting the ABS-shaped grid
        // render it as if the item were owned by the local catalogue. Keyed on the
        // [SourceType.isUnboundedCatalog] flag so a future Source (OPDS, …) inherits the
        // no-refresh behaviour by flipping that one knob.
        if (source.type.isUnboundedCatalog) {
            return LibraryRefreshResult.Success
        }
        val progressPeer = catalog as? ProgressPeerCapability
        return coroutineScope {
            // Fire both calls simultaneously: user-progress and library items are independent
            // requests. Total latency = max(pullAllProgress, browse) instead of their sum.
            val progressDeferred = async {
                try {
                    progressPeer?.pullAllProgress().orEmpty()
                } catch (t: Throwable) {
                    // Don't touch re-auth state here: browse below is the authority on token validity
                    // (a progress-only Auth blip would just be cleared on browse success, flickering the banner).
                    // Historically swallowed silently, which hid the reason "In Progress" stayed
                    // empty on a Komga source install when the pull threw halfway through the
                    // paginated sweep (#528). Log so the next repro shows the real error in
                    // `adb logcat -d | grep RIFFLE_PS`; still return empty so refresh completes
                    // (browse succeeded — populating rows without progress is better than aborting).
                    logger.w(LogChannel.ProgressSync) {
                        "pullAllProgress failed for source=${source.id} lib=$libraryId — " +
                            "readingProgress will not seed on inserts this refresh: " +
                            "${t::class.simpleName}: ${t.message}"
                    }
                    emptyList()
                }
            }
            val itemsDeferred = async {
                // Ask for one un-paged sweep of the library — refresh replaces the whole set.
                runCatching { catalog.browse(libraryId, pageSize = Int.MAX_VALUE) }
            }

            val serverProgressMap = progressDeferred.await().associateBy { it.itemId }
            val itemsResult = itemsDeferred.await()
            val items = itemsResult.getOrElse {
                if (it is CatalogException.Auth) sourceAuthState.markNeedsReauth(source.id)
                return@coroutineScope LibraryRefreshResult.NetworkError(it)
            }
            sourceAuthState.clearNeedsReauth(source.id)
            val lastOpenedAtMap = libraryItemDao.getLastOpenedAtMap(source.id, libraryId).associate { it.id to it.lastOpenedAt }
            val entities = items
                .sortedByDescending { it.ebookFormat != com.riffle.core.catalog.BookFormat.Unsupported }
                .distinctBy { it.title.trim().lowercase() }
                .map { item ->
                    val serverProgress = serverProgressMap[item.id]
                    LibraryItemEntity(
                        sourceId = source.id,
                        id = item.id,
                        libraryId = item.rootId,
                        title = item.title,
                        author = item.author,
                        coverUrl = item.coverUrl ?: "",
                        // The unified "how far through this item" fraction (ebook CFI progress,
                        // else audio currentTime/duration) that surfaces audiobooks in In
                        // Progress too (ADR 0035) — same derivation as refreshItemProgress so
                        // the bulk and per-item pulls can never disagree.
                        // Note: for existing items the DAO's updateMetadata ignores this field and
                        // preserves the locally-tracked value. It is only used when inserting a
                        // new item for the first time.
                        readingProgress = serverProgress?.unifiedLibraryFraction()
                            ?: item.readingProgress ?: 0f,
                        ebookFileIno = item.ebookFileIno,
                        ebookFormat = item.ebookFormat.toEbookFormat().toStorageString(),
                        hasAudio = item.hasAudio,
                        audioDurationSec = item.audioDurationSec,
                        description = item.description,
                        seriesName = item.seriesName,
                        publishedYear = item.publishedYear,
                        genres = item.genres.joinToString(","),
                        publisher = item.publisher,
                        language = item.language,
                        // Surface the most recent read activity across devices: pick whichever
                        // of (local stamp, server's mediaProgress.lastUpdate) is later. Either
                        // can lead — the local stamp wins between syncs on this device, the
                        // server stamp wins once another device has read more recently.
                        lastOpenedAt = mergeLastOpenedAt(lastOpenedAtMap[item.id], serverProgress?.lastUpdate),
                        // Fall back to "now" for catalogs that don't supply an addedAt (some
                        // Sources genuinely have no server-side timestamp) so the row still
                        // participates in Recently Added ordering.
                        addedAt = item.addedAt ?: clock.nowMs(),
                        isbn = item.isbn,
                        asin = item.asin,
                        finishedAt = serverProgress?.finishedAt,
                        pageCount = item.pageCount,
                    )
                }
            libraryItemDao.replaceAllForLibrary(source.id, libraryId, entities)
            // `replaceAllForLibrary.updateMetadata` intentionally preserves `readingProgress` on
            // existing rows so an offline reader-close save can't be clobbered by a stale library
            // refresh. But the library grid / detail view (`observeById`, `observeInProgress`,
            // `observeFinished`, …) all read `library_items.readingProgress`, so a book whose
            // server progress advanced on another device would never update visually until it was
            // reopened locally. Adopt server `readingProgress` here for every row that is NOT
            // locally dirty per [DirtyProgressLedger]: a dirty ebook or audio position row is the
            // definitive signal that a local edit is pending push and MUST NOT be overwritten
            // (the ADR 0036 sweep will resolve that row and mirror the result via UiProgressSink).
            // A clean row's `library_items.readingProgress` equals the last synced server value,
            // so overwriting it with the just-pulled server value is either identical (in sync)
            // or an authoritative advancement from another device — never a regression. This
            // supersedes the older `lastOpenedAt == null` gate (#528): "opened locally" is not
            // proof of a pending local edit; only a dirty position row is.
            val dirtyIds =
                (
                    dirtyProgressLedger.dirtyEbookItems(source.id) +
                        dirtyProgressLedger.dirtyAudioItems(source.id)
                    ).toSet()
            for (item in items) {
                if (item.id in dirtyIds) continue
                val sp = serverProgressMap[item.id] ?: continue
                // Same derivation (and same empty-payload skip) as refreshItemProgress: the two
                // pulls hit different endpoints, and deriving differently here is exactly what
                // made the library card ping-pong against the detail screen's per-item pull.
                val fraction = sp.unifiedLibraryFraction() ?: continue
                // Last-update-wins: the bulk /api/me endpoint lags the per-item endpoint, so only
                // adopt this value if its stamp is not older than what we last stored — otherwise a
                // lagging bulk pull overwrites a fresher per-item/detail value and the library and
                // detail bars disagree.
                libraryItemDao.updateReadingProgressFromServer(source.id, item.id, fraction, sp.lastUpdate)
                // finishedAt is intentionally NOT written here. The bulk /api/me pull lags the
                // per-item endpoint, and updateFinishedAt has no last-update-wins gate — clearing
                // it from a stale in-flight bulk pull would clobber a finishedAt a fresher local
                // mark-as-read had just written. The per-item pull (refreshItemProgress) is the
                // authoritative writer of finishedAt; the iOS bulk path likewise leaves it alone.
            }
            val isUnsupported = entities.isNotEmpty() && entities.none { it.ebookFormat != EbookFormat.Unsupported.toStorageString() }
            libraryDao.setUnsupported(source.id, libraryId, isUnsupported)
            LibraryRefreshResult.Success
        }
    }

    override suspend fun refreshItemProgress(sourceId: String, itemId: String): LibraryRefreshResult {
        val source = sourceRepository.getActive() ?: return LibraryRefreshResult.NoActiveServer
        if (source.id != sourceId) return LibraryRefreshResult.NoActiveServer
        val catalog = catalogRegistry.forSource(source) ?: return LibraryRefreshResult.NoActiveServer
        if (source.type.isUnboundedCatalog) return LibraryRefreshResult.Success
        val progressPeer = catalog as? ProgressPeerCapability ?: return LibraryRefreshResult.Success
        val dirty = (
            dirtyProgressLedger.dirtyEbookItems(source.id) +
                dirtyProgressLedger.dirtyAudioItems(source.id)
            ).toSet()
        if (itemId in dirty) return LibraryRefreshResult.Success
        val sp = try {
            progressPeer.pullProgress(itemId)
        } catch (t: Throwable) {
            logger.w(LogChannel.ProgressSync) {
                "refreshItemProgress: pullProgress failed for source=${source.id} item=$itemId — " +
                    "${t::class.simpleName}: ${t.message}"
            }
            return LibraryRefreshResult.NetworkError(t)
        } ?: return LibraryRefreshResult.Success
        // Derive the unified library fraction (ADR 0035) through the shared helper so this
        // per-item pull can never disagree with refreshLibraryItems' bulk pull. A null fraction
        // means the payload carries no meaningful progress at all (fresh item / audio-only book
        // whose duration hasn't been populated server-side yet) — writing 0 in that case would
        // clobber a previously-adopted non-zero value in library_items.readingProgress.
        val fraction = sp.unifiedLibraryFraction() ?: return LibraryRefreshResult.Success
        val finishedAt = sp.finishedAt ?: sp.lastUpdate.takeIf { sp.isFinished }
        // Last-update-wins (see updateReadingProgressFromServer): keeps the detail's per-item pull
        // and the library's bulk pull from ping-ponging the same book's bar.
        libraryItemDao.updateReadingProgressFromServer(source.id, itemId, fraction, sp.lastUpdate)
        libraryItemDao.updateFinishedAt(source.id, itemId, finishedAt)
        return LibraryRefreshResult.Success
    }

    override suspend fun refreshSeries(libraryId: String): LibraryRefreshResult {
        val source = sourceRepository.getActive() ?: return LibraryRefreshResult.NoActiveServer
        val catalog = catalogRegistry.forSource(source) ?: return LibraryRefreshResult.NoActiveServer
        val seriesCap = catalog as? com.riffle.core.catalog.SeriesCapability ?: return LibraryRefreshResult.Success
        val series = try {
            seriesCap.listSeries(libraryId)
        } catch (t: Throwable) {
            return LibraryRefreshResult.NetworkError(t)
        }
        val seriesEntities = series.map { s ->
            SeriesEntity(
                id = s.id,
                libraryId = s.rootId,
                name = s.name,
                coverUrl = s.coverUrl,
                bookCount = s.bookCount,
            )
        }
        val seriesItemEntities = series.flatMap { s ->
            // Nulls have to sort AFTER every numeric entry within the same series — `series_items`
            // is ORDER BY sequenceOrder ASC in SeriesDao, so a plain (index+1) fallback lets an
            // unnumbered book land between "2" and "10". Shift nulls past the max numeric so they
            // trail (preserving their input order, which the Catalog already delivers per
            // SeriesEntryOrdering).
            val maxNumeric = s.items.mapNotNull { it.sequence?.toFloatOrNull() }.maxOrNull() ?: 0f
            s.items.mapIndexed { index, entry ->
                SeriesItemEntity(
                    seriesId = s.id,
                    sourceId = source.id,
                    itemId = entry.itemId,
                    sequenceOrder = entry.sequence?.toFloatOrNull()
                        ?: (maxNumeric + 1f + index.toFloat()),
                )
            }
        }
        seriesDao.replaceAllForLibrary(libraryId, seriesEntities, seriesItemEntities)
        return LibraryRefreshResult.Success
    }

    override suspend fun refreshCollections(libraryId: String): LibraryRefreshResult {
        val source = sourceRepository.getActive() ?: return LibraryRefreshResult.NoActiveServer
        val catalog = catalogRegistry.forSource(source) ?: return LibraryRefreshResult.NoActiveServer
        val collectionsCap = catalog as? com.riffle.core.catalog.CollectionsCapability ?: return LibraryRefreshResult.Success
        val collections = try {
            collectionsCap.listCollections(libraryId)
        } catch (t: Throwable) {
            return LibraryRefreshResult.NetworkError(t)
        }
        val collectionEntities = collections.map { c ->
            CollectionEntity(
                id = c.id,
                libraryId = c.rootId,
                name = c.name,
                bookCount = c.bookCount,
            )
        }
        val collectionItemEntities = collections.flatMap { c ->
            c.itemIds.map { itemId ->
                CollectionItemEntity(collectionId = c.id, sourceId = source.id, itemId = itemId)
            }
        }
        collectionDao.replaceAllForLibrary(libraryId, collectionEntities, collectionItemEntities)
        return LibraryRefreshResult.Success
    }

    private fun mergeLastOpenedAt(local: Long?, server: Long?): Long? {
        val a = local ?: 0L
        val b = server ?: 0L
        val merged = maxOf(a, b)
        return merged.takeIf { it > 0L }
    }

    private fun LibraryEntity.toDomain() = Library(id = id, name = name, mediaType = mediaType, isUnsupported = isUnsupported)

    private fun LibraryItemEntity.toDomain() = toDomainLibraryItem()

    private fun SeriesEntity.toDomain() = Series(
        id = id,
        libraryId = libraryId,
        name = name,
        coverUrl = coverUrl,
        bookCount = bookCount,
    )

    private fun CollectionEntity.toDomain() = Collection(
        id = id,
        libraryId = libraryId,
        name = name,
        bookCount = bookCount,
    )
}
