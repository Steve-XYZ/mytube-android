package com.mytube.android.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.mytube.android.R

/** Actions for a download that still needs a decision. */
@Composable
internal fun ItemActions(
    title: String,
    primary: Pair<Int, () -> Unit>?,
    secondaryLabel: Int,
    secondaryDescription: String,
    onSecondary: () -> Unit,
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        primary?.let { (label, action) ->
            val description = stringResource(R.string.action_item, stringResource(label), title)
            FilledTonalButton(
                onClick = action,
                modifier = Modifier.semantics { contentDescription = description },
            ) {
                Text(stringResource(label))
            }
        }
        TextButton(
            onClick = onSecondary,
            modifier = Modifier.semantics { contentDescription = secondaryDescription },
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant),
        ) {
            Text(stringResource(secondaryLabel))
        }
    }
}

/** Everything except opening, which is a tap on the row. Removal asks first. */
@Composable
internal fun MediaMenu(
    title: String,
    removeDescription: String,
    onShare: () -> Unit,
    onOpenSource: () -> Unit,
    onRemove: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    var confirming by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    fun choose(action: () -> Unit) {
        open = false
        action()
    }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(Icons.Default.MoreVert, stringResource(R.string.action_more, title), tint = colors.onSurfaceVariant)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.action_share)) },
                leadingIcon = { Icon(Icons.Default.Share, null, Modifier.size(20.dp)) },
                onClick = { choose(onShare) },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.action_source)) },
                leadingIcon = { Icon(painterResource(R.drawable.ic_globe), null, Modifier.size(20.dp)) },
                onClick = { choose(onOpenSource) },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.action_remove), color = colors.error) },
                leadingIcon = { Icon(painterResource(R.drawable.ic_trash), null, Modifier.size(20.dp), tint = colors.error) },
                modifier = Modifier.semantics { contentDescription = removeDescription },
                onClick = { choose { confirming = true } },
            )
        }
    }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(stringResource(R.string.remove_media_title)) },
            text = { Text(stringResource(R.string.remove_media_message, title)) },
            dismissButton = {
                TextButton(onClick = { confirming = false }) {
                    Text(stringResource(R.string.action_cancel), color = colors.onSurface)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    confirming = false
                    onRemove()
                }) { Text(stringResource(R.string.action_remove), color = colors.error) }
            },
        )
    }
}
