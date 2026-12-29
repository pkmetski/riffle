package com.riffle.feature.settings.ui.readersettings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.riffle.core.models.TocEntry
import com.riffle.feature.designsystem.TestTags
import com.riffle.feature.reader.findActiveEntry
import com.riffle.feature.reader.findActiveFlatIndex
import com.riffle.feature.reader.flattenToc
import com.riffle.feature.settings.ui.generated.resources.Res
import com.riffle.feature.settings.ui.generated.resources.ui_no_table_of_contents
import com.riffle.feature.source.ui.fadingScrollbar
import org.jetbrains.compose.resources.stringResource

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TocPanel(
    entries: List<TocEntry>,
    activeHref: String?,
    onEntryClick: (TocEntry) -> Unit,
    onDismiss: () -> Unit,
) {
    val listState = rememberLazyListState()
    val flat = remember(entries) { flattenToc(entries) }
    // Resolve the active entry once so per-row highlight and the scroll target use the
    // same fallback logic (see findActiveEntry — path-only match when the locator has no
    // fragment). Rows compare by reference so multiple entries sharing a resource path
    // don't all light up.
    val activeEntry = remember(entries, activeHref) {
        activeHref?.let { findActiveEntry(entries, it) }
    }
    LaunchedEffect(entries, activeHref, flat) {
        val index = findActiveFlatIndex(entries, flat, activeHref)
        if (index != null) {
            listState.scrollToItem(index)
        }
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        if (flat.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(TestTags.READER_TOC_EMPTY),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(Res.string.ui_no_table_of_contents),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 48.dp),
                )
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .fadingScrollbar(listState)
                    .testTag(TestTags.READER_TOC_PANEL),
            ) {
                items(
                    items = flat,
                    key = { row -> "${row.depth} ${row.entry.href} ${row.orderIndex}" },
                ) { row ->
                    TocEntryRow(
                        entry = row.entry,
                        depth = row.depth,
                        isActive = row.entry === activeEntry,
                        onEntryClick = onEntryClick,
                    )
                }
            }
        }
    }
}

@Composable
private fun TocEntryRow(
    entry: TocEntry,
    depth: Int,
    isActive: Boolean,
    onEntryClick: (TocEntry) -> Unit,
) {
    Text(
        text = entry.title,
        style = if (depth == 0) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.bodyMedium,
        color = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onEntryClick(entry) }
            .padding(
                start = (16 + depth * 16).dp,
                end = 16.dp,
                top = 12.dp,
                bottom = 12.dp,
            ),
    )
}
