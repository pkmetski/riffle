package com.riffle.core.common

import kotlin.time.Instant

/**
 * Formats [epochMillis] as an ISO-8601 UTC instant, e.g. `2021-12-20T10:30:45.123Z`.
 *
 * The output is the wire format of every annotation-sync timestamp (`created` / `modified` in the
 * W3C body, `lastSyncedAt` in the device sentinel), so both platforms must produce a string the
 * other can parse with [parseIso8601ToEpochMillis]. Fractional seconds may be omitted when they are
 * zero (the JVM does that); parsers on both platforms accept either shape.
 */
fun formatIso8601(epochMillis: Long): String = Instant.fromEpochMilliseconds(epochMillis).toString()

/**
 * Parses an ISO-8601 instant (with or without fractional seconds) to epoch millis; null if malformed.
 *
 * Tolerates a zoneless timestamp — e.g. Kavita emits `*Utc` fields as `2026-12-25T23:00:08.8553218`
 * with no `Z`/offset — by retrying as UTC. Without this, such timestamps parse as null and callers
 * fall back to a sweep-time default, which collapses "Recently Added" ordering to insertion order.
 */
fun parseIso8601ToEpochMillis(iso: String): Long? =
    runCatching { Instant.parse(iso).toEpochMilliseconds() }.getOrNull()
        ?: runCatching { Instant.parse("${iso}Z").toEpochMilliseconds() }.getOrNull()
