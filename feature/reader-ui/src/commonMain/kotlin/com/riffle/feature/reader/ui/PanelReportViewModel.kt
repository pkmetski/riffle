package com.riffle.feature.reader.ui

import com.riffle.core.domain.comic.panel.PanelBoundaryLine
import com.riffle.core.domain.comic.panel.PanelDetectionFailureType
import com.riffle.core.domain.comic.panel.PanelDetectionReport
import com.riffle.core.domain.comic.panel.PanelRegion
import com.riffle.core.domain.comic.panel.PanelReportRepository
import com.riffle.core.domain.comic.panel.PanelSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PanelReportUiState(
    val failureType: PanelDetectionFailureType? = null,
    val notes: String = "",
    val tappedX: Int? = null,
    val tappedY: Int? = null,
    val tappedPanelIndex: Int? = null,
    val drawnPanels: List<PanelRegion> = emptyList(),
    val selectedDrawnPanelIndex: Int? = null,
    val drawnBoundaries: List<PanelBoundaryLine> = emptyList(),
    val orderedPanelIndices: List<Int> = emptyList(),
    val falsePanelIndices: Set<Int> = emptySet(),
    val submitting: Boolean = false,
    val submittedIssueUrl: String? = null,
    val submittedForFailureType: PanelDetectionFailureType? = null,
    val error: String? = null,
)

/**
 * Shared view-model for the panel-detection report sheet. Identical logic to the former
 * Android-only `PanelReportViewModel` but bound to a caller-supplied [CoroutineScope] so it
 * works in both Android (pass `rememberCoroutineScope()`) and iOS (same).
 */
