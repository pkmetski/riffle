package com.riffle.app.feature.source.oreilly

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.riffle.core.domain.SourceRepository
import com.riffle.feature.source.ui.oreilly.OReillyLoginCommonViewModel

/**
 * Android ViewModel wrapper around [OReillyLoginCommonViewModel].
 *
 * Bridges the shared login/commit logic to Android's ViewModel lifecycle (viewModelScope). The UI
 * (Scaffold, overlays, WebView) lives in the shared `feature:source-ui` `OReillyLoginScreen`; this
 * only owns the lifecycle-scoped common view-model instance.
 */
class OReillyLoginViewModel(
    repository: SourceRepository,
) : ViewModel() {

    private val common = OReillyLoginCommonViewModel(repository, viewModelScope)

    val state = common.state

    val done = common.done

    fun onTokenHarvested(sessionCookie: String, accountEmail: String?) =
        common.onTokenHarvested(sessionCookie, accountEmail)

    fun retry() = common.retry()
}
