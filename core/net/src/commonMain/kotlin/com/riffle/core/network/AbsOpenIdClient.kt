package com.riffle.core.network

import com.riffle.core.network.model.AbsLoginResponse
import com.riffle.core.network.model.AbsStatusResponse
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.cookies.AcceptAllCookiesStorage
import io.ktor.client.plugins.cookies.HttpCookies
import io.ktor.client.request.get
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess

class AbsOpenIdClient(private val httpClient: HttpClient) : AbsOpenIdApi {

    override suspend fun getSignInOptions(
        baseUrl: String,
        insecureAllowed: Boolean,
    ): NetworkResult<NetworkAbsSignInOptions> = KtorClassifier.classify {
        val client = if (insecureAllowed) httpClient.withInsecureTls() else httpClient
        val status = client.get("$baseUrl/status").throwIfUnsuccessful().body<AbsStatusResponse>()
        NetworkAbsSignInOptions(
            passwordLogin = AbsStatusResponse.AUTH_METHOD_LOCAL in status.authMethods,
            openIdLogin = AbsStatusResponse.AUTH_METHOD_OPENID in status.authMethods,
            openIdButtonText = status.authFormData?.authOpenIDButtonText?.takeIf { it.isNotBlank() },
        )
    }

    override suspend fun beginLogin(
        baseUrl: String,
        redirectUri: String,
        codeChallenge: String,
        state: String,
        insecureAllowed: Boolean,
    ): AbsOpenIdBegin {
        val session = Session(baseUrl, sessionClient(insecureAllowed))
        val result = KtorClassifier.classify<AbsOpenIdBegin> {
            val response = session.client.get("$baseUrl/auth/openid") {
                url {
                    parameters.append("response_type", "code")
                    parameters.append("redirect_uri", redirectUri)
                    parameters.append("code_challenge", codeChallenge)
                    parameters.append("code_challenge_method", "S256")
                    parameters.append("state", state)
                    parameters.append("client_id", CLIENT_LABEL)
                }
            }
            if (response.status.value in 300..399) {
                val location = response.headers[HttpHeaders.Location]
                    ?: throw HttpException(response.status.value, "Redirect without a Location header")
                session.authorizationUrl = resolveLocation(baseUrl, location)
                return@classify AbsOpenIdBegin.Started(session)
            }
            val text = response.errorText()
            // ABS answers 400 "Invalid redirect_uri" until the admin allow-lists the app's URI.
            if (response.status != HttpStatusCode.BadRequest || !text.contains("redirect_uri", ignoreCase = true)) {
                throw HttpException(response.status.value, text)
            }
            AbsOpenIdBegin.RedirectNotAllowed(text)
        }
        @Suppress("UNCHECKED_CAST")
        val begun = (result as? NetworkResult.Success)?.value ?: AbsOpenIdBegin.Failed(result as NetworkResult<Nothing>)
        if (begun !is AbsOpenIdBegin.Started) session.close()
        return begun
    }

    // ABS keys the code exchange to the connect.sid cookie from /auth/openid, so each login gets
    // its own cookie jar, and the 302 to the identity provider must be read, not followed.
    private fun sessionClient(insecureAllowed: Boolean): HttpClient {
        val client = httpClient.config {
            followRedirects = false
            install(HttpCookies) { storage = AcceptAllCookiesStorage() }
        }
        return if (insecureAllowed) client.withInsecureTls() else client
    }

    private class Session(
        private val baseUrl: String,
        val client: HttpClient,
    ) : AbsOpenIdSession {
        override var authorizationUrl: String = ""

        override suspend fun complete(
            code: String,
            state: String,
            codeVerifier: String,
        ): NetworkResult<NetworkLoginUser> = KtorClassifier.classify {
            val parsed = client.get("$baseUrl/auth/openid/callback") {
                url {
                    parameters.append("code", code)
                    parameters.append("state", state)
                    parameters.append("code_verifier", codeVerifier)
                }
            }.throwIfUnsuccessful().body<AbsLoginResponse>()
            val token = parsed.user.bearerToken
                ?: throw HttpException(401, "Callback response missing access token")
            NetworkLoginUser(
                userId = parsed.user.id,
                token = token,
                username = parsed.user.username,
                refreshToken = parsed.user.refreshTokenOrNull,
            )
        }

        override fun close() = client.close()
    }

    private companion object {
        const val CLIENT_LABEL = "riffle"
    }
}

// URLBuilder.takeFrom keeps the request's query on an absolute Location, corrupting the provider URL.
internal fun resolveLocation(baseUrl: String, location: String): String = when {
    "://" in location -> location
    location.startsWith("/") -> baseUrl.substringBefore("://") + "://" + baseUrl.substringAfter("://").substringBefore('/') + location
    else -> baseUrl.trimEnd('/') + "/" + location
}

private suspend fun HttpResponse.throwIfUnsuccessful(): HttpResponse {
    if (!status.isSuccess()) throw HttpException(status.value, errorText())
    return this
}

private suspend fun HttpResponse.errorText(): String =
    runCatching { bodyAsText() }.getOrNull()?.trim()?.take(200)?.takeIf { it.isNotEmpty() } ?: status.description
