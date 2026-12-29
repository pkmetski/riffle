package com.riffle.app.feature.reader

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.riffle.core.models.EmphasisStyle
import com.riffle.core.models.HighlightColor
import com.riffle.feature.reader.ui.AnnotationActionsSheet
import com.riffle.feature.reader.ui.NoteOnlyPopup
import com.riffle.feature.reader.ui.annotationSheetLabels

@Composable
fun HighlightActionsPopup(
    anchorRect: IntRect,
    selected: HighlightColor?,
    note: String?,
    readerBackground: Color,
    emphasisStyles: Set<EmphasisStyle> = emptySet(),
    onPick: (HighlightColor) -> Unit,
    onRemoveColor: () -> Unit = {},
    onToggleEmphasis: (EmphasisStyle) -> Unit = {},
    onDelete: () -> Unit,
    onOpenNoteEditor: () -> Unit,
    onDismiss: () -> Unit,
    noteOnly: Boolean = false,
    showOpenInBook: Boolean = false,
    onOpenInBook: () -> Unit = {},
) {
    val density = androidx.compose.ui.platform.LocalDensity.current
    val margin = with(density) { 8.dp.roundToPx() }
    val provider = remember(anchorRect) { HighlightPopupPositionProvider(anchorRect, margin) }
    val sheetLabels = annotationSheetLabels()
    val currentOnDismiss by rememberUpdatedState(onDismiss)

    Popup(
        popupPositionProvider = provider,
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = false),
    ) {
        BackHandler(enabled = true, onBack = onDismiss)
        if (noteOnly) {
            NoteOnlyPopup(
                note = note,
                labels = sheetLabels,
                readerBackground = readerBackground,
                onOpenNoteEditor = onOpenNoteEditor,
                onDismiss = currentOnDismiss,
                modifier = Modifier
                    .widthIn(max = 300.dp)
                    .pointerInput(Unit) {
                        detectVerticalDragGestures(onDragStart = { currentOnDismiss() }) { _, _ -> }
                    },
            )
        } else {
            AnnotationActionsSheet(
                selectedColor = selected,
                emphasisStyles = emphasisStyles,
                note = note,
                readerBackground = readerBackground,
                labels = sheetLabels,
                onPickColor = onPick,
                onRemoveColor = onRemoveColor,
                onToggleEmphasis = onToggleEmphasis,
                onOpenNoteEditor = onOpenNoteEditor,
                onDelete = onDelete,
                showOpenInBook = showOpenInBook,
                onOpenInBook = onOpenInBook,
                modifier = Modifier
                    .widthIn(min = 264.dp, max = 300.dp)
                    .pointerInput(Unit) {
                        detectVerticalDragGestures(onDragStart = { currentOnDismiss() }) { _, _ -> }
                    },
            )
        }
    }
}

