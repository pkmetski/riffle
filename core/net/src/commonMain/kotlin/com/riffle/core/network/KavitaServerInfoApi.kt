package com.riffle.core.network

interface KavitaServerInfoApi {
    suspend fun getServerVersion(
        baseUrl: String,
        apiKey: String,
        insecureAllowed: Boolean,
    ): String?
}
