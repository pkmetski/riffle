package com.riffle.shared.source

import com.riffle.core.sources.auth.BrowserAuthResult
import platform.AuthenticationServices.ASWebAuthenticationSessionErrorCodeCanceledLogin
import platform.AuthenticationServices.ASWebAuthenticationSessionErrorCodePresentationContextInvalid
import platform.AuthenticationServices.ASWebAuthenticationSessionErrorDomain
import kotlin.test.Test
import kotlin.test.assertEquals

class IosWebAuthBrowserLauncherTest {

    @Test
    fun callbackUrlIsTheRedirect() {
        assertEquals(
            BrowserAuthResult.Redirect("riffle://oauth?code=c&state=s"),
            browserAuthResultOf("riffle://oauth?code=c&state=s", null, null, null),
        )
    }

    @Test
    fun userCancellingTheSheetIsACancel() {
        assertEquals(
            BrowserAuthResult.Cancelled,
            browserAuthResultOf(null, ASWebAuthenticationSessionErrorDomain, ASWebAuthenticationSessionErrorCodeCanceledLogin, "cancelled"),
        )
    }

    @Test
    fun otherSessionErrorsFailWithTheirMessage() {
        assertEquals(
            BrowserAuthResult.Failed("no window"),
            browserAuthResultOf(null, ASWebAuthenticationSessionErrorDomain, ASWebAuthenticationSessionErrorCodePresentationContextInvalid, "no window"),
        )
    }
}
