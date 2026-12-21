package com.riffle.core.data

import com.riffle.core.domain.CommitSourceResult
import com.riffle.core.domain.PendingSource
import com.riffle.core.domain.SourceRepository
import com.riffle.core.domain.TokenStorage
import com.riffle.core.models.ServerType
import com.riffle.core.models.Source
import com.riffle.core.models.SourceType
import com.riffle.core.models.SourceUrl
import com.riffle.core.network.AbsApi
import com.riffle.core.network.NetworkLoginUser
import com.riffle.core.network.NetworkResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AbsTokenRefresherImplTest {

    private companion object {
        const val REQUEST_URL = "https://abs.example.com/api/libraries"
    }

    private fun source(id: String, type: SourceType = SourceType.ABS) = Source(
        id = id,
        url = SourceUrl.parse("https://abs.example.com")!!,
        isActive = true,
        insecureConnectionAllowed = false,
        username = "u",
        type = type,
        serverType = ServerType.AUDIOBOOKSHELF,
    )

    @Test
    fun `refresh persists and returns the new access token for the matching source`() = runTest {
        val storage = FakeTokenStorage(tokens = mutableMapOf("s1" to "stale"), refreshTokens = mutableMapOf("s1" to "rt-1"))
        val api = FakeAbsApi(onRefresh = { NetworkResult.Success(login("new-access", "rt-2")) })
        val refresher = AbsTokenRefresherImpl(repo(source("s1")), storage, api)

        val fresh = refresher.refresh(REQUEST_URL, "stale")

        assertEquals("new-access", fresh)
        assertEquals("new-access", storage.tokens["s1"], "the new access token must be persisted")
        assertEquals("rt-2", storage.refreshTokens["s1"], "the rotated refresh token must be persisted")
        assertEquals("rt-1", api.sentRefreshToken, "the stored refresh token must be sent to /auth/refresh")
    }

    @Test
    fun `refresh returns null for a request whose URL matches no known source`() = runTest {
        // No exact token match and no source owns the request URL: nothing to refresh, 401 stands.
        val storage = FakeTokenStorage(tokens = mutableMapOf("s1" to "other"), refreshTokens = mutableMapOf("s1" to "rt"))
        val refresher = AbsTokenRefresherImpl(repo(source("s1")), storage, FakeAbsApi())

        assertNull(refresher.refresh("https://unknown.example.org/api/libraries", "stale"))
    }

    @Test
    fun `refresh returns null when the source has no stored refresh token`() = runTest {
        val storage = FakeTokenStorage(tokens = mutableMapOf("s1" to "stale"), refreshTokens = mutableMapOf())
        val api = FakeAbsApi(onRefresh = { error("must not be called") })
        val refresher = AbsTokenRefresherImpl(repo(source("s1")), storage, api)

        assertNull(refresher.refresh(REQUEST_URL, "stale"))
    }

    @Test
    fun `refresh returns null and leaves tokens untouched when the server rejects the refresh`() = runTest {
        val storage = FakeTokenStorage(tokens = mutableMapOf("s1" to "stale"), refreshTokens = mutableMapOf("s1" to "rt"))
        val refresher = AbsTokenRefresherImpl(repo(source("s1")), storage, FakeAbsApi(onRefresh = { NetworkResult.Auth }))

        assertNull(refresher.refresh(REQUEST_URL, "stale"))
        assertEquals("stale", storage.tokens["s1"], "a rejected refresh must not overwrite the access token")
        assertEquals("rt", storage.refreshTokens["s1"])
    }

    @Test
    fun `a burst of concurrent 401s on the same stale token shares one refresh`() = runTest {
        // A token expiry 401s several fanned-out library requests at once, all with the same stale
        // token. They must coalesce into a single /auth/refresh and all receive the fresh token —
        // otherwise the first caller rotates the token and the losers spuriously surface Auth.
        val storage = FakeTokenStorage(tokens = mutableMapOf("s1" to "stale"), refreshTokens = mutableMapOf("s1" to "rt"))
        val gate = CompletableDeferred<Unit>()
        var refreshCalls = 0
        val api = object : AbsApi {
            override suspend fun login(baseUrl: String, username: String, password: String, insecureAllowed: Boolean) = NetworkResult.Auth
            override suspend fun refresh(baseUrl: String, refreshToken: String, insecureAllowed: Boolean): NetworkResult<NetworkLoginUser> {
                refreshCalls += 1
                gate.await()
                return NetworkResult.Success(login("fresh", "rt-2"))
            }
        }
        val refresher = AbsTokenRefresherImpl(repo(source("s1")), storage, api)

        val jobs = (1..5).map { async { refresher.refresh(REQUEST_URL, "stale") } }
        testScheduler.advanceUntilIdle()
        gate.complete(Unit)
        val results = jobs.awaitAll()

        assertEquals(1, refreshCalls, "concurrent 401s must coalesce into one /auth/refresh")
        assertTrue(results.all { it == "fresh" }, "every coalesced caller must receive the fresh token")
    }

    @Test
    fun `refresh ignores non-ABS sources`() = runTest {
        val storage = FakeTokenStorage(tokens = mutableMapOf("s1" to "stale"), refreshTokens = mutableMapOf("s1" to "rt"))
        val refresher = AbsTokenRefresherImpl(repo(source("s1", type = SourceType.LOCAL_FILES)), storage, FakeAbsApi())

        assertNull(refresher.refresh(REQUEST_URL, "stale"))
    }

    @Test
    fun `a straggler whose token was already rotated gets the fresh stored token without re-refreshing`() = runTest {
        // An earlier refresh already rotated s1's token to "fresh"; a slow request that still carried the
        // old "stale" bearer now 401s. The stale token matches no source, but the request URL does — so
        // the already-fresh stored token is handed back (and /auth/refresh is NOT hit a second time).
        val storage = FakeTokenStorage(tokens = mutableMapOf("s1" to "fresh"), refreshTokens = mutableMapOf("s1" to "rt"))
        val api = FakeAbsApi(onRefresh = { error("a straggler must not trigger another /auth/refresh") })
        val refresher = AbsTokenRefresherImpl(repo(source("s1")), storage, api)

        assertEquals("fresh", refresher.refresh(REQUEST_URL, "stale"))
        assertNull(api.sentRefreshToken, "the already-rotated token must be reused, not refreshed again")
    }

    @Test
    fun `a refresh that throws settles coalesced awaiters instead of hanging them`() = runTest {
        // doRefresh can throw (keychain / DAO access). The owner must settle the shared deferred before
        // unwinding, or the whole coalesced burst parked on await() would hang forever.
        val storage = FakeTokenStorage(tokens = mutableMapOf("s1" to "stale"), refreshTokens = mutableMapOf("s1" to "rt"))
        val gate = CompletableDeferred<Unit>()
        var refreshCalls = 0
        val api = object : AbsApi {
            override suspend fun login(baseUrl: String, username: String, password: String, insecureAllowed: Boolean) = NetworkResult.Auth
            override suspend fun refresh(baseUrl: String, refreshToken: String, insecureAllowed: Boolean): NetworkResult<NetworkLoginUser> {
                refreshCalls += 1
                gate.await()
                error("boom")
            }
        }
        val refresher = AbsTokenRefresherImpl(repo(source("s1")), storage, api)

        val jobs = (1..5).map { async { runCatching { refresher.refresh(REQUEST_URL, "stale") } } }
        testScheduler.advanceUntilIdle()
        gate.complete(Unit)
        val results = jobs.awaitAll()

        assertEquals(1, refreshCalls, "concurrent 401s must coalesce into one /auth/refresh")
        assertTrue(
            results.count { it.isSuccess && it.getOrNull() == null } >= 4,
            "every coalesced awaiter must resume with null rather than hang when the owner throws",
        )
    }

    private fun login(access: String, refresh: String?) =
        NetworkLoginUser(userId = "u", token = access, username = "n", refreshToken = refresh)

    private fun repo(vararg sources: Source) = object : SourceRepository {
        override fun observeAll(): Flow<List<Source>> = flowOf(sources.toList())
        override suspend fun getActive(): Source? = sources.firstOrNull()
        override suspend fun commit(pending: PendingSource, hiddenLibraryIds: Set<String>): CommitSourceResult =
            CommitSourceResult.Failure(IllegalStateException("unused"))
        override suspend fun setActive(sourceId: String) {}
        override suspend fun remove(sourceId: String) {}
        override suspend fun getSourceVersion(sourceId: String): String? = null
    }

    private class FakeTokenStorage(
        val tokens: MutableMap<String, String>,
        val refreshTokens: MutableMap<String, String>,
    ) : TokenStorage {
        override suspend fun saveToken(sourceId: String, token: String) {
            tokens[sourceId] = token
        }
        override suspend fun getToken(sourceId: String): String? = tokens[sourceId]
        override suspend fun deleteToken(sourceId: String) {
            tokens.remove(sourceId)
        }
        override suspend fun saveRefreshToken(sourceId: String, refreshToken: String) {
            refreshTokens[sourceId] = refreshToken
        }
        override suspend fun getRefreshToken(sourceId: String): String? = refreshTokens[sourceId]
        override suspend fun deleteRefreshToken(sourceId: String) {
            refreshTokens.remove(sourceId)
        }
    }

    private class FakeAbsApi(
        private val onRefresh: () -> NetworkResult<NetworkLoginUser> = { NetworkResult.Auth },
    ) : AbsApi {
        var sentRefreshToken: String? = null
        override suspend fun login(baseUrl: String, username: String, password: String, insecureAllowed: Boolean): NetworkResult<NetworkLoginUser> =
            NetworkResult.Auth
        override suspend fun refresh(baseUrl: String, refreshToken: String, insecureAllowed: Boolean): NetworkResult<NetworkLoginUser> {
            sentRefreshToken = refreshToken
            return onRefresh()
        }
    }
}
