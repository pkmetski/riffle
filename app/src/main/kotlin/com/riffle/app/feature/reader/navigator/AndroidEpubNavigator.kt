package com.riffle.app.feature.reader.navigator

import com.riffle.app.feature.reader.EmphasisStrikeStyle
import com.riffle.app.feature.reader.HighlightTintStyle
import com.riffle.app.feature.reader.NoteGlyphStyle
import com.riffle.app.feature.reader.SEARCH_ACTIVE_ARGB
import com.riffle.app.feature.reader.SEARCH_INACTIVE_ARGB
import com.riffle.app.feature.reader.presenter.LinkEvent
import com.riffle.app.feature.reader.presenter.NavigationOptions
import com.riffle.app.feature.reader.presenter.NavigationTarget
import com.riffle.app.feature.reader.presenter.PageDirection
import com.riffle.app.feature.reader.presenter.ReaderPosition
import com.riffle.app.feature.reader.presenter.ReaderPresenter
import com.riffle.app.feature.reader.presenter.ReadaloudFollowResult
import com.riffle.app.feature.reader.presenter.SelectionEvent
import com.riffle.app.feature.reader.presenter.AnnotationTapEvent
import com.riffle.app.feature.reader.presenter.TapEvent
import com.riffle.core.domain.DispatcherProvider
import com.riffle.core.models.EmphasisStyle
import com.riffle.feature.reader.FootnoteContent
import com.riffle.feature.reader.FootnoteResolver
import com.riffle.feature.reader.LocatorJson
import com.riffle.feature.reader.EpubNavigatorInterface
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.readium.r2.navigator.Decoration
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.services.search.SearchService
import org.readium.r2.shared.util.Url

/**
 * Android implementation of [EpubNavigatorInterface] that adapts the app-local [ReaderPresenter]
 * seam ([com.riffle.app.feature.reader.presenter.ReadiumPresenter] for paginated/vertical and
 * [com.riffle.app.feature.reader.presenter.ContinuousPresenter] for continuous) plus the open
 * Readium [Publication] (full-text search + chapter bytes) into the platform-neutral navigator
 * contract the shared controllers speak. iOS's reference implementation is
 * [com.riffle.shared.reader.ReadiumSwiftNavigator].
 *
 * Positions, navigation, page-turns, readaloud follow and scroll-boundary probes all flow through
 * the [ReaderPresenter], so they are reported in all three reading modes (continuous included — its
 * manual position pipeline feeds `ContinuousPresenter.feedPosition`, which this adapter re-publishes
 * on [positionFlow]).
 *
 * Two Android rendering primitives the [ReaderPresenter] interface does not expose are supplied as
 * seams by the host: [applyReadiumDecorations] (paginated/vertical Readium decoration application)
 * and [runDomPatchJs] (the elided-reader DOM-patch eval). The host wires the [ReadiumPresenter]
 * implementations of both; the continuous decoration/DOM-patch path is lifted behind this seam when
 * the host rewires onto the navigator (#1492).
 */
