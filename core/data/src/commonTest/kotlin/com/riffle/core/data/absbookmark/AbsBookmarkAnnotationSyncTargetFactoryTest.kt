package com.riffle.core.data.absbookmark

import com.riffle.core.data.AnnotationFilenames
import com.riffle.core.domain.AbsWebSourceDescriptor
import com.riffle.core.domain.TokenStorage
import com.riffle.core.models.ServerType
import com.riffle.core.models.Source
import com.riffle.core.models.SourceType
import com.riffle.core.models.SourceUrl
import com.riffle.core.network.AbsBookmarkApi
import com.riffle.core.network.NetworkAbsBookmark
import com.riffle.core.network.NetworkResult
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class AbsBookmarkAnnotationSyncTargetFactoryTest {

    private val tokenStorage = InMemoryTokenStorage().apply {
        savedTokens["source-1"] = "token-abc"
    }
    private val api = NoopApi
    private val factory = AbsBookmarkAnnotationSyncTargetFactory(api, tokenStorage)

    private fun source(
        username: String,
        type: SourceType = SourceType.ABS,
        serverType: ServerType = ServerType.AUDIOBOOKSHELF,
        absUserId: String? = "abs-user-1",
        id: String = "source-1",
    ) = Source(
        id = id,
        url = SourceUrl.parse("http://abs.local")!!,
        isActive = true,
        insecureConnectionAllowed = false,
        username = username,
        type = type,
        serverType = serverType,
        absUserId = absUserId,
    )

    @Test
    fun `create returns a target for any valid ABS username`() = runTest {
        assertNotNull(factory.create(source(username = "alice")))
        assertNotNull(factory.create(source(username = "bob")))
        assertNotNull(factory.create(source(username = "")))
        assertNotNull(factory.create(source(username = "plamen")))
        assertNotNull(factory.create(source(username = "test")))
    }

    @Test
    fun `create returns null for non-ABS source`() = runTest {
        assertNull(factory.create(source(username = "alice", type = SourceType.LOCAL_FILES)))
    }

    @Test
    fun `create returns null when absUserId is missing`() = runTest {
        assertNull(factory.create(source(username = "alice", absUserId = null)))
        assertNull(factory.create(source(username = "alice", absUserId = "  ")))
    }

    @Test
    fun `create returns null when the source has no stored token`() = runTest {
        assertNull(factory.create(source(username = "alice", id = "no-token-source")))
    }

    @Test
    fun targetSendsTheTokenStoredAtCallTimeAfterARefresh() = runTest {
        val api = TokenRecordingApi()
        val target = assertNotNull(AbsBookmarkAnnotationSyncTargetFactory(api, tokenStorage).create(source(username = "alice")))
        tokenStorage.saveToken("source-1", "token-after-refresh")

        target.list(NAMESPACE, "item-1")
        target.write(NAMESPACE, "item-1", AnnotationFilenames.forDevice(DEVICE_ID), "[]")

        assertEquals(setOf("token-after-refresh"), api.tokens.toSet())
    }

    @Test
    fun targetFailsCleanlyOnceTheSourceHasNoToken() = runTest {
        val target = assertNotNull(factory.create(source(username = "alice")))
        tokenStorage.deleteToken("source-1")

        assertFailsWith<AbsBookmarkTargetException> { target.list(NAMESPACE, "item-1") }
    }

    private companion object {
        const val NAMESPACE = AbsWebSourceDescriptor.ABS_NAMESPACE_PREFIX + "abs-user-1"
        const val DEVICE_ID = "3f2504e0-4f89-11d3-9a0c-0305e82c3301"
    }
}

private class InMemoryTokenStorage : TokenStorage {
    val savedTokens: MutableMap<String, String> = mutableMapOf()
    override suspend fun saveToken(sourceId: String, token: String) {
        savedTokens[sourceId] = token
    }
    override suspend fun getToken(sourceId: String): String? = savedTokens[sourceId]
    override suspend fun deleteToken(sourceId: String) {
        savedTokens.remove(sourceId)
    }
}

private class TokenRecordingApi : AbsBookmarkApi {
    val tokens = mutableListOf<String>()
    override suspend fun createBookmark(
        baseUrl: String, itemId: String, timeSec: Int, title: String, token: String, insecureAllowed: Boolean,
    ): NetworkResult<NetworkAbsBookmark> = NoopApi.createBookmark(baseUrl, itemId, timeSec, title, token.also(tokens::add), insecureAllowed)
    override suspend fun updateBookmark(
        baseUrl: String, itemId: String, timeSec: Int, title: String, token: String, insecureAllowed: Boolean,
    ): NetworkResult<NetworkAbsBookmark> = NoopApi.updateBookmark(baseUrl, itemId, timeSec, title, token.also(tokens::add), insecureAllowed)
    override suspend fun deleteBookmark(
        baseUrl: String, itemId: String, timeSec: Int, token: String, insecureAllowed: Boolean,
    ): NetworkResult<NetworkAbsBookmark> = NoopApi.deleteBookmark(baseUrl, itemId, timeSec, token.also(tokens::add), insecureAllowed)
    override suspend fun listBookmarks(
        baseUrl: String, token: String, insecureAllowed: Boolean,
    ): NetworkResult<List<NetworkAbsBookmark>> = NoopApi.listBookmarks(baseUrl, token.also(tokens::add), insecureAllowed)
}

private object NoopApi : AbsBookmarkApi {
    override suspend fun createBookmark(
        baseUrl: String, itemId: String, timeSec: Int, title: String, token: String, insecureAllowed: Boolean,
    ): NetworkResult<NetworkAbsBookmark> = NetworkResult.Success(NetworkAbsBookmark(itemId, title, timeSec, 0L))
    override suspend fun updateBookmark(
        baseUrl: String, itemId: String, timeSec: Int, title: String, token: String, insecureAllowed: Boolean,
    ): NetworkResult<NetworkAbsBookmark> = NetworkResult.Success(NetworkAbsBookmark(itemId, title, timeSec, 0L))
    override suspend fun deleteBookmark(
        baseUrl: String, itemId: String, timeSec: Int, token: String, insecureAllowed: Boolean,
    ): NetworkResult<NetworkAbsBookmark> = NetworkResult.Success(NetworkAbsBookmark(itemId, "", timeSec, 0L))
    override suspend fun listBookmarks(
        baseUrl: String, token: String, insecureAllowed: Boolean,
    ): NetworkResult<List<NetworkAbsBookmark>> = NetworkResult.Success(emptyList())
}
