package com.riffle.app.feature.reader.navigator

import com.riffle.app.feature.reader.presenter.AnnotationTapEvent
import com.riffle.app.feature.reader.presenter.FakeReaderPresenter
import com.riffle.app.feature.reader.presenter.LinkEvent
import com.riffle.app.feature.reader.presenter.NavigationTarget
import com.riffle.app.feature.reader.presenter.PageDirection
import com.riffle.app.feature.reader.presenter.ReadaloudFollowResult
import com.riffle.app.feature.reader.presenter.ReaderPosition
import com.riffle.app.feature.reader.presenter.ScrollBoundary
import com.riffle.app.feature.reader.presenter.SelectionEvent
import com.riffle.core.domain.DispatcherProvider
import com.riffle.feature.reader.NavigatorDecoration
import com.riffle.feature.reader.NavigatorEvent
import com.riffle.feature.reader.NavigatorFollowResult
import com.riffle.feature.reader.NavigatorNavigationOptions
import com.riffle.feature.reader.NavigatorNavigationTarget
import com.riffle.feature.reader.NavigatorPageDirection
import io.mockk.mockk
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.readium.r2.navigator.Decoration
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication

@OptIn(ExperimentalCoroutinesApi::class)
class AndroidEpubNavigatorTest {

    private val unconfinedDispatchers = object : DispatcherProvider {
        private val d: CoroutineDispatcher = Dispatchers.Unconfined
        override val main = d
        override val mainImmediate = d
        override val io = d
        override val default = d
    }

    private fun navigator(
        presenter: FakeReaderPresenter,
        scope: CoroutineScope,
        applyReadiumDecorations: suspend (List<Decoration>, String) -> Unit = { _, _ -> },
    ): AndroidEpubNavigator = AndroidEpubNavigator(
        presenter = presenter,
        publication = mockk<Publication>(relaxed = true),
        scope = scope,
        dispatchers = unconfinedDispatchers,
        applyReadiumDecorations = applyReadiumDecorations,
        locatorFromJson = { mockk<Locator>(relaxed = true) },
        colorParser = { 0xFFABCDEF.toInt() },
    )

    @Test
    fun `navigateTo maps targets and options to the presenter`() = runTest {
        val presenter = FakeReaderPresenter()
        val nav = navigator(presenter, CoroutineScope(UnconfinedTestDispatcher()))

        nav.navigateTo(
            NavigatorNavigationTarget.ToProgression("ch2.xhtml", 0.25f),
            NavigatorNavigationOptions(snap = false, landAtStartWhenNoTarget = false, alignToTop = true),
        )

        assertEquals(1, presenter.recordedNavigations.size)
        val (target, options) = presenter.recordedNavigations.single()
        assertTrue(target is NavigationTarget.ToProgression)
        target as NavigationTarget.ToProgression
        assertEquals("ch2.xhtml", target.href)
        assertEquals(0.25f, target.progression)
        assertEquals(false, options.snap)
        assertEquals(false, options.landAtStartWhenNoTarget)
        assertEquals(true, options.alignToTop)
    }

    @Test
    fun `pageBy maps direction`() = runTest {
        val presenter = FakeReaderPresenter()
        val nav = navigator(presenter, CoroutineScope(UnconfinedTestDispatcher()))

        nav.pageBy(NavigatorPageDirection.Backward)

        assertEquals(listOf(PageDirection.Backward), presenter.recordedPagesBy)
    }

    @Test
    fun `positionFlow and snapshotPosition translate ReaderPosition`() = runTest {
        val presenter = FakeReaderPresenter()
        val nav = navigator(presenter, CoroutineScope(UnconfinedTestDispatcher()))

        val received = mutableListOf<com.riffle.feature.reader.NavigatorPosition>()
        val job = backgroundScope.launch(UnconfinedTestDispatcher()) {
            nav.positionFlow.toList(received)
        }
        presenter.emitPosition(ReaderPosition("ch1.xhtml", 0.5f, 0.1f, """{"href":"ch1.xhtml"}"""))

        assertEquals(1, received.size)
        assertEquals("ch1.xhtml", received.single().href)
        assertEquals(0.5f, received.single().progression)
        assertEquals("""{"href":"ch1.xhtml"}""", received.single().locatorJson)
        assertEquals("ch1.xhtml", nav.snapshotPosition()?.href)
        job.cancel()
    }

