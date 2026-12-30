package com.riffle.feature.settings

import com.riffle.core.domain.AnnotationSyncConfig
import com.riffle.core.sync.CycleOutcome
import kotlin.test.Test
import kotlin.test.assertEquals

class AnnotationSyncKindTest {

    private val config = AnnotationSyncConfig(
        baseUrl = "https://dav.example.com",
        username = "user",
        password = "pw",
    )

    @Test
    fun noConfigDerivesLocalRegardlessOfOutcome() {
        assertEquals(
            AnnotationSyncKind.Local,
            deriveAnnotationSyncKind(config = null, outcome = CycleOutcome.Success(atMs = 1000), pendingBookCount = 0),
        )
        assertEquals(
            AnnotationSyncKind.Local,
            deriveAnnotationSyncKind(config = null, outcome = CycleOutcome.NeverRun, pendingBookCount = 5),
        )
    }

    @Test
    fun neverRunWithConfigDerivesPending() {
        assertEquals(
            AnnotationSyncKind.Pending,
            deriveAnnotationSyncKind(config = config, outcome = CycleOutcome.NeverRun, pendingBookCount = 0),
        )
    }

    @Test
    fun everyActionableFailureDerivesError() {
        val actionable = listOf(
            "auth" to CycleOutcome.Failed.Auth(atMs = 1000, code = 401),
            "tls" to CycleOutcome.Failed.Tls(atMs = 1000, message = "cert untrusted"),
            "server" to CycleOutcome.Failed.Server(atMs = 1000, code = 500),
            "unknown" to CycleOutcome.Failed.Unknown(atMs = 1000, message = "boom"),
        )
        for ((name, outcome) in actionable) {
            assertEquals(
                AnnotationSyncKind.Error,
                deriveAnnotationSyncKind(config = config, outcome = outcome, pendingBookCount = 0),
                "$name failure must surface as Error, not Pending",
            )
        }
    }

    @Test
    fun networkFailureDerivesPendingNotError() {
        assertEquals(
            AnnotationSyncKind.Pending,
            deriveAnnotationSyncKind(
                config = config,
                outcome = CycleOutcome.Failed.Network(atMs = 1000, message = "offline"),
                pendingBookCount = 0,
            ),
        )
    }

    @Test
    fun successWithNothingPendingDerivesSynced() {
        assertEquals(
            AnnotationSyncKind.Synced,
            deriveAnnotationSyncKind(config = config, outcome = CycleOutcome.Success(atMs = 1000), pendingBookCount = 0),
        )
    }

    @Test
    fun successWithPendingBooksDerivesPending() {
        assertEquals(
            AnnotationSyncKind.Pending,
            deriveAnnotationSyncKind(config = config, outcome = CycleOutcome.Success(atMs = 1000), pendingBookCount = 3),
        )
    }
}
