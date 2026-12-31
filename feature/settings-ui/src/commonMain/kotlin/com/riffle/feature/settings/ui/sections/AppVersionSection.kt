package com.riffle.feature.settings.ui.sections

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.riffle.feature.designsystem.SettingsSectionHeader
import com.riffle.feature.designsystem.TestTags
import com.riffle.feature.designsystem.generated.resources.ui_retry
import com.riffle.feature.settings.AppUpdateUiState
import com.riffle.feature.settings.ui.DrillInChevron
import com.riffle.feature.settings.ui.generated.resources.Res
import com.riffle.feature.settings.ui.generated.resources.ui_app_name
import com.riffle.feature.settings.ui.generated.resources.ui_app_version_section
import com.riffle.feature.settings.ui.generated.resources.ui_check_for_updates
import com.riffle.feature.settings.ui.generated.resources.ui_check_for_updates_automatically
import com.riffle.feature.settings.ui.generated.resources.ui_checking_for_updates
import com.riffle.feature.settings.ui.generated.resources.ui_downloading_update
import com.riffle.feature.settings.ui.generated.resources.ui_include_beta_versions
import com.riffle.feature.settings.ui.generated.resources.ui_include_beta_versions_sublabel
import com.riffle.feature.settings.ui.generated.resources.ui_installed_version
import com.riffle.feature.settings.ui.generated.resources.ui_installed_version_up_to_date
import com.riffle.feature.settings.ui.generated.resources.ui_release_history
import com.riffle.feature.settings.ui.generated.resources.ui_release_page
import com.riffle.feature.settings.ui.generated.resources.ui_starting_installer
import com.riffle.feature.settings.ui.generated.resources.ui_update
import com.riffle.feature.settings.ui.generated.resources.ui_update_available_version
import com.riffle.feature.settings.ui.generated.resources.ui_update_check_failed
import com.riffle.feature.source.ui.library.DownloadProgressIndicator
import org.jetbrains.compose.resources.stringResource
import com.riffle.feature.designsystem.generated.resources.Res as DsRes

@Composable
internal fun AppVersionSection(
    installedVersionName: String,
    state: AppUpdateUiState,
    autoUpdateEnabled: Boolean,
    betaUpdatesEnabled: Boolean,
    canInstallUpdate: Boolean = true,
    onCheckForUpdate: () -> Unit,
    onInstallUpdate: () -> Unit,
    onViewReleaseUrl: (String) -> Unit,
    onSetAutoUpdateEnabled: (Boolean) -> Unit,
    onSetBetaUpdatesEnabled: (Boolean) -> Unit,
    onNavigateToChangelog: () -> Unit,
    onVersionTap: () -> Unit,
) {
    SettingsSectionHeader(stringResource(Res.string.ui_app_version_section))
    val supporting = when (state) {
        is AppUpdateUiState.Idle -> stringResource(Res.string.ui_installed_version, installedVersionName)
        is AppUpdateUiState.Checking -> stringResource(Res.string.ui_checking_for_updates)
        is AppUpdateUiState.UpToDate -> stringResource(Res.string.ui_installed_version_up_to_date, installedVersionName)
        is AppUpdateUiState.UpdateAvailable -> stringResource(Res.string.ui_update_available_version, state.versionName)
        is AppUpdateUiState.Downloading -> stringResource(Res.string.ui_downloading_update)
        is AppUpdateUiState.Installing -> stringResource(Res.string.ui_starting_installer)
        is AppUpdateUiState.Failed -> stringResource(Res.string.ui_update_check_failed, state.message)
    }
    ListItem(
        headlineContent = {
            Column {
                Text(stringResource(Res.string.ui_app_name))
                Text(supporting)
            }
        },
        modifier = Modifier.clickable(onClick = onVersionTap),
        trailingContent = {
            when (state) {
                is AppUpdateUiState.Checking ->
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                is AppUpdateUiState.Downloading ->
                    DownloadProgressIndicator(
                        percent = state.percent,
                        size = 40.dp,
                        label = "updateDownloadProgress",
                        modifier = Modifier.testTag(TestTags.SETTINGS_APP_VERSION_DOWNLOAD_PROGRESS),
                    )
                is AppUpdateUiState.Installing -> {}
                is AppUpdateUiState.UpdateAvailable ->
                    if (canInstallUpdate) {
                        Button(
                            onClick = onInstallUpdate,
                            modifier = Modifier.testTag(TestTags.SETTINGS_APP_VERSION_INSTALL_UPDATE),
                        ) { Text(stringResource(Res.string.ui_update)) }
                    } else {
                        TextButton(
                            onClick = { onViewReleaseUrl(state.update.downloadUrl) },
                            modifier = Modifier.testTag(TestTags.SETTINGS_APP_VERSION_RELEASE_PAGE),
                        ) {
                            Text(stringResource(Res.string.ui_release_page))
                        }
                    }
                is AppUpdateUiState.Failed ->
                    TextButton(onClick = onCheckForUpdate) { Text(stringResource(DsRes.string.ui_retry)) }
                else ->
                    TextButton(onClick = onCheckForUpdate) { Text(stringResource(Res.string.ui_check_for_updates)) }
            }
        },
    )
    ListItem(
        headlineContent = { Text(stringResource(Res.string.ui_check_for_updates_automatically)) },
        trailingContent = {
            Switch(
                checked = autoUpdateEnabled,
                onCheckedChange = onSetAutoUpdateEnabled,
            )
        },
    )
    ListItem(
        headlineContent = { Text(stringResource(Res.string.ui_include_beta_versions)) },
        supportingContent = { Text(stringResource(Res.string.ui_include_beta_versions_sublabel)) },
        trailingContent = {
            Switch(
                checked = betaUpdatesEnabled,
                onCheckedChange = onSetBetaUpdatesEnabled,
                modifier = Modifier.testTag(TestTags.SETTINGS_BETA_UPDATES_TOGGLE),
            )
        },
    )
    ListItem(
        headlineContent = { Text(stringResource(Res.string.ui_release_history)) },
        trailingContent = { DrillInChevron() },
        modifier = Modifier.clickable(onClick = onNavigateToChangelog),
    )
}
