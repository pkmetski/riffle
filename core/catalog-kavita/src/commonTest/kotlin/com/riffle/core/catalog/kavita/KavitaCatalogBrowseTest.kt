package com.riffle.core.catalog.kavita

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Pins the library browse mirror sweep. Two regressions this guards:
 *  - Every series in the library is expanded into its chapters (no partial/undercount) — the full
 *    N+1 fan-out must complete.
 *  - A comic series (many chapters titled by bare issue number) yields uniquely-titled items, so
 *    the shared library title-dedup in LibraryRepositoryImpl cannot collapse issues that share a
 *    number across series (what emptied the comics grid and the series-detail INNER JOIN).
 */
class KavitaCatalogBrowseTest {

    private val jsonCt = headersOf("Content-Type", "application/json")

    // Two comic series, each with two issues whose chapter title == number ("1","2") — the exact
    // shape that collapsed under a title-only dedup.
    private fun seriesPageJson() = """
        [
          {"id":10,"name":"Asterix","format":1},
          {"id":11,"name":"Tintin","format":1}
        ]
    """.trimIndent()

    private fun volumesJson(seriesIssueA: Int, seriesIssueB: Int) = """
        [
          {"id":100,"minNumber":1,"name":"","chapters":[
            {"id":$seriesIssueA,"title":"1","range":"1","number":"1","pages":30,"files":[{"format":1}]},
            {"id":$seriesIssueB,"title":"2","range":"2","number":"2","pages":30,"files":[{"format":1}]}
          ]}
        ]
    """.trimIndent()

    private fun catalog(onRequestPath: (String) -> Unit = {}): KavitaCatalog {
        val engine = MockEngine { request ->
            val url = request.url
            val path = url.encodedPath
            onRequestPath(path)
            when {
                path.endsWith("/api/Series/v2") -> {
                    // Stop pagination after the first page (chunk < KAVITA_MAX_PAGE_SIZE).
                    val pageNumber = url.parameters["PageNumber"]?.toIntOrNull() ?: 1
                    val body = if (pageNumber == 1) seriesPageJson() else "[]"
                    respond(body, HttpStatusCode.OK, jsonCt)
                }
                path.endsWith("/api/Series/volumes") -> {
                    val seriesId = url.parameters["seriesId"]
                    val body = when (seriesId) {
                        "10" -> volumesJson(1001, 1002)
                        "11" -> volumesJson(1101, 1102)
                        else -> "[]"
                    }
                    respond(body, HttpStatusCode.OK, jsonCt)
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
    fun `full sweep expands every series into all its chapters`() = runTest {
        val items = catalog().browse(rootId = "1", pageSize = Int.MAX_VALUE)
        // 2 series x 2 issues each — nothing dropped.
        assertEquals(4, items.size)
        assertEquals(setOf("1001", "1002", "1101", "1102"), items.map { it.id }.toSet())
    }

    @Test
    fun `comic issue titles are unique across series so library dedup keeps them`() = runTest {
        val items = catalog().browse(rootId = "1", pageSize = Int.MAX_VALUE)
        val titles = items.map { it.title }
        assertEquals(titles.size, titles.toSet().size, "expected unique titles, got $titles")
        assertTrue(titles.containsAll(listOf("Asterix #1", "Asterix #2", "Tintin #1", "Tintin #2")), "got $titles")
    }

    @Test
    fun `every series is expanded with its own volumes request`() = runTest {
        val volumeSeriesIds = mutableListOf<String?>()
        val cat = catalog { path -> if (path.endsWith("/api/Series/volumes")) volumeSeriesIds.add("seen") }
        cat.browse(rootId = "1", pageSize = Int.MAX_VALUE)
        assertEquals(2, volumeSeriesIds.size)
    }
}
