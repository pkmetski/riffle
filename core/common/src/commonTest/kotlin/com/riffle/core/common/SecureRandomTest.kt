package com.riffle.core.common

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class SecureRandomTest {

    @Test
    fun returnsTheRequestedNumberOfBytes() {
        assertEquals(0, secureRandomBytes(0).size)
        assertEquals(32, secureRandomBytes(32).size)
    }

    @Test
    fun successiveCallsDiffer() {
        assertFalse(secureRandomBytes(32).contentEquals(secureRandomBytes(32)))
    }
}
