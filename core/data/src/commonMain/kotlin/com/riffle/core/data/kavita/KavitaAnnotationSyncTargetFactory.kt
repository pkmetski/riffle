package com.riffle.core.data.kavita

import com.riffle.core.catalog.kavita.KavitaHttpAnnotationApi
import com.riffle.core.catalog.kavita.KavitaHttpClient
import com.riffle.core.catalog.kavita.exchangeKavitaApiKeyForJwt
import com.riffle.core.domain.KavitaWebSourceDescriptor
import com.riffle.core.domain.TokenStorage
import com.riffle.core.models.Source
import com.riffle.core.models.SourceType
import io.ktor.client.HttpClient

/**
 * Builds a [KavitaAnnotationSyncTarget] for a single Kavita [Source].
 *
 * Kavita auth is an API-key → JWT exchange (durable key in the password slot, short-lived JWT in the
 * token slot); the [KavitaHttpClient] re-exchanges on a 401, so a stale cached JWT is fine. The
 * remote Kavita user id lives in [Source.absUserId] (the shared remote-user-id slot, populated by the
 * Kavita `RemoteUserIdResolver`). Returns null when the source is ineligible (not Kavita, no user id
 * yet, no stored API key) so the holder can quietly skip it until a re-auth/first-open flips it on.
 */
class KavitaAnnotationSyncTargetFactory(
    private val httpClient: HttpClient,
    private val tokenStorage: TokenStorage,
    private val userAgent: String = "Riffle/dev kavita-source",
) {
    suspend fun create(source: Source): KavitaAnnotationSyncTarget? {
        if (source.type != SourceType.KAVITA) return null
        val remoteUserId = source.absUserId?.takeIf { it.isNotBlank() } ?: return null
        val ownerUserId = remoteUserId.toIntOrNull() ?: return null
        val apiKey = tokenStorage.getPassword(source.id)?.takeIf { it.isNotBlank() } ?: return null
        val jwt = tokenStorage.getToken(source.id)?.takeIf { it.isNotBlank() }
            ?: exchangeKavitaApiKeyForJwt(httpClient, source.url.value, apiKey, userAgent)
            ?: return null
        val http = KavitaHttpClient(
            client = httpClient,
            baseUrl = source.url.value,
            apiKey = apiKey,
            initialJwt = jwt,
            userAgent = userAgent,
        )
        return KavitaAnnotationSyncTarget(
            api = KavitaHttpAnnotationApi(http, source.url.value),
            ownerUserId = ownerUserId,
            accountNamespace = "${KavitaWebSourceDescriptor.KAVITA_NAMESPACE_PREFIX}$remoteUserId",
        )
    }
}
