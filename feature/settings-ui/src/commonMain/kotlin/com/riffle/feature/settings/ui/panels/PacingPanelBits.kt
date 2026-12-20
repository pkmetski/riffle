package com.riffle.feature.settings.ui.panels
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.riffle.core.domain.autoscroll.AutoScrollSpeed
import com.riffle.core.models.HighlightColor
import com.riffle.feature.settings.ui.generated.resources.*
import com.riffle.feature.settings.ui.generated.resources.Res
import com.riffle.feature.settings.ui.readersettings.HighlightColorSwatches
import com.riffle.feature.settings.ui.readersettings.UnifiedSliderRow
import com.riffle.feature.settings.ui.readersettings.wpmBubble
import org.jetbrains.compose.resources.stringResource

/**
 * Shared WPM slider — Cadence and Auto-Scroll use the same 80–600 wpm, step 10, default 250 range
 * per issue #403 (both reuse [AutoScrollSpeed]'s constants). Snapping happens inside
 * [AutoScrollSpeed.of] so the caller can't emit a mid-step value. Renders through
 * [UnifiedSliderRow] so it visually matches the typography sliders in the Formatting sheet.
 */
@Composable
internal fun WpmSliderRow(
    label: String,
    helper: String,
    wpm: Int,
    onWpmChange: (Int) -> Unit,
    decrementTestTag: String? = null,
    incrementTestTag: String? = null,
) {
    val speedContentDescription = stringResource(Res.string.ui_speed_named, label)
    Column(modifier = Modifier.padding(top = 8.dp, bottom = 8.dp)) {
        // Icon-tap step is coarser than the slider's own 10-wpm snap: single-snap deltas
        // are imperceptible for reading pace, and 20 wpm lands on the 100-wpm major ticks.
        val wpmButtonStep = 20
        UnifiedSliderRow(
            title = label,
            caption = "$wpm wpm",
            value = wpm.toFloat(),
            onValueChange = { onWpmChange(AutoScrollSpeed.of(it.toInt()).wpm) },
            valueRange = AutoScrollSpeed.MIN_WPM.toFloat()..AutoScrollSpeed.MAX_WPM.toFloat(),
            steps = (AutoScrollSpeed.MAX_WPM - AutoScrollSpeed.MIN_WPM) / AutoScrollSpeed.STEP_WPM - 1,
            majorEvery = 100f,
            edgeLeft = { SlowIcon() },
            edgeRight = { FastIcon() },
            bubbleLabel = ::wpmBubble,
            contentDescription = speedContentDescription,
            onDecrement = { onWpmChange(AutoScrollSpeed.of(wpm - wpmButtonStep).wpm) },
            onIncrement = { onWpmChange(AutoScrollSpeed.of(wpm + wpmButtonStep).wpm) },
            decrementTestTag = decrementTestTag,
            incrementTestTag = incrementTestTag,
        )
        Text(
            text = helper,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

@Composable
private fun SlowIcon() {
    val c = MaterialTheme.colorScheme.onSurfaceVariant
    // A stubby left-pointing chevron — reads as "slower / rewind".
    Canvas(Modifier.size(20.dp)) {
        val stroke = size.width * 0.14f
        val cx = size.width * 0.35f
        val yMid = size.height / 2f
        val yTop = size.height * 0.22f
        val yBot = size.height * 0.78f
        drawLine(
            color = c,
            start = Offset(cx + size.width * 0.30f, yTop),
            end = Offset(cx, yMid),
            strokeWidth = stroke,
            cap = androidx.compose.ui.graphics.StrokeCap.Round,
        )
        drawLine(
            color = c,
            start = Offset(cx, yMid),
            end = Offset(cx + size.width * 0.30f, yBot),
            strokeWidth = stroke,
            cap = androidx.compose.ui.graphics.StrokeCap.Round,
        )
    }
}

@Composable
private fun FastIcon() {
    val c = MaterialTheme.colorScheme.onSurfaceVariant
    // Two right-pointing chevrons — reads as "faster / fast-forward".
    Canvas(Modifier.size(20.dp)) {
        val stroke = size.width * 0.14f
        val yTop = size.height * 0.22f
        val yMid = size.height / 2f
        val yBot = size.height * 0.78f
        listOf(size.width * 0.18f, size.width * 0.50f).forEach { cx ->
            drawLine(
                color = c,
                start = Offset(cx, yTop),
                end = Offset(cx + size.width * 0.30f, yMid),
                strokeWidth = stroke,
                cap = androidx.compose.ui.graphics.StrokeCap.Round,
            )
            drawLine(
                color = c,
                start = Offset(cx + size.width * 0.30f, yMid),
                end = Offset(cx, yBot),
                strokeWidth = stroke,
                cap = androidx.compose.ui.graphics.StrokeCap.Round,
            )
        }
    }
}

/**
 * Colour-swatch picker for Cadence's highlight — the ListItem chrome around the shared
 * [HighlightColorSwatches] row (issue #403: "Independent from Readaloud. Same palette."). The
 * swatches themselves are the exact same composable the Readaloud settings screen renders, so the
 * two can no longer diverge.
 */
@Composable
internal fun HighlightColorRow(
    selected: HighlightColor,
    readerBackground: Color,
    onSelectedChange: (HighlightColor) -> Unit,
) {
    ListItem(
        headlineContent = { Text(stringResource(Res.string.ui_highlight_color)) },
        supportingContent = { Text(stringResource(Res.string.ui_independent_from_readaloud_same_palette)) },
        trailingContent = {
            HighlightColorSwatches(
                selected = selected,
                readerBackground = readerBackground,
                onSelectedChange = onSelectedChange,
            )
        },
    )
}
