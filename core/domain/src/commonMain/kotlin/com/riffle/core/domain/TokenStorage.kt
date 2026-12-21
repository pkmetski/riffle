package com.riffle.core.domain

interface TokenStorage {
    suspend fun saveToken(sourceId: String, token: String)
    suspend fun getToken(sourceId: String): String?
    suspend fun deleteToken(sourceId: String)
    /**
     * Persist the user-entered password alongside the token so the AddServer edit flow can
     * prefill it. Default no-ops let test fakes that only care about the token compile unchanged;
     * production [KeystoreTokenStorage] overrides them.
     */
    suspend fun savePassword(sourceId: String, password: String) {}
    suspend fun getPassword(sourceId: String): String? = null
    suspend fun deletePassword(sourceId: String) {}

    /**
     * Persist the ABS 3 refresh token so the access token can be silently renewed on a 401 without
     * re-prompting for credentials. Default no-ops let test fakes that only care about the access
     * token compile unchanged; production storages override them.
     */
    suspend fun saveRefreshToken(sourceId: String, refreshToken: String) {}
    suspend fun getRefreshToken(sourceId: String): String? = null
    suspend fun deleteRefreshToken(sourceId: String) {}
}
