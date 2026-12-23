package com.riffle.app.feature.reader

import com.riffle.feature.reader.computeTotalProgression
import org.json.JSONObject
import org.readium.r2.shared.publication.Locator

/**
 * Builds the JSON object consumed by [Locator.fromJSON] for a continuous-mode position.
 *
 * Paginated and vertical modes receive a fully-populated [Locator] (including
 * [Locator.Locations.totalProgression]) from Readium automatically. Continuous mode only knows
 * the spine [href] and within-resource [progression], so this function derives `totalProgression`
 * from the spine's per-resource position counts and embeds it in the JSON — giving the ViewModel
 * the same input for the chapter-map rail cursor and reading-time estimates as the other two
 * modes.
 *
 * Separated from [buildContinuousLocator] so the JSON output is testable without
 * [android.net.Uri] (which [Locator.fromJSON] needs and JVM tests cannot provide).
 */
fun buildContinuousLocatorJson(
    href: String,
    progression: Float,
    spineHrefs: List<String>,
    positionCounts: List<Int>,
): JSONObject {
    val totalProg = computeTotalProgression(href, progression, spineHrefs, positionCounts)
    val locations = JSONObject().put("progression", progression.toDouble())
    if (totalProg != null) locations.put("totalProgression", totalProg.toDouble())
    return JSONObject()
        .put("href", href)
        .put("type", "application/xhtml+xml")
        .put("locations", locations)
}

/**
 * Converts a raw continuous-mode position into a [Locator] that the ViewModel can consume.
 * Thin wrapper over [buildContinuousLocatorJson] + [Locator.fromJSON].
 */
fun buildContinuousLocator(
    href: String,
    progression: Float,
    spineHrefs: List<String>,
    positionCounts: List<Int>,
): Locator? = Locator.fromJSON(buildContinuousLocatorJson(href, progression, spineHrefs, positionCounts))
