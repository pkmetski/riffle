package com.riffle.feature.settings.ui.panels
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp
import com.riffle.core.domain.comic.ComicEffectIntensity
import com.riffle.feature.designsystem.TestTags
import com.riffle.feature.designsystem.generated.resources.ui_comic_effect_intensity_high
import com.riffle.feature.designsystem.generated.resources.ui_comic_effect_intensity_low
import com.riffle.feature.designsystem.generated.resources.ui_comic_effect_intensity_medium
import com.riffle.feature.designsystem.generated.resources.ui_comic_effect_intensity_off
import org.jetbrains.compose.resources.stringResource
import com.riffle.feature.designsystem.generated.resources.Res as DsRes

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ComicEffectIntensitySelector(
    selected: ComicEffectIntensity,
    onSelect: (ComicEffectIntensity) -> Unit,
) {
    val options = listOf(
        ComicEffectIntensity.OFF to stringResource(DsRes.string.ui_comic_effect_intensity_off),
        ComicEffectIntensity.LOW to stringResource(DsRes.string.ui_comic_effect_intensity_low),
        ComicEffectIntensity.MEDIUM to stringResource(DsRes.string.ui_comic_effect_intensity_medium),
        ComicEffectIntensity.HIGH to stringResource(DsRes.string.ui_comic_effect_intensity_high),
    )
    val minLabelFontSize = 9.sp
    val themeLabelFontSize = MaterialTheme.typography.labelLarge.fontSize
    val maxLabelFontSize =
        if (themeLabelFontSize.isSpecified && themeLabelFontSize > minLabelFontSize) themeLabelFontSize else 14.sp
    SingleChoiceSegmentedButtonRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
    ) {
        options.forEachIndexed { index, (intensity, label) ->
            SegmentedButton(
                selected = selected == intensity,
                onClick = { onSelect(intensity) },
                shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                modifier = Modifier.testTag(TestTags.comicEffectIntensityOption(intensity.name)),
            ) {
                Text(
                    text = label,
                    maxLines = 1,
                    autoSize = TextAutoSize.StepBased(
                        minFontSize = minLabelFontSize,
                        maxFontSize = maxLabelFontSize,
                    ),
                )
            }
        }
    }
}
