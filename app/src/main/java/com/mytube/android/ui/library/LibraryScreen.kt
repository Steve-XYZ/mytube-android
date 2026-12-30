package com.mytube.android.ui.library

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.res.painterResource
import com.mytube.android.data.browser.Bookmark
import com.mytube.android.data.browser.HistoryEntry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mytube.android.R
import com.mytube.android.data.download.DownloadFormatPreset
import com.mytube.android.data.download.DownloadTask
import com.mytube.android.ui.components.CompletedMediaRow
import com.mytube.android.ui.components.EmptyStateCard
import com.mytube.android.ui.theme.Motion
import java.text.DateFormat
import java.util.Date

private enum class LibraryFilter(val label: Int) {
    All(R.string.library_all),
    Videos(R.string.library_videos),
    Audio(R.string.library_audio),
    Images(R.string.library_images),
    Playlists(R.string.library_playlists),
    Bookmarks(R.string.library_bookmarks),
    History(R.string.library_history),
}

// All is an overview. Each section opens its own filter for the rest.
private const val PreviewCount = 3

private fun playlistLink(url: String): Boolean {
    val uri = url.toUri()
    return uri.scheme in listOf("https", "http") &&
        uri.host?.lowercase() in setOf("www.youtube.com", "youtube.com", "m.youtube.com", "music.youtube.com", "youtu.be") &&
        !uri.getQueryParameter("list").isNullOrBlank()
}

