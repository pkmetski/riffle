package com.riffle.feature.source.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.riffle.feature.designsystem.TestTags
import com.riffle.feature.designsystem.generated.resources.ui_reauth_banner
import org.jetbrains.compose.resources.stringResource
import com.riffle.feature.designsystem.generated.resources.Res as DsRes

/**
 * Strip shown above the library when a source's stored token was rejected (401) and the user must
 * sign in again — ABS 3 invalidated legacy tokens, so an ABS-2-era token now 401s on every call.
 * Tapping it opens the source's edit screen to re-authenticate. Error-coloured to distinguish it
 * from the informational [OfflineBanner]; shared so both platforms render identical copy.
 */
@Composable
fun ReauthBanner(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Text(
        text = stringResource(DsRes.string.ui_reauth_banner),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onErrorContainer,
        textAlign = TextAlign.Center,
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.errorContainer)
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp)
            .testTag(TestTags.LIBRARY_REAUTH_BANNER),
    )
}
