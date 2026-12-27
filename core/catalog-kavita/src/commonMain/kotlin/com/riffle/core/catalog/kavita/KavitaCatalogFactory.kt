package com.riffle.core.catalog.kavita

import com.riffle.core.catalog.Catalog
import com.riffle.core.catalog.CatalogFactory
import com.riffle.core.domain.TokenStorage
import com.riffle.core.models.Source
import com.riffle.core.models.SourceType
import io.ktor.client.HttpClient

/**
 * Builds a [KavitaCatalog] per Kavita Source row. Kavita auth is an API-key → JWT exchange: the
 * durable API key lives in the password slot of [TokenStorage]; the short-lived JWT lives in the
 * token slot. On build we reuse the stored JWT (the [KavitaHttpClient] re-exchanges on a 401), and
 * only fall back to a fresh exchange when no JWT is cached yet. Returns null when the source has no
 * stored API key (a fresh row that hasn't finished login).
 */
class KavitaCatalogFactory(
    private val httpClient: HttpClient,
    private val tokenStorage: TokenStorage,
    private val userAgent: String = "Riffle/dev (Android) kavita-source",
    private val bytesClient: HttpClient = httpClient,
) : CatalogFactory {

    override val sourceType: SourceType = SourceType.KAVITA

    override suspend fun create(source: Source): Catalog? {
        val apiKey = tokenStorage.getPassword(source.id)?.takeIf { it.isNotBlank() } ?: return null
        val jwt = tokenStorage.getToken(source.id)?.takeIf { it.isNotBlank() }
            ?: exchangeKavitaApiKeyForJwt(httpClient, source.url.value, apiKey, userAgent)
            ?: return null
        val config = KavitaCatalogConfig(
            baseUrl = source.url.value,
            apiKey = apiKey,
            jwt = jwt,
            insecureAllowed = source.insecureConnectionAllowed,
        )
        val http = KavitaHttpClient(
            client = httpClient,
            baseUrl = source.url.value,
            apiKey = apiKey,
            initialJwt = jwt,
            userAgent = userAgent,
        )
        return KavitaCatalog(config = config, http = http, bytesClient = bytesClient)
    }
}
