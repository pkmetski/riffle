package com.riffle.core.catalog.gutenberg

import com.riffle.core.catalog.BookFormat
import com.riffle.core.catalog.CatalogFileHandle
import com.riffle.core.catalog.FacetSelection
import com.riffle.core.models.SourceType
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.readAvailable
import io.ktor.utils.io.writeFully
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

class GutenbergCatalogTest {

    private val responses = ArrayDeque<Pair<HttpStatusCode, String>>()
    private val requests = mutableListOf<HttpRequestData>()
    private lateinit var catalog: GutenbergCatalog

    private fun enqueue(body: String, status: Int = 200) {
        responses.addLast(HttpStatusCode.fromValue(status) to body)
    }

    private fun lastPath(): String = requests.last().url.encodedPathAndQuery

    @BeforeTest
    fun setUp() {
        val engine = MockEngine { request ->
            requests += request
            val (status, body) = responses.removeFirst()
            respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val client = HttpClient(engine)
        val http = GutenbergHttpClient(client = client, userAgent = "Riffle/test", retryDelaysMs = emptyList())
        catalog = GutenbergCatalog(
            http = http,
            bytesClient = client,
            userAgent = "Riffle/test",
            apiBase = API_BASE,
        )
    }

    // ---- Contract ------------------------------------------------------------

    @Test
    fun `sourceType is GUTENBERG`() {
        assertEquals(SourceType.GUTENBERG, catalog.sourceType)
    }

    @Test
    fun `listRoots returns a single Books root`() = runTest {
        val roots = catalog.listRoots()
        assertEquals(1, roots.size)
        assertEquals(GutenbergCatalog.ROOT_BOOKS, roots.single().id)
        assertEquals("Books", roots.single().name)
    }

    @Test
    fun `listFacets returns the curated topic set for the books root`() = runTest {
        val facets = catalog.listFacets(GutenbergCatalog.ROOT_BOOKS)
        assertTrue(facets.isNotEmpty(), "expected curated topics, got $facets")
        assertTrue(facets.any { it.key == "topic:fiction" })
    }

    @Test
    fun `listFacets returns the curated language filters for the books root`() = runTest {
        val facets = catalog.listFacets(GutenbergCatalog.ROOT_BOOKS)
        assertTrue(facets.any { it.key == "language:en" }, "English language facet missing from $facets")
        assertTrue(facets.any { it.key == "language:fr" }, "French language facet missing from $facets")
    }

    @Test
    fun `listFacets is empty for unknown roots`() = runTest {
        assertTrue(catalog.listFacets("bogus").isEmpty())
    }

    // ---- Browse --------------------------------------------------------------

    @Test
    fun `browse hits page=1 for page 0 and maps items to CatalogItem`() = runTest {
        enqueue(BOOKS_PAGE_1)
        val items = catalog.browse(rootId = GutenbergCatalog.ROOT_BOOKS, page = 0, pageSize = 32)
        assertTrue(lastPath().contains("page=1"), "expected page=1 in ${lastPath()}")
        assertEquals(3, items.size)
        val pride = items.first { it.id == "1342" }
        assertEquals("Pride and Prejudice", pride.title)
        assertEquals("Austen, Jane", pride.author)
        assertEquals(BookFormat.Epub, pride.ebookFormat)
        assertEquals("English", pride.language)
    }

    @Test
    fun `browse threads the topic facet into the query string`() = runTest {
        enqueue(BOOKS_PAGE_1)
        catalog.browse(
            rootId = GutenbergCatalog.ROOT_BOOKS,
            page = 0,
            pageSize = 32,
            facet = FacetSelection("topic:fiction"),
        )
        assertTrue(lastPath().contains("topic=fiction"), "expected topic=fiction in ${lastPath()}")
    }

    @Test
    fun `browse threads the language facet into the query string`() = runTest {
        enqueue(BOOKS_PAGE_1)
        catalog.browse(
            rootId = GutenbergCatalog.ROOT_BOOKS,
            page = 0,
            pageSize = 32,
            facet = FacetSelection("language:fr"),
        )
        assertTrue(lastPath().contains("languages=fr"), "expected languages=fr in ${lastPath()}")
    }

    @Test
    fun `browse for a non-books root returns empty without hitting the network`() = runTest {
        val items = catalog.browse(rootId = "bogus", page = 0, pageSize = 32)
        assertTrue(items.isEmpty())
        assertEquals(0, requests.size)
    }

    // ---- Search --------------------------------------------------------------

    @Test
    fun `search sends the query as URL-encoded`() = runTest {
        enqueue(BOOKS_PAGE_1)
        catalog.search(rootId = GutenbergCatalog.ROOT_BOOKS, query = "jane austen", page = 0, pageSize = 32)
        val path = lastPath()
        assertTrue(
            path.contains("search=jane+austen") || path.contains("search=jane%20austen"),
            "expected encoded query in $path",
        )
    }

    @Test
    fun `faceted search threads the language facet into the query string`() = runTest {
        enqueue(BOOKS_PAGE_1)
        catalog.search(
            rootId = GutenbergCatalog.ROOT_BOOKS,
            query = "dumas",
            page = 0,
            pageSize = 32,
            facet = FacetSelection("language:fr"),
        )
        val path = lastPath()
        assertTrue(path.contains("search=dumas"), "expected search=dumas in $path")
        assertTrue(path.contains("languages=fr"), "expected languages=fr in $path")
    }

    @Test
    fun `search with blank query returns empty and does not hit the network`() = runTest {
        val items = catalog.search(rootId = GutenbergCatalog.ROOT_BOOKS, query = "   ", page = 0, pageSize = 32)
        assertTrue(items.isEmpty())
        assertEquals(0, requests.size)
    }

    // ---- Item lookup ---------------------------------------------------------

    @Test
    fun `getItem resolves numeric ids via the detail endpoint`() = runTest {
        enqueue(BOOK_DETAIL)
        val item = catalog.getItem("1342")
        assertNotNull(item)
        assertEquals("1342", item!!.id)
        assertEquals("Pride and Prejudice", item.title)
        assertTrue(lastPath().startsWith("/books/1342"))
    }

    @Test
    fun `getItem returns null for non-numeric ids`() = runTest {
        assertNull(catalog.getItem("not-a-number"))
        assertEquals(0, requests.size)
    }

    // ---- File access ---------------------------------------------------------

    @Test
    fun `fetchFile returns the epub URL from the item formats map`() = runTest {
        enqueue(BOOK_DETAIL)
        val handle = catalog.fetchFile("1342", BookFormat.Epub)
        assertTrue(handle is CatalogFileHandle.Stream)
        val stream = handle as CatalogFileHandle.Stream
        assertEquals("https://www.gutenberg.org/ebooks/1342.epub3.images", stream.url)
    }

    @Test
    fun `fetchFile rejects non-EPUB formats`() = runTest {
        try {
            catalog.fetchFile("1342", BookFormat.Pdf)
            fail("expected exception")
        } catch (_: RuntimeException) {
            // ok
        }
    }

    @Test
    fun `download exposes EPUB bytes before the response finishes`() = runTest {
        val payload = ByteArray(256 * 1024) { (it % 251).toByte() }
        val head = payload.copyOfRange(0, 64 * 1024)
        val tail = payload.copyOfRange(64 * 1024, payload.size)
        val release = CompletableDeferred<Unit>()
        val pipe = ByteChannel(autoFlush = true)
        val producer = launch {
            pipe.writeFully(head)
            release.await()
            pipe.writeFully(tail)
            pipe.close()
        }

        val client = HttpClient(MockEngine { respond(pipe, HttpStatusCode.OK) })
        val http = GutenbergHttpClient(client = client, userAgent = "Riffle/test", retryDelaysMs = emptyList())
        val streamingCatalog = GutenbergCatalog(
            http = http,
            bytesClient = client,
            userAgent = "Riffle/test",
            apiBase = API_BASE,
        )

        val firstRead = CompletableDeferred<Int>()
        val request = async {
            streamingCatalog.withBytesWithRetry("$API_BASE/book.epub", itemId = "1342") { stream ->
                val buffer = ByteArray(64 * 1024)
                firstRead.complete(stream.channel.readAvailable(buffer))
                while (stream.channel.readAvailable(buffer) >= 0) {
                    // Drain the live response.
                }
            }
        }

        assertTrue(firstRead.await() > 0)
        assertFalse(request.isCompleted, "response should still be receiving streamed bytes")
        release.complete(Unit)
        request.join()
        producer.join()
        client.close()
    }

    private companion object {
        const val API_BASE = "https://gutendex.test"

        val BOOKS_PAGE_1 = """
            {
              "count": 70000,
              "next": "https://gutendex.com/books/?page=2",
              "previous": null,
              "results": [
                {
                  "id": 1342,
                  "title": "Pride and Prejudice",
                  "authors": [
                    { "name": "Austen, Jane", "birth_year": 1775, "death_year": 1817 }
                  ],
                  "translators": [],
                  "subjects": [
                    "England -- Social life and customs -- 19th century -- Fiction",
                    "Love stories",
                    "Sisters -- Fiction"
                  ],
                  "bookshelves": ["Best Books Ever Listings"],
                  "languages": ["en"],
                  "copyright": false,
                  "media_type": "Text",
                  "formats": {
                    "application/epub+zip": "https://www.gutenberg.org/ebooks/1342.epub3.images",
                    "image/jpeg": "https://www.gutenberg.org/cache/epub/1342/pg1342.cover.medium.jpg",
                    "text/html": "https://www.gutenberg.org/ebooks/1342.html"
                  },
                  "download_count": 68901,
                  "summaries": [
                    "Pride and Prejudice, by Jane Austen, is a classic romance novel."
                  ]
                },
                {
                  "id": 84,
                  "title": "Frankenstein; Or, The Modern Prometheus",
                  "authors": [
                    { "name": "Shelley, Mary Wollstonecraft", "birth_year": 1797, "death_year": 1851 }
                  ],
                  "translators": [],
                  "subjects": ["Gothic fiction", "Horror tales"],
                  "bookshelves": ["Gothic Fiction"],
                  "languages": ["en"],
                  "copyright": false,
                  "media_type": "Text",
                  "formats": {
                    "application/epub+zip; charset=utf-8": "https://www.gutenberg.org/ebooks/84.epub3.images",
                    "image/jpeg": "https://www.gutenberg.org/cache/epub/84/pg84.cover.medium.jpg"
                  },
                  "download_count": 55123,
                  "summaries": []
                },
                {
                  "id": 999999,
                  "title": "Missing EPUB Title",
                  "authors": [
                    { "name": "Doe, Unknown" }
                  ],
                  "translators": [],
                  "subjects": ["Test data"],
                  "bookshelves": [],
                  "languages": ["en"],
                  "copyright": false,
                  "media_type": "Text",
                  "formats": {
                    "text/html": "https://www.gutenberg.org/ebooks/999999.html"
                  },
                  "download_count": 0
                }
              ]
            }
        """.trimIndent()

        val BOOK_DETAIL = """
            {
              "id": 1342,
              "title": "Pride and Prejudice",
              "authors": [
                { "name": "Austen, Jane", "birth_year": 1775, "death_year": 1817 }
              ],
              "translators": [],
              "subjects": [
                "England -- Social life and customs -- 19th century -- Fiction",
                "Love stories"
              ],
              "bookshelves": ["Best Books Ever Listings"],
              "languages": ["en"],
              "copyright": false,
              "media_type": "Text",
              "formats": {
                "application/epub+zip": "https://www.gutenberg.org/ebooks/1342.epub3.images",
                "image/jpeg": "https://www.gutenberg.org/cache/epub/1342/pg1342.cover.medium.jpg"
              },
              "download_count": 68901,
              "summaries": [
                "Pride and Prejudice, by Jane Austen, is a classic romance novel."
              ]
            }
        """.trimIndent()
    }
}
