package com.riffle.shared.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.riffle.feature.reader.ui.SelectionMenuAction
import com.riffle.feature.reader.ui.selectionMenuActions
import com.riffle.shared.generated.resources.Res
import com.riffle.shared.generated.resources.ui_action_annotate
import com.riffle.shared.generated.resources.ui_action_copy
import com.riffle.shared.generated.resources.ui_action_look_up
import com.riffle.shared.generated.resources.ui_action_play_from_here
import com.riffle.shared.generated.resources.ui_action_search
import com.riffle.shared.generated.resources.ui_action_share
import org.jetbrains.compose.resources.stringResource

/**
 * A compact action strip shown while text is selected, before the user picks "Annotate".
 *
 * Item set and order come from the shared [selectionMenuActions] derivation so the iOS strip
 * presents the same items in the same order as Android's `ActionMode`
 * (Copy, Annotate, Play, Search, Share, Look up — conditionals dropping out) (U-23/U-24).
 *
 * [onPlayFromHere] is non-null only when readaloud is active, matching Android's readaloud gate.
 */
@Composable
internal fun SelectionActionStrip(
    onCopy: () -> Unit,
    onLookUp: () -> Unit,
    onSearchWeb: () -> Unit,
    onShare: () -> Unit,
    onAnnotate: () -> Unit,
    onPlayFromHere: (() -> Unit)?,
    annotationsAvailable: Boolean = true,
    lookupAvailable: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val actions = selectionMenuActions(
        annotationsAvailable = annotationsAvailable,
        readaloudAvailable = onPlayFromHere != null,
        lookupAvailable = lookupAvailable,
    )
    Surface(
        shape = RoundedCornerShape(12.dp),
        shadowElevation = 4.dp,
        tonalElevation = 0.dp,
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            actions.forEach { action ->
                val label = when (action) {
                    SelectionMenuAction.Copy -> stringResource(Res.string.ui_action_copy)
                    SelectionMenuAction.Annotate -> stringResource(Res.string.ui_action_annotate)
                    SelectionMenuAction.PlayFromHere -> stringResource(Res.string.ui_action_play_from_here)
                    SelectionMenuAction.Search -> stringResource(Res.string.ui_action_search)
                    SelectionMenuAction.Share -> stringResource(Res.string.ui_action_share)
                    SelectionMenuAction.LookUp -> stringResource(Res.string.ui_action_look_up)
                }
                val onClick: () -> Unit = when (action) {
                    SelectionMenuAction.Copy -> onCopy
                    SelectionMenuAction.Annotate -> onAnnotate
                    SelectionMenuAction.PlayFromHere -> onPlayFromHere ?: {}
                    SelectionMenuAction.Search -> onSearchWeb
                    SelectionMenuAction.Share -> onShare
                    SelectionMenuAction.LookUp -> onLookUp
                }
                TextButton(onClick = onClick) {
                    Text(label, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}
