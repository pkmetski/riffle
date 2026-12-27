package com.riffle.feature.reader.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.riffle.core.domain.comic.panel.PanelDetectionFailureType
import com.riffle.core.domain.comic.panel.PanelRegion
import com.riffle.feature.designsystem.TestTags
import com.riffle.feature.designsystem.generated.resources.ui_close
import com.riffle.feature.designsystem.generated.resources.ui_delete
import com.riffle.feature.designsystem.generated.resources.ui_report_panel_detection_issue
import com.riffle.feature.reader.ui.generated.resources.Res
import com.riffle.feature.reader.ui.generated.resources.ui_clear_last
import com.riffle.feature.reader.ui.generated.resources.ui_notes_optional
import com.riffle.feature.reader.ui.generated.resources.ui_panel_failure_cut_panel_cut_off
import com.riffle.feature.reader.ui.generated.resources.ui_panel_failure_false_panel
import com.riffle.feature.reader.ui.generated.resources.ui_panel_failure_fell_back_to_full_page
import com.riffle.feature.reader.ui.generated.resources.ui_panel_failure_merged_panels
import com.riffle.feature.reader.ui.generated.resources.ui_panel_failure_missed_panel
import com.riffle.feature.reader.ui.generated.resources.ui_panel_failure_split_panel
import com.riffle.feature.reader.ui.generated.resources.ui_panel_failure_wrong_panel_order
import com.riffle.feature.reader.ui.generated.resources.ui_panel_report_created
import com.riffle.feature.reader.ui.generated.resources.ui_panel_report_draw_boundary_lines
import com.riffle.feature.reader.ui.generated.resources.ui_panel_report_draw_correct_boundaries
import com.riffle.feature.reader.ui.generated.resources.ui_panel_report_mark_false_detections
import com.riffle.feature.reader.ui.generated.resources.ui_panel_report_select_issue_type
import com.riffle.feature.reader.ui.generated.resources.ui_panel_report_tap_cut_off_panel
import com.riffle.feature.reader.ui.generated.resources.ui_panel_report_tap_in_reading_order
import com.riffle.feature.reader.ui.generated.resources.ui_submit_to_github
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import com.riffle.feature.designsystem.generated.resources.Res as DsRes

