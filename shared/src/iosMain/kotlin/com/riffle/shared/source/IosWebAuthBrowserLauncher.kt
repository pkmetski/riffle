package com.riffle.shared.source

import com.riffle.core.sources.auth.BrowserAuthLauncher
import com.riffle.core.sources.auth.BrowserAuthResult
import com.riffle.shared.keyWindow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import platform.AuthenticationServices.ASPresentationAnchor
import platform.AuthenticationServices.ASWebAuthenticationPresentationContextProvidingProtocol
import platform.AuthenticationServices.ASWebAuthenticationSession
import platform.AuthenticationServices.ASWebAuthenticationSessionErrorCodeCanceledLogin
import platform.AuthenticationServices.ASWebAuthenticationSessionErrorDomain
import platform.Foundation.NSURL
import platform.UIKit.UIWindow
import platform.darwin.NSObject
import kotlin.coroutines.resume

/** Runs the identity provider's login in ASWebAuthenticationSession, which hands the callback URL straight back. */
class IosWebAuthBrowserLauncher : BrowserAuthLauncher {

    private var activeSession: ASWebAuthenticationSession? = null
    private var activeAnchor: PresentationAnchor? = null

    override suspend fun authorize(authorizationUrl: String, redirectUri: String, state: String): BrowserAuthResult =
        withContext(Dispatchers.Main) {
            val url = NSURL.URLWithString(authorizationUrl)
                ?: return@withContext BrowserAuthResult.Failed("Invalid sign-in address")
            suspendCancellableCoroutine<BrowserAuthResult> { continuation ->
                val session = ASWebAuthenticationSession(
                    uRL = url,
                    callbackURLScheme = redirectUri.substringBefore("://"),
                ) { callbackUrl, error ->
                    activeSession = null
                    activeAnchor = null
                    if (continuation.isActive) {
                        continuation.resume(
                            browserAuthResultOf(callbackUrl?.absoluteString, error?.domain, error?.code, error?.localizedDescription),
                        )
                    }
                }
                val anchor = PresentationAnchor()
                session.presentationContextProvider = anchor
                session.prefersEphemeralWebBrowserSession = false
                activeSession = session
                activeAnchor = anchor
                continuation.invokeOnCancellation { session.cancel() }
                if (!session.start()) {
                    activeSession = null
                    activeAnchor = null
                    continuation.resume(BrowserAuthResult.Failed("Couldn't open the sign-in page"))
                }
            }
        }
}

private class PresentationAnchor : NSObject(), ASWebAuthenticationPresentationContextProvidingProtocol {
    override fun presentationAnchorForWebAuthenticationSession(session: ASWebAuthenticationSession): ASPresentationAnchor =
        keyWindow() ?: UIWindow()
}

internal fun browserAuthResultOf(
    callbackUrl: String?,
    errorDomain: String?,
    errorCode: Long?,
    errorMessage: String?,
): BrowserAuthResult = when {
    callbackUrl != null -> BrowserAuthResult.Redirect(callbackUrl)
    errorDomain == ASWebAuthenticationSessionErrorDomain && errorCode == ASWebAuthenticationSessionErrorCodeCanceledLogin ->
        BrowserAuthResult.Cancelled
    else -> BrowserAuthResult.Failed(errorMessage)
}
