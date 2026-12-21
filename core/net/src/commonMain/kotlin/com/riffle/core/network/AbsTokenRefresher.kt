package com.riffle.core.network

/**
 * Mints a fresh ABS access token for the source that issued the 401, using that source's refresh
 * token (ABS access tokens are short-lived JWTs). The source is identified by [staleToken] (the
 * rejected bearer); [requestUrl] disambiguates a straggler whose token an earlier refresh already
 * rotated. Returns the new access token, or null when no refresh is possible (no matching source, no
 * stored refresh token, or the refresh itself was rejected) — then the 401 stands and the re-auth
 * banner takes over.
 */
fun interface AbsTokenRefresher {
    suspend fun refresh(requestUrl: String, staleToken: String): String?
}
