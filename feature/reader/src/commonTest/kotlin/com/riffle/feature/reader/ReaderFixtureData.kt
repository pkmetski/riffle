package com.riffle.feature.reader

import com.riffle.core.common.gunzip
import kotlin.io.encoding.Base64

// GZIP + base64 of the jvmTest/resources chapter fixture so the figure-range suites run on
// Kotlin/Native as well as the JVM without a platform-specific resource loader.
internal object ReaderFixtureData {
    const val PHILOSOPHY_CH2 =
        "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"
}

internal fun philosophyChapter2Html(): String =
    gunzip(Base64.Default.decode(ReaderFixtureData.PHILOSOPHY_CH2)).decodeToString()
