package com.riffle.feature.settings.ui.sections
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.riffle.feature.designsystem.SettingsSectionHeader
import com.riffle.feature.designsystem.TestTags
import com.riffle.feature.settings.ui.generated.resources.Res
import com.riffle.feature.settings.ui.generated.resources.ui_auto_download_next_in_series
import com.riffle.feature.settings.ui.generated.resources.ui_auto_download_next_in_series_desc
import com.riffle.feature.settings.ui.generated.resources.ui_behavior
import com.riffle.feature.settings.ui.readersettings.BehaviorSection
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun AppBehaviorSection(
    keepScreenOn: Boolean,
    onKeepScreenOnChange: (Boolean) -> Unit,
    volumeKeyNavigationEnabled: Boolean,
    onVolumeKeyNavigationEnabledChange: (Boolean) -> Unit,
    invertVolumeKeys: Boolean,
    onInvertVolumeKeysChange: (Boolean) -> Unit,
    autoDownloadNextInSeries: Boolean,
    onAutoDownloadNextInSeriesChange: (Boolean) -> Unit,
    showVolumeKeyRows: Boolean = true,
) {
    // TODO: migrate to Res.string.ui_behavior
    SettingsSectionHeader(stringResource(Res.string.ui_behavior))
    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        BehaviorSection(
            keepScreenOn, onKeepScreenOnChange,
            volumeKeyNavigationEnabled, onVolumeKeyNavigationEnabledChange,
            invertVolumeKeys, onInvertVolumeKeysChange,
            showVolumeKeyRows = showVolumeKeyRows,
        )
        AutoDownloadNextInSeriesRow(autoDownloadNextInSeries, onAutoDownloadNextInSeriesChange)
    }
}

@Composable
private fun AutoDownloadNextInSeriesRow(
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .testTag(TestTags.SETTINGS_AUTO_DOWNLOAD_NEXT_IN_SERIES)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                stringResource(Res.string.ui_auto_download_next_in_series),
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                stringResource(Res.string.ui_auto_download_next_in_series_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}