@Composable
fun PanelDetectionFailureType.localizedLabel(): String = stringResource(
    when (this) {
        PanelDetectionFailureType.MissedPanel -> Res.string.ui_panel_failure_missed_panel
        PanelDetectionFailureType.MergedPanels -> Res.string.ui_panel_failure_merged_panels
        PanelDetectionFailureType.SplitPanel -> Res.string.ui_panel_failure_split_panel
        PanelDetectionFailureType.FalsePanel -> Res.string.ui_panel_failure_false_panel
        PanelDetectionFailureType.FellBackToFullPage -> Res.string.ui_panel_failure_fell_back_to_full_page
        PanelDetectionFailureType.CutPanelCutOff -> Res.string.ui_panel_failure_cut_panel_cut_off
        PanelDetectionFailureType.WrongPanelOrder -> Res.string.ui_panel_failure_wrong_panel_order
    },
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PanelReportSheet(
    viewModel: PanelReportViewModel,
    pageBitmap: ImageBitmap,
    maskWidth: Int,
    maskHeight: Int,
    onSubmit: () -> Unit,
    onDismiss: () -> Unit,
) {
    val state by viewModel.state.collectAsState()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val textMeasurer = rememberTextMeasurer()
    val scope = rememberCoroutineScope()
    val closeLabel = stringResource(DsRes.string.ui_close)

    val cutOffMode = state.failureType == PanelDetectionFailureType.CutPanelCutOff
    val drawMode = state.failureType == PanelDetectionFailureType.MissedPanel ||
        state.failureType == PanelDetectionFailureType.MergedPanels ||
        state.failureType == PanelDetectionFailureType.SplitPanel ||
        cutOffMode
    val drawsRectangle = drawsRectangle(state.failureType)
    val orderMode = state.failureType == PanelDetectionFailureType.WrongPanelOrder
    val falsePanelMode = state.failureType == PanelDetectionFailureType.FalsePanel

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        sheetGesturesEnabled = false,
        dragHandle = null,
    ) {
        Column(
            modifier = Modifier
                .padding(horizontal = 16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(DsRes.string.ui_report_panel_detection_issue),
                    style = androidx.compose.material3.MaterialTheme.typography.titleMedium,
                )
                IconButton(
                    onClick = {
                        scope.launch { sheetState.hide() }
                            .invokeOnCompletion { if (!sheetState.isVisible) onDismiss() }
                    },
                    modifier = Modifier
                        .testTag(TestTags.PANEL_REPORT_CLOSE)
                        .semantics { contentDescription = closeLabel },
                ) {
                    Text("✕", style = androidx.compose.material3.MaterialTheme.typography.titleLarge)
                }
            }

            var expanded by remember { mutableStateOf(false) }
            ExposedDropdownMenuBox(
                expanded = expanded,
                onExpandedChange = { expanded = it },
                modifier = Modifier.fillMaxWidth(),
            ) {
                OutlinedTextField(
                    value = state.failureType?.localizedLabel()
                        ?: stringResource(Res.string.ui_panel_report_select_issue_type),
                    onValueChange = {},
                    readOnly = true,
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                    modifier = Modifier
                        .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                        .fillMaxWidth(),
                )
                ExposedDropdownMenu(
                    expanded = expanded,
                    onDismissRequest = { expanded = false },
                ) {
                    PanelDetectionFailureType.entries.forEach { ft ->
                        DropdownMenuItem(
                            text = { Text(ft.localizedLabel()) },
                            onClick = {
                                viewModel.setFailureType(ft)
                                expanded = false
                            },
                        )
                    }
                }
            }

            val orderedIndexMap = remember(state.orderedPanelIndices) {
                state.orderedPanelIndices.withIndex().associate { (pos, idx) -> idx to pos }
            }

            var canvasSize by remember { mutableStateOf(IntSize.Zero) }
            val imageW = viewModel.imageWidth.takeIf { it > 0 } ?: maskWidth
            val imageH = viewModel.imageHeight.takeIf { it > 0 } ?: maskHeight
            val scaleX = if (canvasSize.width > 0 && imageW > 0) canvasSize.width.toFloat() / imageW else 1f
            val scaleY = if (canvasSize.height > 0 && imageH > 0) canvasSize.height.toFloat() / imageH else 1f

            var dragStart by remember { mutableStateOf<Offset?>(null) }
            var dragCurrent by remember { mutableStateOf<Offset?>(null) }
            var editIndex by remember { mutableStateOf<Int?>(null) }
            var editPreview by remember { mutableStateOf<PanelRegion?>(null) }

            val livePanels = rememberUpdatedState(state.drawnPanels)
            val liveSelected = rememberUpdatedState(state.selectedDrawnPanelIndex)

            if (drawMode) {
                val hint = when (state.failureType) {
                    PanelDetectionFailureType.MissedPanel,
                    PanelDetectionFailureType.SplitPanel,
                    PanelDetectionFailureType.MergedPanels ->
                        stringResource(Res.string.ui_panel_report_draw_correct_boundaries)
                    PanelDetectionFailureType.CutPanelCutOff ->
                        stringResource(Res.string.ui_panel_report_tap_cut_off_panel)
                    else -> stringResource(Res.string.ui_panel_report_draw_boundary_lines)
                }
                Text(hint, style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
            }
            if (orderMode) {
                Text(
                    stringResource(Res.string.ui_panel_report_tap_in_reading_order),
                    style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                )
            }
            if (falsePanelMode) {
                Text(
                    stringResource(Res.string.ui_panel_report_mark_false_detections),
                    style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(maskWidth.toFloat() / maskHeight.toFloat().coerceAtLeast(1f))
                    .border(1.dp, Color.Gray)
                    .testTag(TestTags.PANEL_REPORT_CANVAS)
                    .onSizeChanged { canvasSize = it }
                    .pointerInput(cutOffMode, drawMode, orderMode, falsePanelMode, state.failureType, canvasSize) {
                        if (usesConsumingDrawGesture(state.failureType)) {
                            val handleRadiusImagePx = if (scaleX > 0f) HANDLE_TOUCH_RADIUS.toPx() / scaleX else 0f
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                down.consume()
                                val startPos = down.position
                                val startImgX = if (scaleX > 0f) startPos.x / scaleX else 0f
                                val startImgY = if (scaleY > 0f) startPos.y / scaleY else 0f
                                val hit = hitTestDrawnPanels(
                                    panels = livePanels.value,
                                    selectedIndex = liveSelected.value,
                                    imageX = startImgX,
                                    imageY = startImgY,
                                    handleRadiusImagePx = handleRadiusImagePx,
                                )
                                val original = when (hit) {
                                    is PanelHitTarget.Handle -> livePanels.value.getOrNull(hit.index)
                                    is PanelHitTarget.Body -> livePanels.value.getOrNull(hit.index)
                                    PanelHitTarget.None -> null
                                }
                                var currentPos = startPos
                                var crossedSlop = false
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    change.consume()
                                    if (!change.pressed) break
                                    currentPos = change.position
                                    if (!crossedSlop && (currentPos - startPos).getDistance() > viewConfiguration.touchSlop) {
                                        crossedSlop = true
                                    }
                                    if (crossedSlop && scaleX > 0f && scaleY > 0f) {
                                        when (hit) {
                                            is PanelHitTarget.Handle -> original?.let { o ->
                                                editIndex = hit.index
                                                editPreview = resizePanel(
                                                    region = o,
                                                    handle = hit.handle,
                                                    newCornerImageX = (currentPos.x / scaleX).toInt(),
                                                    newCornerImageY = (currentPos.y / scaleY).toInt(),
                                                    imageWidth = maskWidth,
                                                    imageHeight = maskHeight,
                                                    minSizeImagePx = PanelReportViewModel.MIN_DRAWN_SIZE_IMAGE_PX,
                                                )
                                            }
                                            is PanelHitTarget.Body -> original?.let { o ->
                                                editIndex = hit.index
                                                editPreview = movePanel(
                                                    region = o,
                                                    dxImage = ((currentPos.x - startPos.x) / scaleX).toInt(),
                                                    dyImage = ((currentPos.y - startPos.y) / scaleY).toInt(),
                                                    imageWidth = maskWidth,
                                                    imageHeight = maskHeight,
                                                )
                                            }
                                            PanelHitTarget.None -> {
                                                dragStart = startPos
                                                dragCurrent = currentPos
                                            }
                                        }
                                    }
                                }
                                if (scaleX > 0f && scaleY > 0f) {
                                    if (!crossedSlop) {
                                        when (hit) {
                                            is PanelHitTarget.Handle -> viewModel.selectDrawnPanel(hit.index)
                                            is PanelHitTarget.Body -> viewModel.selectDrawnPanel(hit.index)
                                            PanelHitTarget.None -> if (cutOffMode) {
                                                viewModel.onTap(
                                                    tappedImageX = startImgX.toInt().coerceIn(0, maskWidth - 1),
                                                    tappedImageY = startImgY.toInt().coerceIn(0, maskHeight - 1),
                                                )
                                            } else {
                                                viewModel.selectDrawnPanel(null)
                                            }
                                        }
                                    } else {
                                        when (hit) {
                                            is PanelHitTarget.Handle ->
                                                editPreview?.let { viewModel.updateDrawnPanel(hit.index, it) }
                                            is PanelHitTarget.Body ->
                                                editPreview?.let { viewModel.updateDrawnPanel(hit.index, it) }
                                            PanelHitTarget.None -> {
                                                val ix1 = (startPos.x / scaleX).toInt().coerceIn(0, maskWidth - 1)
                                                val iy1 = (startPos.y / scaleY).toInt().coerceIn(0, maskHeight - 1)
                                                val ix2 = (currentPos.x / scaleX).toInt().coerceIn(0, maskWidth - 1)
                                                val iy2 = (currentPos.y / scaleY).toInt().coerceIn(0, maskHeight - 1)
                                                if (drawsRectangle || cutOffMode) {
                                                    viewModel.addDrawnPanel(ix1, iy1, ix2, iy2)
                                                } else {
                                                    viewModel.addDrawnBoundary(ix1, iy1, ix2, iy2)
                                                }
                                            }
                                        }
                                    }
                                }
                                dragStart = null
                                dragCurrent = null
                                editIndex = null
                                editPreview = null
                            }
                        } else {
                            detectTapGestures { offset ->
                                if (scaleX > 0f && scaleY > 0f) {
                                    val ix = (offset.x / scaleX).toInt().coerceIn(0, maskWidth - 1)
                                    val iy = (offset.y / scaleY).toInt().coerceIn(0, maskHeight - 1)
                                    when {
                                        orderMode -> viewModel.tapForOrder(ix, iy)
                                        falsePanelMode -> viewModel.toggleFalsePanel(ix, iy)
                                        else -> viewModel.onTap(tappedImageX = ix, tappedImageY = iy)
                                    }
                                }
                            }
                        }
                    },
            ) {
                Canvas(modifier = Modifier.matchParentSize()) {
                    drawImage(
                        image = pageBitmap,
                        dstSize = IntSize(size.width.toInt(), size.height.toInt()),
                    )

                    viewModel.detectedPanels.forEachIndexed { i, p ->
                        val orderPos = orderedIndexMap[i]
                        val selected = if (falsePanelMode) i in state.falsePanelIndices else state.tappedPanelIndex == i
                        drawPanelReportOutline(
                            topLeft = Offset(p.x * scaleX, p.y * scaleY),
                            size = Size(p.width * scaleX, p.height * scaleY),
                            style = panelReportOutlineStyle(selected = selected, ordered = orderPos != null),
                        )
                        if (orderPos != null) {
                            val label = "${orderPos + 1}"
                            val cx = (p.x + p.width / 2f) * scaleX
                            val cy = (p.y + p.height / 2f) * scaleY
                            val measured = textMeasurer.measure(
                                label,
                                style = TextStyle(color = Color.Black, fontSize = 12.sp, fontWeight = FontWeight.Bold),
                            )
                            drawText(
                                textMeasurer = textMeasurer,
                                text = label,
                                topLeft = Offset(cx - measured.size.width / 2f, cy - measured.size.height / 2f),
                                style = TextStyle(color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold),
                            )
                        }
                    }

                    val tx = state.tappedX
                    val ty = state.tappedY
                    if (tx != null && ty != null && state.tappedPanelIndex == null) {
                        drawCircle(color = Color.Magenta, radius = 10f, center = Offset(tx * scaleX, ty * scaleY))
                    }

                    val handleVisualPx = HANDLE_VISUAL_RADIUS.toPx()
                    state.drawnPanels.forEachIndexed { i, p ->
                        val region = if (editIndex == i) editPreview ?: p else p
                        drawDrawnPanelOutline(
                            region = region,
                            scaleX = scaleX,
                            scaleY = scaleY,
                            selected = state.selectedDrawnPanelIndex == i,
                            handleVisualRadiusPx = handleVisualPx,
                        )
                    }

                    state.drawnBoundaries.forEach { b ->
                        drawLine(
                            color = Color(0xFF4CAF50),
                            start = Offset(b.x1 * scaleX, b.y1 * scaleY),
                            end = Offset(b.x2 * scaleX, b.y2 * scaleY),
                            strokeWidth = 2f,
                        )
                    }

                    val s = dragStart
                    val e = dragCurrent
                    if (s != null && e != null) {
                        if (drawsRectangle || cutOffMode) {
                            val tl = Offset(minOf(s.x, e.x), minOf(s.y, e.y))
                            val sz = Size(kotlin.math.abs(e.x - s.x), kotlin.math.abs(e.y - s.y))
                            drawRect(color = Color(0xE6000000), topLeft = tl, size = sz, style = Stroke(width = 4f))
                            drawRect(color = Color.Yellow, topLeft = tl, size = sz, style = Stroke(width = 2f))
                        } else {
                            drawLine(color = Color(0xE6000000), start = s, end = e, strokeWidth = 4f)
                            drawLine(color = Color.Yellow, start = s, end = e, strokeWidth = 2f)
                        }
                    }
                }
            }

            if (drawMode) {
                val hasDrawn = state.drawnPanels.isNotEmpty() || state.drawnBoundaries.isNotEmpty()
                if (hasDrawn) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        OutlinedButton(modifier = Modifier.testTag(TestTags.PANEL_REPORT_DELETE), onClick = {
                            if (drawsRectangle || cutOffMode) {
                                viewModel.deleteSelectedDrawnPanel()
                            } else {
                                viewModel.clearLastDrawnBoundary()
                            }
                        }) {
                            Text(
                                if (drawsRectangle || cutOffMode) {
                                    stringResource(DsRes.string.ui_delete)
                                } else {
                                    stringResource(Res.string.ui_clear_last)
                                },
                            )
                        }
                    }
                }
            }

            OutlinedTextField(
                value = state.notes,
                onValueChange = viewModel::setNotes,
                label = { Text(stringResource(Res.string.ui_notes_optional)) },
                modifier = Modifier.fillMaxWidth(),
                minLines = 2,
            )

            if (state.error != null) {
                Text(state.error!!, color = Color.Red)
            }

            val submittedIssueUrl = state.submittedIssueUrl
            if (submittedIssueUrl != null) {
                Text(
                    stringResource(Res.string.ui_panel_report_created, submittedIssueUrl),
                    color = Color(0xFF388E3C),
                )
            }

            Button(
                onClick = onSubmit,
                enabled = !state.submitting && (state.submittedIssueUrl == null || state.failureType != state.submittedForFailureType),
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (state.submitting) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp))
                } else {
                    Text(stringResource(Res.string.ui_submit_to_github))
                }
            }

            Spacer(Modifier.height(16.dp))
        }
    }
}

