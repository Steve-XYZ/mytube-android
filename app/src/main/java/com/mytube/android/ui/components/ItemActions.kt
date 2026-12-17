package com.mytube.android.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.mytube.android.R

@Composable
internal fun ItemActions(
    title: String,
    primary: Pair<Int, () -> Unit>?,
    secondaryLabel: Int,
    secondaryDescription: String,
    confirmRemoval: Boolean,
    onSecondary: () -> Unit,
    primaryIsCardAction: Boolean = false,
) {
    var confirming by remember { mutableStateOf(false) }
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        primary?.let { (label, action) ->
            val description = stringResource(R.string.action_item, stringResource(label), title)
            FilledTonalButton(
                onClick = action,
                // A clickable Library card already exposes Open to keyboard and accessibility.
                modifier = Modifier.heightIn(min = 48.dp).then(
                    if (primaryIsCardAction) {
                        Modifier.focusProperties { canFocus = false }.clearAndSetSemantics {}
                    } else {
                        Modifier.semantics { contentDescription = description }
                    },
                ),
            ) {
                Text(stringResource(label))
            }
        }
        TextButton(
            onClick = { if (confirmRemoval) confirming = true else onSecondary() },
            modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = secondaryDescription },
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant),
        ) {
            Text(stringResource(secondaryLabel))
        }
    }

    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(stringResource(R.string.remove_media_title)) },
            text = { Text(stringResource(R.string.remove_media_message, title)) },
            dismissButton = {
                TextButton(onClick = { confirming = false }) { Text(stringResource(R.string.action_cancel)) }
            },
            confirmButton = {
                TextButton(onClick = {
                    confirming = false
                    onSecondary()
                }) { Text(stringResource(R.string.action_remove)) }
            },
        )
    }
}
