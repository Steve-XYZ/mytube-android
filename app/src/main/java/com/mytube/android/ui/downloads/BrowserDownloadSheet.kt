package com.mytube.android.ui.downloads

import android.os.Environment
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.graphicsLayer
import com.mytube.android.ui.theme.Motion
import kotlinx.coroutines.launch
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mytube.android.R
import com.mytube.android.data.download.DownloadFormatPreset
import com.mytube.android.download.isValidDownloadName
import com.mytube.android.download.directFile
import com.mytube.android.download.unsupportedFileReason
import com.mytube.android.ui.browser.pageOrigin

// Keep the sheet inside the browser viewport, above the page but below the navigation bar.
// No metadata request, persisted link or download job is needed to present these options.
@Composable
internal fun BrowserDownloadSheet(
    url: String,
    title: String?,
    defaultFormat: DownloadFormatPreset,
    onDismiss: () -> Unit,
    onConfirm: (DownloadFormatPreset, String?) -> Unit,
    modifier: Modifier = Modifier,
    thumbnail: ImageBitmap? = null,
    submitting: Boolean = false,
    error: String? = null,
    onFormatChanged: () -> Unit = {},
    finished: Boolean = false,
) = key(url) {
    val preferred = defaultFormat.takeIf { it.userSelectable } ?: DownloadFormatPreset.Video720p
    var video by remember { mutableStateOf(preferred.takeUnless { it.audioOnly } ?: DownloadFormatPreset.Video720p) }
    val unsupported = remember(url) { unsupportedFileReason(url) }
    val originalMp3 = remember(url) { directFile(url)?.preset == DownloadFormatPreset.AudioMp3 }
    var audio by remember { mutableStateOf(originalMp3 || preferred.audioOnly) }
    var fileName by remember { mutableStateOf<String?>(null) }
    var renaming by remember { mutableStateOf(false) }
    val format = if (audio) DownloadFormatPreset.AudioMp3 else video
    fun select(preset: DownloadFormatPreset) {
        if (preset == format) return
        audio = preset.audioOnly
        if (!audio) video = preset
        onFormatChanged()
    }
    val heading = if (unsupported != null) "Unsupported file" else if (audio) "Download audio" else "Download video"
    val colors = MaterialTheme.colorScheme
    val dark = colors.surface.luminance() < 0.5f
    val shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
    val gradient = if (dark) {
        Brush.verticalGradient(listOf(Color(0xFF282831), Color(0xFF19191F), Color(0xFF111116)))
    } else {
        Brush.verticalGradient(listOf(colors.surface, colors.background))
    }

    // 0 is off screen, 1 is resting. The same value drives the sheet and the scrim.
    val reveal = remember { Animatable(0f) }
    val drag = remember { Animatable(0f) }
    val motion = rememberCoroutineScope()
    var leaving by remember { mutableStateOf(false) }
    val dismissed by rememberUpdatedState(onDismiss)
    suspend fun leave() {
        leaving = true
        reveal.animateTo(0f, tween(Motion.Exit, easing = Motion.Leave))
        dismissed()
    }
    fun close() {
        if (!submitting && !leaving) motion.launch { leave() }
    }
    LaunchedEffect(finished) {
        if (finished) leave() else reveal.animateTo(1f, tween(Motion.Enter, easing = Motion.Arrive))
    }
    val busy = submitting || leaving

    BackHandler { close() }
    BoxWithConstraints(modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        // The labelled Close button handles focus and accessibility. Keep the scrim
        // out of the tab order and consume taps even while a request is pending.
        Box(Modifier.matchParentSize().graphicsLayer { alpha = reveal.value }
            .background(Color.Black.copy(alpha = 0.5f))
            .pointerInput(submitting) { detectTapGestures { close() } })
        val short = maxHeight < 410.dp || LocalDensity.current.fontScale > 1.4f
        val sheetHeight = if (short) maxHeight else maxHeight - 48.dp
        val scroll = rememberScrollState()
        Surface(
            modifier = Modifier.fillMaxWidth().heightIn(max = sheetHeight)
                .graphicsLayer { translationY = size.height * (1f - reveal.value) + drag.value }
                .semantics { paneTitle = "Download options" }
                .border(1.dp, colors.onSurface.copy(alpha = 0.16f), shape),
            shape = shape,
            color = colors.surface,
        ) {
            // Pin the action and its feedback even when an error changes the sheet height.
            // In split screen the keyboard may leave less room than the footer itself.
            val pinFooter = sheetHeight >= 260.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
            Column(Modifier.background(gradient).then(if (pinFooter) Modifier else Modifier.verticalScroll(scroll))) {
                if (!short) SheetHeader(heading, !busy, drag, ::close)
                Column(
                    if (pinFooter) Modifier.weight(1f, fill = false).verticalScroll(scroll) else Modifier,
                ) {
                    if (short) SheetHeader(heading, !busy, drag, ::close)
                    Column(Modifier.padding(horizontal = 16.dp)) {
                        if (unsupported != null) {
                            Text(unsupported, Modifier.padding(vertical = 12.dp), color = colors.onSurface)
                            return@Column
                        }
                        MediaSummary(url, title, thumbnail, audio)
                        if (originalMp3) {
                            Text(stringResource(R.string.direct_mp3_hint), Modifier.padding(vertical = 8.dp),
                                style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                        } else {
                            FormatTabs(audio, !busy) { select(if (it) DownloadFormatPreset.AudioMp3 else video) }
                        }
                        // The tab already chose video or audio. MP3 is the only audio format, so there is nothing to ask.
                        val choices = DownloadFormatPreset.entries.filter { it.userSelectable && it.audioOnly == audio }
                        Box(Modifier.animateContentSize(tween(Motion.Standard))) {
                            if (choices.size > 1) Column(Modifier.padding(bottom = 8.dp).panel().selectableGroup()) {
                                choices.forEach { preset ->
                                    FormatRow(preset, preset == format, preset == preferred, !busy) { select(preset) }
                                }
                            }
                        }
                        DestinationSummary(fileName, !busy) { renaming = true }
                        Spacer(Modifier.size(6.dp))
                    }
                }
                if (short && pinFooter) {
                    androidx.compose.material3.HorizontalDivider(color = colors.outline.copy(alpha = 0.25f))
                    Spacer(Modifier.size(6.dp))
                }
                Column(Modifier.padding(horizontal = 16.dp)) {
                    error?.let {
                        Text(it, color = colors.error, fontSize = 13.sp, lineHeight = 17.sp,
                            modifier = Modifier.padding(bottom = 6.dp).semantics { liveRegion = LiveRegionMode.Polite })
                    }
                    if (unsupported == null) {
                        ConfirmDownload(format, enabled = !busy, adding = submitting) { onConfirm(format, fileName) }
                    } else {
                        TextButton(onClick = ::close) { Text("Close") }
                    }
                    Spacer(Modifier.size(12.dp))
                }
            }
        }
    }
    if (renaming) {
        RenameDialog(fileName, onCancel = { renaming = false }) {
            fileName = it
            renaming = false
        }
    }
}

@Composable
private fun SheetHeader(
    label: String,
    enabled: Boolean,
    drag: Animatable<Float, AnimationVector1D>,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val accent = if (colors.surface.luminance() < 0.5f) Color(0xFFFF627A) else colors.primary
    val threshold = with(LocalDensity.current) { 72.dp.toPx() }
    val fling = with(LocalDensity.current) { 700.dp.toPx() }
    val scope = rememberCoroutineScope()
    Column(
        Modifier.fillMaxWidth().draggable(
            // The sheet follows the finger down but never lifts off the bottom edge.
            state = rememberDraggableState { delta ->
                scope.launch { drag.snapTo((drag.value + delta).coerceAtLeast(0f)) }
            },
            orientation = Orientation.Vertical,
            enabled = enabled,
            onDragStopped = { velocity ->
                if (drag.value >= threshold || velocity >= fling) onDismiss() else drag.animateTo(0f, spring())
            },
        ).padding(top = 6.dp),
    ) {
        Spacer(Modifier.align(Alignment.CenterHorizontally).size(30.dp, 4.dp)
            .background(colors.onSurface.copy(alpha = 0.26f), CircleShape))
        Row(Modifier.padding(start = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_download), null, Modifier.size(22.dp), tint = accent)
            Text(label, Modifier.weight(1f).padding(start = 6.dp).semantics { heading() },
                fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold)
            IconButton(onClick = onDismiss, enabled = enabled) {
                Icon(Icons.Default.Close, "Close download options", tint = colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun Modifier.panel(): Modifier {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(10.dp)
    return fillMaxWidth().clip(shape)
        .background(colors.onSurface.copy(alpha = if (colors.surface.luminance() < 0.5f) 0.055f else 0.03f))
        .border(1.dp, colors.onSurface.copy(alpha = 0.16f), shape)
}

@Composable
private fun MediaSummary(url: String, title: String?, thumbnail: ImageBitmap?, audio: Boolean) {
    val colors = MaterialTheme.colorScheme
    val source = remember(url) { pageOrigin(url) }
    val displayTitle = remember(title, url) {
        title?.trim()?.takeIf { it.isNotBlank() && !it.startsWith("https://", ignoreCase = true) }
    }
    Row(Modifier.panel().padding(9.dp), verticalAlignment = Alignment.CenterVertically) {
        if (LocalDensity.current.fontScale <= 1.4f) {
            Box(
                Modifier.width(96.dp).aspectRatio(16f / 9).clip(RoundedCornerShape(6.dp))
                    .background(Brush.linearGradient(listOf(Color(0xFF702036), Color(0xFF211A29)))),
                contentAlignment = Alignment.Center,
            ) {
                if (thumbnail != null) {
                    Image(thumbnail, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                } else {
                    Icon(Icons.Default.PlayArrow, null, tint = Color.White, modifier = Modifier.size(28.dp))
                }
            }
            Spacer(Modifier.width(10.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(displayTitle ?: "Selected media", fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                lineHeight = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (source != null) {
                Text(source, color = colors.onSurfaceVariant, fontSize = 12.sp, lineHeight = 17.sp,
                    letterSpacing = 0.sp)
            }
            Text(if (audio) "MP3" else "MP4 when available", color = colors.onSurfaceVariant,
                fontSize = 12.sp, lineHeight = 17.sp)
        }
    }
}

@Composable
private fun FormatTabs(audio: Boolean, enabled: Boolean, onSelect: (Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
        listOf(false, true).forEach { audioTab ->
            val selected = audioTab == audio
            Box(
                Modifier.weight(1f).heightIn(min = 48.dp)
                    .selectable(selected, enabled = enabled, role = Role.Tab) { onSelect(audioTab) },
                contentAlignment = Alignment.Center,
            ) {
                val shape = if (audioTab) RoundedCornerShape(topEnd = 50.dp, bottomEnd = 50.dp)
                    else RoundedCornerShape(topStart = 50.dp, bottomStart = 50.dp)
                Box(Modifier.fillMaxWidth().background(colors.onSurface.copy(alpha = 0.08f), shape).padding(2.dp)) {
                    Text(
                        if (audioTab) "Audio (MP3)" else "Video",
                        Modifier.fillMaxWidth().background(if (selected) Color(0xFF87243A) else Color.Transparent,
                            CircleShape).padding(vertical = 4.dp, horizontal = 8.dp),
                        textAlign = TextAlign.Center, fontSize = 13.sp, lineHeight = 17.sp,
                        color = if (selected) Color.White else colors.onSurface,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
            }
        }
    }
}

@Composable
private fun FormatRow(
    preset: DownloadFormatPreset,
    selected: Boolean,
    preferred: Boolean,
    enabled: Boolean,
    onSelect: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val dark = colors.surface.luminance() < 0.5f
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onSelect)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected, onClick = null, enabled = enabled, colors = RadioButtonDefaults.colors(
            selectedColor = if (dark) Color(0xFFFF627A) else colors.primary, unselectedColor = colors.onSurfaceVariant,
        ))
        Column(Modifier.weight(1f).padding(start = 8.dp)) {
            Text(preset.displayName, fontSize = 14.sp, lineHeight = 18.sp)
            if (preset == DownloadFormatPreset.BestVideo) {
                Text(stringResource(R.string.format_best_hint), color = colors.onSurfaceVariant,
                    fontSize = 12.sp, lineHeight = 16.sp)
            }
        }
        if (preferred && LocalDensity.current.fontScale <= 1.2f) {
            Text("Default", Modifier.background(colors.primary.copy(alpha = if (dark) 0.12f else 0.05f), CircleShape)
                .padding(horizontal = 8.dp, vertical = 2.dp), color = colors.primary,
                fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun DestinationSummary(fileName: String?, enabled: Boolean, onRename: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val folder = Environment.DIRECTORY_DOWNLOADS + "/" + stringResource(R.string.download_directory)
    Row(Modifier.panel().padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(R.drawable.sheet_folder), null, Modifier.size(16.dp), tint = colors.onSurfaceVariant)
        Column(Modifier.weight(1f).padding(start = 6.dp, top = 6.dp, bottom = 6.dp)) {
            Text("Save to: $folder", color = colors.onSurfaceVariant, fontSize = 12.sp, lineHeight = 16.sp)
            if (fileName != null) {
                Text(fileName, fontSize = 13.sp, lineHeight = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        TextButton(onClick = onRename, enabled = enabled, contentPadding = PaddingValues(horizontal = 12.dp)) {
            Text("Rename file", fontSize = 13.sp, lineHeight = 17.sp, letterSpacing = 0.sp)
        }
    }
}

@Composable
private fun ConfirmDownload(format: DownloadFormatPreset, enabled: Boolean, adding: Boolean, onConfirm: () -> Unit) {
    val label = when (format) {
        DownloadFormatPreset.Video1080p -> "Download video · 1080p max"
        DownloadFormatPreset.Video720p -> "Download video · 720p max"
        DownloadFormatPreset.Video480p -> "Download video · 480p max"
        DownloadFormatPreset.BestVideo -> "Download video · Best"
        DownloadFormatPreset.AudioMp3 -> "Download audio · MP3"
        DownloadFormatPreset.ImageOriginal -> error("Images use the image flow")
    }
    Box(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp))
            .background(Brush.horizontalGradient(listOf(Color(0xFFD62A32), Color(0xFFDC222A))))
            .clickable(enabled, role = Role.Button, onClick = onConfirm)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            Icon(painterResource(R.drawable.ic_download), null, tint = Color.White, modifier = Modifier.size(20.dp))
            Text(if (adding) stringResource(R.string.downloads_adding) else label,
                Modifier.padding(start = 6.dp), color = Color.White, fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp, lineHeight = 20.sp, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun RenameDialog(name: String?, onCancel: () -> Unit, onSave: (String?) -> Unit) {
    var input by remember { mutableStateOf(name.orEmpty()) }
    val trimmed = input.trim()
    val valid = trimmed.isEmpty() || isValidDownloadName(trimmed)
    val requester = remember { FocusRequester() }
    val submit = { if (valid) onSave(trimmed.ifEmpty { null }) }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Rename file") },
        text = {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.fillMaxWidth().focusRequester(requester),
                label = { Text("File name without extension") },
                singleLine = true,
                isError = !valid,
                supportingText = {
                    Text(if (valid) "Leave blank to use the original name."
                        else "Use a shorter name without slashes or leading or trailing periods.")
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }),
            )
            LaunchedEffect(Unit) { requester.requestFocus() }
        },
        confirmButton = { TextButton(onClick = submit, enabled = valid) { Text("Save") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}
