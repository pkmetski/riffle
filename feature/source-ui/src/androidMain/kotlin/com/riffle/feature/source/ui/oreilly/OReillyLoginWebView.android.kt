package com.riffle.feature.source.ui.oreilly

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.riffle.core.catalog.oreilly.parseOrmJwtFromCookieHeader
import com.riffle.core.domain.OReillyWebSourceDescriptor

@SuppressLint("SetJavaScriptEnabled")
@Composable
actual fun OReillyLoginWebView(
    onSessionCookie: (String) -> Unit,
    modifier: Modifier,
) {
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            val cookies = CookieManager.getInstance()
            cookies.setAcceptCookie(true)
            WebView(ctx).apply {
                cookies.setAcceptThirdPartyCookies(this, true)
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String?) {
                        // Auth is complete once `orm-jwt` appears. O'Reilly's API needs the WHOLE
                        // session (orm-jwt + session cookies) — a partial set reads as anonymous and
                        // 404s subscriber content — so harvest the entire cookie header and hand that
                        // up, using orm-jwt only as the signal.
                        val header = cookies.getCookie(OReillyWebSourceDescriptor.OREILLY_BASE_URL)
                        if (!header.isNullOrBlank() && parseOrmJwtFromCookieHeader(header) != null) {
                            cookies.flush()
                            onSessionCookie(header)
                        }
                    }
                }
                loadUrl(OReillyWebSourceDescriptor.OREILLY_LOGIN_URL)
            }
        },
    )
}
