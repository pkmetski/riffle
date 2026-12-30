package com.riffle.core.network

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AbsOpenIdClientTest {

    private val requests = mutableListOf<HttpRequestData>()

    private fun client(handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData): AbsOpenIdClient {
        val engine = MockEngine { request ->
            requests += request
            handler(request)
        }
        return AbsOpenIdClient(HttpClient(engine) { install(ContentNegotiation) { json(RIFFLE_JSON) } })
    }

    private fun MockRequestHandleScope.json(body: String, status: HttpStatusCode = HttpStatusCode.OK) =
        respond(ByteReadChannel(body), status, jsonHeaders())

    private fun MockRequestHandleScope.text(body: String, status: HttpStatusCode) =
        respond(ByteReadChannel(body), status, headersOf(HttpHeaders.ContentType, "text/plain"))

    private fun MockRequestHandleScope.redirectToProvider() = respond(
        ByteReadChannel(""),
        HttpStatusCode.Found,
        headersOf(
            HttpHeaders.Location to listOf(PROVIDER_URL),
            HttpHeaders.SetCookie to listOf("connect.sid=abc; Path=/; HttpOnly", "auth_method=openid; Path=/"),
        ),
    )

    @Test
    fun signInOptionsReadOpenIdOnlyServer() = runTest {
        val api = client {
            json("""{"serverVersion":"3.0.0","authMethods":["openid"],"authFormData":{"authOpenIDButtonText":"Login with SSO","authOpenIDAutoLaunch":true}}""")
        }

        val options = assertIs<NetworkResult.Success<NetworkAbsSignInOptions>>(api.getSignInOptions(BASE_URL, false)).value

        assertEquals(NetworkAbsSignInOptions(passwordLogin = false, openIdLogin = true, openIdButtonText = "Login with SSO"), options)
        assertEquals("$BASE_URL/status", requests.single().url.toString())
    }

    @Test
    fun signInOptionsDefaultToPasswordWhenServerPredatesAuthMethods() = runTest {
        val api = client { json("""{"serverVersion":"2.26.0"}""") }

        val options = assertIs<NetworkResult.Success<NetworkAbsSignInOptions>>(api.getSignInOptions(BASE_URL, false)).value

        assertEquals(NetworkAbsSignInOptions(passwordLogin = true, openIdLogin = false, openIdButtonText = null), options)
    }

    @Test
    fun beginLoginReturnsProviderUrlWithoutFollowingTheRedirect() = runTest {
        val api = client { redirectToProvider() }

        val session = assertIs<AbsOpenIdBegin.Started>(
            api.beginLogin(BASE_URL, REDIRECT_URI, "challenge-1", "state-1", false),
        ).session

        assertEquals(PROVIDER_URL, session.authorizationUrl)
        val start = requests.single()
        assertEquals("/auth/openid", start.url.encodedPath)
        assertEquals("code", start.url.parameters["response_type"])
        assertEquals(REDIRECT_URI, start.url.parameters["redirect_uri"])
        assertEquals("challenge-1", start.url.parameters["code_challenge"])
        assertEquals("S256", start.url.parameters["code_challenge_method"])
        assertEquals("state-1", start.url.parameters["state"])
    }

    @Test
    fun completeSendsTheLoginCookiesAndVerifierAndParsesTokens() = runTest {
        val api = client { request ->
            when (request.url.encodedPath) {
                "/auth/openid" -> redirectToProvider()
                "/auth/openid/callback" -> json("""{"user":{"id":"u-1","username":"reader","accessToken":"access-1","refreshToken":"refresh-1"}}""")
                else -> error("unexpected ${request.url}")
            }
        }
        val session = assertIs<AbsOpenIdBegin.Started>(
            api.beginLogin(BASE_URL, REDIRECT_URI, "challenge-1", "state-1", false),
        ).session

        val user = assertIs<NetworkResult.Success<NetworkLoginUser>>(session.complete("code-1", "state-1", "verifier-1")).value

        assertEquals(NetworkLoginUser(userId = "u-1", token = "access-1", username = "reader", refreshToken = "refresh-1"), user)
        val callback = requests.last()
        assertEquals("code-1", callback.url.parameters["code"])
        assertEquals("state-1", callback.url.parameters["state"])
        assertEquals("verifier-1", callback.url.parameters["code_verifier"])
        val cookie = callback.headers[HttpHeaders.Cookie].orEmpty()
        assertTrue("connect.sid=abc" in cookie, "callback must carry the session cookie, got '$cookie'")
        assertTrue("auth_method=openid" in cookie, "callback must carry the auth_method cookie, got '$cookie'")
    }

    @Test
    fun eachLoginKeepsItsOwnCookies() = runTest {
        val api = client { request ->
            when (request.url.encodedPath) {
                "/auth/openid" -> redirectToProvider()
                else -> json("""{"user":{"id":"u-1","username":"reader","accessToken":"a"}}""")
            }
        }
        assertIs<AbsOpenIdBegin.Started>(api.beginLogin(BASE_URL, REDIRECT_URI, "c", "s1", false))

        api.beginLogin(BASE_URL, REDIRECT_URI, "c", "s2", false)

        assertNull(requests.last().headers[HttpHeaders.Cookie])
    }

    @Test
    fun unlistedRedirectUriSurfacesTheServerMessage() = runTest {
        val api = client { text("Invalid redirect_uri", HttpStatusCode.BadRequest) }

        val result = api.beginLogin(BASE_URL, "other://oauth", "c", "s", false)

        assertEquals(AbsOpenIdBegin.RedirectNotAllowed("Invalid redirect_uri"), result)
    }

    @Test
    fun otherBadRequestIsAPlainFailure() = runTest {
        val api = client { text("Missing code_challenge", HttpStatusCode.BadRequest) }

        val result = api.beginLogin(BASE_URL, REDIRECT_URI, "c", "s", false)

        assertEquals(AbsOpenIdBegin.Failed(NetworkResult.ServerError(400, "Missing code_challenge")), result)
    }

    @Test
    fun callbackWithoutSessionSurfacesTheServerMessage() = runTest {
        val api = client { request ->
            when (request.url.encodedPath) {
                "/auth/openid" -> redirectToProvider()
                else -> text("No session", HttpStatusCode.BadRequest)
            }
        }
        val session = assertIs<AbsOpenIdBegin.Started>(api.beginLogin(BASE_URL, REDIRECT_URI, "c", "s", false)).session

        assertEquals(NetworkResult.ServerError(400, "No session"), session.complete("code", "s", "v"))
    }

    @Test
    fun callbackWithoutAccessTokenIsAnAuthFailure() = runTest {
        val api = client { request ->
            when (request.url.encodedPath) {
                "/auth/openid" -> redirectToProvider()
                else -> json("""{"user":{"id":"u-1","username":"reader"}}""")
            }
        }
        val session = assertIs<AbsOpenIdBegin.Started>(api.beginLogin(BASE_URL, REDIRECT_URI, "c", "s", false)).session

        assertEquals(NetworkResult.Auth, session.complete("code", "s", "v"))
    }

    @Test
    fun relativeLocationsResolveAgainstTheServer() {
        assertEquals("https://abs.example.com/login?x=1", resolveLocation("https://abs.example.com/audiobookshelf", "/login?x=1"))
        assertEquals("https://abs.example.com:8443/abs/login", resolveLocation("https://abs.example.com:8443/abs", "login"))
        assertEquals(PROVIDER_URL, resolveLocation("https://abs.example.com", PROVIDER_URL))
    }

    private companion object {
        const val REDIRECT_URI = "riffle://oauth"
        const val PROVIDER_URL = "https://idp.example.com/authorize?client_id=abs&state=s"
    }
}
