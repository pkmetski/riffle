package com.riffle.feature.reader.controllers

import com.riffle.feature.reader.EpubNavigatorInterface
import com.riffle.feature.reader.LocatorJson
import com.riffle.feature.reader.NavigatorDecoration
import com.riffle.feature.reader.NavigatorEvent
import com.riffle.feature.reader.NavigatorFollowResult
import com.riffle.feature.reader.NavigatorNavigationOptions
import com.riffle.feature.reader.NavigatorNavigationTarget
import com.riffle.feature.reader.NavigatorPageDirection
import com.riffle.feature.reader.NavigatorPageLoad
import com.riffle.feature.reader.NavigatorPosition
import com.riffle.feature.reader.NavigatorScrollBoundary
import com.riffle.feature.reader.NavigatorSearchMatch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow

/**
 * In-memory [EpubNavigatorInterface] for commonTest. Only [search] carries behaviour —
 * it replays [searchBatches] as the flow the [SearchController] collects; every other member is an
 * inert default so the controller can be exercised without a real rendering backend.
 */
class FakeEpubNavigator(
    /** Batches the [search] flow emits, in order. Each inner list is one match page. */
    var searchBatches: List<List<NavigatorSearchMatch>> = emptyList(),
) : EpubNavigatorInterface {

    var lastQuery: String? = null
        private set

    override suspend fun open(bookFilePath: String, initialLocatorJson: LocatorJson?) = Unit
    override fun close() = Unit

    override val positionFlow: Flow<NavigatorPosition> = emptyFlow()
    override val pageLoadEvents: Flow<NavigatorPageLoad> = emptyFlow()
    override val viewportFractionEvents: Flow<Pair<String, Double>> = emptyFlow()
    override val eventFlow: Flow<NavigatorEvent> = MutableSharedFlow()

    override suspend fun navigateTo(
        target: NavigatorNavigationTarget,
        options: NavigatorNavigationOptions,
    ) = Unit

    override suspend fun pageBy(direction: NavigatorPageDirection) = Unit
    override fun applyDecorations(group: String, decorations: List<NavigatorDecoration>) = Unit
    override suspend fun applyHighlightDomPatch(patchJson: String) = Unit

    override suspend fun followReadaloudSentence(text: String): NavigatorFollowResult =
        NavigatorFollowResult.Unavailable

    override suspend fun followCadenceSpan(fragmentId: String): NavigatorFollowResult =
        NavigatorFollowResult.Unavailable

    override suspend fun measureReadaloudColumns(text: String): List<Double> = emptyList()
    override suspend fun snapReadaloudColumn(text: String, columnIndex: Int) = Unit
    override suspend fun measureCadenceColumns(fragmentId: String): List<Double> = emptyList()
    override suspend fun snapCadenceColumn(fragmentId: String, columnIndex: Int) = Unit

    override suspend fun search(query: String): Flow<List<NavigatorSearchMatch>> {
        lastQuery = query
        val batches = searchBatches
        return flow {
            for (batch in batches) emit(batch)
        }
    }

    override fun snapshotPosition(): NavigatorPosition? = null
    override suspend fun getChapterBytes(href: String): ByteArray? = null
    override suspend fun scrollBoundary(): NavigatorScrollBoundary = NavigatorScrollBoundary.None
}
