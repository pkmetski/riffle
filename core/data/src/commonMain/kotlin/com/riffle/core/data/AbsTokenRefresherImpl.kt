package com.riffle.core.data

import com.riffle.core.domain.SourceRepository
import com.riffle.core.domain.TokenStorage
import com.riffle.core.models.SourceType
import com.riffle.core.network.AbsApi
import com.riffle.core.network.AbsTokenRefresher
import com.riffle.core.network.NetworkResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Renews an expired ABS access token from the source's stored refresh token. Identifies the source
 * by matching [staleToken] against each ABS source's stored access token (JWTs are unique), hits
 * `/auth/refresh`, and persists both rotated tokens so the next catalog build reads the fresh one.
 * Returns null — leaving the original 401 to surface the re-auth banner — when no source matches,
 * none has a refresh token (Storyteller, or a legacy ABS-2 row), or the refresh is itself rejected.
 *
 * A token expiry typically 401s several in-flight requests at once (the library refresh fans out),
 * all carrying the same stale token. They are de-duplicated on that token so a single `/auth/refresh`
 * serves the whole burst; otherwise the first caller would rotate the token and the rest would fail
 * to match the (now-replaced) stale value and spuriously surface Auth.
 */
class AbsTokenRefresherImpl(
    private val sourceRepository: SourceRepository,
    private val tokenStorage: TokenStorage,
    private val absApi: AbsApi,
) : AbsTokenRefresher {

    private val mutex = Mutex()
    private val inFlight = mutableMapOf<String, CompletableDeferred<String?>>()

    override suspend fun refresh(requestUrl: String, staleToken: String): String? {
        val (deferred, isOwner) = mutex.withLock {
            inFlight[staleToken]?.let { it to false }
                ?: CompletableDeferred<String?>().also { inFlight[staleToken] = it }.let { it to true }
        }
        if (!isOwner) return deferred.await()
        val result = try {
            doRefresh(requestUrl, staleToken)
        } catch (t: Throwable) {
            // Always settle the shared deferred before unwinding; otherwise every coalesced caller
            // parked on await() would hang forever if doRefresh throws (keychain / DAO access can).
            deferred.complete(null)
            throw t
        } finally {
            mutex.withLock { inFlight.remove(staleToken) }
        }
        deferred.complete(result)
        return result
    }

    private suspend fun doRefresh(requestUrl: String, staleToken: String): String? {
        val absSources = sourceRepository.observeAll().first().filter { it.type == SourceType.ABS }
        val source = absSources.firstOrNull { tokenStorage.getToken(it.id) == staleToken }
        if (source == null) {
            // Straggler: a concurrent refresh already rotated this source's token, so the stale bearer
            // no longer matches any source. Identify the source by the request URL and hand back the
            // token already on disk — replaying with it succeeds, instead of a spurious re-auth banner.
            return absSources.singleOrNull { requestUrl.startsWith(it.url.value) }
                ?.let { tokenStorage.getToken(it.id) }
                ?.takeIf { it != staleToken }
        }
        val refreshToken = tokenStorage.getRefreshToken(source.id) ?: return null
        val result = absApi.refresh(source.url.value, refreshToken, source.insecureConnectionAllowed)
        if (result !is NetworkResult.Success) return null
        tokenStorage.saveToken(source.id, result.value.token)
        result.value.refreshToken?.let { tokenStorage.saveRefreshToken(source.id, it) }
        return result.value.token
    }
}
