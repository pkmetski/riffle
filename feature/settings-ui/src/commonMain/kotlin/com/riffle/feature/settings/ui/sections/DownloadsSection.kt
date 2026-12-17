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
import org.jetbrains.compose.resources.stringResource
import com.riffle.feature.designsystem.generated.resources.Res as DsRes
import com.riffle.feature.designsystem.generated.resources.ui_downloads

@Composable
internal fun DownloadsSection(
    autoDownloadNextInSeries: Boolean,
    onAutoDownloadNextInSeriesChange: (Boolean) -> Unit,
) {
    SettingsSectionHeader(stringResource(DsRes.string.ui_downloads))
    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag(TestTags.SETTINGS_AUTO_DOWNLOAD_NEXT_IN_SERIES)
                .toggleable(
                    value = autoDownloadNextInSeries,
                    role = Role.Switch,
                    onValueChange = onAutoDownloadNextInSeriesChange,
                ),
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
            Switch(checked = autoDownloadNextInSeries, onCheckedChange = null)
        }
    }
}
