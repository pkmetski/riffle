package com.riffle.core.sources.auth

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

@OptIn(ExperimentalCoroutinesApi::class)
class BrowserRedirectInboxTest {

    @Test
    fun matchingRedirectCompletesTheWaitingSignIn() = runTest {
        val inbox = BrowserRedirectInbox()
        val waiting = async { inbox.awaitRedirect("s-1") }
        runCurrent()

        assertEquals(RedirectDelivery.Accepted, inbox.deliver("riffle://oauth?code=c&state=s-1"))
        assertEquals(BrowserAuthResult.Redirect("riffle://oauth?code=c&state=s-1"), waiting.await())
    }

    @Test
    fun redirectWithAnotherStateIsIgnoredAndTheSignInKeepsWaiting() = runTest {
        val inbox = BrowserRedirectInbox()
        val waiting = async { inbox.awaitRedirect("s-1") }
        runCurrent()

        assertEquals(RedirectDelivery.Ignored, inbox.deliver("riffle://oauth?code=evil&state=other"))
        runCurrent()
        assertFalse(waiting.isCompleted)

        assertEquals(RedirectDelivery.Accepted, inbox.deliver("riffle://oauth?code=c&state=s-1"))
        assertEquals(BrowserAuthResult.Redirect("riffle://oauth?code=c&state=s-1"), waiting.await())
    }

    @Test
    fun redirectWithNobodyWaitingReportsAnExpiredSignIn() {
        assertEquals(RedirectDelivery.NoSignInWaiting, BrowserRedirectInbox().deliver("riffle://oauth?code=c&state=s-1"))
    }

    @Test
    fun cancelledSignInNoLongerAcceptsRedirects() = runTest {
        val inbox = BrowserRedirectInbox()
        val waiting = async { inbox.awaitRedirect("s-1") }
        runCurrent()

        waiting.cancel()
        runCurrent()

        assertEquals(RedirectDelivery.NoSignInWaiting, inbox.deliver("riffle://oauth?code=c&state=s-1"))
    }

    @Test
    fun closingTheBrowserCancelsTheWaitingSignIn() = runTest {
        val inbox = BrowserRedirectInbox()
        val waiting = async { inbox.awaitRedirect("s-1") }
        runCurrent()

        inbox.cancel()

        assertEquals(BrowserAuthResult.Cancelled, waiting.await())
        assertEquals(RedirectDelivery.NoSignInWaiting, inbox.deliver("riffle://oauth?code=c&state=s-1"))
    }

    @Test
    fun aNewSignInCancelsTheOneItReplaces() = runTest {
        val inbox = BrowserRedirectInbox()
        val first = async { inbox.awaitRedirect("s-1") }
        runCurrent()
        val second = async { inbox.awaitRedirect("s-2") }
        runCurrent()

        assertEquals(BrowserAuthResult.Cancelled, first.await())
        assertEquals(RedirectDelivery.Accepted, inbox.deliver("riffle://oauth?code=c&state=s-2"))
        assertEquals(BrowserAuthResult.Redirect("riffle://oauth?code=c&state=s-2"), second.await())
    }

    @Test
    fun redirectQueryIsDecoded() {
        assertEquals(
            mapOf("code" to "a/b c", "state" to "x+y", "error_description" to "Access denied"),
            redirectQueryParameters("riffle://oauth?code=a%2Fb+c&state=x%2By&error_description=Access%20denied#frag"),
        )
    }
}
