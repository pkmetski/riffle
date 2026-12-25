package com.riffle.feature.reader.controllers

import com.riffle.feature.reader.LocatorJson
import com.riffle.feature.reader.NavigatorSearchMatch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class SearchControllerTest {

    private fun makeController(): SearchController {
        val scope = CoroutineScope(UnconfinedTestDispatcher())
        return SearchController(scope = scope)
    }

    private fun match(href: String, progression: Double, snippet: String = ""): NavigatorSearchMatch =
        NavigatorSearchMatch(
            locatorJson = """{"href":"$href","locations":{"progression":$progression}}""",
            snippet = snippet,
        )

    @Test
    fun `openSearch sets isSearchActive to true`() = runTest {
        val controller = makeController()
        assertFalse(controller.isSearchActive.value)
        controller.openSearch()
        assertTrue(controller.isSearchActive.value)
    }

    @Test
    fun `closeSearch clears query results and index`() = runTest {
        val controller = makeController()
        controller.openSearch()
        controller.onSearchQueryChanged("hello")
        controller.closeSearch()
        assertFalse(controller.isSearchActive.value)
        assertEquals("", controller.searchQuery.value)
        assertEquals(emptyList(), controller.searchResults.value)
        assertEquals(-1, controller.currentSearchIndex.value)
    }

    @Test
    fun `onSearchQueryChanged updates searchQuery`() = runTest {
        val controller = makeController()
        controller.onSearchQueryChanged("kotlin")
        assertEquals("kotlin", controller.searchQuery.value)
    }

    @Test
    fun `nextSearchResult cycles index forward and emits to channel`() = runTest {
        val controller = makeController()
        val m0 = match("ch1.xhtml", 0.0)
        val m1 = match("ch1.xhtml", 0.5)
        val m2 = match("ch2.xhtml", 0.0)
        controller.injectResultsForTest(listOf(m0, m1, m2), startIndex = 0)

        val navEvents = mutableListOf<LocatorJson>()
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher()) {
            controller.searchNavigationEvents.toList(navEvents)
        }

        controller.nextSearchResult()
        assertEquals(1, controller.currentSearchIndex.value)

        controller.nextSearchResult()
        assertEquals(2, controller.currentSearchIndex.value)

        // At the end: stays at last index but still emits the clamped locator again.
        controller.nextSearchResult()
        assertEquals(2, controller.currentSearchIndex.value)

        collectJob.cancel()
        // inject emits m0, then next→m1, next→m2, next(clamped)→m2 again = 4 total
        assertEquals(4, navEvents.size)
    }

    @Test
    fun `prevSearchResult cycles index backward and emits to channel`() = runTest {
        val controller = makeController()
        val m0 = match("ch1.xhtml", 0.0)
        val m1 = match("ch1.xhtml", 0.5)
        controller.injectResultsForTest(listOf(m0, m1), startIndex = 1)

        val navEvents = mutableListOf<LocatorJson>()
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher()) {
            controller.searchNavigationEvents.toList(navEvents)
        }

        controller.prevSearchResult()
        assertEquals(0, controller.currentSearchIndex.value)

        // Already at 0: stays and still emits.
        controller.prevSearchResult()
        assertEquals(0, controller.currentSearchIndex.value)

        collectJob.cancel()
        // inject emits m1, prev→m0, prev(clamped)→m0 again = 3 total
        assertEquals(3, navEvents.size)
    }

    @Test
    fun `closeSearch resets after results populated`() = runTest {
        val controller = makeController()
        controller.injectResultsForTest(listOf(match("ch1.xhtml", 0.1)), startIndex = 0)
        assertTrue(controller.isSearchActive.value)

        controller.closeSearch()
        assertFalse(controller.isSearchActive.value)
        assertEquals(emptyList(), controller.searchResults.value)
        assertEquals(-1, controller.currentSearchIndex.value)
        assertEquals("", controller.searchQuery.value)
    }

    @Test
    fun `bound query routes through navigator search and populates results`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler))
        val controller = SearchController(scope = scope)
        val m0 = match("ch1.xhtml", 0.0, snippet = "first")
        val m1 = match("ch2.xhtml", 0.2, snippet = "second")
        val navigator = FakeEpubNavigator(searchBatches = listOf(listOf(m0), listOf(m1)))
        controller.bind(navigator)
        testScheduler.advanceUntilIdle()

        val navEvents = mutableListOf<LocatorJson>()
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher()) {
            controller.searchNavigationEvents.toList(navEvents)
        }

        controller.onSearchQueryChanged("sea")
        testScheduler.advanceUntilIdle()

        assertEquals("sea", navigator.lastQuery)
        assertEquals(listOf(m0, m1), controller.searchResults.value)
        assertEquals(0, controller.currentSearchIndex.value)
        // The first non-empty batch fires exactly one navigation event (to the first hit).
        assertEquals(listOf(m0.locatorJson), navEvents)

        collectJob.cancel()
    }

    @Test
    fun `rebind preserves active search state and routes later queries through the new navigator`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler))
        val controller = SearchController(scope = scope)
        val m0 = match("ch1.xhtml", 0.0, snippet = "first")
        val nav1 = FakeEpubNavigator(searchBatches = listOf(listOf(m0)))
        controller.bind(nav1)
        testScheduler.advanceUntilIdle()
        controller.onSearchQueryChanged("sea")
        testScheduler.advanceUntilIdle()
        assertEquals(listOf(m0), controller.searchResults.value)
        assertEquals(0, controller.currentSearchIndex.value)

        // A reading-mode flip rebuilds the navigator and re-binds the SAME controller. The active
        // search must survive — results, query and index are NOT wiped (the regression #1 guards).
        val m1 = match("ch2.xhtml", 0.3, snippet = "second")
        val nav2 = FakeEpubNavigator(searchBatches = listOf(listOf(m1)))
        controller.bind(nav2)
        testScheduler.advanceUntilIdle()
        assertEquals("sea", controller.searchQuery.value)
        assertEquals(listOf(m0), controller.searchResults.value)
        assertEquals(0, controller.currentSearchIndex.value)

        // The next query runs through the navigator bound most recently.
        controller.onSearchQueryChanged("ond")
        testScheduler.advanceUntilIdle()
        assertEquals("ond", nav2.lastQuery)
        assertEquals(listOf(m1), controller.searchResults.value)
    }

    @Test
    fun `onSearchQueryChanged debounces at 300ms before performSearch`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler))
        val controller = SearchController(scope = scope)

        // bind(null) starts the debounce coroutine; a null navigator makes performSearch
        // short-circuit to empty, but the debounce still fires and applies the <2 reset branch.
        controller.bind(null)
        testScheduler.advanceUntilIdle()

        controller.setResultsForTest(listOf(match("ch1.xhtml", 0.0)), startIndex = 0)
        assertEquals(0, controller.currentSearchIndex.value)

        controller.onSearchQueryChanged("f")

        advanceTimeBy(299)
        assertEquals(0, controller.currentSearchIndex.value)

        advanceTimeBy(1)
        testScheduler.advanceUntilIdle()
        assertEquals(-1, controller.currentSearchIndex.value)
    }

    private fun SearchController.injectResultsForTest(results: List<NavigatorSearchMatch>, startIndex: Int) {
        openSearch()
        setResultsForTest(results, startIndex)
    }
}
