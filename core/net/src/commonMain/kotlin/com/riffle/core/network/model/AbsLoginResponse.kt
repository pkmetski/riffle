package com.riffle.core.network.model

import kotlinx.serialization.Serializable

@Serializable
internal data class AbsLoginResponse(val user: AbsUser) {
    // ABS 2.x returned the API token as `user.token`; ABS 3.0.0 removed legacy per-user tokens and
    // returns a JWT access token as `user.accessToken` instead (with `token` absent). Both are
    // optional so either server version deserializes; [bearerToken] picks whichever is present.
    @Serializable
    data class AbsUser(
        val id: String,
        val username: String,
        val token: String? = null,
        val accessToken: String? = null,
    ) {
        val bearerToken: String?
            get() = accessToken?.takeIf { it.isNotBlank() } ?: token?.takeIf { it.isNotBlank() }
    }
}
