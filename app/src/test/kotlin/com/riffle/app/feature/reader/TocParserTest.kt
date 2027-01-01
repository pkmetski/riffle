package com.riffle.app.feature.reader

import android.net.FakeUri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.util.RelativeUrl
import org.readium.r2.shared.util.Url

class TocParserTest {

    // Readium's Url(String) routes through android.net.Uri, which is unmocked under the stock
    // (non-Robolectric) Android test stub jar this module uses. Build a RelativeUrl backed by
    // android.net.FakeUri via Unsafe instead — the same JVM Url-fixture seam as
    // HighlightsPublicationFactoryTest and EpubReaderViewModelHighlightsSourceTest.
    @Suppress("UNCHECKED_CAST")
    private fun relUrl(href: String): Url {
        val unsafe = Class.forName("sun.misc.Unsafe")
            .getDeclaredField("theUnsafe")
            .also { it.isAccessible = true }
            .get(null) as sun.misc.Unsafe
        val url = unsafe.allocateInstance(RelativeUrl::class.java) as RelativeUrl
        RelativeUrl::class.java.getDeclaredField("uri")
            .also { it.isAccessible = true }
            .set(url, FakeUri(href))
        return url
    }

    @Test
    fun flatLinksMapToFlatTocEntries() {
        val links = listOf(
            Link(href = relUrl("chapter1.xhtml"), title = "Chapter 1"),
            Link(href = relUrl("chapter2.xhtml"), title = "Chapter 2"),
            Link(href = relUrl("chapter3.xhtml"), title = "Chapter 3"),
        )

        val entries = links.toTocEntries()

        assertEquals(3, entries.size)
        assertEquals("Chapter 1", entries[0].title)
        assertEquals("Chapter 2", entries[1].title)
        assertEquals("Chapter 3", entries[2].title)
        assertTrue(entries[0].children.isEmpty())
    }

    @Test
    fun nestedLinksMapToNestedTocEntries() {
        val links = listOf(
            Link(
                href = relUrl("chapter1.xhtml"), title = "Chapter 1",
                children = listOf(
                    Link(href = relUrl("chapter1.xhtml#s1"), title = "Section 1.1"),
                    Link(href = relUrl("chapter1.xhtml#s2"), title = "Section 1.2"),
                )
            ),
            Link(href = relUrl("chapter2.xhtml"), title = "Chapter 2"),
        )

        val entries = links.toTocEntries()

        assertEquals(2, entries.size)
        assertEquals("Chapter 1", entries[0].title)
        assertEquals(2, entries[0].children.size)
        assertEquals("Section 1.1", entries[0].children[0].title)
        assertEquals("Section 1.2", entries[0].children[1].title)
        assertTrue(entries[1].children.isEmpty())
    }

    @Test
    fun linkWithoutTitleProducesBlankTitleEntry() {
        val links = listOf(
            Link(href = relUrl("chapter1.xhtml"), title = null),
        )

        val entries = links.toTocEntries()

        assertEquals(1, entries.size)
        assertEquals("", entries[0].title)
        assertTrue(entries[0].href.contains("chapter1"))
    }

    @Test
    fun hrefIsPreservedInTocEntry() {
        val link = Link(href = relUrl("chapter3.xhtml"), title = "Chapter 3")

        val entry = listOf(link).toTocEntries().first()

        assertTrue("Expected href to contain 'chapter3' but was '${entry.href}'", entry.href.contains("chapter3"))
    }
}
