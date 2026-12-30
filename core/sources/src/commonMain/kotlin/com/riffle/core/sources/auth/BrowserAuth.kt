package com.riffle.core.sources.auth

import io.ktor.http.decodeURLQueryComponent

sealed interface BrowserAuthResult {
    data class Redirect(val url: String) : BrowserAuthResult
    data object Cancelled : BrowserAuthResult
    data class Failed(val message: String?) : BrowserAuthResult
}

/**
 * Opens an identity provider's login page in the system browser (Custom Tab on Android,
 * ASWebAuthenticationSession on iOS) and resumes with the redirect back to [redirectUri] whose
 * `state` matches.
 */
fun interface BrowserAuthLauncher {
    suspend fun authorize(authorizationUrl: String, redirectUri: String, state: String): BrowserAuthResult
}

fun redirectQueryParameters(url: String): Map<String, String> =
    url.substringAfter('?', "")
        .substringBefore('#')
        .split('&')
        .filter { it.isNotEmpty() }
        .associate { pair ->
            pair.substringBefore('=').decodeURLQueryComponent(plusIsSpace = true) to
                pair.substringAfter('=', "").decodeURLQueryComponent(plusIsSpace = true)
        }
