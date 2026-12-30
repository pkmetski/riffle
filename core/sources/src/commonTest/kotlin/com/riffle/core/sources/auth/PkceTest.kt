package com.riffle.core.sources.auth

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PkceTest {

    @Test
    fun s256ChallengeMatchesTheRfc7636Example() {
        assertEquals(
            "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM",
            Pkce.s256Challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"),
        )
    }

    @Test
    fun generatedVerifierIsUnpaddedBase64UrlOfThirtyTwoBytes() {
        val pkce = Pkce.generate { size -> ByteArray(size) { 0xFB.toByte() } }

        assertEquals(43, pkce.verifier.length)
        assertTrue(pkce.verifier.all { it.isLetterOrDigit() || it == '-' || it == '_' }, pkce.verifier)
        assertEquals(Pkce.s256Challenge(pkce.verifier), pkce.challenge)
    }
}
