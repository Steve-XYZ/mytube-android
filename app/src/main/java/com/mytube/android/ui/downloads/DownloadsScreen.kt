package com.mytube.android.ui.downloads

import android.text.format.DateUtils
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.ui.unit.LayoutDirection
import com.mytube.android.data.download.isTerminal
import com.mytube.android.ui.theme.Motion
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mytube.android.R
import com.mytube.android.data.download.DownloadFormatPreset
import com.mytube.android.data.download.DownloadState
import com.mytube.android.data.download.DownloadTask
import com.mytube.android.download.DownloadSource
import com.mytube.android.download.isOriginalFile
import com.mytube.android.download.permitsRetry
import com.mytube.android.download.LegacyRestriction
import com.mytube.android.ui.components.CompletedMediaRow
import com.mytube.android.ui.components.EmptyStateCard
import com.mytube.android.ui.components.ItemActions

private data class QuickAddRequest(val url: String, val format: DownloadFormatPreset, val shareId: Long?)

@Composable
fun DownloadsRoute(
    viewModel: DownloadsViewModel,
    results: Flow<DownloadTask>,
    onPaste: () -> Unit,
    pasteError: Int?,
    onClearError: () -> Unit,
    onOpen: (DownloadTask) -> Unit,
    onMessage: (String) -> Unit,
    onShare: (DownloadTask) -> Unit,
    onOpenSource: (String) -> Unit,
    onUndo: (String, () -> Unit) -> Unit,
    resume: (String) -> Unit,
    reselected: Flow<*>,
    offersCopiedLinks: Boolean = false,
) {
    val cancelled = stringResource(R.string.notice_cancelled)
    val storageDenied = stringResource(R.string.notice_storage_denied)
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val requestDownload = downloadPermissionGate<QuickAddRequest>(
        onDenied = { onMessage(storageDenied) },
    ) { request, notificationsDisabled ->
        viewModel.enqueue(request.url, request.format, request.shareId)
        if (notificationsDisabled) onMessage("Progress notifications are disabled.")
    }
    LaunchedEffect(viewModel) {
        viewModel.messages.collect(onMessage)
    }

    DownloadsScreen(
        results = results,
        uiState = uiState,
        onPaste = onPaste,
        pasteError = pasteError,
        onSourceUrlChanged = {
            onClearError()
            viewModel.updateSourceUrl(it)
        },
        onFormatSelected = viewModel::selectFormat,
        onEnqueue = { requestDownload(QuickAddRequest(uiState.sourceUrl, uiState.formatPreset, uiState.sharedRequestId)) },
        onPause = viewModel::pause,
        onResume = resume,
        onCancel = { id -> viewModel.cancel(id) { onUndo(cancelled) { resume(id) } } },
        onDelete = viewModel::delete,
        onOpen = onOpen,
        onShare = onShare,
        onOpenSource = onOpenSource,
        reselected = reselected,
        offersCopiedLinks = offersCopiedLinks,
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
    onPaste: () -> Unit = {},
    pasteError: Int? = null,
    onShare: (DownloadTask) -> Unit = {},
    onOpenSource: (String) -> Unit = {},
    reselected: Flow<*> = emptyFlow<Unit>(),
    offersCopiedLinks: Boolean = false,
    results: Flow<DownloadTask> = emptyFlow(),
) {
    var filter by rememberSaveable { mutableStateOf(DownloadFilter.All) }
    val listState = rememberLazyListState()
    var revealFailureId by remember { mutableStateOf<String?>(null) }
    val focusManager = LocalFocusManager.current

    val keyboard = LocalSoftwareKeyboardController.current
    var editingUrl by remember { mutableStateOf(false) }
    val sharedRequestId = uiState.sharedRequestId

    // A second share can contain the same URL while the user is deep in the queue.
    LaunchedEffect(sharedRequestId, uiState.pasted) {
        if (sharedRequestId != null || uiState.pasted) {
            revealFailureId = null
            filter = DownloadFilter.All
            // A Share can create this route while the parent is still measuring it.
            // Request the next layout instead of forcing a nested measurement.
            listState.requestScrollToItem(0)
            keyboard?.hide()
            // Clearing focus in keyboard mode can refocus the first field immediately.
            if (editingUrl) focusManager.moveFocus(FocusDirection.Next)
        }
    }

    // A drag cancels the scroll. In its own coroutine, that does not stop the collecting.
    LaunchedEffect(Unit) { reselected.collect { launch { listState.animateScrollToItem(0) } } }

    val title = stringResource(R.string.downloads_title)
    val error = pasteError?.takeIf { uiState.sourceUrl.isEmpty() }
    val queue = remember(uiState.downloads) {
        DownloadFilter.entries.associateWith { tab ->
            when (tab) {
                DownloadFilter.All -> uiState.downloads
                DownloadFilter.Downloading -> uiState.downloads.filter {
                    it.state == DownloadState.Running || it.state == DownloadState.Queued || it.state == DownloadState.Paused
                }
                DownloadFilter.Completed -> uiState.downloads.filter { it.state == DownloadState.Completed }
            }
        }
    }
    val visible = queue.getValue(filter)
    val latestRows by rememberUpdatedState(visible)
    LaunchedEffect(revealFailureId, filter) {
        val id = revealFailureId ?: return@LaunchedEffect
        // Let All replace the filtered list first. Scrolling during the tap can
        // clamp to the old (sometimes empty) list and leave the failure offscreen.
        withFrameNanos { }
        if (filter == DownloadFilter.All && revealFailureId == id) {
            val index = latestRows.indexOfFirst { it.id == id && it.state == DownloadState.Failed }
            // Header and Quick Add precede the queue.
            if (index >= 0) listState.scrollToItem(index + 2)
        }
        revealFailureId = null
    }
    Column(Modifier.fillMaxSize().semantics { paneTitle = title }) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            item {
                DownloadHeader(title, filter, queue) { filter = it }
            }
            item(key = "quick-add") {
                QuickAdd(
                    uiState = uiState,
                    onPaste = onPaste,
                    onSourceUrlChanged = onSourceUrlChanged,
                    onFocusChanged = { editingUrl = it },
                    onFormatSelected = onFormatSelected,
                    error = error,
                    onEnqueue = {
                        focusManager.clearFocus()
                        if (filter == DownloadFilter.Completed) filter = DownloadFilter.All
                        onEnqueue()
                    },
                )
            }
            if (visible.isEmpty() && !uiState.loading) {
                item(key = "empty:$filter") {
                    Box(Modifier.animateItem().padding(horizontal = 16.dp)) {
                        EmptyStateCard(
                            title = stringResource(
                                when (filter) {
                                    DownloadFilter.All -> R.string.downloads_empty_title
                                    DownloadFilter.Downloading -> R.string.downloads_no_active
                                    DownloadFilter.Completed -> R.string.downloads_no_completed
                                },
                            ),
                            body = stringResource(
                                when {
                                    filter == DownloadFilter.Completed -> R.string.downloads_completed_hint
                                    uiState.unsupported != null -> R.string.downloads_replace_link
                                    uiState.sourceUrl.isBlank() ->
                                        if (offersCopiedLinks) R.string.downloads_copy_tip else R.string.downloads_empty_body
                                    else -> R.string.downloads_ready_body
                                },
                            ),
                            icon = painterResource(R.drawable.ic_download),
                        )
                    }
                }
            }
            items(items = visible, key = DownloadTask::id) { task ->
                Box(Modifier.animateItem().padding(horizontal = 16.dp)) {
                    if (task.state == DownloadState.Completed) {
                        CompletedMediaRow(
                            task = task,
                            library = false,
                            onOpen = { onOpen(task) },
                            onRemove = { onDelete(task.id) },
                            onShare = { onShare(task) },
                            onOpenSource = { onOpenSource(task.sourceUrl) },
                        )
                    } else {
                        DownloadCard(
                            task = task,
                            onPause = { onPause(task.id) },
                            onResume = { onResume(task.id) },
                            onCancel = { onCancel(task.id) },
                            onDelete = { onDelete(task.id) },
                        )
                    }
                }
            }
        }
        // These filters remove a row as soon as it fails. Reserve a separate
        // action outside the scrolling list so it never obscures queue controls.
        if (filter != DownloadFilter.All && !uiState.loading) {
            val failed = remember(uiState.downloads) {
                uiState.downloads.filter { it.state == DownloadState.Failed }
            }
            if (failed.isNotEmpty()) {
                FailureSummary(failed.size) {
                    keyboard?.hide()
                    focusManager.clearFocus(force = true)
                    revealFailureId = failed.maxBy { it.updatedAt }.id
                    filter = DownloadFilter.All
                }
            }
        }
        // A separate inline host reserves its own space. Its polite live region
        // never covers an action or replaces a permission notice or Undo.
        val feedback = remember { SnackbarHostState() }
        val resources = LocalResources.current
        LaunchedEffect(results, filter) {
            results.collect { task ->
                // Active and Done already announce failures via FailureSummary.
                if (task.state == DownloadState.Failed && filter != DownloadFilter.All) return@collect
                val text = if (task.state == DownloadState.Completed) R.string.notice_saved else R.string.notice_failed
                feedback.showSnackbar(resources.getString(text, task.title))
            }
        }
        SnackbarHost(feedback)
    }
}