internal class AndroidEpubNavigator(
    private val presenter: ReaderPresenter,
    private val publication: Publication,
    private val scope: CoroutineScope,
    private val dispatchers: DispatcherProvider,
    private val applyReadiumDecorations: suspend (decorations: List<Decoration>, group: String) -> Unit = { _, _ -> },
    private val runDomPatchJs: suspend (script: String) -> Unit = { },
    private val locatorFromJson: (String) -> Locator? = { runCatching { Locator.fromJSON(JSONObject(it)) }.getOrNull() },
    private val colorParser: (String) -> Int = { android.graphics.Color.parseColor(it) },
) : EpubNavigatorInterface {

    override suspend fun open(bookFilePath: String, initialLocatorJson: LocatorJson?) {
        // The host still opens the Publication/zip today; that open path is lifted behind this seam
        // in #1491/#1492. The one part of "open" this adapter owns over the already-attached backend
        // is the restore seek.
        initialLocatorJson?.let { navigateTo(NavigatorNavigationTarget.ToLocatorJson(it)) }
    }

    override fun close() {
        // No-op: the Android reader host owns the ReaderPresenter + Publication lifecycle and
        // detaches the rendering backend itself. This adapter holds no resources of its own.
        // Lifecycle ownership moves behind this seam in #1492.
    }

    override val positionFlow: Flow<NavigatorPosition> =
        presenter.positionEvents.map { it.position.toNavigatorPosition() }

    override val pageLoadEvents: Flow<NavigatorPageLoad> =
        presenter.pageLoadEvents.map { NavigatorPageLoad(it.value) }

    override val viewportFractionEvents: Flow<Pair<String, Double>> = presenter.viewportFractionEvents

    override val eventFlow: Flow<NavigatorEvent> = merge(
        presenter.tapEvents.map { it.toNavigatorEvent() },
        presenter.linkEvents.map { it.toNavigatorEvent() },
        presenter.selectionEvents.map { it.toNavigatorEvent() },
        presenter.annotationTapEvents.map { it.toNavigatorEvent() },
    )

    override suspend fun navigateTo(
        target: NavigatorNavigationTarget,
        options: NavigatorNavigationOptions,
    ) {
        presenter.navigateTo(target.toAppTarget(), options.toAppOptions())
    }

    override suspend fun pageBy(direction: NavigatorPageDirection) {
        presenter.pageBy(
            when (direction) {
                NavigatorPageDirection.Forward -> PageDirection.Forward
                NavigatorPageDirection.Backward -> PageDirection.Backward
            },
        )
    }

    override fun applyDecorations(group: String, decorations: List<NavigatorDecoration>) {
        // The interface primitive is non-suspend (mirrors iOS, whose bridge is fire-and-forget);
        // Android's Readium decoration application is suspend, so launch it on the navigator scope.
        val readium = decorations.mapNotNull { it.toReadiumDecoration(locatorFromJson, colorParser) }
        scope.launch { applyReadiumDecorations(readium, group) }
    }

    override suspend fun applyHighlightDomPatch(patchJson: String) {
        runDomPatchJs(patchJson)
    }

    override suspend fun followReadaloudSentence(text: String): NavigatorFollowResult =
        presenter.followReadaloudSentence(text).toNavigatorFollowResult()

    override suspend fun followCadenceSpan(fragmentId: String): NavigatorFollowResult =
        presenter.followCadenceSpan(fragmentId).toNavigatorFollowResult()

    override suspend fun measureReadaloudColumns(text: String): List<Double> =
        presenter.measureReadaloudColumns(text)

    override suspend fun snapReadaloudColumn(text: String, columnIndex: Int) =
        presenter.snapReadaloudColumn(text, columnIndex)

    override suspend fun measureCadenceColumns(fragmentId: String): List<Double> =
        presenter.measureCadenceColumns(fragmentId)

    override suspend fun snapCadenceColumn(fragmentId: String, columnIndex: Int) =
        presenter.snapCadenceColumn(fragmentId, columnIndex)

    @OptIn(ExperimentalReadiumApi::class)
    override suspend fun search(query: String): Flow<List<NavigatorSearchMatch>> = flow {
        val service = publication.findService(SearchService::class) ?: return@flow
        val iterator = service.search(query)
        try {
            while (true) {
                // Keep the OOM guard around Readium's result-set construction only, never around
                // emit() — catching a throwable that crosses the emit boundary would violate flow
                // exception transparency. A very common query can make Readium build an unbounded
                // result set; stop gracefully with whatever has already been emitted.
                val page = try {
                    val pageResult = iterator.next()
                    if (pageResult.isFailure) continue
                    pageResult.getOrNull() ?: break
                } catch (_: OutOfMemoryError) {
                    break
                }
                val matches = page.locators.map { loc ->
                    NavigatorSearchMatch(
                        locatorJson = loc.toJSON().toString(),
                        snippet = loc.text.highlight ?: "",
                    )
                }
                if (matches.isNotEmpty()) emit(matches)
            }
        } finally {
            iterator.close()
        }
    }.flowOn(dispatchers.io)

    override fun snapshotPosition(): NavigatorPosition? =
        presenter.snapshotPosition()?.toNavigatorPosition()

    override suspend fun getChapterBytes(href: String): ByteArray? {
        val url = Url(href) ?: return null
        return runCatching { publication.get(url)?.read()?.getOrNull() }.getOrNull()
    }

    override suspend fun scrollBoundary(): NavigatorScrollBoundary {
        val boundary = presenter.scrollBoundary()
        return NavigatorScrollBoundary(
            atForwardBoundary = boundary.atForwardBoundary,
            atBackwardBoundary = boundary.atBackwardBoundary,
        )
    }
}

private fun ReaderPosition.toNavigatorPosition(): NavigatorPosition =
    NavigatorPosition(
        href = href,
        progression = progression,
        totalProgression = totalProgression,
        locatorJson = locatorJson,
    )

private fun ReadaloudFollowResult.toNavigatorFollowResult(): NavigatorFollowResult = when (this) {
    ReadaloudFollowResult.Snapped -> NavigatorFollowResult.Snapped
    ReadaloudFollowResult.OffPage -> NavigatorFollowResult.OffPage
    ReadaloudFollowResult.Unavailable -> NavigatorFollowResult.Unavailable
}

