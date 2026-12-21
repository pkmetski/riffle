package com.riffle.core.data

import com.riffle.core.domain.SourceAuthState
import com.riffle.core.network.NetworkResult

/**
 * Records the re-auth outcome of a direct ABS API call: a rejected token (401 → [NetworkResult.Auth])
 * marks the source so the library re-auth banner appears; a success clears it; a plain network error
 * leaves the mark untouched (it is genuinely offline, not an expired token). Shared by the iOS
 * refresher so the decision is covered by commonTest on the iOS path too. The Android repository runs
 * through the catalog layer and keys the same decision off [com.riffle.core.catalog.abs.CatalogException.Auth].
 */
internal fun SourceAuthState.applyAbsAuthOutcome(sourceId: String, result: NetworkResult<*>) {
    when (result) {
        is NetworkResult.Success -> clearNeedsReauth(sourceId)
        is NetworkResult.Auth -> markNeedsReauth(sourceId)
        else -> Unit
    }
}
