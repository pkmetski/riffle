package com.riffle.app.auth

import android.app.Activity
import android.content.ActivityNotFoundException
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.net.toUri
import com.riffle.core.domain.DispatcherProvider
import com.riffle.core.sources.auth.BrowserAuthLauncher
import com.riffle.core.sources.auth.BrowserAuthResult
import com.riffle.core.sources.auth.BrowserRedirectInbox
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.lang.ref.WeakReference

/**
 * Opens the identity provider in a Custom Tab on top of the host activity, so it lives in Riffle's
 * task and [OAuthRedirectActivity] can clear it when the redirect comes back. All state is touched
 * on the main thread only.
 */
class CustomTabBrowserAuthLauncher(
    private val inbox: BrowserRedirectInbox,
    private val dispatchers: DispatcherProvider,
) : BrowserAuthLauncher {

    private var host: WeakReference<Activity>? = null
    private val returnWatcher = CustomTabReturnWatcher(onReturnedWithoutRedirect = inbox::cancel)

    fun attach(activity: Activity) {
        host = WeakReference(activity)
    }

    fun detach(activity: Activity) {
        if (host?.get() === activity) host = null
    }

    fun onHostPaused() = returnWatcher.onHostPaused()

    fun onHostResumed() = returnWatcher.onHostResumed()

    override suspend fun authorize(authorizationUrl: String, redirectUri: String, state: String): BrowserAuthResult =
        withContext(dispatchers.mainImmediate) {
            val activity = host?.get() ?: return@withContext BrowserAuthResult.Failed("No screen to open the browser from")
            coroutineScope {
                val redirect = async(start = CoroutineStart.UNDISPATCHED) { inbox.awaitRedirect(state) }
                try {
                    CustomTabsIntent.Builder().build().launchUrl(activity, authorizationUrl.toUri())
                } catch (e: ActivityNotFoundException) {
                    redirect.cancel()
                    return@coroutineScope BrowserAuthResult.Failed(e.message ?: "No browser installed")
                }
                returnWatcher.onTabOpened()
                try {
                    redirect.await()
                } finally {
                    returnWatcher.onSignInFinished()
                }
            }
        }
}

/** Treats the host resuming after it was covered by the tab, with no redirect delivered, as the user closing the tab. */
internal class CustomTabReturnWatcher(private val onReturnedWithoutRedirect: () -> Unit) {
    private var tabOpen = false
    private var hostCoveredByTab = false

    fun onTabOpened() {
        tabOpen = true
        hostCoveredByTab = false
    }

    fun onHostPaused() {
        if (tabOpen) hostCoveredByTab = true
    }

    fun onHostResumed() {
        if (tabOpen && hostCoveredByTab) {
            onSignInFinished()
            onReturnedWithoutRedirect()
        }
    }

    fun onSignInFinished() {
        tabOpen = false
        hostCoveredByTab = false
    }
}
