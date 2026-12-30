package com.riffle.core.network

data class NetworkAbsSignInOptions(
    val passwordLogin: Boolean,
    val openIdLogin: Boolean,
    val openIdButtonText: String?,
)

/**
 * One in-flight ABS OpenID login. ABS ties the authorization code to the session cookie it set
 * when the login started, so [complete] must run on the same session that produced
 * [authorizationUrl]; [close] releases its cookie jar.
 */
interface AbsOpenIdSession {
    val authorizationUrl: String

    suspend fun complete(code: String, state: String, codeVerifier: String): NetworkResult<NetworkLoginUser>

    fun close()
}

sealed interface AbsOpenIdBegin {
    class Started(val session: AbsOpenIdSession) : AbsOpenIdBegin

    /** The server doesn't list the redirect URI among its allowed mobile redirect URIs. */
    data class RedirectNotAllowed(val message: String) : AbsOpenIdBegin

    data class Failed(val error: NetworkResult<Nothing>) : AbsOpenIdBegin
}

interface AbsOpenIdApi {
    /** `GET /status` (unauthenticated). Servers that predate `authMethods` report password-only. */
    suspend fun getSignInOptions(baseUrl: String, insecureAllowed: Boolean): NetworkResult<NetworkAbsSignInOptions>

    /** `GET /auth/openid` with PKCE. A 302 yields the identity provider's login page. */
    suspend fun beginLogin(
        baseUrl: String,
        redirectUri: String,
        codeChallenge: String,
        state: String,
        insecureAllowed: Boolean,
    ): AbsOpenIdBegin
}
