package com.riffle.core.common

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * Pins the ISO-8601 seam both platforms use for annotation-sync timestamps. Runs on the JVM and
 * on the iOS simulator, so a divergence between `java.time.Instant` and `NSISO8601DateFormatter`
 * (fractional seconds, the trailing `Z`, offset handling) fails here rather than as a silently
 * mis-ordered LWW merge between an Android and an iOS device.
 */
class Iso8601Test {

    // 2021-12-20T10:30:45.123Z
    private val millis = 1_639_996_245_123L

    @Test
    fun formatsWithFractionalSecondsWhenNonZero() {
        assertEquals("2021-12-20T10:30:45.123Z", formatIso8601(millis))
    }

    @Test
    fun formatsWithoutFractionWhenMillisAreZero() {
        assertEquals("2021-12-20T10:30:45Z", formatIso8601(1_639_996_245_000L))
    }

    @Test
    fun parsesFractionalAndWholeSecondShapes() {
        assertEquals(millis, parseIso8601ToEpochMillis("2021-12-20T10:30:45.123Z"))
        assertEquals(1_639_996_245_000L, parseIso8601ToEpochMillis("2021-12-20T10:30:45Z"))
    }

    @Test
    fun roundTripsThroughFormatAndParse() {
        assertEquals(millis, parseIso8601ToEpochMillis(formatIso8601(millis)))
        assertEquals(0L, parseIso8601ToEpochMillis(formatIso8601(0L)))
    }

    @Test
    fun malformedInputParsesToNull() {
        assertNull(parseIso8601ToEpochMillis("not a date"))
        assertNull(parseIso8601ToEpochMillis(""))
    }

    @Test
    fun parsesZonelessTimestampAsUtc() {
        // Kavita emits `*Utc` fields with no `Z`/offset. Treat them as UTC rather than null —
        // otherwise every catalog item's addedAt falls back to the mirror-sweep time and
        // "Recently Added" collapses to insertion order.
        assertEquals(millis, parseIso8601ToEpochMillis("2021-12-20T10:30:45.123"))
        assertEquals(1_639_996_245_000L, parseIso8601ToEpochMillis("2021-12-20T10:30:45"))
    }

    @Test
    fun parsesKavitaHighPrecisionZonelessTimestamp() {
        // Kavita's createdUtc carries 7 fractional digits and no zone, e.g.
        // "2026-12-25T23:00:08.8553218". Must parse (as UTC) and match the explicit-Z form.
        val zoneless = parseIso8601ToEpochMillis("2026-12-25T23:00:08.8553218")
        assertNotNull(zoneless)
        assertEquals(parseIso8601ToEpochMillis("2026-12-25T23:00:08.8553218Z"), zoneless)
    }
}
