package com.riffle.core.sources.abs

import com.riffle.core.common.secureRandomBytes
import com.riffle.core.domain.PendingSource
import com.riffle.core.models.SourceType
import com.riffle.core.models.SourceUrl
import com.riffle.core.network.AbsLibraryApi
import com.riffle.core.network.AbsOpenIdApi
import com.riffle.core.network.AbsOpenIdBegin
import com.riffle.core.network.AbsOpenIdSession
import com.riffle.core.network.NetworkLoginUser
import com.riffle.core.network.NetworkResult
import com.riffle.core.network.errorAsThrowable
import com.riffle.core.sources.auth.BrowserAuthLauncher
import com.riffle.core.sources.auth.BrowserAuthResult
import com.riffle.core.sources.auth.OpenIdSignIn
import com.riffle.core.sources.auth.OpenIdSignInResult
import com.riffle.core.sources.auth.Pkce
import com.riffle.core.sources.auth.SignInOptions
import com.riffle.core.sources.auth.base64Url
import com.riffle.core.sources.auth.redirectQueryParameters

/**
 * Audiobookshelf's mobile OpenID flow. ABS is the OIDC client and holds the secret, so this works
 * with whatever identity provider the server is configured for and needs no provider settings.
 */
class AbsOpenIdSignIn(
    private val openIdApi: AbsOpenIdApi,
    private val libraryApi: AbsLibraryApi,
    private val browser: BrowserAuthLauncher,
    private val randomBytes: (Int) -> ByteArray = ::secureRandomBytes,
) : OpenIdSignIn {

    override suspend fun signInOptions(url: SourceUrl, insecureAllowed: Boolean): SignInOptions =
        when (val result = openIdApi.getSignInOptions(url.value, insecureAllowed)) {
            is NetworkResult.Success -> SignInOptions(
                password = result.value.passwordLogin || !result.value.openIdLogin,
                openId = result.value.openIdLogin,
                openIdButtonText = result.value.openIdButtonText,
            )
            else -> SignInOptions.PasswordOnly
        }

    override suspend fun signIn(
        url: SourceUrl,
        insecureAllowed: Boolean,
        expectedUserId: String?,
    ): OpenIdSignInResult {
        val pkce = Pkce.generate(randomBytes)
        val state = base64Url(randomBytes(STATE_ENTROPY_BYTES))
        val session = when (val begun = openIdApi.beginLogin(url.value, REDIRECT_URI, pkce.challenge, state, insecureAllowed)) {
            is AbsOpenIdBegin.Started -> begun.session
            is AbsOpenIdBegin.RedirectNotAllowed -> return OpenIdSignInResult.RedirectNotAllowed(begun.message)
            is AbsOpenIdBegin.Failed -> return when (val error = begun.error) {
                is NetworkResult.InsecureConnection -> OpenIdSignInResult.InsecureConnection(error.type)
                else -> OpenIdSignInResult.Failed(error.errorAsThrowable())
            }
        }
        return try {
            completeInBrowser(url, insecureAllowed, expectedUserId, session, pkce, state)
        } finally {
            session.close()
        }
    }

    private suspend fun completeInBrowser(
        url: SourceUrl,
        insecureAllowed: Boolean,
        expectedUserId: String?,
        session: AbsOpenIdSession,
        pkce: Pkce,
        state: String,
    ): OpenIdSignInResult {
        val redirect = when (val browsed = browser.authorize(session.authorizationUrl, REDIRECT_URI, state)) {
            is BrowserAuthResult.Redirect -> redirectQueryParameters(browsed.url)
            BrowserAuthResult.Cancelled -> return OpenIdSignInResult.Cancelled
            is BrowserAuthResult.Failed -> return OpenIdSignInResult.Failed(IllegalStateException(browsed.message ?: "Browser sign-in failed"))
        }
        if (redirect["state"] != state) {
            return OpenIdSignInResult.Failed(IllegalStateException("Sign-in response did not match this request"))
        }
        redirect["error"]?.let { return OpenIdSignInResult.ProviderError(redirect["error_description"] ?: it) }
        val code = redirect["code"]
            ?: return OpenIdSignInResult.Failed(IllegalStateException("Sign-in response carried no authorization code"))
        val user = when (val exchanged = session.complete(code, state, pkce.verifier)) {
            is NetworkResult.Success -> exchanged.value
            is NetworkResult.InsecureConnection -> return OpenIdSignInResult.InsecureConnection(exchanged.type)
            else -> return OpenIdSignInResult.Failed(exchanged.errorAsThrowable())
        }
        if (expectedUserId != null && user.userId != expectedUserId) return OpenIdSignInResult.AccountMismatch
        return when (val libraries = libraryApi.getLibraries(url.value, user.token, insecureAllowed)) {
            is NetworkResult.Success -> OpenIdSignInResult.Success(pendingSource(url, insecureAllowed, user, libraries.value.bookLibraries()))
            else -> OpenIdSignInResult.LibraryFetchFailed(libraries.errorAsThrowable())
        }
    }

    private fun pendingSource(
        url: SourceUrl,
        insecureAllowed: Boolean,
        user: NetworkLoginUser,
        libraries: List<com.riffle.core.models.Library>,
    ) = PendingSource(
        url = url,
        username = user.username,
        userId = user.userId,
        token = user.token,
        refreshToken = user.refreshToken,
        password = "",
        insecureConnectionAllowed = insecureAllowed,
        libraries = libraries,
        sourceType = SourceType.ABS,
    )

    companion object {
        const val REDIRECT_URI = "riffle://oauth"
        private const val STATE_ENTROPY_BYTES = 16
    }
}
