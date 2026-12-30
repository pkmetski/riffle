package com.riffle.core.data

import com.riffle.core.common.Clock
import com.riffle.core.database.LibraryItemDao
import com.riffle.core.database.MatchableItemRow
import com.riffle.core.database.ReadaloudCandidateDao
import com.riffle.core.database.ReadaloudCandidateEntity
import com.riffle.core.database.ReadaloudDismissalDao
import com.riffle.core.database.ReadaloudDismissalEntity
import com.riffle.core.database.ReadaloudLinkDao
import com.riffle.core.database.ReadaloudLinkEntity
import com.riffle.core.domain.MatchOutcome
import com.riffle.core.domain.MatchableAbsItem
import com.riffle.core.domain.MatchableStorytellerBook
import com.riffle.core.domain.ReadaloudMatcher
import com.riffle.core.logging.LogChannel
import com.riffle.core.logging.Logger
import com.riffle.core.logging.NoopLogger
import com.riffle.core.models.ServerType

/**
 * Drives the Storyteller↔ABS auto-matcher ([ReadaloudMatcher]) and persists its verdicts, per
 * the full ADR 0025 ladder:
 *
 *  - **Confirmed** (Tier 1/2) → one [ReadaloudLinkEntity] per ABS slot. Schema is ABS-keyed, so
 *    a readaloud matching both an ebook entry and an audiobook stub produces two rows. Each slot
 *    is independently sticky on [ReadaloudLinkEntity.userConfirmed].
 *  - **Pending Review** (Tier 3) → one [ReadaloudCandidateEntity] per surviving fuzzy candidate.
 *  - **Unmatched** (Tier 4) → nothing persisted.
 *
 * User decisions are sticky and never re-evaluated:
 *  - A readaloud with any user-Confirmed link is left entirely alone (no re-match, no candidates).
 *  - A per-book "No match — don't ask again" ([ReadaloudDismissalEntity.SCOPE_BOOK]) keeps the
 *    book Unmatched — the matcher never proposes candidates for it.
 *  - A per-candidate dismissal ([ReadaloudDismissalEntity.SCOPE_CANDIDATE]) drops that one pair
 *    from Pending Review on every subsequent run.
 */
