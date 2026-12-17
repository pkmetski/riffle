package com.riffle.core.data

import com.riffle.core.common.Clock
import com.riffle.core.common.SearchQueryMatcher
import com.riffle.core.database.LibraryDao
import com.riffle.core.database.LibraryItemDao
import com.riffle.core.database.LibraryItemEntity
import com.riffle.core.database.ReadaloudCandidateDao
import com.riffle.core.database.ReadaloudCandidateEntity
import com.riffle.core.database.ReadaloudDismissalDao
import com.riffle.core.database.ReadaloudDismissalEntity
import com.riffle.core.database.ReadaloudLinkDao
import com.riffle.core.database.ReadaloudLinkEntity
import com.riffle.core.domain.AbsCandidate
import com.riffle.core.domain.AbsFormatFilter
import com.riffle.core.domain.AbsPickerItem
import com.riffle.core.domain.ConfirmedReadaloud
import com.riffle.core.domain.PendingReadaloud
import com.riffle.core.domain.ReadaloudReview
import com.riffle.core.domain.ReadaloudReviewMutator
import com.riffle.core.domain.ReadaloudReviewRepository
import com.riffle.core.domain.UnmatchedReadaloud
import com.riffle.core.models.EbookFormat
import com.riffle.core.models.ServerType
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce

/**
 * Reads the auto-matcher's persisted verdicts ([ReadaloudLinkDao], [ReadaloudCandidateDao]) and the
 * user's sticky decisions ([ReadaloudDismissalDao]) to drive the review queue. Pure DAO wrapper —
 * the cross-cutting audio-settings rekey choreography lives in
 * [com.riffle.core.domain.usecase.ReadaloudReviewActions]. ABS titles, authors, library names and
 * covers are resolved lazily from [LibraryItemDao] / [LibraryDao].
 */
