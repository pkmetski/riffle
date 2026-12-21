package com.riffle.core.network

data class NetworkLoginUser(
    val userId: String,
    val token: String,
    val username: String,
    val refreshToken: String? = null,
)

fun interface AbsApi {
    suspend fun login(
        baseUrl: String,
        username: String,
        password: String,
        insecureAllowed: Boolean,
    ): NetworkResult<NetworkLoginUser>

    suspend fun refresh(
        baseUrl: String,
        refreshToken: String,
        insecureAllowed: Boolean,
    ): NetworkResult<NetworkLoginUser> = NetworkResult.Auth
}
