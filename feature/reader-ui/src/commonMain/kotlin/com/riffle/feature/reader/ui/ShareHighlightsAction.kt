package com.riffle.feature.reader.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.riffle.feature.designsystem.RiffleIcons
import com.riffle.feature.designsystem.TestTags

/**
 * Shared "share highlights as PDF" top-bar action. While [isExporting] the interactive button is
 * replaced by a non-interactive spinner box (Android's source-of-truth presentation), so the action
 * can't be re-triggered mid-export on either platform (U-16).
 */
@Composable
fun ShareHighlightsAction(
    isExporting: Boolean,
    onShare: () -> Unit,
    contentDescription: String?,
    modifier: Modifier = Modifier,
) {
    if (isExporting) {
        Box(
            modifier = modifier.size(48.dp).testTag(TestTags.READER_SHARE_HIGHLIGHTS_EXPORTING),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(24.dp),
                strokeWidth = 2.dp,
            )
        }
    } else {
        IconButton(
            onClick = onShare,
            modifier = modifier.testTag(TestTags.READER_SHARE_HIGHLIGHTS),
        ) {
            Icon(
                imageVector = RiffleIcons.Share,
                contentDescription = contentDescription,
            )
        }
    }
}
