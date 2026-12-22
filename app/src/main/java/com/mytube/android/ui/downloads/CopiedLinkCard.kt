package com.mytube.android.ui.downloads

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mytube.android.R
import com.mytube.android.data.download.DownloadFormatPreset
import com.mytube.android.ui.theme.Motion
import kotlinx.coroutines.launch

/**
 * Offers to download a link copied in another app. It floats within reach of the thumb and never blocks
 * the page, because Android only says that a link was copied. It may not be a video.
 */
@Composable
internal fun CopiedLinkCard(
    format: DownloadFormatPreset,
    onDownload: () -> Unit,
    onChooseFormat: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val drag = remember { Animatable(0f) }
    val beat = remember { Animatable(1f) }
    val threshold = with(LocalDensity.current) { 48.dp.toPx() }
    // Enlarged text needs the width more than the picture does.
    val large = LocalDensity.current.fontScale > 1.2f
    val fling = with(LocalDensity.current) { 600.dp.toPx() }
    LaunchedEffect(Unit) {
        // One beat after the card settles draws the eye. Repeating it would nag.
        beat.animateTo(1.18f, tween(Motion.Standard, delayMillis = 450))
        beat.animateTo(1f, spring(dampingRatio = 0.4f, stiffness = Spring.StiffnessMedium))
    }
    Surface(
        modifier = modifier.widthIn(max = 480.dp).fillMaxWidth()
            .graphicsLayer { translationY = drag.value }
            .draggable(
                state = rememberDraggableState { delta ->
                    scope.launch { drag.snapTo((drag.value + delta).coerceAtLeast(0f)) }
                },
                orientation = Orientation.Vertical,
                onDragStopped = { velocity ->
                    if (drag.value >= threshold || velocity >= fling) onDismiss() else drag.animateTo(0f, spring())
                },
            )
            .semantics { liveRegion = LiveRegionMode.Polite },
        shape = MaterialTheme.shapes.large,
        color = colors.surfaceContainerHigh,
        border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.45f)),
        shadowElevation = 12.dp,
    ) {
        Column(Modifier.padding(start = 16.dp, end = 4.dp, top = if (large) 4.dp else 8.dp, bottom = if (large) 6.dp else 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!large) Box(
                    Modifier.padding(end = 12.dp).graphicsLayer { scaleX = beat.value; scaleY = beat.value }
                        .size(40.dp).background(colors.primaryContainer, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(R.drawable.ic_download), null,
                        Modifier.size(22.dp), tint = colors.onPrimaryContainer,
                    )
                }
                Column(Modifier.weight(1f).padding(end = 4.dp, top = 4.dp, bottom = 4.dp)) {
                    Text(
                        stringResource(R.string.clipboard_prompt),
                        style = with(MaterialTheme.typography) { if (large) titleSmall else titleMedium }, fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        stringResource(R.string.clipboard_format, format.displayName),
                        style = with(MaterialTheme.typography) { if (large) bodySmall else bodyMedium }, color = colors.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onDismiss, modifier = Modifier.align(Alignment.Top).size(48.dp)) {
                    Icon(
                        Icons.Default.Close, stringResource(R.string.dismiss_suggestion),
                        Modifier.size(20.dp), colors.onSurfaceVariant,
                    )
                }
            }
            // The main action takes whatever width is left. Enlarged text moves the other one below it.
            FlowRow(
                Modifier.fillMaxWidth().padding(top = 4.dp, end = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onDownload,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    shape = MaterialTheme.shapes.small,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD62A32), contentColor = Color.White),
                ) { Text(stringResource(R.string.download_copied_link), fontWeight = FontWeight.SemiBold) }
                TextButton(onClick = onChooseFormat, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.clipboard_choose_format), color = colors.onSurface)
                }
            }
        }
    }
}
