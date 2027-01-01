package com.riffle.app.harness

import androidx.test.platform.app.InstrumentationRegistry
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest

/**
 * Wraps MockWebServer to serve canned ABS API responses for instrumented tests.
 * All constants are stable identifiers that tests can reference without magic strings.
 */
class StubAbsServer(
    private val epubBytesProvider: (() -> ByteArray)? = null,
) {

    companion object {
        const val TEST_SERVER_VERSION = "2.26.0"
        const val TEST_USER_ID = "test-user-id"
        const val TEST_TOKEN = "test-token"
        const val TEST_REFRESH_TOKEN = "test-refresh-token"
        const val TEST_LIBRARY_ID = "lib-test-1"
        const val TEST_LIBRARY_NAME = "Test Library"
        const val TEST_ITEM_ID = "item-test-1"
        const val TEST_ITEM_TITLE = "Test EPUB"
        const val TEST_ITEM_AUTHOR = "Test Author"
        const val TEST_FILE_INO = "ino-test-1"
        const val TEST_SERIES_ID = "series-test-1"
        const val TEST_SERIES_NAME = "Test Series"
        const val TEST_COLLECTION_ID = "collection-test-1"
        const val TEST_COLLECTION_NAME = "Test Collection"
        const val TEST_PLAYLIST_ID = "playlist-test-1"
        const val TEST_PLAYLIST_NAME = "To Read"
        const val TEST_STANDALONE_ITEM_ID = "item-test-2"
        const val TEST_STANDALONE_ITEM_TITLE = "Test EPUB Standalone"
        const val TEST_STANDALONE_FILE_INO = "ino-test-2"
        const val TEST_PDF_ITEM_ID = "item-test-3"
        const val TEST_PDF_ITEM_TITLE = "Test PDF"
        const val TEST_PDF_FILE_INO = "ino-test-3"
        const val TEST_FOOTNOTE_ITEM_ID = "item-test-4"
        const val TEST_FOOTNOTE_ITEM_TITLE = "Test Footnotes EPUB"
        const val TEST_FOOTNOTE_FILE_INO = "ino-test-4"
        const val TEST_PADDING_ITEM_ID_1 = "item-test-5"
        const val TEST_PADDING_ITEM_TITLE_1 = "Test EPUB 5"
        const val TEST_PADDING_FILE_INO_1 = "ino-test-5"
        const val TEST_PADDING_ITEM_ID_2 = "item-test-6"
        const val TEST_PADDING_ITEM_TITLE_2 = "Test EPUB 6"
        const val TEST_PADDING_FILE_INO_2 = "ino-test-6"
        // Dedicated item for tests that supply a custom epub via epubBytesProvider.
        // Using a separate ID ensures the custom epub is never confused with the
        // standard test.epub that other test classes cache on disk for TEST_STANDALONE_ITEM_ID.
        const val TEST_CUSTOM_EPUB_ITEM_ID = "item-test-custom"
        const val TEST_CUSTOM_EPUB_ITEM_TITLE = "Test Custom EPUB"
        const val TEST_CUSTOM_EPUB_FILE_INO = "ino-test-custom"
    }

    private val _sessionSyncCount = java.util.concurrent.atomic.AtomicInteger(0)
    val sessionSyncCount: Int get() = _sessionSyncCount.get()

    @Volatile var lastProgressPath: String? = null
        private set
    @Volatile var lastProgressBody: String? = null
        private set

    private val server = MockWebServer()

    val baseUrl: String get() = server.url("/").toString().trimEnd('/')

    fun start() {
        server.dispatcher = StubDispatcher()
        server.start()
    }

    fun shutdown() = server.shutdown()

    private inner class StubDispatcher : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse = when {
            request.path == "/status" -> statusResponse()
            request.path == "/login" && request.method == "POST" -> loginResponse()
            request.path == "/auth/refresh" && request.method == "POST" -> refreshResponse()
            request.path == "/api/libraries" -> librariesResponse()
            request.path == "/api/libraries/$TEST_LIBRARY_ID/items" -> libraryItemsResponse()
            request.path == "/api/libraries/$TEST_LIBRARY_ID/series?limit=500" -> seriesResponse()
            request.path == "/api/libraries/$TEST_LIBRARY_ID/collections?limit=500" -> collectionsResponse()
            request.path == "/api/libraries/$TEST_LIBRARY_ID/playlists?limit=500" -> playlistsResponse()
            request.path == "/api/playlists" && request.method == "POST" -> playlistCreateResponse(request)
            request.path?.matches(Regex("/api/playlists/[^/]+/item")) == true && request.method == "POST" -> playlistItemAddResponse()
            request.path?.matches(Regex("/api/playlists/[^/]+/item/[^/]+")) == true && request.method == "DELETE" -> playlistItemRemoveResponse()
            request.path == "/api/items/$TEST_ITEM_ID" -> itemResponse()
            request.path == "/api/items/$TEST_ITEM_ID/ebook/$TEST_FILE_INO" -> epubFileResponse()
            request.path == "/api/items/$TEST_STANDALONE_ITEM_ID" -> standaloneItemResponse()
            request.path == "/api/items/$TEST_STANDALONE_ITEM_ID/ebook/$TEST_STANDALONE_FILE_INO" -> epubFileResponse()
            request.path == "/api/items/$TEST_PDF_ITEM_ID" -> pdfItemResponse()
            request.path == "/api/items/$TEST_PDF_ITEM_ID/ebook/$TEST_PDF_FILE_INO" -> pdfFileResponse()
            request.path == "/api/items/$TEST_FOOTNOTE_ITEM_ID" -> footnoteItemResponse()
            request.path == "/api/items/$TEST_FOOTNOTE_ITEM_ID/ebook/$TEST_FOOTNOTE_FILE_INO" -> footnoteFileResponse()
            request.path == "/api/items/$TEST_CUSTOM_EPUB_ITEM_ID" -> customEpubItemResponse()
            request.path == "/api/items/$TEST_CUSTOM_EPUB_ITEM_ID/ebook/$TEST_CUSTOM_EPUB_FILE_INO" -> epubFileResponse()
            request.path == "/api/me" && request.method == "GET" -> meResponse()
            request.path?.matches(Regex("/api/me/progress/[^/]+")) == true && request.method == "GET" -> progressGetResponse()
            request.path?.matches(Regex("/api/me/progress/[^/]+")) == true && request.method == "PATCH" -> progressSyncResponse(request)
            else -> MockResponse().setResponseCode(404)
        }
    }

    // ABS's unauthenticated `/status` carries serverVersion; SourceReachabilityObserver probes it
    // to decide a source is reachable, so the stub must serve it or the harness goes offline.
    private fun statusResponse() = json(
        200,
        """{"serverVersion":"$TEST_SERVER_VERSION","isInit":true,"app":"audiobookshelf"}"""
    )

    // ABS 3 (>= 2.26.0) returns a short-lived accessToken plus a rotating refreshToken in the body
    // when the client sends x-return-tokens: true (the mobile path). The legacy long-lived `token`
    // field is gone, so the stub must model the new contract or login yields no bearer.
    private fun loginResponse() = json(
        200,
        """{"user":{"id":"$TEST_USER_ID","username":"testuser","accessToken":"$TEST_TOKEN","refreshToken":"$TEST_REFRESH_TOKEN"}}"""
    )

    private fun refreshResponse() = json(
        200,
        """{"user":{"id":"$TEST_USER_ID","username":"testuser","accessToken":"$TEST_TOKEN","refreshToken":"$TEST_REFRESH_TOKEN"}}"""
    )

    private fun librariesResponse() = json(
        200,
        """{"libraries":[{"id":"$TEST_LIBRARY_ID","name":"$TEST_LIBRARY_NAME","mediaType":"book","settings":{"audiobooksOnly":false}}]}"""
    )

    private fun libraryItemsResponse() = json(
        200,
        """{"results":[
          {"id":"$TEST_ITEM_ID","libraryId":"$TEST_LIBRARY_ID","media":{"metadata":{"title":"$TEST_ITEM_TITLE","authorName":"$TEST_ITEM_AUTHOR","genres":null},"ebookFormat":"epub","ebookFile":{"ino":"$TEST_FILE_INO"}},"userMediaProgress":null},
          {"id":"$TEST_STANDALONE_ITEM_ID","libraryId":"$TEST_LIBRARY_ID","media":{"metadata":{"title":"$TEST_STANDALONE_ITEM_TITLE","authorName":"$TEST_ITEM_AUTHOR","genres":null},"ebookFormat":"epub","ebookFile":{"ino":"$TEST_STANDALONE_FILE_INO"}},"userMediaProgress":null},
          {"id":"$TEST_PDF_ITEM_ID","libraryId":"$TEST_LIBRARY_ID","media":{"metadata":{"title":"$TEST_PDF_ITEM_TITLE","authorName":"$TEST_ITEM_AUTHOR","genres":null},"ebookFormat":"pdf","ebookFile":{"ino":"$TEST_PDF_FILE_INO"}},"userMediaProgress":null},
          {"id":"$TEST_FOOTNOTE_ITEM_ID","libraryId":"$TEST_LIBRARY_ID","media":{"metadata":{"title":"$TEST_FOOTNOTE_ITEM_TITLE","authorName":"$TEST_ITEM_AUTHOR","genres":null},"ebookFormat":"epub","ebookFile":{"ino":"$TEST_FOOTNOTE_FILE_INO"}},"userMediaProgress":null},
          {"id":"$TEST_PADDING_ITEM_ID_1","libraryId":"$TEST_LIBRARY_ID","media":{"metadata":{"title":"$TEST_PADDING_ITEM_TITLE_1","authorName":"$TEST_ITEM_AUTHOR","genres":null},"ebookFormat":"epub","ebookFile":{"ino":"$TEST_PADDING_FILE_INO_1"}},"userMediaProgress":null},
          {"id":"$TEST_CUSTOM_EPUB_ITEM_ID","libraryId":"$TEST_LIBRARY_ID","media":{"metadata":{"title":"$TEST_CUSTOM_EPUB_ITEM_TITLE","authorName":"$TEST_ITEM_AUTHOR","genres":null},"ebookFormat":"epub","ebookFile":{"ino":"$TEST_CUSTOM_EPUB_FILE_INO"}},"userMediaProgress":null}
        ]}"""
    )

    private fun itemResponse() = json(
        200,
        """{"id":"$TEST_ITEM_ID","media":{"ebookFile":{"ino":"$TEST_FILE_INO"}}}"""
    )

    private fun standaloneItemResponse() = json(
        200,
        """{"id":"$TEST_STANDALONE_ITEM_ID","media":{"ebookFile":{"ino":"$TEST_STANDALONE_FILE_INO"}}}"""
    )

    private fun pdfItemResponse() = json(
        200,
        """{"id":"$TEST_PDF_ITEM_ID","media":{"ebookFile":{"ino":"$TEST_PDF_FILE_INO"}}}"""
    )

    private fun epubFileResponse(): MockResponse {
        val context = InstrumentationRegistry.getInstrumentation().context
        val bytes = epubBytesProvider?.invoke()
            ?: context.assets.open("test.epub").use { it.readBytes() }
        return MockResponse()
            .setResponseCode(200)
            .addHeader("Content-Type", "application/epub+zip")
            .setBody(okio.Buffer().write(bytes))
    }

    private fun pdfFileResponse(): MockResponse {
        val context = InstrumentationRegistry.getInstrumentation().context
        val bytes = context.assets.open("test.pdf").use { it.readBytes() }
        return MockResponse()
            .setResponseCode(200)
            .addHeader("Content-Type", "application/pdf")
            .setBody(okio.Buffer().write(bytes))
    }

    private fun footnoteItemResponse() = json(
        200,
        """{"id":"$TEST_FOOTNOTE_ITEM_ID","media":{"ebookFile":{"ino":"$TEST_FOOTNOTE_FILE_INO"}}}"""
    )

    private fun customEpubItemResponse() = json(
        200,
        """{"id":"$TEST_CUSTOM_EPUB_ITEM_ID","media":{"ebookFile":{"ino":"$TEST_CUSTOM_EPUB_FILE_INO"}}}"""
    )

    private fun footnoteFileResponse(): MockResponse {
        val context = InstrumentationRegistry.getInstrumentation().context
        val bytes = context.assets.open("test-footnotes.epub").use { it.readBytes() }
        return MockResponse()
            .setResponseCode(200)
            .addHeader("Content-Type", "application/epub+zip")
            .setBody(okio.Buffer().write(bytes))
    }

    private fun seriesResponse() = json(
        200,
        """{"results":[{"id":"$TEST_SERIES_ID","libraryId":"$TEST_LIBRARY_ID","name":"$TEST_SERIES_NAME","books":[{"id":"$TEST_ITEM_ID","libraryId":"$TEST_LIBRARY_ID","seriesSequence":"1","media":{"metadata":{"title":"$TEST_ITEM_TITLE","authorName":"$TEST_ITEM_AUTHOR","genres":null},"ebookFormat":"epub","ebookFile":{"ino":"$TEST_FILE_INO"}},"userMediaProgress":null}]}]}"""
    )

    private fun collectionsResponse() = json(
        200,
        """{"results":[{"id":"$TEST_COLLECTION_ID","libraryId":"$TEST_LIBRARY_ID","name":"$TEST_COLLECTION_NAME","books":[{"id":"$TEST_ITEM_ID","libraryId":"$TEST_LIBRARY_ID","media":{"metadata":{"title":"$TEST_ITEM_TITLE","authorName":"$TEST_ITEM_AUTHOR","genres":null},"ebookFormat":"epub","ebookFile":{"ino":"$TEST_FILE_INO"}},"userMediaProgress":null}]}]}"""
    )

    private fun playlistsResponse() = json(
        200,
        """{"results":[]}"""
    )

    private fun playlistCreateResponse(request: RecordedRequest): MockResponse {
        // Consume body to avoid leaving it on the wire; minimal valid playlist response.
        request.body.readUtf8()
        return json(
            200,
            """{"id":"playlist-new","libraryId":"$TEST_LIBRARY_ID","name":"$TEST_PLAYLIST_NAME","items":[]}"""
        )
    }

    private fun playlistItemAddResponse() = json(200, "{}")

    private fun playlistItemRemoveResponse() = json(200, "{}")

    private fun meResponse() = json(
        200,
        """{"mediaProgress":[]}"""
    )

    private fun progressGetResponse() = json(
        200,
        """{"ebookLocation":"","ebookProgress":0.0,"lastUpdate":-1}"""
    )

    private fun progressSyncResponse(request: RecordedRequest): MockResponse {
        lastProgressPath = request.path
        lastProgressBody = request.body.readUtf8()
        _sessionSyncCount.incrementAndGet()
        return json(200, "{}")
    }

    private fun json(code: Int, body: String) = MockResponse()
        .setResponseCode(code)
        .addHeader("Content-Type", "application/json")
        .setBody(body)
}
