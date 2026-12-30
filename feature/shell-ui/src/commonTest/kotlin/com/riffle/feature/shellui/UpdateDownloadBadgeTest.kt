package com.riffle.feature.shellui

import com.riffle.core.domain.UpdateDownloadState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class UpdateDownloadBadgeTest {

    @Test
    fun downloadingReturnsPercent() {
        assertEquals(42, updateDownloadBadgePercent(UpdateDownloadState.Downloading(42)))
    }

    @Test
    fun boundsReturnPercent() {
        assertEquals(0, updateDownloadBadgePercent(UpdateDownloadState.Downloading(0)))
        assertEquals(100, updateDownloadBadgePercent(UpdateDownloadState.Downloading(100)))
    }

    @Test
    fun nonDownloadingReturnsNull() {
        assertNull(updateDownloadBadgePercent(null))
        assertNull(updateDownloadBadgePercent(UpdateDownloadState.Installing))
        assertNull(updateDownloadBadgePercent(UpdateDownloadState.Failed("boom")))
    }
}
