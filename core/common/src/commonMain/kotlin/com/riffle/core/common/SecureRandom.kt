package com.riffle.core.common

/** Cryptographically secure random bytes from the platform RNG; `kotlin.random.Random` is not. */
expect fun secureRandomBytes(size: Int): ByteArray
