package com.riffle.core.data.sync

import com.riffle.core.catalog.kavita.kavitaUserIdFromJwt
import com.riffle.core.domain.RemoteUserIdResolver
import com.riffle.core.models.Source

/**
 * [RemoteUserIdResolver] for [com.riffle.core.models.SourceType.KAVITA]. Kavita's numeric user id is
 * embedded in the JWT `nameid` claim, so the id is recovered by decoding [token] (the stored JWT) —
 * no network round-trip, unlike Komga's `/users/me`. Returns null when the token is absent or
 * malformed, leaving the source in `PendingRemoteId` to retry on the next open.
 */
class KavitaRemoteUserIdResolver : RemoteUserIdResolver {
    override suspend fun resolve(source: Source, token: String): String? = kavitaUserIdFromJwt(token)
}
