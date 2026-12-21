package com.riffle.core.network

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AbsApiClientRefreshTest {

    private fun client(engine: MockEngine) =
        HttpClient(engine) { install(ContentNegotiation) { json(RIFFLE_JSON) } }

    @Test
    fun `a 401 refreshes the token and replays the request with the new bearer`() = runTest {
        // ABS 3 access tokens are short-lived JWTs: the first call 401s on the stale token, the
        // refresher mints a fresh one, and the exact same request is replayed transparently.
        val seenAuth = mutableListOf<String?>()
        var calls = 0
        val engine = MockEngine { request ->
            seenAuth += request.headers[HttpHeaders.Authorization]
            calls += 1
            if (calls == 1) {
                respond(ByteReadChannel("Unauthorized"), HttpStatusCode.Unauthorized, jsonHeaders())
            } else {
                respond(ByteReadChannel("""{"libraries":[]}"""), HttpStatusCode.OK, jsonHeaders())
            }
        }
        val api = AbsApiClient(client(engine)) {
            AbsTokenRefresher { _, stale -> if (stale == "stale") "fresh" else null }
        }

        val result = api.getLibraries(BASE_URL, "stale", false)

        assertTrue(result is NetworkResult.Success, "a refreshed retry must succeed, got $result")
        assertEquals(listOf<String?>("Bearer stale", "Bearer fresh"), seenAuth)
    }

    @Test
    fun `a 401 with no available refresh surfaces as Auth without a second attempt`() = runTest {
        var calls = 0
        val engine = MockEngine { _ ->
            calls += 1
            respond(ByteReadChannel("Unauthorized"), HttpStatusCode.Unauthorized, jsonHeaders())
        }
        val api = AbsApiClient(client(engine)) { AbsTokenRefresher { _, _ -> null } }

        val result = api.getLibraries(BASE_URL, "stale", false)

        assertTrue(result is NetworkResult.Auth, "a failed refresh must leave the original 401, got $result")
        assertEquals(1, calls, "a null refresh must not replay the request")
    }

    @Test
    fun `a successful call is never retried`() = runTest {
        var calls = 0
        val engine = MockEngine { _ ->
            calls += 1
            respond(ByteReadChannel("""{"libraries":[]}"""), HttpStatusCode.OK, jsonHeaders())
        }
        var refresherInvoked = false
        val api = AbsApiClient(client(engine)) {
            AbsTokenRefresher { _, _ ->
                refresherInvoked = true
                null
            }
        }

        api.getLibraries(BASE_URL, "tok", false)

        assertEquals(1, calls)
        assertTrue(!refresherInvoked, "the refresher must not run when the token is still valid")
    }

    @Test
    fun `refresh sends the refresh token header and parses the rotated tokens from the body`() = runTest {
        var sentRefreshHeader: String? = null
        val engine = MockEngine { request ->
            sentRefreshHeader = request.headers["x-refresh-token"]
            respond(
                ByteReadChannel("""{"user":{"id":"u-1","username":"n","accessToken":"new-access","refreshToken":"rotated"}}"""),
                HttpStatusCode.OK,
                jsonHeaders(),
            )
        }
        val api = AbsApiClient(client(engine))

        val result = api.refresh(BASE_URL, "old-refresh", false)

        assertTrue(result is NetworkResult.Success, "got $result")
        assertEquals("new-access", (result as NetworkResult.Success).value.token)
        assertEquals("rotated", result.value.refreshToken)
        assertEquals("old-refresh", sentRefreshHeader)
    }

    @Test
    fun `refresh keeps the old refresh token when the server does not rotate it`() = runTest {
        val engine = MockEngine { _ ->
            respond(
                ByteReadChannel("""{"user":{"id":"u","username":"n","accessToken":"a"}}"""),
                HttpStatusCode.OK,
                jsonHeaders(),
            )
        }
        val api = AbsApiClient(client(engine))

        val result = api.refresh(BASE_URL, "keep-me", false)

        assertEquals("keep-me", (result as NetworkResult.Success).value.refreshToken)
    }

    @Test
    fun `refresh surfaces Auth when the refresh token is rejected`() = runTest {
        val engine = MockEngine { _ -> respond(ByteReadChannel("Unauthorized"), HttpStatusCode.Unauthorized, jsonHeaders()) }
        val api = AbsApiClient(client(engine))

        assertTrue(api.refresh(BASE_URL, "expired", false) is NetworkResult.Auth)
    }

    @Test
    fun `a 401 on the one-shot multipart upload is not replayed with a consumed body`() = runTest {
        // The upload body is a one-shot streamed channel; replaying it after a refresh would resend a
        // truncated body. The interceptor must surface the 401 (one call, no replay) for uploads.
        var calls = 0
        var refresherInvoked = false
        val engine = MockEngine { _ ->
            calls += 1
            respond(ByteReadChannel("Unauthorized"), HttpStatusCode.Unauthorized, jsonHeaders())
        }
        val api = AbsApiClient(client(engine)) {
            AbsTokenRefresher { _, _ ->
                refresherInvoked = true
                "fresh"
            }
        }

        val result = api.uploadBook(
            BASE_URL,
            "lib",
            NetworkUploadMetadata(title = "t", author = "a"),
            listOf(NetworkUploadPart("f.epub", "application/epub+zip", 3L) { ByteReadChannel("abc") }),
            "stale",
            false,
        )

        assertTrue(result is NetworkResult.Auth, "a non-replayable upload 401 must surface as Auth, got $result")
        assertEquals(1, calls, "the one-shot upload must not be replayed")
        assertTrue(!refresherInvoked, "the upload must skip the refresh-and-replay path entirely")
    }

    @Test
    fun `login requests return-tokens and captures the refresh token from the body`() = runTest {
        var returnTokensHeader: String? = null
        val engine = MockEngine { request ->
            returnTokensHeader = request.headers["x-return-tokens"]
            respond(
                ByteReadChannel("""{"user":{"id":"u","username":"admin","accessToken":"acc","refreshToken":"login-refresh"}}"""),
                HttpStatusCode.OK,
                jsonHeaders(),
            )
        }
        val api = AbsApiClient(client(engine))

        val result = api.login(BASE_URL, "admin", "pw", false)

        assertEquals("login-refresh", (result as NetworkResult.Success).value.refreshToken)
        assertEquals("true", returnTokensHeader, "login must opt into body-returned tokens on the mobile path")
    }

    @Test
    fun `a non-refreshable 401 on a body-decoding endpoint classifies as Auth not a parse error`() = runTest {
        // ABS answers 401 with a plain-text "Unauthorized" body. Without throwIfUnsuccessful, decoding
        // that into the endpoint's DTO throws a serialization error that misclassifies as Unknown and
        // never raises the re-auth banner. Each of these endpoints must surface Auth on a stale token.
        val engine = MockEngine { _ -> respond(ByteReadChannel("Unauthorized"), HttpStatusCode.Unauthorized, jsonHeaders()) }
        val api = AbsApiClient(client(engine)) { AbsTokenRefresher { _, _ -> null } }

        val results = listOf(
            "getSeries" to api.getSeries(BASE_URL, "lib", "tok", false),
            "getCollections" to api.getCollections(BASE_URL, "lib", "tok", false),
            "searchLibrary" to api.searchLibrary(BASE_URL, "lib", "q", 10, "tok", false),
            "getRecentlyAdded" to api.getRecentlyAddedLibraryItems(BASE_URL, "lib", 10, "tok", false),
            "getItem" to api.getItem(BASE_URL, "item", "tok", false),
            "listBookmarks" to api.listBookmarks(BASE_URL, "tok", false),
        )

        results.forEach { (name, result) ->
            assertTrue(result is NetworkResult.Auth, "$name must classify a 401 as Auth, got $result")
        }
    }

    @Test
    fun `login yields a null refresh token when the body omits it`() = runTest {
        val engine = MockEngine { _ ->
            respond(
                ByteReadChannel("""{"user":{"id":"u","username":"admin","accessToken":"acc"}}"""),
                HttpStatusCode.OK,
                jsonHeaders(),
            )
        }
        val api = AbsApiClient(client(engine))

        assertNull((api.login(BASE_URL, "admin", "pw", false) as NetworkResult.Success).value.refreshToken)
    }
}
