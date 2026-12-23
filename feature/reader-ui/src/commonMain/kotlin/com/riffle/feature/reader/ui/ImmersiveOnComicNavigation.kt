package com.riffle.feature.reader.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember

/**
 * Drops the comic reader into immersive mode whenever the user moves to a different page or panel,
 * mirroring the epub reader's scroll-driven
 * [com.riffle.feature.reader.ImmersiveModeState.dismissOverlay].
 *
 * Observing the hoisted page/panel indices (rather than individual gesture handlers) catches every
 * navigation source uniformly — swipe, edge-tap, thumbnail jump, chapter-map jump, and volume-key.
 *
 * Navigation is only tracked once [isReady] is true, and the baseline is seeded from the first
 * ready frame: the ViewModel sets the resume page before flipping state to Ready, so the
 * position-restore that happens as the book opens is absorbed into the baseline and never hides the
 * chrome on open.
 */
@Composable
internal fun ImmersiveOnComicNavigation(
    isReady: Boolean,
    currentPage: Int,
    currentPanelIndex: Int,
    onNavigate: () -> Unit,
) {
    val baseline = remember { mutableStateOf<Pair<Int, Int>?>(null) }
    LaunchedEffect(isReady, currentPage, currentPanelIndex) {
        if (!isReady) return@LaunchedEffect
        val current = currentPage to currentPanelIndex
        val previous = baseline.value
        baseline.value = current
        if (previous != null && previous != current) onNavigate()
    }
}
