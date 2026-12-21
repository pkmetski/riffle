package com.riffle.core.network

/**
 * Mints a fresh ABS access token for the source whose stored token is [staleToken], using that
 * source's refresh token (ABS 3 access tokens are short-lived JWTs). Returns the new access token,
 * or null when no refresh is possible (no matching source, no stored refresh token, or the refresh
 * itself was rejected) — in which case the original 401 stands and the re-auth banner takes over.
 */
fun interface AbsTokenRefresher {
    suspend fun refresh(staleToken: String): String?
}
