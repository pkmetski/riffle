package com.riffle.feature.settings.ui.readersettings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.riffle.core.models.HighlightColor
import com.riffle.feature.designsystem.RiffleIcons
import com.riffle.feature.designsystem.TestTags

/**
 * The one highlight-colour swatch row both Readaloud and Cadence render — extracted from the
 * Readaloud settings screen, which is the source of truth. Keeping a single composable is why the
 * two pickers can no longer drift (the check glyph's tint/size, the disabled-alpha rule, the
 * accessibility labels were all duplicated before and had already diverged).
 *
 * [readerBackground] is painted behind each swatch so the alpha-0x80 highlight composites over the
 * paper the reader will actually draw, not the app's Material surface. When [enabled] is false the
 * swatches drop to Material's 0.38 disabled alpha and stop accepting taps.
 */
@Composable
internal fun HighlightColorSwatches(
    selected: HighlightColor,
    readerBackground: Color,
    onSelectedChange: (HighlightColor) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = modifier) {
        HighlightColor.entries.forEach { color ->
            val isSelected = selected == color
            val base = Color(color.argb.toLong() and 0xFFFFFFFFL)
            val swatchColor = if (enabled) base else base.copy(alpha = 0.38f)
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(36.dp)
                    .testTag(TestTags.highlightColorSwatch(color.name))
                    .clip(CircleShape)
                    .then(
                        if (enabled) Modifier.clickable { onSelectedChange(color) } else Modifier,
                    )
                    .then(
                        if (isSelected) {
                            Modifier.border(2.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                        } else {
                            Modifier
                        },
                    )
                    .padding(4.dp)
                    .clip(CircleShape)
                    .background(readerBackground)
                    .background(swatchColor)
                    .semantics {
                        contentDescription = color.name.lowercase()
                            .replaceFirstChar { it.uppercase() } +
                            " highlight" + if (isSelected) ", selected" else ""
                    },
            ) {
                if (isSelected) {
                    Icon(
                        imageVector = RiffleIcons.Check,
                        contentDescription = null,
                        tint = Color(0xDD000000),
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}
