package com.riffle.core.domain.comic.panel

interface PanelReportRepository {
    /**
     * Creates an issue that references the source book and page so a fixer can fetch the original privately.
     * Uploads no gist and no mask. Returns the URL of the created issue on success.
     */
    suspend fun submit(report: PanelDetectionReport): Result<String>
}