@Composable
private fun FailureSummary(count: Int, onView: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = Modifier.fillMaxWidth().background(colors.errorContainer)
            .clickable(role = Role.Button, onClick = onView)
            .semantics { liveRegion = LiveRegionMode.Polite }
            .heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = pluralStringResource(R.plurals.downloads_hidden_failures, count, count),
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.labelLarge,
            color = colors.onErrorContainer,
        )
    }
}

private enum class DownloadFilter(val label: Int) {
    All(R.string.downloads_filter_all),
    Downloading(R.string.downloads_filter_downloading),
    Completed(R.string.downloads_filter_completed),
}

@Composable
private fun DownloadHeader(
    title: String,
    filter: DownloadFilter,
    queue: Map<DownloadFilter, List<DownloadTask>>,
    select: (DownloadFilter) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().background(colors.surface)) {
        Text(
            text = title,
            modifier = Modifier.padding(start = 16.dp, top = 10.dp, bottom = 2.dp).semantics { heading() },
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
        )
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            // Keep each filter discoverable when scaled labels need a separate count line.
            val minimum = maxWidth / 3
            val compact = maxWidth < 354.dp * LocalDensity.current.fontScale
            val extreme = maxWidth < 203.dp * LocalDensity.current.fontScale || queue.getValue(DownloadFilter.All).size > 999
            val underline by animateFloatAsState(
                filter.ordinal.toFloat(), spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMediumLow), label = "filter",
            )
            Row(Modifier.fillMaxWidth().then(
                if (extreme) Modifier.horizontalScroll(rememberScrollState()) else Modifier,
            ).selectableGroup()) {
                DownloadFilter.entries.forEach { tab ->
                    val active = tab == filter
                    Box(
                        modifier = (if (extreme) Modifier.widthIn(min = minimum) else Modifier.weight(1f))
                            .heightIn(min = 48.dp)
                            .drawBehind {
                                val hairline = 1.dp.toPx()
                                drawLine(
                                    colors.outlineVariant,
                                    Offset(0f, size.height - hairline / 2), Offset(size.width, size.height - hairline / 2),
                                    hairline,
                                )
                                // Each tab draws its part of one line that slides across the row.
                                val direction = if (layoutDirection == LayoutDirection.Rtl) -1 else 1
                                val shift = (underline - tab.ordinal) * direction * size.width
                                val left = shift.coerceIn(0f, size.width)
                                val right = (shift + size.width).coerceIn(0f, size.width)
                                if (right > left) {
                                    val y = size.height - 1.dp.toPx()
                                    drawLine(Color(0xFFE34568), Offset(left, y), Offset(right, y), 2.dp.toPx())
                                }
                            }
                            .selectable(selected = active, role = Role.Tab, onClick = { select(tab) }),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(
                                if (compact) when (tab) {
                                    DownloadFilter.All -> R.string.filter_all_short
                                    DownloadFilter.Downloading -> R.string.filter_active_short
                                    DownloadFilter.Completed -> R.string.filter_completed_short
                                } else tab.label,
                                queue.getValue(tab).size,
                            ),
                            textAlign = TextAlign.Center,
                            letterSpacing = 0.sp,
                            lineHeight = 16.sp,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (active) colors.onSurface else colors.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 3.dp, vertical = 2.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickAdd(
    uiState: DownloadsUiState,
    onPaste: () -> Unit,
    onSourceUrlChanged: (String) -> Unit,
    onFocusChanged: (Boolean) -> Unit,
    onFormatSelected: (DownloadFormatPreset) -> Unit,
    error: Int?,
    onEnqueue: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    val input = remember { FocusRequester() }
    val format = remember { FocusRequester() }
    var validationError by remember(uiState.sourceUrl, uiState.sharedRequestId) { mutableStateOf<Int?>(null) }
    val highlighted = colors.onSurface.copy(alpha = 0.07f).compositeOver(colors.surface)
    val compact = LocalDensity.current.fontScale > 1.2f
    // With a queue on screen the form is one line until there is a link to download.
    var editing by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(uiState.sourceUrl.isBlank()) { if (uiState.sourceUrl.isBlank()) editing = false }
    val open = editing || uiState.sourceUrl.isNotBlank() || uiState.isSubmitting || error != null ||
        (uiState.downloads.isEmpty() && !uiState.loading)
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = if (compact) 0.dp else 9.dp)
            .background(Brush.linearGradient(listOf(highlighted, colors.surface)), shape)
            .border(1.dp, colors.onSurface.copy(alpha = 0.15f), shape)
            .padding(horizontal = 16.dp, vertical = if (compact) 6.dp else 15.dp),
    ) {
        Text(
            text = stringResource(
                when {
                    uiState.pasted -> R.string.pasted_link
                    uiState.sharedRequestId != null -> R.string.downloads_shared_link
                    else -> R.string.downloads_quick_add
                },
            ),
            modifier = Modifier.padding(bottom = 5.dp).semantics {
                heading()
                liveRegion = LiveRegionMode.Polite
            },
            style = MaterialTheme.typography.titleMedium,
            lineHeight = 20.sp,
            fontWeight = FontWeight.SemiBold,
        )
        val inputError = (error ?: validationError)?.let { stringResource(it) } ?: uiState.unsupported
        UrlInput(uiState, onSourceUrlChanged, onPaste, {
            if (it) editing = true
            onFocusChanged(it)
        }, inputError, input, format)
        if (inputError != null && error == null) {
            Text(
                inputError,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color = colors.error, style = MaterialTheme.typography.bodySmall,
            )
        }
        AnimatedVisibility(
            visible = open,
            enter = expandVertically(tween(Motion.Enter, easing = Motion.Arrive)) + fadeIn(tween(Motion.Standard)),
            exit = shrinkVertically(tween(Motion.Exit)) + fadeOut(tween(Motion.Quick)),
        ) {
            Column {
                if (uiState.unsupported != null) return@Column
                val direct = uiState.direct
                if (direct == null) {
                    FormatPicker(uiState.formatPreset, onFormatSelected, format)
                } else {
                    val audio = direct.preset.audioOnly
                    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp).semantics(mergeDescendants = true) {
                        liveRegion = LiveRegionMode.Polite
                    }) {
                        Text(
                            stringResource(if (audio) R.string.direct_audio else R.string.direct_image,
                                direct.extension.uppercase()),
                            style = MaterialTheme.typography.labelLarge,
                        )
                        Text(
                            stringResource(R.string.direct_limits, stringResource(R.string.direct_destination),
                                if (audio) 512 else 50),
                            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                        )
                    }
                }
                if (error != null || uiState.duplicate) {
                    Text(
                        text = stringResource(error ?: R.string.duplicate_download),
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                            .semantics { liveRegion = LiveRegionMode.Polite },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (error != null) colors.error else colors.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                } else {
                    AddDownloadButton(
                        submitting = uiState.isSubmitting,
                        onEnqueue = {
                            // Validate locally before asking Android for storage or notification access.
                            if (DownloadSource.normalize(uiState.sourceUrl) == null) {
                                validationError = if (uiState.sourceUrl.isBlank()) R.string.downloads_missing_link
                                    else R.string.downloads_invalid_link
                                input.requestFocus()
                            } else {
                                onEnqueue()
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun UrlInput(
    uiState: DownloadsUiState,
    onSourceUrlChanged: (String) -> Unit,
    onPaste: () -> Unit,
    onFocusChanged: (Boolean) -> Unit,
    inputError: String?,
    input: FocusRequester,
    format: FocusRequester,
) {
    val colors = MaterialTheme.colorScheme
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val label = stringResource(R.string.downloads_url_label)
    var focused by remember { mutableStateOf(false) }
    val outline = when {
        inputError != null -> colors.error
        focused -> colors.primary
        else -> colors.onSurface.copy(alpha = 0.24f)
    }
    val shape = RoundedCornerShape(8.dp)
    Box(contentAlignment = Alignment.Center) {
        Box(
            Modifier.matchParentSize().padding(vertical = 3.dp)
                .background(colors.background, shape)
                .border(1.dp, outline, shape),
        )
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicTextField(
                value = uiState.sourceUrl,
                onValueChange = onSourceUrlChanged,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
                cursorBrush = SolidColor(colors.primary),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = {
                    keyboard?.hide()
                    // Next can wrap back to the only editable field on a touch device.
                    // Give the existing selector focus without opening it or submitting.
                    if (uiState.direct != null || uiState.unsupported != null || uiState.sourceUrl.isBlank() || !format.requestFocus()) {
                        focusManager.clearFocus(force = true)
                    }
                }),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).focusRequester(input)
                    .onFocusChanged {
                        focused = it.isFocused
                        onFocusChanged(it.isFocused)
                    }
                    .semantics {
                        contentDescription = label
                        if (inputError != null) error(inputError)
                    },
                decorationBox = { field ->
                    Box(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), contentAlignment = Alignment.CenterStart) {
                        if (uiState.sourceUrl.isEmpty()) {
                            Text(label, color = colors.onSurfaceVariant, modifier = Modifier.clearAndSetSemantics {})
                        }
                        field()
                    }
                },
            )
            if (!uiState.isSubmitting) {
                val filled = uiState.sourceUrl.isNotEmpty()
                Box(
                    modifier = Modifier.size(48.dp)
                        .clickable(role = Role.Button) {
                            if (filled) onSourceUrlChanged("") else onPaste()
                        }
                        .padding(vertical = 3.dp)
                        .background(
                            colors.onSurface.copy(alpha = 0.14f),
                            RoundedCornerShape(topEnd = 8.dp, bottomEnd = 8.dp),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (filled) {
                        Icon(Icons.Filled.Close, stringResource(R.string.clear_link), tint = colors.onSurfaceVariant)
                    } else {
                        Icon(
                            painterResource(R.drawable.ic_clipboard),
                            stringResource(R.string.paste_link),
                            tint = colors.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FormatPicker(
    preset: DownloadFormatPreset,
    onFormatSelected: (DownloadFormatPreset) -> Unit,
    focus: FocusRequester,
) {
    var expanded by remember(preset) { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    val colors = MaterialTheme.colorScheme
    val label = stringResource(R.string.downloads_format)
    val shape = RoundedCornerShape(8.dp)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = maxWidth
        Row(
            modifier = Modifier.fillMaxWidth()
                .semantics(mergeDescendants = true) {
                    contentDescription = label
                    stateDescription = preset.displayName
                }
                .focusRequester(focus)
                .focusProperties { canFocus = true }
                .clickable(role = Role.Button) {
                    focusManager.clearFocus()
                    expanded = true
                }
                .padding(vertical = 6.dp)
                .background(colors.onSurface.copy(alpha = 0.06f), shape)
                .border(1.dp, colors.onSurface.copy(alpha = 0.2f), shape)
                .heightIn(min = 36.dp)
                .padding(horizontal = 10.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (LocalDensity.current.fontScale <= 1.2f) {
                Icon(
                    Icons.Filled.PlayArrow,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp, 14.dp)
                        .background(colors.onSurfaceVariant, RoundedCornerShape(2.dp)),
                    tint = colors.surface,
                )
            }
            Text(
                text = if (preset == DownloadFormatPreset.Video1080p && LocalDensity.current.fontScale <= 1.2f) {
                    stringResource(R.string.downloads_fhd, preset.displayName)
                } else {
                    preset.displayName
                },
                style = MaterialTheme.typography.bodyMedium,
                fontSize = if (LocalDensity.current.fontScale > 1.2f) 14.sp else 15.sp,
                modifier = Modifier.weight(1f),
            )
            Icon(Icons.Filled.ArrowDropDown, null, Modifier.size(20.dp), tint = colors.onSurfaceVariant)
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.width(width),
        ) {
            DownloadFormatPreset.entries.filter(DownloadFormatPreset::userSelectable).forEach { option ->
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

@Composable
private fun AddDownloadButton(submitting: Boolean, onEnqueue: () -> Unit) {
    val gradient = Brush.horizontalGradient(
        listOf(Color(0xFFAE398B), Color(0xFFCB2D55), Color(0xFFD62A32)),
    )
    Row(
        modifier = Modifier.fillMaxWidth().clickable(enabled = !submitting, role = Role.Button, onClick = onEnqueue)
            .padding(vertical = 6.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(gradient, alpha = if (submitting) 0.6f else 1f)
            .heightIn(min = 36.dp)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_download), null, Modifier.size(20.dp), tint = Color.White)
        Text(
            text = stringResource(if (submitting) R.string.downloads_adding else R.string.downloads_add),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = Color.White,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun DownloadCard(
    task: DownloadTask,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        // Swap direct-file actions together with their state. Don't remeasure the
        // card on every animation frame when the progress bar disappears.
        val original = remember(task.sourceUrl, task.formatPreset) { task.isOriginalFile() }
        Column(
            modifier = Modifier.fillMaxWidth()
                .then(if (original) Modifier else Modifier.animateContentSize(tween(Motion.Standard)))
                .padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = task.title,
                modifier = Modifier.semantics { heading() },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            DownloadStatus(task, original)
            task.errorMessage?.let { message ->
                Text(
                    text = if (message == LegacyRestriction) stringResource(R.string.downloads_legacy_access) else message,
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
                DownloadState.Paused -> {
                    val label = if (original) R.string.direct_restart else R.string.downloads_resume
                    label to onResume
                }
                DownloadState.Failed -> if (permitsRetry(task.errorMessage)) R.string.downloads_retry to onResume else null
                DownloadState.Cancelled -> R.string.downloads_retry to onResume
                DownloadState.Completed -> null
            }
            Spacer(Modifier.height(4.dp))
            // A failed download is already over. Cancelling it first was a pointless extra step.
            val finished = task.state.isTerminal
            ItemActions(
                title = task.title,
                primary = action,
                secondaryLabel = if (finished) R.string.action_remove else R.string.action_cancel,
                secondaryDescription = stringResource(
                    if (finished) R.string.downloads_remove else R.string.downloads_cancel,
                    task.title,
                ),
                onSecondary = if (finished) onDelete else onCancel,
            )
        }
    }
}

@Composable
private fun DownloadStatus(task: DownloadTask, original: Boolean) {
    val fraction = animateFloatAsState(task.progress / 100f, tween(if (original) 100 else 500), label = "download progress")
    val status = when (task.state) {
        DownloadState.Queued -> stringResource(R.string.downloads_queued)
        DownloadState.Paused -> stringResource(if (original) R.string.direct_paused else R.string.downloads_paused)
        DownloadState.Completed -> stringResource(R.string.downloads_completed)
        DownloadState.Failed -> stringResource(R.string.downloads_failed)
        DownloadState.Cancelled -> stringResource(R.string.downloads_cancelled)
        DownloadState.Running -> when {
            original && task.progress == 0 && task.etaSeconds != null -> stringResource(R.string.direct_reconnecting)
            original && task.progress <= 0 -> stringResource(R.string.direct_receiving)
            original && task.progress >= 100 -> stringResource(R.string.direct_saving)
            task.progress <= 0 -> stringResource(R.string.downloads_preparing)
            task.etaSeconds != null -> stringResource(
                R.string.downloads_progress_eta,
                task.progress,
                DateUtils.formatElapsedTime(task.etaSeconds),
            )
            else -> stringResource(R.string.downloads_progress, task.progress)
        }
    }
    // One line when it fits, two when the text is enlarged.
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = status,
            modifier = Modifier.padding(end = 12.dp),
            style = MaterialTheme.typography.labelLarge,
            color = if (task.state == DownloadState.Failed) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.onSurface
            },
        )
        Text(
            text = task.formatPreset.displayName,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
        )
    }
    if (task.state == DownloadState.Running) {
        // The preceding status already announces progress, including the remaining time.
        val bar = Modifier.fillMaxWidth().clearAndSetSemantics {}
        if (task.progress <= 0) {
            LinearProgressIndicator(modifier = bar)
        } else {
            LinearProgressIndicator(
                progress = { fraction.value },
                modifier = bar,
            )
        }
    }
}