private fun NavigatorNavigationTarget.toAppTarget(): NavigationTarget = when (this) {
    is NavigatorNavigationTarget.ToLocatorJson -> NavigationTarget.ToLocatorJson(locatorJson)
    is NavigatorNavigationTarget.ToHref -> NavigationTarget.ToHref(href, fragment)
    is NavigatorNavigationTarget.ToProgression -> NavigationTarget.ToProgression(href, progression)
}

private fun NavigatorNavigationOptions.toAppOptions(): NavigationOptions = NavigationOptions(
    snap = snap,
    landAtStartWhenNoTarget = landAtStartWhenNoTarget,
    snapProgressionToNearestColumn = snapProgressionToNearestColumn,
    animated = animated,
    alignToTop = alignToTop,
    focusAnnotationId = focusAnnotationId,
)

private fun TapEvent.toNavigatorEvent(): NavigatorEvent = when (this) {
    TapEvent.Body -> NavigatorEvent.BodyTap
}

private fun LinkEvent.toNavigatorEvent(): NavigatorEvent = when (this) {
    is LinkEvent.InternalLink -> NavigatorEvent.InternalLink(href, originLocatorJson)
    is LinkEvent.ExternalLink -> NavigatorEvent.ExternalLink(url)
    is LinkEvent.Footnote -> NavigatorEvent.Footnote(
        FootnoteResolver.footnoteContent(contentHtml)
            ?: FootnoteContent(FootnoteResolver.plainText(contentHtml)),
    )
}

private fun SelectionEvent.toNavigatorEvent(): NavigatorEvent = when (this) {
    is SelectionEvent.HighlightRequest ->
        NavigatorEvent.HighlightRequest(href, text, progression, before, after)
    is SelectionEvent.PlayFromHereRequest ->
        NavigatorEvent.PlayFromHereRequest(href, text, resolverJs)
}

private fun AnnotationTapEvent.toNavigatorEvent(): NavigatorEvent = when (this) {
    is AnnotationTapEvent.Highlight -> NavigatorEvent.AnnotationHighlightTap(href, annotationId)
    is AnnotationTapEvent.NoteGlyph -> NavigatorEvent.AnnotationGlyphTap(href, annotationId)
}

/**
 * Translate a platform-neutral [NavigatorDecoration] to the Readium [Decoration] the Android
 * renderer draws. Returns null when the locator cannot be parsed, or for a decoration that has no
 * overlay representation (emphasis that is bold/italic-only — those reflow via DOM mutation, not a
 * decoration). Package-visible so it is unit-testable without a live navigator.
 */
internal fun NavigatorDecoration.toReadiumDecoration(
    locatorFromJson: (String) -> Locator?,
    colorParser: (String) -> Int,
): Decoration? = when (this) {
    is NavigatorDecoration.Highlight -> locatorFromJson(locatorJson)?.let { loc ->
        Decoration(id = id, locator = loc, style = HighlightTintStyle(tint = argbFromColor(color, alpha, colorParser)))
    }
    is NavigatorDecoration.SearchMark -> locatorFromJson(locatorJson)?.let { loc ->
        Decoration(
            id = id,
            locator = loc,
            style = Decoration.Style.Highlight(tint = if (isCurrent) SEARCH_ACTIVE_ARGB else SEARCH_INACTIVE_ARGB),
        )
    }
    is NavigatorDecoration.NoteGlyph -> locatorFromJson(locatorJson)?.let { loc ->
        Decoration(id = id, locator = loc, style = NoteGlyphStyle())
    }
    is NavigatorDecoration.Bookmark -> locatorFromJson(locatorJson)?.let { loc ->
        Decoration(id = id, locator = loc, style = NoteGlyphStyle())
    }
    is NavigatorDecoration.Emphasis -> {
        val loc = locatorFromJson(locatorJson)
        when {
            loc == null -> null
            EmphasisStyle.UNDERLINE in styles ->
                Decoration(id = id, locator = loc, style = Decoration.Style.Underline(tint = EMPHASIS_UNDERLINE_ARGB))
            EmphasisStyle.STRIKE in styles ->
                Decoration(id = id, locator = loc, style = EmphasisStrikeStyle(tint = EMPHASIS_STRIKE_ARGB))
            else -> null
        }
    }
}

private fun argbFromColor(color: String, alpha: Float, colorParser: (String) -> Int): Int {
    val rgb = runCatching { colorParser(color) }.getOrDefault(0xFF000000.toInt()) and 0x00FFFFFF
    val a = (alpha.coerceIn(0f, 1f) * 255f).toInt() shl 24
    return a or rgb
}

private const val EMPHASIS_UNDERLINE_ARGB: Int = 0xFF1976D2.toInt()
private const val EMPHASIS_STRIKE_ARGB: Int = 0xFFE53935.toInt()
