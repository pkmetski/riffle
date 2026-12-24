package com.riffle.core.network.model

import kotlinx.serialization.Serializable

@Serializable
internal data class AbsStatusResponse(
    val authMethods: List<String> = listOf(AUTH_METHOD_LOCAL),
    val authFormData: AuthFormData? = null,
) {
    @Serializable
    data class AuthFormData(
        val authOpenIDButtonText: String? = null,
    )

    companion object {
        const val AUTH_METHOD_LOCAL = "local"
        const val AUTH_METHOD_OPENID = "openid"
    }
}
