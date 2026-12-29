package com.riffle.feature.source.ui.oreilly

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.UIKitView
import com.riffle.core.catalog.oreilly.parseOrmJwtFromCookieHeader
import com.riffle.core.domain.OReillyWebSourceDescriptor
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.cValue
import platform.CoreGraphics.CGRect
import platform.Foundation.NSHTTPCookie
import platform.Foundation.NSURL
import platform.Foundation.NSURLRequest
import platform.WebKit.WKNavigation
import platform.WebKit.WKNavigationDelegateProtocol
import platform.WebKit.WKWebView
import platform.WebKit.WKWebViewConfiguration
import platform.WebKit.WKWebsiteDataStore
import platform.darwin.NSObject

@OptIn(ExperimentalForeignApi::class)
@Composable
actual fun OReillyLoginWebView(
    onSessionCookie: (String) -> Unit,
    modifier: Modifier,
) {
    val cookieCallback by rememberUpdatedState(onSessionCookie)
    // Keep a strong Kotlin reference — WKWebView.navigationDelegate is weak on the ObjC side and
    // would be garbage-collected without this hold.
    val delegate = remember { OReillyNavigationDelegate { header -> cookieCallback(header) } }

    UIKitView(
        factory = {
            WKWebView(
                frame = cValue<CGRect>(),
                configuration = WKWebViewConfiguration(),
            ).apply {
                navigationDelegate = delegate
                // Akamai blocks the default WKWebView UA ("WebKit/...") as a bot. Spoofing Mobile
                // Safari passes the WAF check on the www.oreilly.com redirect chain.
                customUserAgent =
                    "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Mobile/15E148 Safari/604.1"
                val url = NSURL.URLWithString(OReillyWebSourceDescriptor.OREILLY_LOGIN_URL)!!
                loadRequest(NSURLRequest(url))
            }
        },
        modifier = modifier,
    )
}

@OptIn(ExperimentalForeignApi::class)
private class OReillyNavigationDelegate(
    private val onCookieHarvested: (String) -> Unit,
) : NSObject(), WKNavigationDelegateProtocol {

    // Prevent harvesting on every page load after auth completes.
    private var harvested = false

    override fun webView(webView: WKWebView, didFinishNavigation: WKNavigation?) {
        if (harvested) return
        WKWebsiteDataStore.defaultDataStore().httpCookieStore.getAllCookies { rawCookies ->
            if (harvested) return@getAllCookies
            @Suppress("UNCHECKED_CAST")
            val cookies = rawCookies as? List<NSHTTPCookie> ?: return@getAllCookies
            val header = cookies.joinToString("; ") { "${it.name}=${it.value}" }
            if (parseOrmJwtFromCookieHeader(header) != null) {
                harvested = true
                onCookieHarvested(header)
            }
        }
    }
}
