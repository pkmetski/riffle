package com.riffle.core.domain.comic

/**
 * A render-time vintage-print stylization applied to comic page images (ADR 0066). Baked into the
 * decoded page bitmap in image space, so the pattern scales with pinch-zoom and Panel-View framing.
 */
enum class ComicLook {
    OFF,
    HALFTONE,
}
