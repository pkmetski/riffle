package com.riffle.feature.reader.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Comic immersive-on-navigation: the reader enters immersive mode (via the host's dismissOverlay)
 * when the user moves to a different page or panel while the book is open, but never for the
 * position-restore that happens as the book opens, nor while it is still loading.
 */
@OptIn(ExperimentalTestApi::class)
class ImmersiveOnComicNavigationTest {

    @Test
    fun doesNotFireWhileLoading() = runComposeUiTest {
        var count = 0
        val ready = mutableStateOf(false)
        val page = mutableStateOf(0)
        val panel = mutableStateOf(0)
        setContent {
            ImmersiveOnComicNavigation(ready.value, page.value, panel.value) { count++ }
        }
        waitForIdle()
        page.value = 5
        waitForIdle()
        assertEquals(0, count)
    }

    @Test
    fun doesNotFireOnResumeJumpAtOpen() = runComposeUiTest {
        var count = 0
        val ready = mutableStateOf(false)
        val page = mutableStateOf(0)
        val panel = mutableStateOf(0)
        setContent {
            ImmersiveOnComicNavigation(ready.value, page.value, panel.value) { count++ }
        }
        waitForIdle()
        // The ViewModel sets currentPage to the resume index BEFORE flipping state to Ready, so by
        // the time the reader is ready the page is already the resumed one — this must not count as
        // navigation.
        page.value = 42
        ready.value = true
        waitForIdle()
        assertEquals(0, count)

        // A genuine page turn after the book is open still enters immersive.
        page.value = 43
        waitForIdle()
        assertEquals(1, count)
    }

    @Test
    fun firesWhenPageChangesWhileReady() = runComposeUiTest {
        var count = 0
        val ready = mutableStateOf(true)
        val page = mutableStateOf(2)
        val panel = mutableStateOf(0)
        setContent {
            ImmersiveOnComicNavigation(ready.value, page.value, panel.value) { count++ }
        }
        waitForIdle()
        page.value = 3
        waitForIdle()
        assertEquals(1, count)
    }

    @Test
    fun firesWhenPanelIndexChangesWhileReady() = runComposeUiTest {
        var count = 0
        val ready = mutableStateOf(true)
        val page = mutableStateOf(0)
        val panel = mutableStateOf(0)
        setContent {
            ImmersiveOnComicNavigation(ready.value, page.value, panel.value) { count++ }
        }
        waitForIdle()
        panel.value = 1
        waitForIdle()
        assertEquals(1, count)
    }
}
