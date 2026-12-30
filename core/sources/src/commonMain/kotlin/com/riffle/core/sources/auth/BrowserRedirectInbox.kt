package com.riffle.core.sources.auth

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.getAndUpdate

enum class RedirectDelivery { Accepted, Ignored, NoSignInWaiting }

/**
 * Hands an OAuth redirect that arrives through an app link back to the sign-in waiting for it.
 * Any app can open the redirect URI, so a redirect whose `state` doesn't match is ignored and the
 * waiting sign-in keeps waiting. A redirect with nobody waiting means the process was restarted
 * while the browser was open, and the login it belonged to is gone.
 */
class BrowserRedirectInbox {

    private class Waiter(val state: String) {
        val result = CompletableDeferred<BrowserAuthResult>()
    }

    private val waiter = MutableStateFlow<Waiter?>(null)

    suspend fun awaitRedirect(state: String): BrowserAuthResult {
        val mine = Waiter(state)
        waiter.getAndUpdate { mine }?.result?.complete(BrowserAuthResult.Cancelled)
        return try {
            mine.result.await()
        } finally {
            waiter.compareAndSet(mine, null)
        }
    }

    fun cancel() {
        waiter.value?.result?.complete(BrowserAuthResult.Cancelled)
    }

    fun deliver(redirectUrl: String): RedirectDelivery {
        val current = waiter.value ?: return RedirectDelivery.NoSignInWaiting
        if (redirectQueryParameters(redirectUrl)["state"] != current.state) return RedirectDelivery.Ignored
        return if (current.result.complete(BrowserAuthResult.Redirect(redirectUrl))) {
            RedirectDelivery.Accepted
        } else {
            RedirectDelivery.NoSignInWaiting
        }
    }
}
