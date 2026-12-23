package com.riffle.feature.reader.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

/**
 * Drops the comic reader into immersive mode whenever the page or panel index changes, mirroring
 * the epub reader's scroll-driven [com.riffle.feature.reader.ImmersiveModeState.dismissOverlay].
 *
 * Observing the hoisted page/panel indices (rather than individual gesture handlers) catches every
 * navigation source uniformly — swipe, edge-tap, thumbnail jump, chapter-map jump, and volume-key.
 * The initial composition is skipped so opening the reader never spuriously hides the chrome.
 */
@Composable
internal fun ImmersiveOnComicNavigation(
    currentPage: Int,
    currentPanelIndex: Int,
    onNavigate: () -> Unit,
) {
    var isFirst by remember { mutableStateOf(true) }
    LaunchedEffect(currentPage, currentPanelIndex) {
        if (isFirst) isFirst = false else onNavigate()
    }
}
