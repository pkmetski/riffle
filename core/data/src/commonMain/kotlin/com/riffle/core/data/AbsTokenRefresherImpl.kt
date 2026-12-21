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

    override suspend fun refresh(staleToken: String): String? {
        val (deferred, isOwner) = mutex.withLock {
            inFlight[staleToken]?.let { it to false }
                ?: CompletableDeferred<String?>().also { inFlight[staleToken] = it }.let { it to true }
        }
        if (!isOwner) return deferred.await()
        val result = try {
            doRefresh(staleToken)
        } finally {
            mutex.withLock { inFlight.remove(staleToken) }
        }
        deferred.complete(result)
        return result
    }

    private suspend fun doRefresh(staleToken: String): String? {
        val source = sourceRepository.observeAll().first()
            .firstOrNull { it.type == SourceType.ABS && tokenStorage.getToken(it.id) == staleToken }
            ?: return null
        val refreshToken = tokenStorage.getRefreshToken(source.id) ?: return null
        val result = absApi.refresh(source.url.value, refreshToken, source.insecureConnectionAllowed)
        if (result !is NetworkResult.Success) return null
        tokenStorage.saveToken(source.id, result.value.token)
        result.value.refreshToken?.let { tokenStorage.saveRefreshToken(source.id, it) }
        return result.value.token
    }
}