open class ReadaloudMatchingService(
    private val libraryItemDao: LibraryItemDao,
    private val readaloudLinkDao: ReadaloudLinkDao,
    private val readaloudCandidateDao: ReadaloudCandidateDao,
    private val readaloudDismissalDao: ReadaloudDismissalDao,
    private val clock: () -> Long,
    private val logger: Logger = NoopLogger,
) : com.riffle.core.domain.ReadaloudLinkReconciler {
    // Was System::currentTimeMillis when this class was Android-only; now takes the multiplatform
    // Clock seam so the same convenience constructor works on iOS.
    constructor(
        libraryItemDao: LibraryItemDao,
        readaloudLinkDao: ReadaloudLinkDao,
        readaloudCandidateDao: ReadaloudCandidateDao,
        readaloudDismissalDao: ReadaloudDismissalDao,
        clock: Clock,
        logger: Logger,
    ) : this(libraryItemDao, readaloudLinkDao, readaloudCandidateDao, readaloudDismissalDao, clock::nowMs, logger)

    override suspend fun reconcileLinks() {
        val storytellerBooks = libraryItemDao.listMatchableBySourceType(ServerType.STORYTELLER_SERVICE.name)
        val absItems = libraryItemDao.listMatchableBySourceType(ServerType.AUDIOBOOKSHELF.name)

        // Match each ABS server (= one user login on one ABS instance) independently: a
        // Storyteller readaloud is evaluated against each ABS server's library set on its own.
        // Without per-server scoping, two ABS logins exposing the same title in both ebook +
        // audiobook form would each emit Confirmed links, surfacing 2 ebook + 2 audiobook rows
        // per match on the Matches screen instead of one set per server.
        val candidatesByAbsServer: Map<String, List<MatchableAbsItem>> = absItems
            .groupBy { it.sourceId }
            .mapValues { (_, rows) -> rows.map { it.toAbsCandidate() } }
        val now = clock()
        // Track every ABS PK the current pass auto-Confirmed (or a sticky user slot), to sweep
        // stale rows. Fresh Pending-Review candidate rows are collected then written wholesale.
        val freshAutoSlots = mutableSetOf<Pair<String, String>>()
        val freshCandidates = mutableListOf<ReadaloudCandidateEntity>()

        for (book in storytellerBooks) {
            // Sticky: "No match — don't ask again" keeps the book Unmatched on every ABS server.
            if (readaloudDismissalDao.isBookDismissed(book.sourceId, book.itemId)) continue

            val existingLinks = readaloudLinkDao.findByStorytellerBook(book.sourceId, book.itemId)
            // Sticky is per-ABS-server: a user-confirmed link on Server A leaves Server A alone
            // but doesn't suppress auto-matching on Server B. Keep user slots fresh so the
            // stale sweep doesn't delete them.
            val userConfirmedLinks = existingLinks.filter { it.userConfirmed }
            userConfirmedLinks.forEach { freshAutoSlots += it.absSourceId to it.absLibraryItemId }
            val userConfirmedAbsServers = userConfirmedLinks.map { it.absSourceId }.toSet()

            val dismissedPairs = readaloudDismissalDao
                .findByStorytellerBook(book.sourceId, book.itemId)
                .filter { it.scope == ReadaloudDismissalEntity.SCOPE_CANDIDATE }
                .map { it.absSourceId to it.absLibraryItemId }
                .toSet()

            for ((absSourceId, serverCandidates) in candidatesByAbsServer) {
                if (absSourceId in userConfirmedAbsServers) continue
                // If confirmed auto-links for this (book, server) pair already cover BOTH sides
                // (an ebook item + an audio item), skip the O(candidates) match computation
                // entirely — the heap pressure from normaliseTokens/joinToString on large libraries
                // OOMs when the reader has WebViews loaded. Keep EVERY existing slot fresh, not just
                // the first: a book legitimately links to several ABS items (ebook + audiobook), and
                // marking only one fresh let the sweep delete the rest, decaying a full match to
                // "partially matched" each pass.
                //
                // A ONE-SIDED auto-link must NOT short-circuit: the ebook (Books) library commonly
                // syncs before the audiobook (Audiobooks) library, so the first reconcile links only
                // the ebook. Short-circuiting then froze the match as "partially matched" forever —
                // the later-synced audiobook was never picked up. Falling through re-runs the matcher
                // so the newly-available side gets linked.
                val existingAutoLinks = existingLinks.filter {
                    !it.userConfirmed &&
                        it.absSourceId == absSourceId &&
                        it.storytellerSourceId == book.sourceId &&
                        it.storytellerBookId == book.itemId &&
                        it.state == ReadaloudLinkEntity.STATE_CONFIRMED
                }
                if (existingAutoLinks.isNotEmpty() && existingAutoLinksCoverBothSides(existingAutoLinks)) {
                    existingAutoLinks.forEach { freshAutoSlots += it.absSourceId to it.absLibraryItemId }
                    continue
                }
                when (val outcome = ReadaloudMatcher.match(book.toStorytellerBook(), serverCandidates)) {
                    is MatchOutcome.Confirmed -> outcome.links.forEach { match ->
                        val slot = match.absServerUuid to match.absLibraryItemId
                        val existing = readaloudLinkDao.findByAbsItem(match.absServerUuid, match.absLibraryItemId)
                        if (existing?.userConfirmed == true) {
                            // The user owns this ABS slot; never overwrite it. Only mark it fresh when
                            // it already points at this book, so an unrelated user choice isn't swept.
                            if (existing.storytellerSourceId == book.sourceId && existing.storytellerBookId == book.itemId) {
                                freshAutoSlots += slot
                            }
                            return@forEach
                        }
                        // Skip the upsert when the row already reflects the correct match — avoids
                        // unnecessary DB writes that would cascade through the observeAll Flow on
                        // every startup reconcile (each write invalidates the table, triggering a
                        // full re-query of all links even when nothing changed).
                        if (existing != null &&
                            existing.storytellerSourceId == book.sourceId &&
                            existing.storytellerBookId == book.itemId &&
                            existing.state == ReadaloudLinkEntity.STATE_CONFIRMED &&
                            !existing.userConfirmed
                        ) {
                            freshAutoSlots += slot
                            return@forEach
                        }
                        // Either source may be concurrently deleted (race with source removal
                        // in RefreshLibraryItems background scope). Log and skip — the next
                        // reconcile won't include the deleted source's books.
                        try {
                            readaloudLinkDao.upsert(
                                ReadaloudLinkEntity(
                                    absSourceId = match.absServerUuid,
                                    absLibraryItemId = match.absLibraryItemId,
                                    storytellerSourceId = book.sourceId,
                                    storytellerBookId = book.itemId,
                                    state = ReadaloudLinkEntity.STATE_CONFIRMED,
                                    userConfirmed = false,
                                    createdAt = existing?.createdAt ?: now,
                                    updatedAt = now,
                                )
                            )
                            freshAutoSlots += slot
                        } catch (e: Exception) {
                            // Room's BundledSQLiteDriver (Android) and SQLDelight's
                            // NativeSqliteDriver (iOS) raise different types for the same
                            // condition, and neither is visible from commonMain — see
                            // [isSqliteConstraintViolation]. Only constraint violations are
                            // absorbed; anything else (SQLITE_FULL, SQLITE_CORRUPT, …) is
                            // re-thrown so it doesn't get silently swallowed.
                            if (!e.isSqliteConstraintViolation()) throw e
                            logger.w(LogChannel.Readaloud, e) {
                                "reconcileLinks upsert skipped — constraint violation for " +
                                    "storytellerSourceId=${book.sourceId} absSourceId=${match.absServerUuid}"
                            }
                            // Keep any pre-existing auto link in freshAutoSlots so the sweep
                            // doesn't delete it — a transient source-removal race prevents the
                            // upsert, but the link itself is still valid. FK CASCADE handles the
                            // row when the source is truly gone.
                            if (existing != null) freshAutoSlots += slot
                        }
                    }

                    is MatchOutcome.PendingReview -> {
                        outcome.candidates
                            .filter { (it.absServerUuid to it.absLibraryItemId) !in dismissedPairs }
                            .forEach {
                                freshCandidates += ReadaloudCandidateEntity(
                                    storytellerSourceId = book.sourceId,
                                    storytellerBookId = book.itemId,
                                    absSourceId = it.absServerUuid,
                                    absLibraryItemId = it.absLibraryItemId,
                                    score = it.score,
                                )
                            }
                    }

                    MatchOutcome.Unmatched -> Unit
                }
            }
        }

        sweepStaleAutoLinks(freshAutoSlots)
        // The candidate table is fully regenerated each pass (reconcile sees every book/item).
        readaloudCandidateDao.clearAll()
        if (freshCandidates.isNotEmpty()) readaloudCandidateDao.upsertAll(freshCandidates)
        // No cross-EPUB index builds are enqueued here: looping every Confirmed link on every library
        // refresh was wasteful (it re-checked all matches on each navigation). The build is now triggered
        // at the deterministic moment its prerequisite arrives — readaloud bundle download-complete — and
        // self-healed on reader/player open via ReaderSyncFactory (ADR 0037).
    }

    /**
     * True only when the existing auto-links already supply an ebook item AND an audio item — a
     * complete match that needs no re-evaluation. A one-sided set (ebook-only or audio-only)
     * returns false so the caller re-matches and can link the missing side once it syncs.
     */
    private suspend fun existingAutoLinksCoverBothSides(links: List<ReadaloudLinkEntity>): Boolean {
        var hasEbook = false
        var hasAudio = false
        for (link in links) {
            val item = libraryItemDao.getById(link.absSourceId, link.absLibraryItemId) ?: continue
            if (item.hasReadableEbook()) hasEbook = true
            if (item.hasAudio) hasAudio = true
            if (hasEbook && hasAudio) return true
        }
        return false
    }

    /**
     * Delete any auto-Confirmed row whose ABS slot didn't survive the current pass — its
     * matcher verdict has moved or evaporated. User-Confirmed rows are skipped.
     */
    private suspend fun sweepStaleAutoLinks(freshAutoSlots: Set<Pair<String, String>>) {
        val all = readaloudLinkDao.allRows()
        for (row in all) {
            if (row.userConfirmed) continue
            val slot = row.absSourceId to row.absLibraryItemId
            if (slot !in freshAutoSlots) {
                readaloudLinkDao.deleteByAbsItem(row.absSourceId, row.absLibraryItemId)
            }
        }
    }

    private fun MatchableItemRow.toStorytellerBook() = MatchableStorytellerBook(
        uuid = "$sourceId:$itemId",
        title = title,
        author = author,
        isbn = isbn,
        asin = asin,
    )

    private fun MatchableItemRow.toAbsCandidate() = MatchableAbsItem(
        serverUuid = sourceId,
        libraryItemId = itemId,
        title = title,
        author = author,
        isbn = isbn,
        asin = asin,
    )
}