internal data class PanelReportOutlineStyle(
    val haloColor: Color,
    val haloWidth: Float,
    val contrastColor: Color,
    val contrastWidth: Float,
    val foregroundColor: Color,
    val foregroundWidth: Float,
)

internal fun panelReportOutlineStyle(selected: Boolean, ordered: Boolean): PanelReportOutlineStyle {
    val foreground = when {
        ordered -> Color(0xFFFF9800)
        selected -> Color.Red
        else -> Color(0xFF00B8FF)
    }
    val foregroundWidth = if (selected || ordered) 3.5f else 2.75f
    return PanelReportOutlineStyle(
        haloColor = Color(0xE6000000),
        haloWidth = foregroundWidth + 4f,
        contrastColor = Color.White,
        contrastWidth = foregroundWidth + 2f,
        foregroundColor = foreground,
        foregroundWidth = foregroundWidth,
    )
}

internal fun drawsRectangle(failureType: PanelDetectionFailureType?): Boolean =
    failureType == PanelDetectionFailureType.MissedPanel ||
        failureType == PanelDetectionFailureType.SplitPanel ||
        failureType == PanelDetectionFailureType.MergedPanels

internal fun usesConsumingDrawGesture(failureType: PanelDetectionFailureType?): Boolean =
    drawsRectangle(failureType) || failureType == PanelDetectionFailureType.CutPanelCutOff

