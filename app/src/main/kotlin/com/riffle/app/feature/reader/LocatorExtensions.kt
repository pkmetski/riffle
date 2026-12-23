package com.riffle.app.feature.reader

import com.riffle.feature.reader.NavigatorPosition
import com.riffle.feature.reader.ReadaloudPosition
import org.json.JSONObject
import org.readium.r2.shared.publication.Locator

fun Locator.toReadaloudPosition() = ReadaloudPosition(
    href = href.toString(),
    progression = locations.progression,
    locatorJson = toJSON().toString(),
)

// ---- Android-host boundary conversions for the commonMain position cluster (#1488) ----
// PositionOrchestrator / ResumeRestorer speak the platform-neutral NavigatorPosition; the Android
// reader speaks Readium Locator. These convert at the ViewModel seam, exactly as the slice-1
// ServerJumpCoordinator lift did.

fun Locator.toNavigatorPosition(): NavigatorPosition = NavigatorPosition(
    href = href.toString(),
    progression = locations.progression?.toFloat() ?: 0f,
    totalProgression = locations.totalProgression?.toFloat(),
    locatorJson = toJSON().toString(),
)

fun NavigatorPosition.toLocator(): Locator? =
    runCatching { Locator.fromJSON(JSONObject(locatorJson)) }.getOrNull()

fun NavigatorPosition.toReadaloudPosition() = ReadaloudPosition(
    href = href,
    progression = progression.toDouble(),
    locatorJson = locatorJson,
)
