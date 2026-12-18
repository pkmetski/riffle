package com.riffle.core.catalog

import com.riffle.core.common.Clock
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class RemoteListingCacheTest {

    private class MutableClock(var millis: Long = 0L) : Clock {
        override fun nowMs(): Long = millis
        override fun nowNs(): Long = millis * 1_000_000L
    }

    @Test
    fun secondCallWithinTtlServesCachedValueWithoutRefetching() = runTest {
        val clock = MutableClock(0L)
        val cache = RemoteListingCache<String>(ttlMs = 1_000L, clock = clock)
        var fetches = 0

        val first = cache.getOrFetch("url-a") { fetches++; "body-$fetches" }
        clock.millis = 500L
        val second = cache.getOrFetch("url-a") { fetches++; "body-$fetches" }

        assertEquals("body-1", first)
        assertEquals("body-1", second)
        assertEquals(1, fetches)
    }

    @Test
    fun callAfterTtlRefetches() = runTest {
        val clock = MutableClock(0L)
        val cache = RemoteListingCache<String>(ttlMs = 1_000L, clock = clock)
        var fetches = 0

        cache.getOrFetch("url-a") { fetches++; "body-$fetches" }
        clock.millis = 1_000L
        val refetched = cache.getOrFetch("url-a") { fetches++; "body-$fetches" }

        assertEquals("body-2", refetched)
        assertEquals(2, fetches)
    }

    @Test
    fun distinctKeysAreCachedIndependently() = runTest {
        val cache = RemoteListingCache<String>(ttlMs = 10_000L, clock = MutableClock(0L))
        var fetches = 0

        cache.getOrFetch("url-a") { fetches++; "a" }
        cache.getOrFetch("url-b") { fetches++; "b" }
        val aAgain = cache.getOrFetch("url-a") { fetches++; "a2" }

        assertEquals("a", aAgain)
        assertEquals(2, fetches)
    }

    @Test
    fun failedFetchIsNotCached() = runTest {
        val cache = RemoteListingCache<String>(ttlMs = 10_000L, clock = MutableClock(0L))
        var attempts = 0

        runCatching { cache.getOrFetch("url-a") { attempts++; error("boom") } }
        val recovered = cache.getOrFetch("url-a") { attempts++; "ok" }

        assertEquals("ok", recovered)
        assertEquals(2, attempts)
    }

    @Test
    fun valueRejectedByShouldCacheIsNotStored() = runTest {
        val cache = RemoteListingCache<List<String>>(ttlMs = 10_000L, clock = MutableClock(0L))
        var fetches = 0

        // A transient empty listing must not be pinned for the TTL.
        val empty = cache.getOrFetch("k", shouldCache = { it.isNotEmpty() }) { fetches++; emptyList() }
        val nonEmpty = cache.getOrFetch("k", shouldCache = { it.isNotEmpty() }) { fetches++; listOf("x") }
        val cached = cache.getOrFetch("k", shouldCache = { it.isNotEmpty() }) { fetches++; listOf("y") }

        assertEquals(emptyList(), empty)
        assertEquals(listOf("x"), nonEmpty)
        assertEquals(listOf("x"), cached)
        assertEquals(2, fetches)
    }

    @Test
    fun recentlyReadEntrySurvivesEvictionOverAColderOne() = runTest {
        val cache = RemoteListingCache<String>(ttlMs = 100_000L, maxEntries = 2, clock = MutableClock(0L))
        var fetches = 0

        cache.getOrFetch("a") { fetches++; "a" } // [a]
        cache.getOrFetch("b") { fetches++; "b" } // [a, b]
        cache.getOrFetch("a") { fetches++; "a2" } // hit → moves a to MRU end → [b, a]
        cache.getOrFetch("c") { fetches++; "c" } // over cap → evicts LRU (b) → [a, c]

        val aAgain = cache.getOrFetch("a") { fetches++; "a-refetched" } // still cached
        val bAgain = cache.getOrFetch("b") { fetches++; "b-refetched" } // was evicted

        assertEquals("a", aAgain)
        assertEquals("b-refetched", bAgain)
        assertEquals(4, fetches) // a, b, c, b-refetched (the two 'a' reads were hits)
    }

    @Test
    fun oldestEntryIsEvictedWhenOverCapacity() = runTest {
        val clock = MutableClock(0L)
        val cache = RemoteListingCache<String>(ttlMs = 100_000L, maxEntries = 2, clock = clock)
        var fetches = 0

        cache.getOrFetch("a") { fetches++; "a" }
        clock.millis = 1L
        cache.getOrFetch("b") { fetches++; "b" }
        clock.millis = 2L
        cache.getOrFetch("c") { fetches++; "c" }
        val aAgain = cache.getOrFetch("a") { fetches++; "a-refetched" }

        assertEquals("a-refetched", aAgain)
        assertEquals(4, fetches)
    }
}