private val HANDLE_VISUAL_RADIUS = 7.dp
private val HANDLE_TOUCH_RADIUS = 24.dp

private fun DrawScope.drawPanelReportOutline(topLeft: Offset, size: Size, style: PanelReportOutlineStyle) {
    drawRect(color = style.haloColor, topLeft = topLeft, size = size, style = Stroke(width = style.haloWidth))
    drawRect(color = style.contrastColor, topLeft = topLeft, size = size, style = Stroke(width = style.contrastWidth))
    drawRect(color = style.foregroundColor, topLeft = topLeft, size = size, style = Stroke(width = style.foregroundWidth))
}

private fun DrawScope.drawDrawnPanelOutline(
    region: PanelRegion,
    scaleX: Float,
    scaleY: Float,
    selected: Boolean,
    handleVisualRadiusPx: Float,
) {
    val topLeft = Offset(region.x * scaleX, region.y * scaleY)
    val size = Size(region.width * scaleX, region.height * scaleY)
    val foreground = if (selected) Color(0xFF69F0AE) else Color(0xFF00C853)
    val foregroundWidth = if (selected) 3.5f else 2.75f
    drawRect(color = Color(0xE6000000), topLeft = topLeft, size = size, style = Stroke(width = foregroundWidth + 4f))
    drawRect(color = Color.White, topLeft = topLeft, size = size, style = Stroke(width = foregroundWidth + 2f))
    drawRect(color = foreground, topLeft = topLeft, size = size, style = Stroke(width = foregroundWidth))
    if (selected) {
        val corners = listOf(
            topLeft,
            Offset(topLeft.x + size.width, topLeft.y),
            Offset(topLeft.x, topLeft.y + size.height),
            Offset(topLeft.x + size.width, topLeft.y + size.height),
        )
        for (c in corners) {
            drawCircle(color = Color(0xE6000000), radius = handleVisualRadiusPx + 2f, center = c)
            drawCircle(color = Color.White, radius = handleVisualRadiusPx, center = c)
            drawCircle(color = foreground, radius = (handleVisualRadiusPx - 2.5f).coerceAtLeast(1f), center = c)
        }
    }
}
