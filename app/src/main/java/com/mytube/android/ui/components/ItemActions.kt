package com.mytube.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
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
    if (confirmRemoval && primaryIsCardAction && primary != null) {
        MediaActions(primary, secondaryDescription) { confirming = true }
    } else FlowRow(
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

@Composable
private fun MediaActions(primary: Pair<Int, () -> Unit>, secondaryDescription: String, onRemove: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        // The entire row already exposes Play/Open to keyboard and screen readers.
        Row(
            Modifier.focusProperties { canFocus = false }.clearAndSetSemantics {}
                .clickable(onClick = primary.second).heightIn(min = 48.dp).padding(bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier.background(Color(0xFFCA2D48), CircleShape).heightIn(min = 28.dp)
                    .padding(horizontal = 11.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (primary.first == R.string.play_download) {
                    Icon(Icons.Default.PlayArrow, null, Modifier.size(16.dp), Color.White)
                } else {
                    Icon(painterResource(R.drawable.ic_images), null, Modifier.size(16.dp), Color.White)
                }
                Text(stringResource(primary.first), fontSize = 14.sp, fontWeight = FontWeight.Medium,
                    lineHeight = 18.sp, letterSpacing = 0.sp, color = Color.White)
            }
        }
        Row(
            Modifier.clickable(role = Role.Button, onClick = onRemove).heightIn(min = 48.dp).padding(bottom = 8.dp)
                .semantics { contentDescription = secondaryDescription },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier.border(1.dp, colors.outlineVariant, CircleShape).heightIn(min = 28.dp)
                    .padding(horizontal = 11.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(painterResource(R.drawable.ic_trash), null, Modifier.size(16.dp), colors.primary)
                Text(stringResource(R.string.action_remove), fontSize = 13.sp, lineHeight = 18.sp, letterSpacing = 0.sp)
            }
        }
    }
}
