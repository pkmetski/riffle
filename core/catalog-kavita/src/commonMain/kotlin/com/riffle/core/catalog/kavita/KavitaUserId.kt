package com.riffle.core.catalog.kavita

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * The stable, cross-device Kavita user id, read from the `nameid` claim of the bearer [jwt].
 *
 * Kavita JWTs embed the authenticated user's integer id as the `nameid` claim (ASP.NET Identity's
 * NameIdentifier). Reading it from the token avoids an extra `/api/Account` round trip and works for
 * non-admin users (who are 403'd on the server-info endpoints). Returns null when the token is
 * malformed or lacks the claim — callers then defer the sync namespace until a later probe. Used by
 * both the add-source authenticator and the annotation-sync remote-user-id resolver so they agree.
 */
fun kavitaUserIdFromJwt(jwt: String): String? =
    kavitaJwtPayload(jwt)
        ?.let { obj -> runCatching { obj["nameid"]?.jsonPrimitive?.content }.getOrNull() }
        ?.takeIf { it.isNotBlank() }

/** Unix-epoch seconds from the JWT `exp` claim, or null when absent/malformed. */
fun kavitaJwtExpiryEpochSeconds(jwt: String): Long? =
    kavitaJwtPayload(jwt)?.let { obj -> runCatching { obj["exp"]?.jsonPrimitive?.long }.getOrNull() }

@OptIn(ExperimentalEncodingApi::class)
private fun kavitaJwtPayload(jwt: String): JsonObject? {
    val segments = jwt.split('.')
    if (segments.size < 2) return null
    val payloadJson = runCatching {
        Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
            .decode(segments[1].trimEnd('='))
            .decodeToString()
    }.getOrNull() ?: return null
    return runCatching { Json.parseToJsonElement(payloadJson).jsonObject }.getOrNull()
}
