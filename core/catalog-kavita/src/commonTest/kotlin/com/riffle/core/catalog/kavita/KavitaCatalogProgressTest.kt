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
 * Pins the library-wide progress sweep. The regression this guards: a finished single-page book
 * (pageNum 0, totalPages 1) must survive [KavitaCatalog.pullAllProgress], matching the single-item
 * pullProgress path. A page-number guard in the bulk loop previously dropped it because pageNum 0
 * reads as "unread" before totalPages is consulted.
 */
class KavitaCatalogProgressTest {

    private val jsonCt = headersOf("Content-Type", "application/json")

    private fun catalog(): KavitaCatalog {
        val engine = MockEngine { request ->
            val url = request.url
            val path = url.encodedPath
            when {
                path.endsWith("/api/Library/libraries") ->
                    respond("""[{"id":1,"name":"Books","type":2}]""", HttpStatusCode.OK, jsonCt)
                path.endsWith("/api/Series/v2") -> {
                    val pageNumber = url.parameters["PageNumber"]?.toIntOrNull() ?: 1
                    val body = if (pageNumber == 1) {
                        """[{"id":10,"name":"Finished","format":3,"pages":1,"pagesRead":1}]"""
                    } else {
                        "[]"
                    }
                    respond(body, HttpStatusCode.OK, jsonCt)
                }
                path.endsWith("/api/Series/volumes") ->
                    respond(
                        """[{"id":100,"minNumber":1,"chapters":[{"id":500,"range":"1","number":"1","pages":1,"files":[{"format":3}]}]}]""",
                        HttpStatusCode.OK,
                        jsonCt,
                    )
                path.endsWith("/api/Reader/get-progress") ->
                    respond(
                        """{"chapterId":500,"pageNum":0,"lastModifiedUtc":"2026-01-01T00:00:00Z"}""",
                        HttpStatusCode.OK,
                        jsonCt,
                    )
                else -> respond("[]", HttpStatusCode.OK, jsonCt)
            }
        }
        val client = HttpClient(engine)
        val config = KavitaCatalogConfig(baseUrl = "https://kavita.test", apiKey = "k", jwt = "jwt", insecureAllowed = false)
        val http = KavitaHttpClient(client = client, baseUrl = config.baseUrl, apiKey = config.apiKey, initialJwt = config.jwt)
        return KavitaCatalog(config = config, http = http, bytesClient = client)
    }

    @Test
    fun `pullAllProgress keeps a finished single-page book at pageNum zero`() = runTest {
        val progress = catalog().pullAllProgress()
        assertEquals(1, progress.size, "finished single-page book must not be dropped by the sweep")
        val only = progress.single()
        assertEquals("500", only.itemId)
        assertTrue(only.isFinished, "page 0 of a 1-page book is finished")
        assertEquals(1f, only.ebookProgress)
    }
}
