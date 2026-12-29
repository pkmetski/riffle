package com.riffle.feature.reader.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.riffle.feature.designsystem.TestTags
import com.riffle.feature.reader.ui.generated.resources.Res
import com.riffle.feature.reader.ui.generated.resources.ui_preparing_book_progress
import org.jetbrains.compose.resources.stringResource

/**
 * Shared reader loading state. A spinner, plus a determinate "Preparing book… N / M" line when the
 * host reports book-preparation progress (sources like O'Reilly build the EPUB on open). Both hosts
 * render this so a multi-minute preparation reads as progress rather than a frozen spinner (U-14).
 *
 * @param preparation (done, total) or null when no preparation progress is available.
 */
@Composable
fun ReaderLoadingIndicator(
    preparation: Pair<Int, Int>?,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator(modifier = Modifier.testTag(TestTags.READER_LOADING))
        preparation?.let { (done, total) ->
            Text(
                text = stringResource(Res.string.ui_preparing_book_progress, done, total),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 16.dp).testTag(TestTags.READER_PREPARING_BOOK),
            )
        }
    }
}
