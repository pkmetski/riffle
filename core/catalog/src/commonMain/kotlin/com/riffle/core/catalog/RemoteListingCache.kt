package com.riffle.core.catalog

import com.riffle.core.common.Clock
import com.riffle.core.common.platformSystemClock
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * In-memory, key-bounded, TTL cache for the listing responses of unbounded web Sources
 * (O'Reilly, Chitanka/Gramofonche, Gutenberg, radio.es).
 *
 * Catalogs are rebuilt per navigation (DefaultCatalogRegistry builds a fresh Catalog each call),
 * so this cache is held by the long-lived singleton [CatalogFactory] and shared across every
 * catalog it builds — that is what makes a reopened library shelf, and a back-navigation from an
 * item's detail, serve from memory instead of re-fetching (and, for the sources that cache the
 * parsed result, re-parsing) the whole listing. On Android the OkHttp disk cache already spares the
 * network for most web sources; this layer additionally spares the parse and, on iOS — whose Darwin
 * client has no app-layer HTTP cache — is the only thing sparing either.
 *
 * Keyed by a caller-supplied string (a request URL, or a root+facet+page tuple). In-memory by
 * design: it clears on process death, so newly published catalogue items surface on the next cold
 * start or once [ttlMs] elapses. [T] is the raw body for sources whose parse is cheap, or the parsed
 * `List<CatalogItem>` for sources (Chitanka) whose HTML parse is the dominant reopen cost.
 */
class RemoteListingCache<T>(
    private val ttlMs: Long = DEFAULT_TTL_MS,
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val clock: Clock = platformSystemClock,
) {
    private data class Entry<T>(val value: T, val fetchedAtMs: Long)

    private val mutex = Mutex()
    private val entries = LinkedHashMap<String, Entry<T>>()

    /**
     * Returns the cached value for [key] when it is younger than [ttlMs], otherwise runs [fetch],
     * stores its result (only when [shouldCache] accepts it — the default caches everything; callers
     * pass `{ it.isNotEmpty() }` so a transient empty listing is never pinned for the whole TTL), and
     * returns it. A throwing [fetch] propagates and caches nothing.
     */
    suspend fun getOrFetch(
        key: String,
        shouldCache: (T) -> Boolean = { true },
        fetch: suspend () -> T,
    ): T {
        mutex.withLock {
            val cached = entries[key]
            if (cached != null && clock.nowMs() - cached.fetchedAtMs < ttlMs) {
                // Re-insert to move it to the most-recently-used end (access-order eviction).
                entries.remove(key)
                entries[key] = cached
                return cached.value
            }
        }
        val value = fetch()
        if (shouldCache(value)) {
            mutex.withLock {
                entries.remove(key)
                entries[key] = Entry(value, clock.nowMs())
                while (entries.size > maxEntries) {
                    val leastRecentlyUsed = entries.keys.firstOrNull() ?: break
                    entries.remove(leastRecentlyUsed)
                }
            }
        }
        return value
    }

    companion object {
        const val DEFAULT_TTL_MS: Long = 15 * 60 * 1000L
        const val DEFAULT_MAX_ENTRIES: Int = 64
    }
}
