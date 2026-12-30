package com.riffle.app.feature.update

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.riffle.app.R
import com.riffle.core.domain.AvailableUpdate
import com.riffle.core.domain.UpdateDownloadState
import com.riffle.feature.designsystem.RiffleIcons
import com.riffle.feature.designsystem.TestTags
import com.riffle.feature.designsystem.generated.resources.Res as DsRes
import com.riffle.feature.designsystem.generated.resources.ui_retry
import com.riffle.feature.shellui.UpdateState
import com.riffle.feature.shellui.updateDownloadBadgePercent
import com.riffle.feature.shellui.updateDrawerRowContainerColor
import com.riffle.feature.shellui.updateDrawerRowContentColor
import com.riffle.feature.source.ui.library.DownloadProgressIndicator
import org.jetbrains.compose.resources.stringResource as composeStringResource

@Composable
internal fun UpdateDrawerRow(
    versionName: String,
    downloadState: UpdateDownloadState?,
    onClick: () -> Unit,
) {
    val badgePercent = updateDownloadBadgePercent(downloadState)
    NavigationDrawerItem(
        label = { Text(stringResource(R.string.ui_update_available_version, versionName)) },
        icon = { Icon(RiffleIcons.Upgrade, contentDescription = null) },
        badge = badgePercent?.let { percent ->
            {
                DownloadProgressIndicator(
                    percent = percent,
                    size = 40.dp,
                    label = "updateDownloadProgress",
                    modifier = Modifier.testTag(TestTags.NAV_DRAWER_UPDATE_PROGRESS),
                )
            }
        },
        selected = false,
        onClick = onClick,
        shape = RectangleShape,
        colors = NavigationDrawerItemDefaults.colors(
            unselectedContainerColor = updateDrawerRowContainerColor(MaterialTheme.colorScheme),
            unselectedTextColor = updateDrawerRowContentColor(MaterialTheme.colorScheme),
            unselectedIconColor = updateDrawerRowContentColor(MaterialTheme.colorScheme),
        ),
        modifier = Modifier.testTag(TestTags.NAV_DRAWER_UPDATE),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun UpdateAvailableSheet(
    state: UpdateState,
    downloadState: UpdateDownloadState?,
    onUpdate: (update: AvailableUpdate) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        UpdateAvailableSheetContent(
            state = state,
            downloadState = downloadState,
            onUpdate = onUpdate,
        )
    }
}

@Composable
internal fun UpdateAvailableSheetContent(
    state: UpdateState,
    downloadState: UpdateDownloadState?,
    onUpdate: (update: AvailableUpdate) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp)
            .navigationBarsPadding()
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(R.string.ui_update_available_version, state.update.versionName),
            style = MaterialTheme.typography.titleMedium,
        )
        if (state.latestChangelog.isNotBlank()) {
            Text(
                text = state.latestChangelog,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier
                    .testTag(TestTags.UPDATE_SHEET_CHANGELOG)
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
            )
            Spacer(modifier = Modifier.height(4.dp))
        }
        when (downloadState) {
            is UpdateDownloadState.Downloading ->
                DownloadProgressIndicator(
                    percent = downloadState.percent,
                    size = 40.dp,
                    label = "updateDownloadProgress",
                )
            is UpdateDownloadState.Installing ->
                Text(
                    stringResource(R.string.ui_starting_installer),
                    style = MaterialTheme.typography.bodySmall,
                )
            is UpdateDownloadState.Failed ->
                Button(
                    onClick = { onUpdate(state.update) },
                    modifier = Modifier.fillMaxWidth().testTag(TestTags.UPDATE_SHEET_INSTALL),
                ) {
                    Text(composeStringResource(DsRes.string.ui_retry))
                }
            null ->
                Button(
                    onClick = { onUpdate(state.update) },
                    modifier = Modifier.fillMaxWidth().testTag(TestTags.UPDATE_SHEET_INSTALL),
                ) {
                    Text(stringResource(R.string.ui_download_and_install))
                }
        }
    }
}
