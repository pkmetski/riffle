package com.riffle.feature.reader.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Comic immersive-on-navigation: the reader enters immersive mode (via the host's dismissOverlay)
 * whenever the page or panel index changes, but never on the initial composition.
 */
@OptIn(ExperimentalTestApi::class)
class ImmersiveOnComicNavigationTest {

    @Test
    fun doesNotFireOnInitialComposition() = runComposeUiTest {
        var count = 0
        val page = mutableStateOf(2)
        val panel = mutableStateOf(0)
        setContent {
            ImmersiveOnComicNavigation(
                currentPage = page.value,
                currentPanelIndex = panel.value,
                onNavigate = { count++ },
            )
        }
        waitForIdle()
        assertEquals(0, count)
    }

    @Test
    fun firesWhenPageChanges() = runComposeUiTest {
        var count = 0
        val page = mutableStateOf(2)
        val panel = mutableStateOf(0)
        setContent {
            ImmersiveOnComicNavigation(
                currentPage = page.value,
                currentPanelIndex = panel.value,
                onNavigate = { count++ },
            )
        }
        waitForIdle()
        page.value = 3
        waitForIdle()
        assertEquals(1, count)
    }

    @Test
    fun firesWhenPanelIndexChanges() = runComposeUiTest {
        var count = 0
        val page = mutableStateOf(0)
        val panel = mutableStateOf(0)
        setContent {
            ImmersiveOnComicNavigation(
                currentPage = page.value,
                currentPanelIndex = panel.value,
                onNavigate = { count++ },
            )
        }
        waitForIdle()
        panel.value = 1
        waitForIdle()
        assertEquals(1, count)
    }
}
