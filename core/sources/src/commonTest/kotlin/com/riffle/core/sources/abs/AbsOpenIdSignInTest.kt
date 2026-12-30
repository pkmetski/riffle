package com.riffle.core.sources.abs

import com.riffle.core.models.InsecureConnectionType
import com.riffle.core.models.ServerType
import com.riffle.core.models.SourceType
import com.riffle.core.models.SourceUrl
import com.riffle.core.network.AbsLibraryApi
import com.riffle.core.network.AbsOpenIdApi
import com.riffle.core.network.AbsOpenIdBegin
import com.riffle.core.network.AbsOpenIdSession
import com.riffle.core.network.NetworkAbsSignInOptions
import com.riffle.core.network.NetworkLibrary
import com.riffle.core.network.NetworkLoginUser
import com.riffle.core.network.NetworkOfflineException
import com.riffle.core.network.NetworkResult
import com.riffle.core.sources.auth.BrowserAuthLauncher
import com.riffle.core.sources.auth.BrowserAuthResult
import com.riffle.core.sources.auth.OpenIdSignInResult
import com.riffle.core.sources.auth.Pkce
import com.riffle.core.sources.auth.SignInOptions
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AbsOpenIdSignInTest {

    private val url = SourceUrl.parse("https://abs.example.com")!!
    private val user = NetworkLoginUser(userId = "u-1", token = "access-1", username = "reader", refreshToken = "refresh-1")

    private class FakeSession(
        private val result: NetworkResult<NetworkLoginUser>,
    ) : AbsOpenIdSession {
        override val authorizationUrl = "https://idp.example.com/authorize"
        var completedWith: Triple<String, String, String>? = null
        var closed = false
        override suspend fun complete(code: String, state: String, codeVerifier: String): NetworkResult<NetworkLoginUser> {
            completedWith = Triple(code, state, codeVerifier)
            return result
        }
        override fun close() {
            closed = true
        }
    }

    private class FakeOpenIdApi(
        var options: NetworkResult<NetworkAbsSignInOptions> = NetworkResult.Success(NetworkAbsSignInOptions(false, true, "Login with SSO")),
        var begin: (FakeSession) -> AbsOpenIdBegin = { AbsOpenIdBegin.Started(it) },
        val session: FakeSession,
    ) : AbsOpenIdApi {
        var redirectUri: String? = null
        var challenge: String? = null
        var state: String? = null
        override suspend fun getSignInOptions(baseUrl: String, insecureAllowed: Boolean) = options
        override suspend fun beginLogin(
            baseUrl: String,
            redirectUri: String,
            codeChallenge: String,
            state: String,
            insecureAllowed: Boolean,
        ): AbsOpenIdBegin {
            this.redirectUri = redirectUri
            this.challenge = codeChallenge
            this.state = state
            return begin(session)
        }
    }

    private class FakeLibraryApi(private val result: NetworkResult<List<NetworkLibrary>>) : AbsLibraryApi {
        var token: String? = null
        override suspend fun getLibraries(baseUrl: String, token: String, insecureAllowed: Boolean): NetworkResult<List<NetworkLibrary>> {
            this.token = token
            return result
        }
        override suspend fun getLibraryItems(baseUrl: String, libraryId: String, token: String, insecureAllowed: Boolean) =
            throw NotImplementedError()
        override suspend fun getSeries(baseUrl: String, libraryId: String, token: String, insecureAllowed: Boolean) =
            throw NotImplementedError()
        override suspend fun getCollections(baseUrl: String, libraryId: String, token: String, insecureAllowed: Boolean) =
            throw NotImplementedError()
    }

    private val books = NetworkLibrary("L1", "Ebooks", "book", audiobooksOnly = false)
    private val podcasts = NetworkLibrary("L2", "Podcasts", "podcast", audiobooksOnly = false)

    private fun signIn(
        api: FakeOpenIdApi,
        libraries: FakeLibraryApi = FakeLibraryApi(NetworkResult.Success(listOf(books, podcasts))),
        browser: BrowserAuthLauncher,
    ) = AbsOpenIdSignIn(api, libraries, browser, randomBytes = { size -> ByteArray(size) { it.toByte() } })

    private fun redirectingBrowser(query: (state: String) -> String) = BrowserAuthLauncher { _, redirectUri, state ->
        BrowserAuthResult.Redirect("$redirectUri?${query(state)}")
    }

    @Test
    fun successfulSignInReturnsAPendingAudiobookshelfSourceWithBothTokens() = runTest {
        val session = FakeSession(NetworkResult.Success(user))
        val api = FakeOpenIdApi(session = session)
        val libraries = FakeLibraryApi(NetworkResult.Success(listOf(books, podcasts)))
        var openedUrl: String? = null
        val browser = BrowserAuthLauncher { authorizationUrl, redirectUri, state ->
            openedUrl = authorizationUrl
            BrowserAuthResult.Redirect("$redirectUri?code=code-1&state=$state")
        }

        val result = signIn(api, libraries, browser).signIn(url, insecureAllowed = false, expectedUserId = null)

        val pending = assertIs<OpenIdSignInResult.Success>(result).pending
        assertEquals("https://idp.example.com/authorize", openedUrl)
        assertEquals(AbsOpenIdSignIn.REDIRECT_URI, api.redirectUri)
        assertEquals("u-1", pending.userId)
        assertEquals("reader", pending.username)
        assertEquals("access-1", pending.token)
        assertEquals("refresh-1", pending.refreshToken)
        assertEquals("", pending.password)
        assertEquals(ServerType.AUDIOBOOKSHELF, pending.serverType)
        assertEquals(SourceType.ABS, pending.sourceType)
        assertEquals(listOf("L1"), pending.libraries.map { it.id })
        assertEquals("access-1", libraries.token)
        assertTrue(session.closed)
    }

    @Test
    fun codeExchangeUsesTheVerifierBehindTheChallengeSentToTheServer() = runTest {
        val session = FakeSession(NetworkResult.Success(user))
        val api = FakeOpenIdApi(session = session)

        signIn(api, browser = redirectingBrowser { "code=code-1&state=$it" }).signIn(url, false, null)

        val exchange = session.completedWith!!
        assertEquals("code-1", exchange.first)
        assertEquals(api.state, exchange.second)
        assertEquals(api.challenge, Pkce.s256Challenge(exchange.third))
    }

    @Test
    fun reauthAsAnotherAccountIsRejected() = runTest {
        val api = FakeOpenIdApi(session = FakeSession(NetworkResult.Success(user.copy(userId = "someone-else"))))
        val libraries = FakeLibraryApi(NetworkResult.Success(listOf(books)))

        val result = signIn(api, libraries, redirectingBrowser { "code=c&state=$it" }).signIn(url, false, expectedUserId = "u-1")

        assertEquals(OpenIdSignInResult.AccountMismatch, result)
        assertNull(libraries.token)
    }

    @Test
    fun reauthAsTheSameAccountSucceeds() = runTest {
        val api = FakeOpenIdApi(session = FakeSession(NetworkResult.Success(user)))

        val result = signIn(api, browser = redirectingBrowser { "code=c&state=$it" }).signIn(url, false, expectedUserId = "u-1")

        assertIs<OpenIdSignInResult.Success>(result)
    }

    @Test
    fun redirectForAnotherRequestIsNotExchanged() = runTest {
        val session = FakeSession(NetworkResult.Success(user))

        val result = signIn(FakeOpenIdApi(session = session), browser = redirectingBrowser { "code=c&state=forged" }).signIn(url, false, null)

        assertIs<OpenIdSignInResult.Failed>(result)
        assertNull(session.completedWith)
        assertTrue(session.closed)
    }

    @Test
    fun cancelledBrowserEndsTheSignInAndClosesTheSession() = runTest {
        val session = FakeSession(NetworkResult.Success(user))

        val result = signIn(FakeOpenIdApi(session = session), browser = { _, _, _ -> BrowserAuthResult.Cancelled }).signIn(url, false, null)

        assertEquals(OpenIdSignInResult.Cancelled, result)
        assertTrue(session.closed)
    }

    @Test
    fun providerErrorIsSurfacedWithItsDescription() = runTest {
        val session = FakeSession(NetworkResult.Success(user))
        val browser = redirectingBrowser { "error=access_denied&error_description=User%20declined&state=$it" }

        val result = signIn(FakeOpenIdApi(session = session), browser = browser).signIn(url, false, null)

        assertEquals(OpenIdSignInResult.ProviderError("User declined"), result)
        assertNull(session.completedWith)
    }

    @Test
    fun unlistedRedirectUriIsReportedDistinctly() = runTest {
        val api = FakeOpenIdApi(session = FakeSession(NetworkResult.Success(user)), begin = { AbsOpenIdBegin.RedirectNotAllowed("Invalid redirect_uri") })
        var browserOpened = false

        val result = signIn(api, browser = { _, _, _ -> browserOpened = true; BrowserAuthResult.Cancelled }).signIn(url, false, null)

        assertEquals(OpenIdSignInResult.RedirectNotAllowed("Invalid redirect_uri"), result)
        assertEquals(false, browserOpened)
    }

    @Test
    fun selfSignedCertificateAsksForTheInsecureConfirmation() = runTest {
        val api = FakeOpenIdApi(
            session = FakeSession(NetworkResult.Success(user)),
            begin = { AbsOpenIdBegin.Failed(NetworkResult.InsecureConnection(InsecureConnectionType.SELF_SIGNED)) },
        )

        val result = signIn(api, browser = { _, _, _ -> error("browser must not open") }).signIn(url, false, null)

        assertEquals(OpenIdSignInResult.InsecureConnection(InsecureConnectionType.SELF_SIGNED), result)
    }

    @Test
    fun rejectedCodeExchangeFails() = runTest {
        val session = FakeSession(NetworkResult.ServerError(400, "No session"))

        val result = signIn(FakeOpenIdApi(session = session), browser = redirectingBrowser { "code=c&state=$it" }).signIn(url, false, null)

        assertIs<OpenIdSignInResult.Failed>(result)
    }

    @Test
    fun libraryFetchFailureAfterSignInIsReported() = runTest {
        val libraries = FakeLibraryApi(NetworkResult.Offline(NetworkOfflineException("down")))

        val result = signIn(FakeOpenIdApi(session = FakeSession(NetworkResult.Success(user))), libraries, redirectingBrowser { "code=c&state=$it" })
            .signIn(url, false, null)

        assertIs<OpenIdSignInResult.LibraryFetchFailed>(result)
    }

    @Test
    fun stateSentToTheBrowserIsTheOneSentToTheServer() = runTest {
        val api = FakeOpenIdApi(session = FakeSession(NetworkResult.Success(user)))
        var browserState: String? = null

        signIn(api, browser = { _, redirectUri, state -> browserState = state; BrowserAuthResult.Redirect("$redirectUri?code=c&state=$state") })
            .signIn(url, false, null)

        assertEquals(api.state, browserState)
    }

    @Test
    fun signInOptionsOfferOpenIdOnlyWhenTheServerDisablesPasswords() = runTest {
        val api = FakeOpenIdApi(session = FakeSession(NetworkResult.Success(user)))

        val options = signIn(api, browser = { _, _, _ -> BrowserAuthResult.Cancelled }).signInOptions(url, false)

        assertEquals(SignInOptions(password = false, openId = true, openIdButtonText = "Login with SSO"), options)
    }

    @Test
    fun unreachableStatusFallsBackToPasswordLogin() = runTest {
        val api = FakeOpenIdApi(
            options = NetworkResult.Offline(NetworkOfflineException("down")),
            session = FakeSession(NetworkResult.Success(user)),
        )

        val options = signIn(api, browser = { _, _, _ -> BrowserAuthResult.Cancelled }).signInOptions(url, false)

        assertEquals(SignInOptions.PasswordOnly, options)
    }
}
