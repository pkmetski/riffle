package com.riffle.feature.source.ui.oreilly

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.riffle.feature.designsystem.RiffleIcons
import com.riffle.feature.designsystem.generated.resources.ui_back
import com.riffle.feature.designsystem.generated.resources.ui_oreilly_sign_in_failed
import com.riffle.feature.designsystem.generated.resources.ui_oreilly_sign_in_title
import com.riffle.feature.designsystem.generated.resources.ui_oreilly_signing_in
import com.riffle.feature.designsystem.generated.resources.ui_oreilly_signing_in_sub
import com.riffle.feature.designsystem.generated.resources.ui_try_again
import org.jetbrains.compose.resources.stringResource
import com.riffle.feature.designsystem.generated.resources.Res as DsRes

/**
 * The platform WebView that drives O'Reilly's web login. Harvests the full session cookie header
 * once the `orm-jwt` cookie appears and reports it via [onSessionCookie]. Android uses
 * `android.webkit.WebView` + `CookieManager`; iOS uses `WKWebView` + `WKWebsiteDataStore`.
 */
@Composable
expect fun OReillyLoginWebView(
    onSessionCookie: (String) -> Unit,
    modifier: Modifier = Modifier,
)

/**
 * The one O'Reilly login screen both platforms render (replacing the forked Android
 * `OReillyLoginScreen` and iOS `IosOReillyLoginScreen`). Pure shared Compose: the host owns the
 * [OReillyLoginCommonViewModel] and any platform cookie-store glue, and passes [state] plus
 * callbacks. The WebView itself is the only platform-specific piece, behind [OReillyLoginWebView].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OReillyLoginScreen(
    state: OReillyLoginCommonViewModel.State,
    onSessionCookie: (String) -> Unit,
    onRetry: () -> Unit,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(DsRes.string.ui_oreilly_sign_in_title)) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            RiffleIcons.ArrowBack,
                            contentDescription = stringResource(DsRes.string.ui_back),
                        )
                    }
                },
            )
        },
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            OReillyLoginWebView(
                onSessionCookie = onSessionCookie,
                modifier = Modifier.fillMaxSize(),
            )
            when (state) {
                OReillyLoginCommonViewModel.State.Installing -> SigningInOverlay()
                OReillyLoginCommonViewModel.State.Error -> ErrorOverlay(onRetry = onRetry)
                OReillyLoginCommonViewModel.State.SigningIn -> Unit
            }
        }
    }
}

@Composable
private fun SigningInOverlay() {
    Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            CircularProgressIndicator()
            Text(
                stringResource(DsRes.string.ui_oreilly_signing_in),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(top = 20.dp),
            )
            Text(
                stringResource(DsRes.string.ui_oreilly_signing_in_sub),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun ErrorOverlay(onRetry: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                stringResource(DsRes.string.ui_oreilly_sign_in_failed),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.error,
            )
            Button(onClick = onRetry, modifier = Modifier.padding(top = 16.dp)) {
                Text(stringResource(DsRes.string.ui_try_again))
            }
        }
    }
}