@Composable
fun LibraryScreen(
    viewModel: LibraryViewModel,
    onOpenUrl: (String) -> Unit,
    onOpenDownload: (DownloadTask) -> Unit,
    onShareDownload: (DownloadTask) -> Unit = {},
    onUndo: (String, () -> Unit) -> Unit = { _, _ -> },
    onBrowse: () -> Unit = {},
    reselected: Flow<*> = emptyFlow<Unit>(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val bookmarkRemoved = stringResource(R.string.notice_bookmark_removed)
    val historyRemoved = stringResource(R.string.notice_history_removed)
    LibraryContent(
        uiState = uiState,
        onOpenUrl = onOpenUrl,
        onOpenDownload = onOpenDownload,
        onShareDownload = onShareDownload,
        onRemoveDownload = viewModel::removeDownload,
        onRemoveBookmark = { bookmark ->
            viewModel.removeBookmark(bookmark.url)
            onUndo(bookmarkRemoved) { viewModel.restoreBookmark(bookmark) }
        },
        onClearHistory = viewModel::clearHistory,
        onDeleteHistory = { entry ->
            viewModel.deleteHistoryEntry(entry.url)
            onUndo(historyRemoved) { viewModel.restoreHistoryEntry(entry) }
        },
        onBrowse = onBrowse,
        reselected = reselected,
    )
}

@Composable
internal fun LibraryContent(
    uiState: LibraryUiState,
    onOpenUrl: (String) -> Unit,
    onOpenDownload: (DownloadTask) -> Unit,
    onShareDownload: (DownloadTask) -> Unit,
    onRemoveDownload: (String) -> Unit,
    onRemoveBookmark: (Bookmark) -> Unit,
    onClearHistory: () -> Unit,
    onDeleteHistory: (HistoryEntry) -> Unit,
    onBrowse: () -> Unit,
    reselected: Flow<*> = emptyFlow<Unit>(),
) {
    var filter by rememberSaveable { mutableStateOf(LibraryFilter.All) }
    var query by rememberSaveable { mutableStateOf("") }
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    val term = query.trim()
    // All shows only the first few rows, with counts from the original lists.
    // Reuse those lists instead of scanning and copying them on each tab visit.
    val preview = filter == LibraryFilter.All && term.isEmpty()
    val media = remember(uiState.downloads, filter, term) {
        if (preview) return@remember uiState.downloads
        if (filter == LibraryFilter.Bookmarks || filter == LibraryFilter.History ||
            filter == LibraryFilter.Playlists
        ) return@remember emptyList<DownloadTask>()
        uiState.downloads.filter { item ->
            val audio = item.formatPreset.audioOnly || item.outputMimeType?.startsWith("audio/") == true
            val image = item.formatPreset == DownloadFormatPreset.ImageOriginal ||
                item.outputMimeType?.startsWith("image/") == true
            val matches = when (filter) {
                LibraryFilter.All -> true
                LibraryFilter.Audio -> audio
                LibraryFilter.Images -> image
                LibraryFilter.Videos -> !audio && !image
                else -> false
            }
            matches && (term.isEmpty() || item.title.contains(term, true) || item.fileName?.contains(term, true) == true)
        }
    }
    val bookmarks = remember(uiState.bookmarks, filter, term) {
        val links = when (filter) {
            LibraryFilter.All, LibraryFilter.Bookmarks -> uiState.bookmarks
            LibraryFilter.Playlists -> uiState.bookmarks.filter { playlistLink(it.url) }
            else -> emptyList()
        }
        if (term.isEmpty()) links else links.filter { it.title.contains(term, true) || it.url.contains(term, true) }
    }
    val history = remember(uiState.history, filter, term) {
        when {
            filter != LibraryFilter.All && filter != LibraryFilter.History -> emptyList()
            term.isEmpty() -> uiState.history
            else -> uiState.history.filter { it.title.contains(term, true) || it.url.contains(term, true) }
        }
    }
    val colors = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    val listState = rememberLazyListState()
    val title = stringResource(R.string.library_title)
    fun choose(option: LibraryFilter) {
        filter = option
        focus.clearFocus()
        listState.requestScrollToItem(0)
    }
    // A drag cancels the scroll. In its own coroutine, that does not stop the collecting.
    LaunchedEffect(Unit) { reselected.collect { launch { listState.animateScrollToItem(0) } } }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().semantics { paneTitle = title },
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = "header") {
            Column(Modifier.background(colors.surface)) {
                Text(
                    title,
                    Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp).semantics { heading() },
                    style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
                )
                Box(Modifier.padding(horizontal = 16.dp)) { SearchField(query, { query = it }) { focus.clearFocus() } }
                Spacer(Modifier.height(4.dp))
                FilterChips(filter, ::choose)
                Spacer(Modifier.height(4.dp))
                HorizontalDivider(color = colors.outlineVariant)
            }
        }
        if (media.isEmpty() && bookmarks.isEmpty() && history.isEmpty() && !uiState.loading) {
            item(key = "empty:$filter:${term.isEmpty()}") {
                Box(Modifier.animateItem()) {
                    if (term.isNotEmpty()) {
                        EmptyStateCard(
                            title = stringResource(R.string.library_no_results),
                            body = stringResource(R.string.library_adjust_search),
                            icon = rememberVectorPainter(Icons.Default.Search),
                        )
                    } else {
                        val (title, body) = when (filter) {
                            LibraryFilter.All -> R.string.library_empty_title to R.string.library_empty_body
                            LibraryFilter.Playlists -> R.string.library_no_playlists to R.string.library_playlist_hint
                            LibraryFilter.Bookmarks -> R.string.library_no_bookmarks to R.string.library_bookmark_hint
                            LibraryFilter.History -> R.string.library_no_history to R.string.library_history_hint
                            LibraryFilter.Videos -> R.string.library_no_videos to R.string.library_media_hint
                            LibraryFilter.Audio -> R.string.library_no_audio to R.string.library_audio_hint
                            LibraryFilter.Images -> R.string.library_no_images to R.string.library_images_hint
                        }
                        EmptyStateCard(
                            title = stringResource(title),
                            body = stringResource(body),
                            icon = painterResource(R.drawable.ic_library),
                            action = stringResource(R.string.library_browse) to onBrowse,
                        )
                    }
                }
            }
        }
        items(media, key = { "download:${it.id}" }) { download ->
            Box(Modifier.animateItem().padding(horizontal = 16.dp)) {
                CompletedMediaRow(
                    download, library = true,
                    onOpen = { onOpenDownload(download) }, onRemove = { onRemoveDownload(download.id) },
                    onShare = { onShareDownload(download) }, onOpenSource = { onOpenUrl(download.sourceUrl) },
                )
            }
        }

        if (bookmarks.isNotEmpty()) {
            item(key = "bookmarks") {
                SectionTitle(
                    stringResource(if (filter == LibraryFilter.Playlists) R.string.playlist_links else R.string.library_bookmarks),
                    bookmarks.size, Modifier.animateItem(),
                ) {
                    if (preview && bookmarks.size > PreviewCount) {
                        SeeAll(LibraryFilter.Bookmarks) { choose(LibraryFilter.Bookmarks) }
                    }
                }
            }
            items(
                items = if (preview) bookmarks.take(PreviewCount) else bookmarks,
                key = { bookmark -> "bookmark:${bookmark.url}" },
            ) { bookmark ->
                LinkRow(
                    title = bookmark.title,
                    url = bookmark.url,
                    icon = R.drawable.ic_star,
                    removeLabel = stringResource(R.string.library_remove_bookmark, bookmark.title),
                    onOpen = { onOpenUrl(bookmark.url) },
                    onRemove = { onRemoveBookmark(bookmark) },
                    modifier = Modifier.animateItem(),
                )
            }
        }

        if (history.isNotEmpty()) {
            item(key = "history") {
                SectionTitle(stringResource(R.string.library_history), history.size, Modifier.animateItem()) {
                    if (preview && history.size > PreviewCount) {
                        SeeAll(LibraryFilter.History) { choose(LibraryFilter.History) }
                    }
                    // Offer this only where the whole list is on screen, not beside a search result.
                    else if (term.isEmpty()) {
                        val clear = stringResource(R.string.library_clear_confirm)
                        TextButton(
                            onClick = { confirmClear = true },
                            modifier = Modifier.semantics { contentDescription = clear },
                        ) { Text(stringResource(R.string.library_clear_history)) }
                    }
                }
            }
            items(
                items = if (preview) history.take(PreviewCount) else history,
                key = { historyEntry -> "history:${historyEntry.url}" },
            ) { entry ->
                val visited = remember(entry.visitedAt) {
                    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(entry.visitedAt))
                }
                LinkRow(
                    title = entry.title,
                    url = entry.url,
                    supportingText = "$visited · " +
                        pluralStringResource(R.plurals.library_visits, entry.visitCount, entry.visitCount),
                    removeLabel = stringResource(R.string.library_remove_history, entry.title),
                    onOpen = { onOpenUrl(entry.url) },
                    onRemove = { onDeleteHistory(entry) },
                    modifier = Modifier.animateItem(),
                )
            }
        }
    }
    if (confirmClear && !uiState.loading && uiState.history.isNotEmpty()) {
        val count = uiState.history.size
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.library_clear_title)) },
            text = { Text(pluralStringResource(R.plurals.library_clear_message, count, count)) },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) {
                    Text(stringResource(R.string.action_cancel), color = colors.onSurface)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    onClearHistory()
                }) { Text(stringResource(R.string.library_clear_confirm), color = MaterialTheme.colorScheme.error) }
            },
        )
    }
}

