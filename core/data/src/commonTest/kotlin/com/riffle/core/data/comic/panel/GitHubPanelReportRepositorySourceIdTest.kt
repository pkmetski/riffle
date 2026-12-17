package com.riffle.core.data.comic.panel

import com.riffle.core.domain.comic.panel.PanelDetectionFailureType
import com.riffle.core.domain.comic.panel.PanelDetectionReport
import com.riffle.core.domain.comic.panel.PanelRegion
import com.riffle.core.domain.comic.panel.PanelSource
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GitHubPanelReportRepositorySourceIdTest {

    private val json = Json { ignoreUnknownKeys = true }

    private val reportWithSource = PanelDetectionReport(
        bookId = "src-xyz::komga-book-42",
        pageIndex = 7,
        catalogItemId = "komga-book-42",
        libraryType = "komga",
        imageWidth = 800,
        imageHeight = 1200,
        detectedPanels = listOf(PanelRegion(10, 10, 200, 300)),
        detectedSource = PanelSource.Auto,
        failureType = PanelDetectionFailureType.MergedPanels,
        notes = "Top two panels merged",
        tappedX = 50,
        tappedY = 50,
        tappedPanelIndex = 0,
    )

    private fun captureBodies(): Pair<MutableList<String>, HttpClient> {
        val bodies = mutableListOf<String>()
        val responses = ArrayDeque(
            listOf(
                """{"html_url":"https://gist.github.com/pkmetski/abc","files":{"mask.b64":{"raw_url":"https://raw/mask.b64"}}}""",
                """{"html_url":"https://github.com/pkmetski/riffle/issues/99"}""",
            )
        )
        val client = HttpClient(
            MockEngine { request ->
                bodies += (request.body as io.ktor.http.content.OutgoingContent).toByteArray().decodeToString()
                respond(
                    content = responses.removeFirst(),
                    status = HttpStatusCode.Created,
                    headers = headersOf("Content-Type", "application/json"),
                )
            }
        )
        return bodies to client
    }

    private fun repo(client: HttpClient) =
        GitHubPanelReportRepository(pat = "test-pat", client = client, apiBase = "https://api.github.com")

    @Test
    fun metadataIncludesSourceIdAndLibraryType() = runTest {
        val (bodies, client) = captureBodies()
        repo(client).submit(reportWithSource, ByteArray(3)).getOrThrow()

        val gistBody = json.parseToJsonElement(bodies[0]).jsonObject
        val metadata = gistBody["files"]!!.jsonObject["metadata.json"]!!
            .jsonObject["content"]!!.jsonPrimitive.content
        val metaJson = json.parseToJsonElement(metadata).jsonObject
        assertEquals("komga-book-42", metaJson["sourceId"]!!.jsonPrimitive.content)
        assertEquals("komga", metaJson["libraryType"]!!.jsonPrimitive.content)
        assertEquals(7, metaJson["pageIndex"]!!.jsonPrimitive.content.toInt())
    }

    @Test
    fun issueBodyIncludesSourceIdLibraryTypeAndPageIndex() = runTest {
        val (bodies, client) = captureBodies()
        repo(client).submit(reportWithSource, ByteArray(0)).getOrThrow()

        val issueBody = json.parseToJsonElement(bodies[1]).jsonObject["body"]!!.jsonPrimitive.content
        assertTrue(issueBody.contains("komga-book-42"), "body carries the opaque source id")
        assertTrue(issueBody.contains("komga"), "body names the library type")
        assertTrue(issueBody.contains("0-based"), "body marks the page index as 0-based")
    }

    @Test
    fun reportWithoutSourceIdOmitsTheFields() = runTest {
        val (bodies, client) = captureBodies()
        val noSource = reportWithSource.copy(catalogItemId = null, libraryType = null)
        repo(client).submit(noSource, ByteArray(0)).getOrThrow()

        val gistBody = json.parseToJsonElement(bodies[0]).jsonObject
        val metadata = gistBody["files"]!!.jsonObject["metadata.json"]!!
            .jsonObject["content"]!!.jsonPrimitive.content
        val metaJson = json.parseToJsonElement(metadata).jsonObject
        assertTrue(metaJson["sourceId"] == null, "no sourceId key when unknown")
        assertTrue(metaJson["libraryType"] == null, "no libraryType key when unknown")
    }
}
