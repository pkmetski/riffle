package com.riffle.app.feature.source.oreilly

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.riffle.feature.source.ui.oreilly.OReillyLoginScreen as SharedOReillyLoginScreen
import org.koin.androidx.compose.koinViewModel

/**
 * Android host entry for O'Reilly sign-in. Owns the lifecycle-scoped [OReillyLoginViewModel] and
 * renders the one shared `feature:source-ui` screen; the WebView harvests cookies into Android's
 * live `CookieManager`, which the O'Reilly catalog reads back, so no extra cookie-store glue is
 * needed on this platform.
 */
@Composable
fun OReillyLoginScreen(
    onDone: () -> Unit,
    onNavigateBack: () -> Unit,
    viewModel: OReillyLoginViewModel = koinViewModel(),
) {
    LaunchedEffect(viewModel) {
        viewModel.done.collect { onDone() }
    }
    val state by viewModel.state.collectAsState()
    SharedOReillyLoginScreen(
        state = state,
        onSessionCookie = { cookieHeader -> viewModel.onTokenHarvested(cookieHeader, accountEmail = null) },
        onRetry = viewModel::retry,
        onNavigateBack = onNavigateBack,
    )
}
