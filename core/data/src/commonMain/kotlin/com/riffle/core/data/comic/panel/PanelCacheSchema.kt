package com.riffle.core.data.comic.panel

/**
 * Shared on-disk panel-cache schema version for both platform stores (`JsonPanelStore` on
 * Android, `IosJsonPanelStore` on iOS). Bump when detector output changes materially so both
 * platforms treat older caches as a miss and re-detect. The version history lives on Android's
 * `JsonPanelStore.CURRENT_SCHEMA_VERSION`.
 */
internal const val PANEL_CACHE_SCHEMA_VERSION: Int = 45
