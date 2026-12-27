package com.riffle.feature.designsystem

import coil3.network.HttpException

/**
 * How a cover fetch failed, reduced to what the fallback decision needs. [Http] means the server
 * answered with an error status (a persistent "no usable cover here"); [Transport] means the
 * request never got an answer (a transient blip — reaching the server failed).
 */
sealed interface CoverLoadError {
    data class Http(val code: Int?) : CoverLoadError
    data object Transport : CoverLoadError
    data object Unknown : CoverLoadError
}

/**
 * Fall back to a generated cover only on a server-side ([Http]) failure, never on a transient
 * transport error — a network/auth blip must not replace working source artwork.
 */
fun shouldUseFallback(error: CoverLoadError, hasFallback: Boolean): Boolean =
    hasFallback && error is CoverLoadError.Http

internal fun classifyCoverError(throwable: Throwable): CoverLoadError = when (throwable) {
    is HttpException -> CoverLoadError.Http(code = runCatching { throwable.response.code }.getOrNull())
    else -> CoverLoadError.Transport
}
