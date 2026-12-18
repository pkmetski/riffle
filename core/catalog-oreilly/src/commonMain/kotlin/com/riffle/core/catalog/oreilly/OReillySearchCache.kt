package com.riffle.core.catalog.oreilly

import com.riffle.core.common.Clock
import com.riffle.core.common.platformSystemClock
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * In-memory, URL-keyed, TTL-bounded cache for O'Reilly search/browse responses.
 *
 * Catalogs are rebuilt per navigation (DefaultCatalogRegistry builds a fresh Catalog each call), so
 * this cache is wired as a DI singleton shared across catalog instances — that is what makes a
 * reopened library shelf serve from memory instead of re-fetching the whole listing. Keyed by full
 * request URL (query + page), mirroring the URL-only keying of the OkHttp web-source disk cache the
 * other web sources use. In-memory by design: it clears on process death, so newly published
 * catalogue items surface on the next cold start (or once [ttlMs] elapses).
 */
class OReillySearchCache(
    private val ttlMs: Long = DEFAULT_TTL_MS,
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val clock: Clock = platformSystemClock,
) {
    private data class Entry(val body: String, val fetchedAtMs: Long)

    private val mutex = Mutex()
    private val entries = LinkedHashMap<String, Entry>()

    suspend fun getOrFetch(url: String, fetch: suspend () -> String): String {
        mutex.withLock {
            val cached = entries[url]
            if (cached != null && clock.nowMs() - cached.fetchedAtMs < ttlMs) return cached.body
        }
        val body = fetch()
        mutex.withLock {
            entries.remove(url)
            entries[url] = Entry(body, clock.nowMs())
            while (entries.size > maxEntries) {
                val oldest = entries.keys.firstOrNull() ?: break
                entries.remove(oldest)
            }
        }
        return body
    }

    companion object {
        const val DEFAULT_TTL_MS: Long = 15 * 60 * 1000L
        const val DEFAULT_MAX_ENTRIES: Int = 64
    }
}
