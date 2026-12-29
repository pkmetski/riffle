package com.riffle.core.domain.comic

/** How strongly a [ComicLook] overlays the original art (ADR 0066). Off disables it; Low is the faint default; Medium/High add 7/15 points of blend, kept gentle so line art and text stay legible. */
enum class ComicEffectIntensity(val overlayStrength: Double) {
    OFF(0.0),
    LOW(ComicLookRenderer.DEFAULT_OVERLAY_STRENGTH),
    MEDIUM(ComicLookRenderer.DEFAULT_OVERLAY_STRENGTH + 0.07),
    HIGH(ComicLookRenderer.DEFAULT_OVERLAY_STRENGTH + 0.15),
}

/** The sole page-effect picker is one Off/Low/Medium/High control; this maps its value to the stored [ComicLook]. */
fun ComicEffectIntensity.asComicLook(): ComicLook =
    if (this == ComicEffectIntensity.OFF) ComicLook.OFF else ComicLook.HALFTONE

/** The value the single effect picker shows, treating a disabled [ComicLook] as Off regardless of a stale stored intensity. */
fun comicEffectSelection(look: ComicLook, intensity: ComicEffectIntensity): ComicEffectIntensity =
    if (look == ComicLook.OFF) ComicEffectIntensity.OFF else intensity