@Composable
private fun FilterChips(filter: LibraryFilter, onSelect: (LibraryFilter) -> Unit) {
    val colors = MaterialTheme.colorScheme
    // One scrolling line. Wrapping seven filters would push the media itself off a small screen.
    val scroll = rememberScrollState()
    val centers = remember { mutableStateMapOf<LibraryFilter, Int>() }
    val center = centers[filter]
    LaunchedEffect(center, scroll.viewportSize) {
        // Keep neighbours visible on both sides, so it is clear that the row goes on.
        if (center != null) scroll.animateScrollTo(center - scroll.viewportSize / 2, tween(Motion.Enter))
    }
    Row(
        Modifier.fillMaxWidth().horizontalScroll(scroll).padding(horizontal = 16.dp).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        LibraryFilter.entries.forEach { option ->
            val active = filter == option
            val fill by animateColorAsState(
                if (active) colors.primaryContainer else colors.primaryContainer.copy(alpha = 0f), label = "chip",
            )
            Box(
                Modifier.heightIn(min = 48.dp)
                    .onPlaced { centers[option] = it.positionInParent().x.toInt() + it.size.width / 2 }
                    .clip(CircleShape)
                    .selectable(active, role = Role.Tab) { onSelect(option) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(option.label),
                    modifier = Modifier.background(fill, CircleShape)
                        .border(1.dp, if (active) colors.primary.copy(alpha = 0.5f) else colors.outlineVariant, CircleShape)
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                    fontSize = 14.sp, lineHeight = 18.sp, letterSpacing = 0.sp,
                    color = if (active) colors.onPrimaryContainer else colors.onSurface,
                )
            }
        }
    }
}