class PanelReportViewModel(
    val bookId: String,
    val pageIndex: Int,
    val catalogItemId: String? = null,
    val libraryType: String? = null,
    val imageWidth: Int,
    val imageHeight: Int,
    val detectedPanels: List<PanelRegion>,
    val detectedSource: PanelSource,
    private val repository: PanelReportRepository,
    private val selectFailureTypeMessage: String,
    private val markFalsePanelMessage: String,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(PanelReportUiState())
    val state: StateFlow<PanelReportUiState> = _state.asStateFlow()

    fun setFailureType(type: PanelDetectionFailureType) {
        _state.update {
            it.copy(
                failureType = type,
                error = null,
                tappedX = null,
                tappedY = null,
                tappedPanelIndex = null,
                drawnPanels = emptyList(),
                selectedDrawnPanelIndex = null,
                drawnBoundaries = emptyList(),
                orderedPanelIndices = emptyList(),
                falsePanelIndices = emptySet(),
            )
        }
    }

    fun setNotes(notes: String) {
        _state.update { it.copy(notes = notes) }
    }

    fun onTap(tappedImageX: Int, tappedImageY: Int) {
        val panelIndex = panelIndexAt(tappedImageX, tappedImageY).takeIf { it >= 0 }
        _state.update { it.copy(tappedX = tappedImageX, tappedY = tappedImageY, tappedPanelIndex = panelIndex) }
    }

    fun tapForOrder(ix: Int, iy: Int) {
        val panelIndex = panelIndexAt(ix, iy)
        if (panelIndex >= 0) addOrRemoveOrderedPanel(panelIndex)
    }

    fun toggleFalsePanel(ix: Int, iy: Int) {
        val panelIndex = panelIndexAt(ix, iy)
        if (panelIndex < 0) return
        _state.update { s ->
            val updated = if (panelIndex in s.falsePanelIndices) {
                s.falsePanelIndices - panelIndex
            } else {
                s.falsePanelIndices + panelIndex
            }
            s.copy(falsePanelIndices = updated)
        }
    }

    private fun addOrRemoveOrderedPanel(panelIndex: Int) {
        _state.update { s ->
            val existing = s.orderedPanelIndices.indexOf(panelIndex)
            val updated = if (existing >= 0) s.orderedPanelIndices.take(existing) else s.orderedPanelIndices + panelIndex
            s.copy(orderedPanelIndices = updated)
        }
    }

    private fun panelIndexAt(x: Int, y: Int): Int =
        detectedPanels.indexOfFirst { p -> x in p.x until p.right && y in p.y until p.bottom }

    fun addDrawnPanel(x1: Int, y1: Int, x2: Int, y2: Int) {
        val left = minOf(x1, x2).coerceIn(0, (imageWidth - 1).coerceAtLeast(0))
        val top = minOf(y1, y2).coerceIn(0, (imageHeight - 1).coerceAtLeast(0))
        val right = maxOf(x1, x2).coerceIn(0, (imageWidth - 1).coerceAtLeast(0))
        val bottom = maxOf(y1, y2).coerceIn(0, (imageHeight - 1).coerceAtLeast(0))
        if (right - left < MIN_DRAWN_SIZE_IMAGE_PX || bottom - top < MIN_DRAWN_SIZE_IMAGE_PX) return
        val panel = PanelRegion(x = left, y = top, width = right - left, height = bottom - top)
        _state.update {
            val panels = it.drawnPanels + panel
            it.copy(drawnPanels = panels, selectedDrawnPanelIndex = panels.lastIndex)
        }
    }

    fun selectDrawnPanel(index: Int?) {
        _state.update { it.copy(selectedDrawnPanelIndex = index?.takeIf { i -> i in it.drawnPanels.indices }) }
    }

    fun updateDrawnPanel(index: Int, region: PanelRegion) {
        _state.update { s ->
            if (index !in s.drawnPanels.indices) return@update s
            s.copy(drawnPanels = s.drawnPanels.toMutableList().apply { this[index] = region })
        }
    }

    fun deleteSelectedDrawnPanel() {
        _state.update { s ->
            if (s.drawnPanels.isEmpty()) return@update s
            val target = s.selectedDrawnPanelIndex?.takeIf { it in s.drawnPanels.indices } ?: s.drawnPanels.lastIndex
            s.copy(
                drawnPanels = s.drawnPanels.filterIndexed { i, _ -> i != target },
                selectedDrawnPanelIndex = null,
            )
        }
    }

    fun addDrawnBoundary(x1: Int, y1: Int, x2: Int, y2: Int) {
        val w = (imageWidth - 1).coerceAtLeast(0)
        val h = (imageHeight - 1).coerceAtLeast(0)
        val line = PanelBoundaryLine(
            x1 = x1.coerceIn(0, w),
            y1 = y1.coerceIn(0, h),
            x2 = x2.coerceIn(0, w),
            y2 = y2.coerceIn(0, h),
        )
        _state.update { it.copy(drawnBoundaries = it.drawnBoundaries + line) }
    }

    fun clearLastDrawnBoundary() {
        _state.update { it.copy(drawnBoundaries = it.drawnBoundaries.dropLast(1)) }
    }

    fun submit() {
        val ft = _state.value.failureType
        if (ft == null) {
            _state.update { it.copy(error = selectFailureTypeMessage) }
            return
        }
        if (ft == PanelDetectionFailureType.FalsePanel && _state.value.falsePanelIndices.isEmpty()) {
            _state.update { it.copy(error = markFalsePanelMessage) }
            return
        }
        scope.launch {
            _state.update { it.copy(submitting = true, error = null) }
            val s = _state.value
            val report = PanelDetectionReport(
                bookId = bookId,
                pageIndex = pageIndex,
                catalogItemId = catalogItemId,
                libraryType = libraryType,
                imageWidth = imageWidth,
                imageHeight = imageHeight,
                detectedPanels = detectedPanels,
                detectedSource = detectedSource,
                failureType = ft,
                notes = s.notes,
                tappedX = s.tappedX,
                tappedY = s.tappedY,
                tappedPanelIndex = s.tappedPanelIndex,
                drawnPanels = s.drawnPanels,
                drawnBoundaries = s.drawnBoundaries,
                expectedPanelOrder = s.orderedPanelIndices.takeIf { it.isNotEmpty() },
                falsePanelIndices = s.falsePanelIndices.sorted().takeIf { it.isNotEmpty() },
            )
            repository.submit(report).fold(
                onSuccess = { url ->
                    _state.update { it.copy(submitting = false, submittedIssueUrl = url, submittedForFailureType = ft) }
                },
                onFailure = { e ->
                    _state.update { it.copy(submitting = false, error = e.message ?: "Unknown error") }
                },
            )
        }
    }

    companion object {
        const val MIN_DRAWN_SIZE_IMAGE_PX = 8
    }
}
