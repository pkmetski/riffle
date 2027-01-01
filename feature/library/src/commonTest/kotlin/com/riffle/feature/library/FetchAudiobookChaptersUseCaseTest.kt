package com.riffle.feature.library

import com.riffle.core.domain.AudiobookChapter
import com.riffle.core.domain.AudiobookChapterCacheRepository
import com.riffle.core.models.EbookFormat
import com.riffle.core.models.LibraryItem
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private class ProgrammableChapterCacheRepository(
    var cached: List<AudiobookChapter>? = null,
    var stale: List<AudiobookChapter>? = null,
    var fetch: () -> List<AudiobookChapter> = { emptyList() },
) : AudiobookChapterCacheRepository {
    var fetchCalls = 0
    var staleCalls = 0
    val seenArgs = mutableListOf<Pair<String, String>>()
    override suspend fun getCachedChapters(sourceId: String, itemId: String): List<AudiobookChapter>? {
        seenArgs += sourceId to itemId
        return cached
    }
    override suspend fun getStaleCachedChapters(sourceId: String, itemId: String): List<AudiobookChapter>? {
        seenArgs += sourceId to itemId
        staleCalls++
        return stale
    }
    override suspend fun fetchAndCacheChapters(sourceId: String, itemId: String): List<AudiobookChapter> {
        seenArgs += sourceId to itemId
        fetchCalls++
        return fetch()
    }
}

class FetchAudiobookChaptersUseCaseTest {

    private fun makeItem() = LibraryItem(
        id = "item1", libraryId = "lib1", title = "Book", author = "Author",
        coverUrl = null, readingProgress = 0f, isCached = false, isDownloaded = false,
        ebookFormat = EbookFormat.Unsupported, hasAudio = true, sourceId = "srv1",
    )

    @Test
    fun `returns cached chapters without hitting network`() = runTest {
        val chapters = listOf(AudiobookChapter(0, 0.0, 300.0, "Intro"))
        val repo = ProgrammableChapterCacheRepository(cached = chapters)
        val useCase = FetchAudiobookChaptersUseCase(repo)

        val result = useCase(makeItem())

        assertEquals(chapters, result)
        assertEquals(0, repo.fetchCalls)
        assertEquals(0, repo.staleCalls)
        // The use case must forward the item's own sourceId/itemId, not any other pair of IDs.
        assertEquals(listOf("srv1" to "item1"), repo.seenArgs)
    }

    @Test
    fun `fetches from network when no cache`() = runTest {
        val chapters = listOf(AudiobookChapter(0, 0.0, 300.0, "Intro"))
        val repo = ProgrammableChapterCacheRepository(cached = null, fetch = { chapters })
        val useCase = FetchAudiobookChaptersUseCase(repo)

        val result = useCase(makeItem())

        assertEquals(chapters, result)
        assertEquals(0, repo.staleCalls)
        // Both the cache probe and the network fetch must be keyed on the item's own IDs.
        assertTrue(repo.seenArgs.all { it == "srv1" to "item1" })
    }

    /**
     * Regression: the TTL introduced with MIGRATION_54_55 turns getCachedChapters into a
     * stale-nulling read. Without the stale fallback below, an offline user with an 8-day-old
     * cache would lose every chapter (fresh returns null → fetch throws → empty). We must
     * surface the stale row rather than an empty list.
     */
    @Test
    fun `falls back to stale cache when live fetch throws`() = runTest {
        val stale = listOf(AudiobookChapter(0, 0.0, 300.0, "Old Intro"))
        val repo = ProgrammableChapterCacheRepository(
            cached = null,
            stale = stale,
            fetch = { throw RuntimeException("offline") },
        )
        val useCase = FetchAudiobookChaptersUseCase(repo)

        val result = useCase(makeItem())

        assertEquals(stale, result)
        // The stale fallback must query the same item IDs as the fresh read and the fetch.
        assertTrue(repo.seenArgs.all { it == "srv1" to "item1" })
        assertEquals(1, repo.staleCalls)
    }

    @Test
    fun `falls back to stale cache when live fetch returns empty`() = runTest {
        val stale = listOf(AudiobookChapter(0, 0.0, 300.0, "Old Intro"))
        val repo = ProgrammableChapterCacheRepository(
            cached = null,
            stale = stale,
            fetch = { emptyList() },
        )
        val useCase = FetchAudiobookChaptersUseCase(repo)

        val result = useCase(makeItem())

        assertEquals(stale, result)
    }

    @Test
    fun `returns empty list when live fetch fails and no stale cache exists`() = runTest {
        val repo = ProgrammableChapterCacheRepository(
            cached = null,
            stale = null,
            fetch = { throw RuntimeException("boom") },
        )
        val useCase = FetchAudiobookChaptersUseCase(repo)

        val result = useCase(makeItem())

        assertTrue(result.isEmpty())
    }
}