@Composable
private fun SearchField(query: String, onChange: (String) -> Unit, onDone: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val hint = stringResource(R.string.library_search)
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)
    BasicTextField(
        value = query, onValueChange = onChange,
        singleLine = true,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp).semantics { contentDescription = hint }
            .onFocusChanged { focused = it.isFocused },
        textStyle = TextStyle(color = colors.onSurface, fontSize = 16.sp),
        cursorBrush = SolidColor(colors.primary),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onDone() }),
        decorationBox = { editor ->
            Row(
                Modifier.fillMaxWidth().background(colors.background, shape)
                    .border(1.dp, if (focused) colors.primary else colors.outlineVariant, shape)
                    .heightIn(min = 48.dp).padding(start = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Default.Search, null, Modifier.size(22.dp), colors.onSurfaceVariant)
                Box(Modifier.weight(1f).padding(horizontal = 9.dp, vertical = 10.dp)) {
                    if (query.isEmpty()) Text(hint, fontSize = 16.sp, color = colors.onSurfaceVariant, letterSpacing = 0.sp)
                    editor()
                }
                if (query.isNotEmpty()) {
                    IconButton(onClick = { onChange("") }) {
                        Icon(Icons.Default.Close, stringResource(R.string.library_clear_search))
                    }
                }
            }
        },
    )
}

@Composable
private fun SeeAll(section: LibraryFilter, onClick: () -> Unit) {
    val description = stringResource(R.string.library_see_section, stringResource(section.label))
    TextButton(onClick = onClick, modifier = Modifier.semantics { contentDescription = description }) {
        Text(stringResource(R.string.library_see_all))
    }
}

@Composable
private fun SectionTitle(
    title: String,
    count: Int,
    modifier: Modifier = Modifier,
    action: @Composable () -> Unit,
) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 16.dp, end = 8.dp, top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "$title · $count",
            modifier = Modifier.weight(1f).semantics { heading() },
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        action()
    }
}

/** Tap to open. Removing is quick because it can be undone. */
@Composable
private fun LinkRow(
    title: String,
    url: String,
    removeLabel: String,
    onOpen: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
    supportingText: String? = null,
    icon: Int? = null,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier.fillMaxWidth().padding(horizontal = 16.dp).clip(shape).background(colors.surface)
            .clickable(onClickLabel = stringResource(R.string.downloads_open), role = Role.Button, onClick = onOpen)
            .padding(start = 14.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(painterResource(icon), null, Modifier.padding(end = 12.dp).size(20.dp), tint = colors.primary)
        Column(Modifier.weight(1f)) {
            Text(
                title, maxLines = 2, overflow = TextOverflow.Ellipsis,
                fontSize = 15.sp, lineHeight = 20.sp, letterSpacing = 0.sp, fontWeight = FontWeight.Medium,
            )
            Text(
                url, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
            )
            if (supportingText != null) {
                Text(supportingText, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
        }
        IconButton(onClick = onRemove) {
            Icon(Icons.Default.Close, removeLabel, Modifier.size(20.dp), tint = colors.onSurfaceVariant)
        }
    }
}