class ReadaloudReviewRepositoryImpl(
    private val libraryItemDao: LibraryItemDao,
    private val libraryDao: LibraryDao,
    private val linkDao: ReadaloudLinkDao,
    private val candidateDao: ReadaloudCandidateDao,
    private val dismissalDao: ReadaloudDismissalDao,
    private val clock: () -> Long,
) : ReadaloudReviewRepository, ReadaloudReviewMutator {

    // Was System::currentTimeMillis when this class was Android-only; now takes the multiplatform
    // Clock seam so the same convenience constructor works on iOS.
    constructor(
        libraryItemDao: LibraryItemDao,
        libraryDao: LibraryDao,
        linkDao: ReadaloudLinkDao,
        candidateDao: ReadaloudCandidateDao,
        dismissalDao: ReadaloudDismissalDao,
        clock: Clock,
    ) : this(libraryItemDao, libraryDao, linkDao, candidateDao, dismissalDao, clock::nowMs)

    @OptIn(FlowPreview::class)
    override fun observeReview(storytellerSourceId: String, absSourceId: String?): Flow<ReadaloudReview> =
        combine(
            linkDao.observeAll(),
            candidateDao.observeForStorytellerSource(storytellerSourceId),
        ) { links, candidates ->
            // When the screen scopes to one ABS Server, both confirmed links and pending
            // candidates are filtered to that server so each ABS account (= one server+login)
            // shows its own self-contained match set. Without this, a readaloud auto-matched
            // against the same title on two ABS accounts piles their links into one card
            // ("2 ebook + 2 audiobook" per match). Switching the active ABS account flips the
            // visible set; nothing is permanently hidden.
            val scopedLinks = if (absSourceId == null) {
                links
            } else {
                links.filter { it.absSourceId == absSourceId }
            }
            val scopedCandidates = if (absSourceId == null) {
                candidates
            } else {
                candidates.filter { it.absSourceId == absSourceId }
            }
            buildReview(storytellerSourceId, scopedLinks, scopedCandidates)
        }
            // Reconcile writes each link individually, firing a Room invalidation per row. Without
            // debounce, both this flow and every subscriber (Summary, Detail) run buildReview for
            // every intermediate state and can diverge. 200 ms coalesces the burst into one settled
            // emission after the reconcile pass finishes.
            .debounce(200)

    private suspend fun buildReview(
        storytellerSourceId: String,
        allLinks: List<ReadaloudLinkEntity>,
        candidates: List<ReadaloudCandidateEntity>,
    ): ReadaloudReview {
        val books = libraryItemDao.listMatchableBySourceType(ServerType.STORYTELLER_SERVICE.name)
            .filter { it.sourceId == storytellerSourceId }

        val linksForServer = allLinks.filter { it.storytellerSourceId == storytellerSourceId }
        val confirmedBookIds = linksForServer.map { it.storytellerBookId }.toSet()
        val candidatesByBook = candidates.groupBy { it.storytellerBookId }

        val libraryNameCache = mutableMapOf<String, String>()

        // Library ids are unique only within a Server (issue #113) — key the cache and the lookup
        // by (sourceId, libraryId) so two Servers' same-id libraries resolve to their own names.
        suspend fun libraryName(sourceId: String, libraryId: String): String =
            libraryNameCache.getOrPut("$sourceId|$libraryId") {
                libraryDao.getById(sourceId, libraryId)?.name ?: libraryId
            }

        // Group per readaloud so Unlink detaches the whole match (ebook + audiobook stub) at once.
        val confirmed = linksForServer
            .groupBy { it.storytellerBookId }
            .mapNotNull { (storytellerBookId, links) ->
                val targets = links.mapNotNull { link ->
                    val abs = libraryItemDao.getById(link.absSourceId, link.absLibraryItemId) ?: return@mapNotNull null
                    ConfirmedReadaloud.ConfirmedTarget(
                        absSourceId = link.absSourceId,
                        absLibraryItemId = link.absLibraryItemId,
                        absTitle = abs.title,
                        absLibraryName = libraryName(abs.sourceId, abs.libraryId),
                        hasEbook = abs.hasEbook(),
                        hasAudio = abs.hasAudio,
                        identityResult = runCatching { com.riffle.core.models.AudiobookIdentityResult.valueOf(link.identityResult) }
                            .getOrDefault(com.riffle.core.models.AudiobookIdentityResult.UNKNOWN),
                    )
                }
                if (targets.isEmpty()) return@mapNotNull null
                val book = libraryItemDao.getById(storytellerSourceId, storytellerBookId)
                ConfirmedReadaloud(
                    storytellerSourceId = storytellerSourceId,
                    storytellerBookId = storytellerBookId,
                    title = book?.title ?: storytellerBookId,
                    targets = targets.sortedBy { it.absLibraryName.lowercase() },
                )
            }
            // Alphabetical by title; the screen splits these into "Partially matched" vs "Matched"
            // sections via ConfirmedReadaloud.isIncomplete, so each section stays in name order.
            .sortedBy { it.title.lowercase() }

        val pending = books
            .filter { it.itemId !in confirmedBookIds && candidatesByBook.containsKey(it.itemId) }
            .map { book ->
                val bookEntity = libraryItemDao.getById(storytellerSourceId, book.itemId)
                val cands = candidatesByBook.getValue(book.itemId)
                    .sortedByDescending { it.score }
                    .mapNotNull { cand ->
                        val abs = libraryItemDao.getById(cand.absSourceId, cand.absLibraryItemId) ?: return@mapNotNull null
                        AbsCandidate(
                            absSourceId = cand.absSourceId,
                            absLibraryItemId = cand.absLibraryItemId,
                            absTitle = abs.title,
                            absAuthor = abs.author,
                            absLibraryName = libraryName(abs.sourceId, abs.libraryId),
                            coverUrl = abs.coverUrl,
                            score = cand.score,
                        )
                    }
                PendingReadaloud(
                    storytellerSourceId = storytellerSourceId,
                    storytellerBookId = book.itemId,
                    title = book.title,
                    author = book.author,
                    coverUrl = bookEntity?.coverUrl,
                    candidates = cands,
                )
            }
            .filter { it.candidates.isNotEmpty() }
            .sortedBy { it.title.lowercase() }

        val pendingBookIds = pending.map { it.storytellerBookId }.toSet()

        val unmatched = books
            .filter { it.itemId !in confirmedBookIds && it.itemId !in pendingBookIds }
            .map { book ->
                val bookEntity = libraryItemDao.getById(storytellerSourceId, book.itemId)
                UnmatchedReadaloud(
                    storytellerSourceId = storytellerSourceId,
                    storytellerBookId = book.itemId,
                    title = book.title,
                    author = book.author,
                    coverUrl = bookEntity?.coverUrl,
                )
            }
            .sortedBy { it.title.lowercase() }

        return ReadaloudReview(pending = pending, unmatched = unmatched, confirmed = confirmed)
    }

    // --- ReadaloudReviewMutator ---

    override suspend fun createUserConfirmedLink(
        storytellerSourceId: String,
        storytellerBookId: String,
        absSourceId: String,
        absLibraryItemId: String,
    ) {
        val now = clock()
        val existing = linkDao.findByAbsItem(absSourceId, absLibraryItemId)
        linkDao.upsert(
            ReadaloudLinkEntity(
                absSourceId = absSourceId,
                absLibraryItemId = absLibraryItemId,
                storytellerSourceId = storytellerSourceId,
                storytellerBookId = storytellerBookId,
                state = ReadaloudLinkEntity.STATE_CONFIRMED,
                userConfirmed = true,
                createdAt = existing?.createdAt ?: now,
                updatedAt = now,
            )
        )
    }

    override suspend fun deleteCandidatesForBook(storytellerSourceId: String, storytellerBookId: String) {
        candidateDao.deleteByStorytellerBook(storytellerSourceId, storytellerBookId)
    }

    override suspend fun upsertCandidateDismissal(
        storytellerSourceId: String,
        storytellerBookId: String,
        absSourceId: String,
        absLibraryItemId: String,
    ) {
        dismissalDao.upsert(
            ReadaloudDismissalEntity(
                storytellerSourceId = storytellerSourceId,
                storytellerBookId = storytellerBookId,
                scope = ReadaloudDismissalEntity.SCOPE_CANDIDATE,
                absSourceId = absSourceId,
                absLibraryItemId = absLibraryItemId,
            )
        )
    }

    override suspend fun deleteCandidate(
        storytellerSourceId: String,
        storytellerBookId: String,
        absSourceId: String,
        absLibraryItemId: String,
    ) {
        candidateDao.deleteCandidate(storytellerSourceId, storytellerBookId, absSourceId, absLibraryItemId)
    }

    override suspend fun upsertBookDismissal(storytellerSourceId: String, storytellerBookId: String) {
        dismissalDao.upsert(
            ReadaloudDismissalEntity(
                storytellerSourceId = storytellerSourceId,
                storytellerBookId = storytellerBookId,
                scope = ReadaloudDismissalEntity.SCOPE_BOOK,
            )
        )
    }

    override suspend fun clearBookDismissal(storytellerSourceId: String, storytellerBookId: String) {
        dismissalDao.clearBookDismissal(storytellerSourceId, storytellerBookId)
    }

    override suspend fun deleteLinksForStorytellerBook(storytellerSourceId: String, storytellerBookId: String) {
        linkDao.deleteByStorytellerBook(storytellerSourceId, storytellerBookId)
    }

    override suspend fun deleteLinkForAbsItem(absSourceId: String, absLibraryItemId: String) {
        linkDao.deleteByAbsItem(absSourceId, absLibraryItemId)
    }

    // --- queries ---

    override suspend fun searchAbsItems(absSourceId: String, query: String, filter: AbsFormatFilter): List<AbsPickerItem> {
        if (absSourceId.isEmpty()) return emptyList()
        val words = SearchQueryMatcher.words(query)
        val all = libraryItemDao.listMatchableBySourceType(ServerType.AUDIOBOOKSHELF.name)
            .filter { it.sourceId == absSourceId }
        val matched = if (words.isEmpty()) {
            all
        } else {
            all.filter { SearchQueryMatcher.matchesAllWords(words, listOf(it.title, it.author)) }
        }
        val libraryNameCache = mutableMapOf<String, String>()
        return matched
            .sortedBy { it.title.lowercase() }
            .mapNotNull { row ->
                val abs: LibraryItemEntity = libraryItemDao.getById(row.sourceId, row.itemId) ?: return@mapNotNull null
                val hasEbook = abs.hasEbook()
                // Strict filter: tapping the ebook slot only offers items with an ebook, and the
                // audio slot only items with audio (a combined item satisfies both).
                val keep = when (filter) {
                    AbsFormatFilter.ANY -> true
                    AbsFormatFilter.EBOOK -> hasEbook
                    AbsFormatFilter.AUDIO -> abs.hasAudio
                }
                if (!keep) return@mapNotNull null
                val name = libraryNameCache.getOrPut("${abs.sourceId}|${abs.libraryId}") {
                    libraryDao.getById(abs.sourceId, abs.libraryId)?.name ?: abs.libraryId
                }
                AbsPickerItem(
                    absSourceId = row.sourceId,
                    absLibraryItemId = row.itemId,
                    title = abs.title,
                    author = abs.author,
                    libraryName = name,
                    coverUrl = abs.coverUrl,
                    hasEbook = hasEbook,
                    hasAudio = abs.hasAudio,
                )
            }
    }

    /** True when this ABS item carries a readable ebook (epub/pdf), i.e. not an audio-only stub. */
    private fun LibraryItemEntity.hasEbook(): Boolean =
        EbookFormat.from(ebookFormat) != EbookFormat.Unsupported
}
