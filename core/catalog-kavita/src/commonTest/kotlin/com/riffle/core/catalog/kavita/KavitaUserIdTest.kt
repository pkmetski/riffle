package com.riffle.core.catalog.kavita

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class KavitaUserIdTest {

    @OptIn(ExperimentalEncodingApi::class)
    private fun jwtWithPayload(payloadJson: String): String {
        val b64 = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
        val header = b64.encode("""{"alg":"HS256","typ":"JWT"}""".encodeToByteArray())
        val payload = b64.encode(payloadJson.encodeToByteArray())
        return "$header.$payload.signature"
    }

    @Test
    fun decodesNameidClaim() {
        val jwt = jwtWithPayload("""{"nameid":"2","unique_name":"test","role":"Pleb"}""")
        assertEquals("2", kavitaUserIdFromJwt(jwt))
    }

    @Test
    fun returnsNullWhenClaimMissing() {
        assertNull(kavitaUserIdFromJwt(jwtWithPayload("""{"unique_name":"test"}""")))
    }

    @Test
    fun returnsNullForMalformedToken() {
        assertNull(kavitaUserIdFromJwt("not-a-jwt"))
        assertNull(kavitaUserIdFromJwt(""))
    }

    @Test
    fun decodesExpiryClaim() {
        val jwt = jwtWithPayload("""{"nameid":"2","exp":1893456000}""")
        assertEquals(1893456000L, kavitaJwtExpiryEpochSeconds(jwt))
    }

    @Test
    fun returnsNullExpiryWhenClaimMissingOrMalformed() {
        assertNull(kavitaJwtExpiryEpochSeconds(jwtWithPayload("""{"nameid":"2"}""")))
        assertNull(kavitaJwtExpiryEpochSeconds("not-a-jwt"))
    }
}
