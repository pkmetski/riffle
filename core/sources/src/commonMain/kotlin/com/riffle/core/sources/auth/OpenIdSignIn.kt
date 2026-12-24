package com.riffle.core.sources.auth

import com.riffle.core.domain.PendingSource
import com.riffle.core.models.InsecureConnectionType
import com.riffle.core.models.SourceUrl

data class SignInOptions(
    val password: Boolean,
    val openId: Boolean,
    val openIdButtonText: String?,
) {
    companion object {
        val PasswordOnly = SignInOptions(password = true, openId = false, openIdButtonText = null)
    }
}

sealed interface OpenIdSignInResult {
    data class Success(val pending: PendingSource) : OpenIdSignInResult
    data object Cancelled : OpenIdSignInResult
    data object AccountMismatch : OpenIdSignInResult
    data class RedirectNotAllowed(val serverMessage: String?) : OpenIdSignInResult
    data class ProviderError(val message: String) : OpenIdSignInResult
    data class InsecureConnection(val type: InsecureConnectionType) : OpenIdSignInResult
    data class LibraryFetchFailed(val cause: Throwable) : OpenIdSignInResult
    data class Failed(val cause: Throwable) : OpenIdSignInResult
}

interface OpenIdSignIn {
    suspend fun signInOptions(url: SourceUrl, insecureAllowed: Boolean): SignInOptions

    /**
     * Runs the browser sign-in. [expectedUserId] is the account a re-auth must come back as; the
     * browser may already be signed in to the identity provider as someone else.
     */
    suspend fun signIn(url: SourceUrl, insecureAllowed: Boolean, expectedUserId: String?): OpenIdSignInResult
}
