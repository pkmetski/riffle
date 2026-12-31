package com.riffle.shared.testing

import kotlin.test.Test
import kotlin.test.assertTrue

class IosHostWiringProbeEntryTest {

    @Test
    fun libraryItemsActionsHaveNoUnexpectedNoOps() {
        val violations = iosLibraryItemsActionsViolations()
        assertTrue(violations.isEmpty(), "Unexpected no-op callbacks in iOS LibraryItemsActions: $violations")
    }

    @Test
    fun libraryItemDetailActionsHaveNoUnexpectedNoOps() {
        val violations = iosLibraryItemDetailActionsViolations()
        assertTrue(violations.isEmpty(), "Unexpected no-op callbacks in iOS LibraryItemDetailActions: $violations")
    }

    @Test
    fun downloadsDetailActionsNoOpsAreAllowlisted() {
        val violations = iosDownloadsDetailActionsViolations()
        assertTrue(violations.isEmpty(), "Unexpected no-op callbacks in iOS Downloads LibraryItemDetailActions: $violations")
    }

    @Test
    fun downloadsActionsHaveNoUnexpectedNoOps() {
        val violations = iosDownloadsActionsViolations()
        assertTrue(violations.isEmpty(), "Unexpected no-op callbacks in iOS DownloadsActions: $violations")
    }

    @Test
    fun settingsActionsHaveNoUnexpectedNoOps() {
        val violations = iosSettingsActionsViolations()
        assertTrue(violations.isEmpty(), "Unexpected no-op callbacks in iOS SettingsActions: $violations")
    }

    @Test
    fun readerHostActionsHaveNoUnexpectedNoOps() {
        val violations = iosReaderHostActionsViolations()
        assertTrue(violations.isEmpty(), "Unexpected no-op callbacks in iOS ReaderHostActions: $violations")
    }

    @Test
    fun playerHostActionsNoOpsAreAllowlisted() {
        val violations = iosPlayerHostActionsViolations()
        assertTrue(violations.isEmpty(), "Unexpected no-op callbacks in iOS PlayerHostActions: $violations")
    }
}
