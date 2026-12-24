package com.riffle.feature.reader

import com.riffle.core.database.AnnotationEntity
import com.riffle.core.models.Annotation
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * The anchor change a navigation locator needs so it restores the annotation's own position.
 *
 * This is the single shared decision; each host applies it to its native locator representation
 * ([LocatorJson.withAnnotationNavigationAnchor] here, the Readium-`Locator` applier in `:app`).
 */
sealed interface AnnotationAnchorEdit {
    data object None : AnnotationAnchorEdit

    /** Set `locations.fragments` (empty = clear) and override `locations.progression`. */
    data class Bookmark(val fragments: List<String>, val progression: Double?) : AnnotationAnchorEdit

    /** Attach a text-quote anchor so Readium resolves the exact DOM range. */
    data class Highlight(val before: String, val highlight: String, val after: String) : AnnotationAnchorEdit
}

/**
 * Decide how to enrich a navigation locator for [annotation], given the locator's own
 * [currentProgression] (used only to keep a legacy bookmark's resolved page boundary).
 *
 * Bookmarks restore the live-reader progression persisted on the row (a translated CFI's
 * character-count progression does not preserve the exact Readium page boundary); new-style
 * bookmarks also carry their captured element id. Highlights restore the persisted TextQuote.
 */
fun annotationNavigationEdit(annotation: Annotation?, currentProgression: Double?): AnnotationAnchorEdit =
    when {
        annotation?.type == AnnotationEntity.TYPE_BOOKMARK -> {
            val anchor = annotation.fragmentAnchor
            if (anchor != null) {
                // Element-anchored: progression was captured precisely at creation, so trust it
                // unconditionally (including the 0.0 first-column case).
                AnnotationAnchorEdit.Bookmark(listOf(anchor), annotation.progression)
            } else {
                // Legacy bookmark: clear CFI-derived container fragments (they always resolve to
                // column 0) and use the stored progression.
                val persisted = annotation.progression.takeIf { it > 0.0 || currentProgression == null }
                AnnotationAnchorEdit.Bookmark(emptyList(), persisted ?: currentProgression)
            }
        }
        annotation?.type == AnnotationEntity.TYPE_HIGHLIGHT && annotation.textSnippet.isNotBlank() ->
            AnnotationAnchorEdit.Highlight(annotation.textBefore, annotation.textSnippet, annotation.textAfter)
        else -> AnnotationAnchorEdit.None
    }

/** Apply [annotationNavigationEdit] to a [LocatorJson] string. */
fun LocatorJson.withAnnotationNavigationAnchor(annotation: Annotation?): LocatorJson {
    val root = runCatching { Json.parseToJsonElement(this).jsonObject }.getOrNull() ?: return this
    val locations = (root["locations"] as? JsonObject) ?: JsonObject(emptyMap())
    val locProgression = locations["progression"]?.jsonPrimitive?.doubleOrNull
    return when (val edit = annotationNavigationEdit(annotation, locProgression)) {
        AnnotationAnchorEdit.None -> this
        is AnnotationAnchorEdit.Bookmark ->
            root.replacingLocations(locations.replacing(edit.fragments, edit.progression))
        is AnnotationAnchorEdit.Highlight ->
            root.replacingText(edit.before, edit.highlight, edit.after)
    }
}

private fun JsonObject.replacing(fragments: List<String>, progression: Double?): JsonObject =
    buildJsonObject {
        for ((key, value) in this@replacing) {
            if (key == "fragments" || key == "progression") continue
            put(key, value)
        }
        put("fragments", JsonArray(fragments.map { JsonPrimitive(it) }))
        if (progression != null) put("progression", progression)
    }

private fun JsonObject.replacingLocations(locations: JsonObject): LocatorJson =
    buildJsonObject {
        for ((key, value) in this@replacingLocations) {
            if (key == "locations") continue
            put(key, value)
        }
        put("locations", locations)
    }.toString()

private fun JsonObject.replacingText(before: String, highlight: String, after: String): LocatorJson =
    buildJsonObject {
        for ((key, value) in this@replacingText) {
            if (key == "text") continue
            put(key, value)
        }
        put(
            "text",
            buildJsonObject {
                put("before", before)
                put("highlight", highlight)
                put("after", after)
            },
        )
    }.toString()
