package com.riffle.app.feature.update

import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.riffle.core.domain.AvailableUpdate
import com.riffle.feature.designsystem.TestTags
import com.riffle.feature.shellui.UpdateState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class UpdateAvailableSheetTest {

    @get:Rule val rule = createComposeRule()

    private val update = AvailableUpdate(
        versionName = "9.9.9",
        versionCode = 999,
        downloadUrl = "https://example.com/riffle.apk",
        sizeBytes = 1_000_000L,
    )

    private val longChangelog = (1..300).joinToString("\n") {
        "- Change $it: a reasonably long line describing something that changed in this release"
    }

    @Test
    fun installButtonStaysVisibleWhenChangelogIsLong() {
        rule.setContent {
            UpdateAvailableSheet(
                state = UpdateState(update = update, latestChangelog = longChangelog),
                downloadState = null,
                onUpdate = {},
                onDismiss = {},
            )
        }

        rule.onNodeWithTag(TestTags.UPDATE_SHEET_INSTALL)
            .assertIsDisplayed()
            .assertHasClickAction()
    }
}
