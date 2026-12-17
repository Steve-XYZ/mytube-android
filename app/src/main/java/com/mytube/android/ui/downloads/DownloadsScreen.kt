package com.mytube.android.ui.downloads

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mytube.android.R
import com.mytube.android.data.download.DownloadFormatPreset
import com.mytube.android.data.download.DownloadState
import com.mytube.android.data.download.DownloadTask
import com.mytube.android.ui.components.EmptyStateCard
import com.mytube.android.ui.components.ItemActions

@Composable
fun DownloadsRoute(
    viewModel: DownloadsViewModel,
    onOpen: (DownloadTask) -> Unit,
    onMessage: (String) -> Unit,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var pendingEnqueue by remember {
        mutableStateOf<Pair<String, DownloadFormatPreset>?>(null)
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { results ->
        val request = pendingEnqueue
        pendingEnqueue = null
        if (request == null) return@rememberLauncherForActivityResult
        val storageGranted = Build.VERSION.SDK_INT > Build.VERSION_CODES.P ||
            results[Manifest.permission.WRITE_EXTERNAL_STORAGE] != false
        if (storageGranted) {
            viewModel.enqueue(request.first, request.second)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                results[Manifest.permission.POST_NOTIFICATIONS] == false
            ) {
                onMessage("Download started. Progress notifications are disabled.")
            }
        } else {
            onMessage("Storage permission is required on this Android version.")
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.messages.collect(onMessage)
    }

    DownloadsScreen(
        uiState = uiState,
        onSourceUrlChanged = viewModel::updateSourceUrl,
        onFormatSelected = viewModel::selectFormat,
        onEnqueue = {
            val requiredPermissions = buildList {
                if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
                    ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.WRITE_EXTERNAL_STORAGE,
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.POST_NOTIFICATIONS,
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    add(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
            if (requiredPermissions.isEmpty()) {
                viewModel.enqueue()
            } else {
                pendingEnqueue = uiState.sourceUrl to uiState.formatPreset
                permissionLauncher.launch(requiredPermissions.toTypedArray())
            }
        },
        onPause = viewModel::pause,
        onResume = viewModel::resume,
        onCancel = viewModel::cancel,
        onDelete = viewModel::delete,
        onOpen = onOpen,
    )
}

@Composable
fun DownloadsScreen(
    uiState: DownloadsUiState,
    onSourceUrlChanged: (String) -> Unit,
    onFormatSelected: (DownloadFormatPreset) -> Unit,
    onEnqueue: () -> Unit,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit,
    onCancel: (String) -> Unit,
    onDelete: (String) -> Unit,
    onOpen: (DownloadTask) -> Unit,
) {
    val listState = rememberLazyListState()
    val focusManager = LocalFocusManager.current

    val keyboard = LocalSoftwareKeyboardController.current
    var editingUrl by remember { mutableStateOf(false) }
    val sharedRequestId = uiState.sharedRequestId

    // A second share can contain the same URL while the user is deep in the queue.
    LaunchedEffect(sharedRequestId) {
        if (sharedRequestId != null) {
            listState.scrollToItem(0)
            keyboard?.hide()
            // Clearing focus in keyboard mode can refocus the first field immediately.
            if (editingUrl) focusManager.moveFocus(FocusDirection.Next)
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Text(
                text = stringResource(R.string.downloads_title),
                modifier = Modifier.semantics { heading() },
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
        }
        item {
            OutlinedTextField(
                value = uiState.sourceUrl,
                textStyle = MaterialTheme.typography.bodyMedium,
                onValueChange = onSourceUrlChanged,
                label = {
                    Text(
                        stringResource(
                            if (sharedRequestId == null) R.string.downloads_url_label else R.string.downloads_shared_link,
                        ),
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                },
                placeholder = { Text("https://…") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = {
                    if (!focusManager.moveFocus(FocusDirection.Next)) focusManager.clearFocus()
                }),
                modifier = Modifier.fillMaxWidth().onFocusChanged { editingUrl = it.isFocused },
            )
        }
        item {
            FormatPicker(uiState.formatPreset, onFormatSelected)
        }
        item {
            Button(
                onClick = {
                    focusManager.clearFocus()
                    onEnqueue()
                },
                colors = ButtonDefaults.buttonColors(
                    disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                    disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                ),
                enabled = !uiState.isSubmitting && uiState.sourceUrl.isNotBlank(),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                Text(
                    stringResource(
                        if (uiState.isSubmitting) R.string.downloads_adding else R.string.downloads_add,
                    ),
                )
            }
        }
        if (uiState.downloads.isEmpty()) {
            item {
                EmptyStateCard(
                    title = stringResource(R.string.downloads_empty_title),
                    body = stringResource(R.string.downloads_empty_body),
                    icon = Icons.AutoMirrored.Filled.List,
                )
            }
        }
        items(items = uiState.downloads, key = DownloadTask::id) { task ->
            DownloadCard(
                task = task,
                onPause = { onPause(task.id) },
                onResume = { onResume(task.id) },
                onCancel = { onCancel(task.id) },
                onDelete = { onDelete(task.id) },
                onOpen = { onOpen(task) },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FormatPicker(
    preset: DownloadFormatPreset,
    onFormatSelected: (DownloadFormatPreset) -> Unit,
) {
    var expanded by remember(preset) { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current

    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = {
            focusManager.clearFocus()
            expanded = it
        },
    ) {
        OutlinedTextField(
            value = preset.displayName,
            textStyle = MaterialTheme.typography.bodyMedium,
            onValueChange = {},
            readOnly = true,
            label = { Text(stringResource(R.string.downloads_format)) },
            trailingIcon = if (preset.userSelectable) {
                { ExposedDropdownMenuDefaults.TrailingIcon(expanded) }
            } else {
                null
            },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(
                    type = ExposedDropdownMenuAnchorType.PrimaryNotEditable,
                    enabled = preset.userSelectable,
                ),
        )
        if (preset.userSelectable) {
            ExposedDropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
            ) {
                val formats = DownloadFormatPreset.entries.filter(DownloadFormatPreset::userSelectable)
                formats.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(option.displayName) },
                        leadingIcon = { RadioButton(selected = option == preset, onClick = null) },
                        modifier = Modifier.semantics { selected = option == preset },
                        onClick = {
                            expanded = false
                            onFormatSelected(option)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun DownloadCard(
    task: DownloadTask,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
    onOpen: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = task.title,
                modifier = Modifier.semantics { heading() },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = task.formatPreset.displayName,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
            DownloadStatus(task)
            task.errorMessage?.let { message ->
                Text(
                    text = message,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            task.fileName?.let { fileName ->
                Text(
                    text = fileName,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val action = when (task.state) {
                DownloadState.Running, DownloadState.Queued -> R.string.downloads_pause to onPause
                DownloadState.Paused -> R.string.downloads_resume to onResume
                DownloadState.Failed -> R.string.downloads_retry to onResume
                DownloadState.Completed -> R.string.downloads_open to onOpen
                DownloadState.Cancelled -> null
            }
            val finished = task.state == DownloadState.Completed || task.state == DownloadState.Cancelled
            ItemActions(
                title = task.title,
                primary = action,
                secondaryLabel = if (finished) R.string.action_remove else R.string.action_cancel,
                secondaryDescription = stringResource(
                    if (finished) R.string.downloads_remove else R.string.downloads_cancel,
                    task.title,
                ),
                confirmRemoval = task.state == DownloadState.Completed,
                onSecondary = if (finished) onDelete else onCancel,
            )
        }
    }
}

@Composable
private fun DownloadStatus(task: DownloadTask) {
    val status = when (task.state) {
        DownloadState.Queued -> stringResource(R.string.downloads_queued)
        DownloadState.Paused -> stringResource(R.string.downloads_paused)
        DownloadState.Completed -> stringResource(R.string.downloads_completed)
        DownloadState.Failed -> stringResource(R.string.downloads_failed)
        DownloadState.Cancelled -> stringResource(R.string.downloads_cancelled)
        DownloadState.Running -> when {
            task.progress <= 0 -> stringResource(R.string.downloads_preparing)
            task.etaSeconds != null -> stringResource(
                R.string.downloads_progress_eta,
                task.progress,
                DateUtils.formatElapsedTime(task.etaSeconds),
            )
            else -> stringResource(R.string.downloads_progress, task.progress)
        }
    }
    Text(
        text = status,
        style = MaterialTheme.typography.labelLarge,
        color = if (task.state == DownloadState.Failed) {
            MaterialTheme.colorScheme.error
        } else {
            MaterialTheme.colorScheme.onSurface
        },
    )
    if (task.state == DownloadState.Running) {
        // The preceding status already announces progress, including the remaining time.
        val bar = Modifier.fillMaxWidth().clearAndSetSemantics {}
        if (task.progress <= 0) {
            LinearProgressIndicator(modifier = bar)
        } else {
            LinearProgressIndicator(
                progress = { task.progress / 100f },
                modifier = bar,
            )
        }
    }
}
