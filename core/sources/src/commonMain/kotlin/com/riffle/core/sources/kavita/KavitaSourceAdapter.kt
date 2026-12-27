package com.riffle.core.sources.kavita

import com.riffle.core.domain.AuthenticateResult
import com.riffle.core.domain.PendingSource
import com.riffle.core.models.InsecureConnectionType
import com.riffle.core.models.Library
import com.riffle.core.models.ServerType
import com.riffle.core.models.SourceType
import com.riffle.core.models.SourceUrl
import com.riffle.core.sources.SourceAdapter
import com.riffle.core.sources.komga.isSslHandshakeError
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.encodeURLParameter
import io.ktor.http.isSuccess
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.serializer
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * [SourceAdapter] for [SourceType.KAVITA]. The user supplies a server URL and an API key (generated
 * in Kavita's web UI under Account → API Keys); there is no username/password. The [password]
 * parameter carries the API key. Auth exchanges the key for a JWT via `POST /api/Plugin/authenticate`
 * (Kavita's documented plugin flow), then fetches `/api/Library/libraries` to seed the picker.
 *
 * The persisted [PendingSource] stores the JWT in [PendingSource.token] and the API key in
 * [PendingSource.password] so [com.riffle.core.catalog.kavita.KavitaCatalogFactory] can re-exchange
 * on expiry. The remote user id comes from the JWT's `nameid` claim (works for non-admin users).
 */
class KavitaSourceAdapter(
    private val httpClient: HttpClient,
) : SourceAdapter {
    override val sourceType: SourceType = SourceType.KAVITA

    override suspend fun authenticate(
        url: SourceUrl,
        username: String,
        password: String,
        insecureAllowed: Boolean,
        serverType: ServerType,
    ): AuthenticateResult {
        if (!insecureAllowed && url.value.startsWith("http://", ignoreCase = true)) {
            return AuthenticateResult.InsecureConnection(InsecureConnectionType.HTTP)
        }
        val base = url.value.trimEnd('/')
        val apiKey = password

        val jwt = try {
            val authUrl = "$base/api/Plugin/authenticate" +
                "?apiKey=${apiKey.encodeURLParameter()}&pluginName=Riffle"
            val response = httpClient.post(authUrl)
            when {
                response.status.value == 401 || response.status.value == 403 ->
                    return AuthenticateResult.WrongCredentials()
                !response.status.isSuccess() ->
                    return AuthenticateResult.NetworkError(Exception("Kavita returned HTTP ${response.status.value} at /Plugin/authenticate"))
            }
            val token = runCatching {
                KAVITA_JSON.decodeFromString(AuthDto.serializer(), response.bodyAsText()).token
            }.getOrNull()
            if (token.isNullOrBlank()) return AuthenticateResult.WrongCredentials()
            token
        } catch (e: Exception) {
            return if (isSslHandshakeError(e)) {
                AuthenticateResult.InsecureConnection(InsecureConnectionType.SELF_SIGNED)
            } else {
                AuthenticateResult.NetworkError(e)
            }
        }

        val libs = try {
            val response = httpClient.get("$base/api/Library/libraries") {
                header(HttpHeaders.Authorization, "Bearer $jwt")
            }
            if (!response.status.isSuccess()) {
                return AuthenticateResult.LibraryFetchFailed(Exception("HTTP ${response.status.value}"))
            }
            KAVITA_JSON.decodeFromString(ListSerializer(serializer<KavitaLibraryDto>()), response.bodyAsText())
        } catch (e: Exception) {
            return AuthenticateResult.LibraryFetchFailed(e)
        }

        return AuthenticateResult.Success(
            PendingSource(
                url = url,
                username = username,
                userId = userIdFromJwt(jwt).orEmpty(),
                token = jwt,
                password = apiKey,
                insecureConnectionAllowed = insecureAllowed,
                libraries = libs.map {
                    Library(id = it.id.toString(), name = it.name, mediaType = "book", isUnsupported = false)
                },
                serverType = ServerType.AUDIOBOOKSHELF,
                sourceType = SourceType.KAVITA,
            ),
        )
    }

    @Serializable
    private data class AuthDto(@SerialName("token") val token: String = "")

    @Serializable
    private data class KavitaLibraryDto(val id: Int, val name: String = "")

    companion object {
        private val KAVITA_JSON = Json { ignoreUnknownKeys = true }

        @OptIn(ExperimentalEncodingApi::class)
        internal fun userIdFromJwt(jwt: String): String? {
            val segments = jwt.split('.')
            if (segments.size < 2) return null
            val payload = runCatching {
                Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
                    .decode(segments[1].trimEnd('=')).decodeToString()
            }.getOrNull() ?: return null
            val obj = runCatching { Json.parseToJsonElement(payload).jsonObject }.getOrNull() ?: return null
            return runCatching { obj["nameid"]?.jsonPrimitive?.content }.getOrNull()?.takeIf { it.isNotBlank() }
        }
    }
}
