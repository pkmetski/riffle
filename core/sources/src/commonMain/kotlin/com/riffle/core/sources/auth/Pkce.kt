package com.riffle.core.sources.auth

import com.riffle.core.common.sha256
import kotlin.io.encoding.Base64

internal class Pkce(val verifier: String, val challenge: String) {
    companion object {
        fun generate(randomBytes: (Int) -> ByteArray): Pkce {
            val verifier = base64Url(randomBytes(VERIFIER_ENTROPY_BYTES))
            return Pkce(verifier, s256Challenge(verifier))
        }

        fun s256Challenge(verifier: String): String = base64Url(sha256(verifier.encodeToByteArray()))

        private const val VERIFIER_ENTROPY_BYTES = 32
    }
}

internal fun base64Url(bytes: ByteArray): String =
    Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).encode(bytes)
