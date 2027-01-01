package com.riffle.app.feature.reader

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.readium.r2.shared.util.Try
import org.readium.r2.shared.util.asset.AssetRetriever
import org.readium.r2.shared.util.AbsoluteUrl
import org.readium.r2.streamer.PublicationOpener
import java.io.File
import org.koin.test.KoinTest
import org.koin.test.inject
import com.riffle.feature.reader.activeTocHref
import com.riffle.feature.reader.buildRailSegments
import com.riffle.feature.reader.findActiveEntry
import com.riffle.feature.reader.findActiveSegmentIndex

/**
 * Integration test: extract TOC from the bundled test EPUB and verify active entry detection.
 *
 * Opens the real test.epub via Readium's PublicationOpener, extracts its tableOfContents,
 * maps to TocEntry, and verifies that findActiveEntry resolves the correct entry for known hrefs.
 */
@RunWith(AndroidJUnit4::class)
class TocIntegrationTest : KoinTest {

    @get:Rule val tmp = TemporaryFolder()

    val assetRetriever: AssetRetriever by inject()
    val publicationOpener: PublicationOpener by inject()


    @Test
    fun testEpubHasThreeTopLevelChapters() = runTest {
        val pub = openTestEpub()

        val entries = pub.tableOfContents.toTocEntries()

        assertEquals(3, entries.size)
        assertTrue("Expected chapter 1 title", entries[0].title.contains("1", ignoreCase = true))
        assertTrue("Expected chapter 2 title", entries[1].title.contains("2", ignoreCase = true))
        assertTrue("Expected chapter 3 title", entries[2].title.contains("3", ignoreCase = true))
    }

    @Test
    fun chapter1HasSubsections() = runTest {
        val pub = openTestEpub()

        val entries = pub.tableOfContents.toTocEntries()

        assertTrue("Chapter 1 should have children", entries[0].children.isNotEmpty())
        assertEquals(3, entries[0].children.size)
    }

    @Test
    fun findActiveEntryResolvesChapter3FromHref() = runTest {
        val pub = openTestEpub()
        val entries = pub.tableOfContents.toTocEntries()

        val chapter3HrefFragment = "chapter3"
        val chapter3Entry = entries.find { it.href.contains(chapter3HrefFragment) }
        assertNotNull("Expected a chapter 3 entry in TOC", chapter3Entry)

        val active = findActiveEntry(entries, chapter3Entry!!.href)

        assertNotNull("findActiveEntry should find chapter 3", active)
        assertTrue("Active entry href should contain 'chapter3'", active!!.href.contains("chapter3"))
    }

    @Test
    fun findActiveEntryResolvesSubsectionFromHref() = runTest {
        val pub = openTestEpub()
        val entries = pub.tableOfContents.toTocEntries()
        val chapter1 = entries.first()
        val section11 = chapter1.children.firstOrNull { it.href.contains("#") }
        assertNotNull("Expected a subsection entry under chapter 1", section11)

        val active = findActiveEntry(entries, section11!!.href)

        assertNotNull("findActiveEntry should find the subsection", active)
        assertEquals(section11.href, active!!.href)
    }

    @Test
    fun chapter2HasThreeSubsections() = runTest {
        val pub = openTestEpub()
        val entries = pub.tableOfContents.toTocEntries()
        val chapter2 = entries.find { it.href.contains("chapter2") }
        assertNotNull("Expected a chapter 2 entry", chapter2)
        assertEquals("Chapter 2 should have 3 subsections", 3, chapter2!!.children.size)
    }

    @Test
    fun railSegmentsAreAllTopLevelChapters() = runTest {
        val pub = openTestEpub()
        val entries = pub.tableOfContents.toTocEntries()

        val segments = buildRailSegments(entries)
        assertEquals("Rail should have one segment per top-level chapter plus same-file sub-sections", 7, segments.size)
        assertTrue("Segment 0 href should contain 'chapter1'", segments[0].href.contains("chapter1"))
        assertTrue("Segment 3 href should contain 'chapter2'", segments[3].href.contains("chapter2"))
        assertTrue("Segment 6 href should contain 'chapter3'", segments[6].href.contains("chapter3"))
    }

    @Test
    fun activeSegmentIsChapter2WhenLocatorIsInChapter2() = runTest {
        val pub = openTestEpub()
        val entries = pub.tableOfContents.toTocEntries()

        val chapter2 = entries.find { it.href.contains("chapter2") }
        assertNotNull("Expected a chapter 2 entry in TOC", chapter2)
        val section23 = chapter2!!.children.find { it.href.contains("s3") }
        assertNotNull("Expected section 2.3 under chapter 2", section23)

        val segments = buildRailSegments(entries)
        val activeIndex = findActiveSegmentIndex(segments, section23!!.href)
        assertEquals("Chapter 2 section 3 (index 5) should be active when locator is in chapter 2 section 3", 5, activeIndex)
    }

    @Test
    fun activeTocHrefHighlightsSubsectionAfterTocNavigation() = runTest {
        val pub = openTestEpub()
        val entries = pub.tableOfContents.toTocEntries()
        val chapter1 = entries.first()
        val section11 = chapter1.children.firstOrNull { it.href.contains("#") }
        assertNotNull("Expected a fragment-anchored subsection under chapter 1", section11)

        // Simulate: locator is at the chapter1 resource (no fragment); the user last
        // navigated via TOC to section11 (full href with fragment).
        val locatorHref = section11!!.href.substringBefore("#")
        val resolvedHref = activeTocHref(locatorHref, section11.href)

        val active = findActiveEntry(entries, resolvedHref!!)
        assertNotNull("activeTocHref + findActiveEntry should resolve the subsection", active)
        assertEquals(
            "Active entry should be the subsection, not the parent chapter",
            section11.href,
            active!!.href,
        )
    }

    private suspend fun openTestEpub() = run {
        val context = InstrumentationRegistry.getInstrumentation().context
        val epubBytes = context.assets.open("test.epub").use { it.readBytes() }
        val epubFile = File(tmp.newFolder("epub"), "test.epub").also { it.writeBytes(epubBytes) }
        val url = AbsoluteUrl("file://${epubFile.absolutePath}")!!
        val asset = (assetRetriever.retrieve(url) as Try.Success).value
        (publicationOpener.open(asset, allowUserInteraction = false) as Try.Success).value
    }
}
