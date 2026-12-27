package com.riffle.core.catalog.kavita

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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
@OptIn(ExperimentalEncodingApi::class)
fun kavitaUserIdFromJwt(jwt: String): String? {
    val segments = jwt.split('.')
    if (segments.size < 2) return null
    val payloadJson = runCatching {
        val bytes = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
            .decode(segments[1].trimEnd('='))
        bytes.decodeToString()
    }.getOrNull() ?: return null
    val obj = runCatching { Json.parseToJsonElement(payloadJson).jsonObject }.getOrNull() ?: return null
    return runCatching { obj["nameid"]?.jsonPrimitive?.content }.getOrNull()?.takeIf { it.isNotBlank() }
}
