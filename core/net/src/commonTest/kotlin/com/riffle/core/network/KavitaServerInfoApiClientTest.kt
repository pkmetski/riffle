package com.riffle.core.network

import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class KavitaServerInfoApiClientTest {

    @Test
    fun `getServerVersion parses JSON-quoted plugin version`() = runTest {
        val (_, client) = mockKavitaServerInfoClient(""""0.9.2.0"""" to HttpStatusCode.OK)
        val version = client.getServerVersion(
            baseUrl = BASE_URL,
            apiKey = "key",
            insecureAllowed = false,
        )
        assertEquals(version, "0.9.2.0")
    }

    @Test
    fun `getServerVersion calls Plugin version with the api key query param`() = runTest {
        val (engine, client) = mockKavitaServerInfoClient(""""0.9.2.0"""" to HttpStatusCode.OK)
        client.getServerVersion(
            baseUrl = BASE_URL,
            apiKey = "my-key",
            insecureAllowed = false,
        )
        val req = engine.requestHistory[0]
        assertEquals(req.url.encodedPath, "/api/Plugin/version")
        assertEquals(req.url.parameters["apiKey"], "my-key")
        assertEquals(req.url.parameters["pluginName"], "Riffle")
    }

    @Test
    fun `getServerVersion returns null on 403 forbidden`() = runTest {
        val (_, client) = mockKavitaServerInfoClient("" to HttpStatusCode.Forbidden)
        val version = client.getServerVersion(
            baseUrl = BASE_URL,
            apiKey = "key",
            insecureAllowed = false,
        )
        assertNull(version)
    }

    @Test
    fun `parsePluginVersion strips surrounding quotes`() {
        assertEquals(KavitaServerInfoApiClient.parsePluginVersion(""""0.9.2.0""""), "0.9.2.0")
    }

    @Test
    fun `parsePluginVersion accepts a plain version string`() {
        assertEquals(KavitaServerInfoApiClient.parsePluginVersion("0.9.2.0"), "0.9.2.0")
    }

    @Test
    fun `parsePluginVersion returns null for a blank body`() {
        assertNull(KavitaServerInfoApiClient.parsePluginVersion("   "))
    }
}
