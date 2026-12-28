package com.riffle.core.catalog.kavita

import com.riffle.core.domain.TO_READ_PLAYLIST_NAME
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Pins the Kavita "To Read" surface. It mirrors ABS's PlaylistsCapability (findPlaylist / create /
 * add / remove by the well-known [TO_READ_PLAYLIST_NAME]) but is backed by Kavita Reading Lists, so
 * the shared ToReadRepository drives both platforms identically. Guards the reading-list wiring:
 * lookup-by-name, create-when-missing, chapter→series resolution for add, and item-id resolution
 * for remove.
 */
class KavitaCatalogReadingListTest {

    private val jsonCt = headersOf("Content-Type", "application/json")

    private class Recorder {
        val posts = mutableListOf<Pair<String, String>>() // path, body
    }

    private fun HttpRequestData.bodyText(): String =
        (body as? OutgoingContent.ByteArrayContent)?.bytes()?.decodeToString() ?: ""

    private fun catalog(
        recorder: Recorder,
        lists: String = """[{"id":7,"title":"To Read","itemCount":1},{"id":8,"title":"Later"}]""",
        items: String = """[{"id":55,"chapterId":1001,"seriesId":20,"readingListId":7}]""",
    ): KavitaCatalog {
        val engine = MockEngine { request: HttpRequestData ->
            val path = request.url.encodedPath
            val body = request.bodyText()
            when {
                path.endsWith("/api/ReadingList/lists") -> {
                    recorder.posts += path to body
                    // Second page empty so pagination stops.
                    val page = request.url.parameters["PageNumber"]?.toIntOrNull() ?: 1
                    respond(if (page == 1) lists else "[]", HttpStatusCode.OK, jsonCt)
                }
                path.endsWith("/api/ReadingList/items") -> respond(items, HttpStatusCode.OK, jsonCt)
                path.endsWith("/api/Reader/chapter-info") ->
                    respond("""{"seriesId":20,"libraryId":1}""", HttpStatusCode.OK, jsonCt)
                path.endsWith("/api/ReadingList/create") -> {
                    recorder.posts += path to body
                    respond("""{"id":9,"title":"To Read"}""", HttpStatusCode.OK, jsonCt)
                }
                path.endsWith("/api/ReadingList/update-by-multiple") -> {
                    recorder.posts += path to body
                    respond("", HttpStatusCode.OK, jsonCt)
                }
                path.endsWith("/api/ReadingList/delete-item") -> {
                    recorder.posts += path to body
                    respond("", HttpStatusCode.OK, jsonCt)
                }
                else -> respond("[]", HttpStatusCode.OK, jsonCt)
            }
        }
        val client = HttpClient(engine)
        val config = KavitaCatalogConfig(baseUrl = "https://kavita.test", apiKey = "k", jwt = "jwt", insecureAllowed = false)
        val http = KavitaHttpClient(client = client, baseUrl = config.baseUrl, apiKey = config.apiKey, initialJwt = config.jwt)
        return KavitaCatalog(config = config, http = http, bytesClient = client)
    }

    @Test
    fun findPlaylistReturnsTheToReadListWithItsItems() = runTest {
        val found = catalog(Recorder()).findPlaylist(rootId = "1", name = TO_READ_PLAYLIST_NAME)
        assertNotNull(found)
        assertEquals("7", found.id)
        assertEquals(TO_READ_PLAYLIST_NAME, found.name)
        assertEquals(listOf("1001"), found.itemIds)
    }

    @Test
    fun createPlaylistCreatesWhenMissingAndAddsTheInitialItem() = runTest {
        val rec = Recorder()
        // No "To Read" list present → must create one, then add the seeded chapter.
        val created = catalog(rec, lists = """[{"id":8,"title":"Later"}]""")
            .createPlaylist(rootId = "1", name = TO_READ_PLAYLIST_NAME, initialItemId = "1001")
        assertEquals("9", created.id)
        assertTrue(rec.posts.any { it.first.endsWith("/api/ReadingList/create") }, "expected a create call")
        val add = rec.posts.firstOrNull { it.first.endsWith("/api/ReadingList/update-by-multiple") }
        assertNotNull(add, "expected the initial item to be added")
        assertTrue(add.second.contains("1001"), "update-by-multiple must carry the chapter id: ${add.second}")
        assertTrue(add.second.contains("\"seriesId\":20"), "update-by-multiple must carry the resolved series id: ${add.second}")
    }

    @Test
    fun addItemResolvesSeriesAndPostsUpdateByMultiple() = runTest {
        val rec = Recorder()
        catalog(rec).addItemToPlaylist(playlistId = "7", itemId = "1001")
        val add = rec.posts.firstOrNull { it.first.endsWith("/api/ReadingList/update-by-multiple") }
        assertNotNull(add)
        assertTrue(add.second.contains("\"readingListId\":7"), add.second)
        assertTrue(add.second.contains("1001"), add.second)
        // Kavita 500s on a missing volumeIds array; the empty list must be forced onto the wire.
        assertTrue(add.second.contains("\"volumeIds\":[]"), "volumeIds must be sent so Kavita does not 500: ${add.second}")
    }

    @Test
    fun removeItemResolvesTheReadingListItemIdAndDeletes() = runTest {
        val rec = Recorder()
        catalog(rec).removeItemFromPlaylist(playlistId = "7", itemId = "1001")
        val del = rec.posts.firstOrNull { it.first.endsWith("/api/ReadingList/delete-item") }
        assertNotNull(del, "expected a delete-item call")
        // chapterId 1001 maps to reading-list item id 55 — the delete must target the item id.
        assertTrue(del.second.contains("\"readingListItemId\":55"), del.second)
    }
}