    @Test
    fun `eventFlow merges and translates presenter events`() = runTest {
        val presenter = FakeReaderPresenter()
        val nav = navigator(presenter, CoroutineScope(UnconfinedTestDispatcher()))

        val events = mutableListOf<NavigatorEvent>()
        val job = backgroundScope.launch(UnconfinedTestDispatcher()) {
            nav.eventFlow.toList(events)
        }

        presenter.emitTap()
        presenter.emitLink(LinkEvent.InternalLink("ch3.xhtml", """{"href":"origin"}"""))
        presenter.emitSelection(SelectionEvent.HighlightRequest("ch1.xhtml", "hi", 0.3f, "b", "a"))
        presenter.emitAnnotationTap(AnnotationTapEvent.NoteGlyph("ch1.xhtml", "ann-7"))

        assertTrue(events[0] is NavigatorEvent.BodyTap)
        assertEquals(NavigatorEvent.InternalLink("ch3.xhtml", """{"href":"origin"}"""), events[1])
        assertEquals(NavigatorEvent.HighlightRequest("ch1.xhtml", "hi", 0.3f, "b", "a"), events[2])
        assertEquals(NavigatorEvent.AnnotationGlyphTap("ch1.xhtml", "ann-7"), events[3])
        job.cancel()
    }

    @Test
    fun `scrollBoundary maps both flags`() = runTest {
        val presenter = FakeReaderPresenter()
        presenter.scrollBoundaryResult = ScrollBoundary(atForwardBoundary = true, atBackwardBoundary = false)
        val nav = navigator(presenter, CoroutineScope(UnconfinedTestDispatcher()))

        val boundary = nav.scrollBoundary()
        assertTrue(boundary.atForwardBoundary)
        assertTrue(!boundary.atBackwardBoundary)
    }

    @Test
    fun `followReadaloudSentence maps presenter result`() = runTest {
        val presenter = FakeReaderPresenter()
        presenter.followReadaloudResult = ReadaloudFollowResult.OffPage
        val nav = navigator(presenter, CoroutineScope(UnconfinedTestDispatcher()))

        assertEquals(NavigatorFollowResult.OffPage, nav.followReadaloudSentence("sentence"))
        assertEquals(listOf("sentence"), presenter.recordedFollowReadaloud)
    }

    @Test
    fun `applyDecorations maps NavigatorDecorations and forwards them to the host block`() = runTest {
        val presenter = FakeReaderPresenter()
        val applied = mutableListOf<Pair<List<Decoration>, String>>()
        val nav = navigator(
            presenter,
            CoroutineScope(UnconfinedTestDispatcher()),
            applyReadiumDecorations = { decorations, group -> applied += decorations to group },
        )

        nav.applyDecorations(
            group = "search",
            decorations = listOf(
                NavigatorDecoration.SearchMark(id = "search_0", locatorJson = "{}", isCurrent = true),
                NavigatorDecoration.SearchMark(id = "search_1", locatorJson = "{}", isCurrent = false),
            ),
        )

        assertEquals(1, applied.size)
        val (decorations, group) = applied.single()
        assertEquals("search", group)
        assertEquals(listOf("search_0", "search_1"), decorations.map { it.id })
    }

    @Test
    fun `toReadiumDecoration drops bold-italic-only emphasis but maps underline`() {
        val fakeLocator = mockk<Locator>(relaxed = true)
        val boldOnly = NavigatorDecoration.Emphasis(
            id = "e1",
            locatorJson = "{}",
            styles = setOf(com.riffle.core.models.EmphasisStyle.BOLD),
        )
        val underline = NavigatorDecoration.Emphasis(
            id = "e2",
            locatorJson = "{}",
            styles = setOf(com.riffle.core.models.EmphasisStyle.UNDERLINE),
        )
        assertNull(boldOnly.toReadiumDecoration({ fakeLocator }, { 0 }))
        val d = underline.toReadiumDecoration({ fakeLocator }, { 0 })
        assertEquals("e2", d?.id)
        assertTrue(d?.style is Decoration.Style.Underline)
    }

    @Test
    fun `toReadiumDecoration returns null when locator cannot be parsed`() {
        val highlight = NavigatorDecoration.Highlight(id = "h1", locatorJson = "nope", color = "#FFFF00")
        assertNull(highlight.toReadiumDecoration({ null }, { 0 }))
    }
}
