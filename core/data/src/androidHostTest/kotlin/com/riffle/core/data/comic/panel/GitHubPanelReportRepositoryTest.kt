package com.riffle.core.data.comic.panel

import com.riffle.core.domain.comic.panel.PanelDetectionFailureType
import com.riffle.core.domain.comic.panel.PanelDetectionReport
import com.riffle.core.domain.comic.panel.PanelRegion
import com.riffle.core.domain.comic.panel.PanelSource
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class GitHubPanelReportRepositoryTest {

    private val server = MockWebServer()
    private lateinit var httpClient: HttpClient

    @Before
    fun setUp() {
        server.start()
        httpClient = HttpClient(OkHttp)
    }

    @After
    fun tearDown() {
        httpClient.close()
        server.shutdown()
    }

    private fun repo(): GitHubPanelReportRepository {
        val baseUrl = server.url("/").toString().trimEnd('/')
        return GitHubPanelReportRepository(
            pat = "test-pat",
            owner = "pkmetski",
            repoName = "riffle",
            client = httpClient,
            apiBase = baseUrl,
        )
    }

    private val fakeReport = PanelDetectionReport(
        bookId = "test-book",
        pageIndex = 3,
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

    @Test
    fun `submit makes 1 API call and returns issue URL`() = runTest {
        server.enqueue(MockResponse().setBody("""{"html_url":"https://github.com/pkmetski/riffle/issues/99"}""").setResponseCode(201))

        val result = repo().submit(fakeReport)

        assertTrue(result.isSuccess)
        assertEquals("https://github.com/pkmetski/riffle/issues/99", result.getOrNull())
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `submit uploads no gist and no mask`() = runTest {
        server.enqueue(MockResponse().setBody("""{"html_url":"https://github.com/pkmetski/riffle/issues/99"}""").setResponseCode(201))

        repo().submit(fakeReport).getOrThrow()

        val request = requireNotNull(server.takeRequest(10, java.util.concurrent.TimeUnit.SECONDS)) { "expected request never reached the mock server" }
        assertEquals("/repos/pkmetski/riffle/issues", request.path)
        assertEquals(1, server.requestCount)
        assertTrue("no mask payload", !request.body.readUtf8().contains("mask.b64"))
    }

    @Test
    fun `issue body references the source and omits the mask`() = runTest {
        server.enqueue(MockResponse().setBody("""{"html_url":"https://github.com/pkmetski/riffle/issues/99"}""").setResponseCode(201))

        repo().submit(fakeReport.copy(catalogItemId = "item-7", libraryType = "komga")).getOrThrow()

        val issueRequest = requireNotNull(server.takeRequest(10, java.util.concurrent.TimeUnit.SECONDS)) { "expected request never reached the mock server" }
        val parsedBody = Json { ignoreUnknownKeys = true }
            .parseToJsonElement(issueRequest.body.readUtf8()).jsonObject["body"]?.jsonPrimitive?.content ?: ""
        assertTrue("body contains book id", parsedBody.contains("test-book"))
        assertTrue("body contains source id", parsedBody.contains("item-7"))
        assertTrue("body marks 0-based page", parsedBody.contains("0-based"))
        assertTrue("body contains failure type", parsedBody.contains("Merged panels"))
        assertTrue("body contains notes", parsedBody.contains("Top two panels merged"))
        assertTrue("body has no gist", !parsedBody.contains("gist"))
        assertTrue("body has no mask.b64", !parsedBody.contains("mask.b64"))
        assertTrue("body has no mask raw url", !parsedBody.contains("Mask raw URL"))
    }

    @Test
    fun `issue body contains expected panel order when WrongPanelOrder report submitted`() = runTest {
        server.enqueue(MockResponse().setBody("""{"html_url":"https://github.com/pkmetski/riffle/issues/99"}""").setResponseCode(201))

        val reportWithOrder = fakeReport.copy(
            failureType = PanelDetectionFailureType.WrongPanelOrder,
            expectedPanelOrder = listOf(1, 0),
        )
        repo().submit(reportWithOrder).getOrThrow()

        val issueRequest = requireNotNull(server.takeRequest(10, java.util.concurrent.TimeUnit.SECONDS)) { "expected request never reached the mock server" }
        val parsedBody = Json { ignoreUnknownKeys = true }
            .parseToJsonElement(issueRequest.body.readUtf8()).jsonObject["body"]?.jsonPrimitive?.content ?: ""
        assertTrue("body contains expected order", parsedBody.contains("[1, 0]"))
    }

    @Test
    fun `issue body contains false panel indices when FalsePanel report submitted`() = runTest {
        server.enqueue(MockResponse().setBody("""{"html_url":"https://github.com/pkmetski/riffle/issues/99"}""").setResponseCode(201))

        val reportWithFalsePanels = fakeReport.copy(
            failureType = PanelDetectionFailureType.FalsePanel,
            falsePanelIndices = listOf(0, 2),
        )
        repo().submit(reportWithFalsePanels).getOrThrow()

        val issueRequest = requireNotNull(server.takeRequest(10, java.util.concurrent.TimeUnit.SECONDS)) { "expected request never reached the mock server" }
        val parsedBody = Json { ignoreUnknownKeys = true }
            .parseToJsonElement(issueRequest.body.readUtf8()).jsonObject["body"]?.jsonPrimitive?.content ?: ""
        assertTrue("body contains false panel indices", parsedBody.contains("[0, 2]"))
    }

    @Test
    fun `submit returns failure when API call fails`() = runTest {
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"message":"Bad credentials"}"""))

        val result = repo().submit(fakeReport)

        assertTrue(result.isFailure)
    }
}
