package com.riffle.core.network

import io.ktor.client.HttpClient
import io.ktor.client.request.accept
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.encodeURLParameter
import io.ktor.http.isSuccess

/**
 * Reads a Kavita server's version for the drawer/Settings source row. Kavita's `Server/server-info`
 * endpoints require an Admin role (403 for a normal API-key reader account), but `Plugin/version`
 * is readable by any valid API key — so that is what we call. The key is passed as a query
 * parameter (Kavita's plugin surface authenticates on the key, not the bearer JWT).
 */
class KavitaServerInfoApiClient(
    private val httpClient: HttpClient,
) : KavitaServerInfoApi {

    override suspend fun getServerVersion(
        baseUrl: String,
        apiKey: String,
        insecureAllowed: Boolean,
    ): String? = KtorClassifier.classify {
        val client = if (insecureAllowed) httpClient.withInsecureTls() else httpClient
        val url = "${baseUrl.trimEnd('/')}/api/Plugin/version" +
            "?apiKey=${apiKey.encodeURLParameter()}&pluginName=${PLUGIN_NAME.encodeURLParameter()}"
        val response = client.get(url) { accept(ContentType.Application.Json) }
        if (!response.status.isSuccess()) return@classify null
        parsePluginVersion(response.bodyAsText())
    }.getOrNull()

    companion object {
        private const val PLUGIN_NAME = "Riffle"

        /** `GET /api/Plugin/version` returns a bare version string, JSON-quoted under an
         *  `Accept: application/json` request (`"0.9.2.0"`) or plain text otherwise. */
        internal fun parsePluginVersion(body: String): String? {
            val trimmed = body.trim()
            val unquoted = if (trimmed.length >= 2 && trimmed.first() == '"' && trimmed.last() == '"') {
                trimmed.substring(1, trimmed.length - 1)
            } else {
                trimmed
            }
            return unquoted.takeIf { it.isNotBlank() }
        }
    }
}
