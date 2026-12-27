package com.riffle.feature.reader.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.swipe
import com.riffle.core.domain.comic.panel.PanelDetectionFailureType
import com.riffle.core.domain.comic.panel.PanelDetectionReport
import com.riffle.core.domain.comic.panel.PanelReportRepository
import com.riffle.core.domain.comic.panel.PanelSource
import com.riffle.feature.designsystem.TestTags
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class PanelReportSheetGestureTest {

    private fun makeVm(scope: CoroutineScope) = PanelReportViewModel(
        bookId = "book-1",
        pageIndex = 0,
        imageWidth = 200,
        imageHeight = 100,
        detectedPanels = emptyList(),
        detectedSource = PanelSource.Auto,
        repository = object : PanelReportRepository {
            override suspend fun submit(report: PanelDetectionReport): Result<String> = Result.success("url")
        },
        selectFailureTypeMessage = "pick",
        markFalsePanelMessage = "mark",
        scope = scope,
    )

    @Test
    fun draggingToDrawARectangleAddsItAndDoesNotDismissTheSheet() = runComposeUiTest {
        val vm = makeVm(CoroutineScope(Dispatchers.Unconfined))
        vm.setFailureType(PanelDetectionFailureType.MissedPanel)
        var dismissed = 0
        setContent {
            PanelReportSheet(
                viewModel = vm,
                pageBitmap = ImageBitmap(200, 100),
                maskWidth = 200,
                maskHeight = 100,
                onSubmit = {},
                onDismiss = { dismissed++ },
            )
        }

        onNodeWithTag(TestTags.PANEL_REPORT_CANVAS).performTouchInput {
            swipe(
                start = Offset(width * 0.2f, height * 0.2f),
                end = Offset(width * 0.7f, height * 0.7f),
                durationMillis = 200,
            )
        }

        assertTrue(vm.state.value.drawnPanels.isNotEmpty(), "dragging the canvas must create a rectangle")
        assertEquals(0, dismissed, "the sheet must not dismiss while a rectangle is being drawn")
    }

    @Test
    fun deleteRemovesTheSelectedRectangle() = runComposeUiTest {
        val vm = makeVm(CoroutineScope(Dispatchers.Unconfined))
        vm.setFailureType(PanelDetectionFailureType.MissedPanel)
        vm.addDrawnPanel(10, 10, 80, 80)
        setContent {
            PanelReportSheet(
                viewModel = vm,
                pageBitmap = ImageBitmap(200, 100),
                maskWidth = 200,
                maskHeight = 100,
                onSubmit = {},
                onDismiss = {},
            )
        }

        onNodeWithTag(TestTags.PANEL_REPORT_DELETE).performClick()
        assertTrue(vm.state.value.drawnPanels.isEmpty(), "delete must remove the rectangle")
    }

    @Test
    fun cutOffTapInsideDrawnRectangleStillRecordsTheCutOffPoint() = runComposeUiTest {
        val vm = makeVm(CoroutineScope(Dispatchers.Unconfined))
        vm.setFailureType(PanelDetectionFailureType.CutPanelCutOff)
        vm.addDrawnPanel(0, 0, 200, 100)
        setContent {
            PanelReportSheet(
                viewModel = vm,
                pageBitmap = ImageBitmap(200, 100),
                maskWidth = 200,
                maskHeight = 100,
                onSubmit = {},
                onDismiss = {},
            )
        }

        onNodeWithTag(TestTags.PANEL_REPORT_CANVAS).performClick()
        assertTrue(
            vm.state.value.tappedX != null && vm.state.value.tappedY != null,
            "a tap in cut-off mode must record the cut-off point even inside a drawn rectangle",
        )
    }

    @Test
    fun closeButtonDismissesTheSheet() = runComposeUiTest {
        val vm = makeVm(CoroutineScope(Dispatchers.Unconfined))
        vm.setFailureType(PanelDetectionFailureType.MissedPanel)
        var dismissed = 0
        setContent {
            PanelReportSheet(
                viewModel = vm,
                pageBitmap = ImageBitmap(200, 100),
                maskWidth = 200,
                maskHeight = 100,
                onSubmit = {},
                onDismiss = { dismissed++ },
            )
        }

        onNodeWithTag(TestTags.PANEL_REPORT_CLOSE).performClick()
        waitForIdle()
        assertEquals(1, dismissed, "the close button must dismiss the sheet")
    }
}
