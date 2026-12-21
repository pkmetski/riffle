package com.riffle.core.network.model

import kotlinx.serialization.Serializable

@Serializable
internal data class AbsLoginResponse(val user: AbsUser) {
    // ABS ≥2.26.0 (the supported floor) returns a short-lived JWT as `user.accessToken` and, when the
    // request sends `x-return-tokens: true`, the rotating `user.refreshToken` in the body. The pre-2.26
    // per-user `user.token` is not supported, so it is neither modelled nor read.
    @Serializable
    data class AbsUser(
        val id: String,
        val username: String,
        val accessToken: String? = null,
        val refreshToken: String? = null,
    ) {
        val bearerToken: String?
            get() = accessToken?.takeIf { it.isNotBlank() }

        val refreshTokenOrNull: String?
            get() = refreshToken?.takeIf { it.isNotBlank() }
    }
}
