package com.riffle.core.network

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AbsApiClientTest {

    @Test
    fun `login success returns user id and token`() = runTest {
        val (_, client) = mockAbsClient(
            """{"user":{"id":"user-123","username":"admin","token":"tok-abc"}}""" to HttpStatusCode.OK,
        )
        val result = client.login(BASE_URL, "admin", "secret", false)
        assertTrue(result is NetworkResult.Success)
        val success = result as NetworkResult.Success
        assertEquals(success.value.userId, "user-123")
        assertEquals(success.value.token, "tok-abc")
    }

    @Test
    fun `login parses ABS 3 accessToken when legacy token field is absent`() = runTest {
        // ABS 3.0.0 removed legacy per-user `user.token` and returns a JWT as `user.accessToken`.
        // The login response also carries many extra fields (mediaProgress, permissions, …) that
        // must be ignored. Regression for the v3 "re-auth fails to parse" bug.
        val (_, client) = mockAbsClient(
            """{"user":{"id":"user-123","username":"admin","token":null,"accessToken":"jwt-xyz",""" +
                """"mediaProgress":[],"permissions":{"download":true}}}""" to HttpStatusCode.OK,
        )
        val result = client.login(BASE_URL, "admin", "secret", false)
        assertTrue(result is NetworkResult.Success)
        assertEquals("jwt-xyz", (result as NetworkResult.Success).value.token)
    }

    @Test
    fun `login prefers accessToken over legacy token when both present`() = runTest {
        val (_, client) = mockAbsClient(
            """{"user":{"id":"u","username":"admin","token":"legacy","accessToken":"jwt-new"}}""" to HttpStatusCode.OK,
        )
        val result = client.login(BASE_URL, "admin", "secret", false)
        assertEquals("jwt-new", (result as NetworkResult.Success).value.token)
    }

    @Test
    fun `login with neither token nor accessToken surfaces as Auth`() = runTest {
        val (_, client) = mockAbsClient(
            """{"user":{"id":"u","username":"admin"}}""" to HttpStatusCode.OK,
        )
        val result = client.login(BASE_URL, "admin", "secret", false)
        assertTrue(result is NetworkResult.Auth)
    }

    @Test
    fun `login request sends username and password in body`() = runTest {
        var capturedBody = ""
        val engine = MockEngine { request ->
            capturedBody = request.body.toByteArray().decodeToString()
            respond("""{"user":{"id":"u","username":"admin","token":"t"}}""", HttpStatusCode.OK, jsonHeaders())
        }
        val client = AbsApiClient(HttpClient(engine) { install(ContentNegotiation) { json(RIFFLE_JSON) } })
        client.login(BASE_URL, "admin", "s3cret", false)
        assertTrue(capturedBody.contains("\"username\":\"admin\""))
        assertTrue(capturedBody.contains("\"password\":\"s3cret\""))
        assertEquals(engine.requestHistory[0].url.encodedPath, "/login")
    }

    @Test
    fun `login 401 returns WrongCredentials`() = runTest {
        val (_, client) = mockAbsClient("" to HttpStatusCode.Unauthorized)
        val result = client.login(BASE_URL, "admin", "wrong", false)
        assertTrue(result is NetworkResult.Auth)
    }

    @Test
    fun `login unreachable host returns NetworkError`() = runTest {
        val client = offlineAbsClient()
        val result = client.login("http://127.0.0.1:1", "admin", "pass", false)
        assertTrue(result is NetworkResult.Offline)
    }

    // ABS exposes its version on the unauthenticated /status endpoint as `serverVersion`.
    // The /api/server-info path used previously does not exist (returns 404 even with a valid token).
    @Test
    fun `getServerInfo hits status and parses serverVersion`() = runTest {
        val (engine, client) = mockAbsClient(
            """{"app":"audiobookshelf","serverVersion":"2.35.1","isInit":true,"language":"en-us"}""" to HttpStatusCode.OK,
        )
        val version = client.getServerInfo(BASE_URL, "tok", false)
        assertEquals(version, "2.35.1")
        assertEquals(engine.requestHistory[0].url.encodedPath, "/status")
    }

    @Test
    fun `getServerInfo returns null on 404`() = runTest {
        val (_, client) = mockAbsClient("" to HttpStatusCode.NotFound)
        val version = client.getServerInfo(BASE_URL, "tok", false)
        assertEquals(null, version)
    }

    // getCurrentUserId must not drag the 15 MB /api/me body (full bookmarks array on ABS 3): the
    // lightweight /api/me/progress entries carry userId. Only an empty/absent progress list falls
    // back to /api/me for the id.
    @Test
    fun `getCurrentUserId reads the id from the lightweight me-progress endpoint`() = runTest {
        val (engine, client) = mockAbsClient(
            """{"mediaProgress":[{"libraryItemId":"i","userId":"u-9"}]}""" to HttpStatusCode.OK,
        )
        val id = client.getCurrentUserId(BASE_URL, "tok", false)
        assertEquals("u-9", id)
        assertEquals("/api/me/progress", engine.requestHistory[0].url.encodedPath)
        assertEquals(1, engine.requestHistory.size)
    }

    @Test
    fun `getCurrentUserId falls back to api me when progress carries no entries`() = runTest {
        val (engine, client) = mockAbsClient(
            """{"mediaProgress":[]}""" to HttpStatusCode.OK,
            """{"id":"u-42","mediaProgress":[]}""" to HttpStatusCode.OK,
        )
        val id = client.getCurrentUserId(BASE_URL, "tok", false)
        assertEquals("u-42", id)
        assertEquals("/api/me/progress", engine.requestHistory[0].url.encodedPath)
        assertEquals("/api/me", engine.requestHistory[1].url.encodedPath)
    }
}
