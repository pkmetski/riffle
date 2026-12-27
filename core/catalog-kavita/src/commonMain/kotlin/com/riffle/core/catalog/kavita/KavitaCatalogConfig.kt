package com.riffle.core.catalog.kavita

/**
 * Per-instance configuration for a [KavitaCatalog]. Kavita auth is an API-key → JWT exchange: the
 * user supplies [apiKey] (generated in Kavita's web UI), which is exchanged for a bearer [jwt] via
 * `POST /api/Plugin/authenticate`. [apiKey] is retained so the catalog can re-exchange for a fresh
 * JWT on 401, and because the per-page comic image endpoint takes the key as a query parameter.
 */
data class KavitaCatalogConfig(
    val baseUrl: String,
    val apiKey: String,
    val jwt: String,
    val insecureAllowed: Boolean,
)
