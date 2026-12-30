package com.riffle.app.auth

import org.junit.Assert.assertEquals
import org.junit.Test

class CustomTabReturnWatcherTest {

    private var cancellations = 0
    private val watcher = CustomTabReturnWatcher(onReturnedWithoutRedirect = { cancellations++ })

    @Test
    fun closingTheTabCancelsTheSignIn() {
        watcher.onTabOpened()
        watcher.onHostPaused()

        watcher.onHostResumed()

        assertEquals(1, cancellations)
    }

    @Test
    fun redirectDeliveredBeforeTheHostResumesDoesNotCancel() {
        watcher.onTabOpened()
        watcher.onHostPaused()
        watcher.onSignInFinished()

        watcher.onHostResumed()

        assertEquals(0, cancellations)
    }

    @Test
    fun resumeBeforeTheTabCoveredTheHostDoesNotCancel() {
        watcher.onTabOpened()

        watcher.onHostResumed()

        assertEquals(0, cancellations)
    }

    @Test
    fun pausesOutsideASignInAreIgnored() {
        watcher.onHostPaused()
        watcher.onHostResumed()

        assertEquals(0, cancellations)
    }

    @Test
    fun aClosedTabCancelsOnlyOnce() {
        watcher.onTabOpened()
        watcher.onHostPaused()
        watcher.onHostResumed()

        watcher.onHostPaused()
        watcher.onHostResumed()

        assertEquals(1, cancellations)
    }
}
