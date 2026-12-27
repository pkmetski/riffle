package com.riffle.feature.designsystem

import coil3.network.HttpException

sealed interface CoverLoadError {
    data class Http(val code: Int?) : CoverLoadError
    data object Transport : CoverLoadError
    data object Unknown : CoverLoadError
}

// 404/410 are the only "the source has no usable cover" answers; 5xx/401/403/429 are transient or
// auth blips that must not replace working artwork (anti-goal).
private val PERSISTENT_MISSING_CODES = setOf(404, 410)

fun shouldUseFallback(error: CoverLoadError, hasFallback: Boolean): Boolean =
    hasFallback && error is CoverLoadError.Http && error.code in PERSISTENT_MISSING_CODES

internal fun classifyCoverError(throwable: Throwable): CoverLoadError = when (throwable) {
    is HttpException -> CoverLoadError.Http(code = runCatching { throwable.response.code }.getOrNull())
    else -> CoverLoadError.Transport
}
