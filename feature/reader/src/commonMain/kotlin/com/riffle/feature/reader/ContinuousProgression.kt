package com.riffle.feature.reader

/**
 * Computes a book-wide [0, 1] progression for continuous scroll mode from the spine's per-resource
 * position counts (the same data Readium uses to derive `totalProgression` in paginated/vertical
 * modes), given the current spine resource [href] and within-resource [progression] (0..1 across
 * the loaded resource's pixel height).
 *
 * Why spine-based, not rail-segment-based: a single rail segment can map to several spine
 * resources when a TOC entry is the sole entry for its file and the next TOC entry lives in a
 * later file. The continuous reader reports `progression` per-RESOURCE, but a segment-based
 * formula would multiply it by the segment's full weight — making the cursor and time estimates
 * advance ~N× too fast inside the first resource of an N-resource segment, then jamming for the
 * remaining resources (whose href doesn't match any segment at all and returns null). Spine
 * positions are the right grain.
 *
 * Returns null when [spineHrefs] / [positionCounts] are empty/zero or [href] is not in the spine.
 */
fun computeTotalProgression(
    href: String,
    progression: Float,
    spineHrefs: List<String>,
    positionCounts: List<Int>,
): Float? {
    val hrefBase = href.substringBefore('#')
    val idx = spineHrefs.indexOfFirst { it.substringBefore('#') == hrefBase }
    if (idx < 0) return null
    val total = positionCounts.sumOf { it.toLong() }
    if (total <= 0L) return null
    var before = 0L
    for (i in 0 until idx) before += positionCounts.getOrElse(i) { 0 }.toLong()
    val resourcePositions = positionCounts.getOrElse(idx) { 0 }.toFloat()
    val clamped = progression.coerceIn(0f, 1f)
    return ((before + resourcePositions * clamped) / total.toFloat()).coerceIn(0f, 1f)
}
