package com.riffle.shared.source

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import com.riffle.core.domain.SourceRepository
import com.riffle.feature.source.ui.oreilly.OReillyLoginCommonViewModel
import com.riffle.feature.source.ui.oreilly.OReillyLoginScreen
import org.koin.compose.koinInject

/**
 * iOS host entry for O'Reilly sign-in. Owns the common view-model and the iOS cookie-store glue
 * ([iosOReillySessionStore]) that Android gets for free from its live `CookieManager`, then renders
 * the one shared `feature:source-ui` [OReillyLoginScreen].
 */
@Composable
internal fun IosOReillyLoginScreen(
    onDone: () -> Unit,
    onNavigateBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val sourceRepository = koinInject<SourceRepository>()
    val viewModel = remember { OReillyLoginCommonViewModel(sourceRepository, scope) }
    val state by viewModel.state.collectAsState()

    LaunchedEffect(Unit) {
        // Seed the cookie cache from any pre-existing session and start observing rotations.
        // Called here (not at startKoin time) because WKWebsiteDataStore is not safe to access
        // before the UIKit lifecycle is fully running.
        iosOReillySessionStore.startObserving()
    }
    LaunchedEffect(viewModel) {
        viewModel.done.collect { onDone() }
    }

    OReillyLoginScreen(
        state = state,
        onSessionCookie = { cookieHeader ->
            iosOReillySessionStore.update(cookieHeader)
            viewModel.onTokenHarvested(cookieHeader)
        },
        onRetry = viewModel::retry,
        onNavigateBack = onNavigateBack,
    )
}
