package com.mytube.android.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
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
import com.mytube.android.ui.components.ItemActions
import java.text.DateFormat
import java.util.Date

private enum class MediaFilter(val label: Int) {
    All(R.string.library_all),
    Videos(R.string.library_videos),
    Audio(R.string.library_audio),
    Playlists(R.string.library_playlists),
}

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
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    LibraryContent(
        uiState, onOpenUrl, onOpenDownload, viewModel::removeDownload,
        viewModel::removeBookmark, viewModel::clearHistory, viewModel::deleteHistoryEntry,
    )
}

@Composable
internal fun LibraryContent(
    uiState: LibraryUiState,
    onOpenUrl: (String) -> Unit,
    onOpenDownload: (DownloadTask) -> Unit,
    onRemoveDownload: (String) -> Unit,
    onRemoveBookmark: (String) -> Unit,
    onClearHistory: () -> Unit,
    onDeleteHistory: (String) -> Unit,
) {
    var filter by rememberSaveable { mutableStateOf(MediaFilter.All) }
    var query by rememberSaveable { mutableStateOf("") }
    val term = query.trim()
    val playlists = filter == MediaFilter.Playlists
    val media = remember(uiState.downloads, filter, term) {
        uiState.downloads.filter { item ->
            val audio = item.formatPreset.audioOnly || item.outputMimeType?.startsWith("audio/") == true
            val image = item.formatPreset == DownloadFormatPreset.ImageOriginal ||
                item.outputMimeType?.startsWith("image/") == true
            val matches = when (filter) {
                MediaFilter.All -> true
                MediaFilter.Audio -> audio
                MediaFilter.Videos -> !audio && !image
                MediaFilter.Playlists -> false
            }
            matches && (item.title.contains(term, true) || item.fileName?.contains(term, true) == true)
        }
    }
    val bookmarks = remember(uiState.bookmarks, filter, term) {
        when {
            playlists -> uiState.bookmarks.filter {
                playlistLink(it.url) && (it.title.contains(term, true) || it.url.contains(term, true))
            }
            filter == MediaFilter.All && term.isEmpty() -> uiState.bookmarks
            else -> emptyList()
        }
    }
    val showHistory = filter == MediaFilter.All && term.isEmpty() && uiState.history.isNotEmpty()
    val count = uiState.downloads.size
    val colors = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 9.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Column(Modifier.padding(bottom = 13.dp)) {
                Text(
                    stringResource(R.string.library_title), Modifier.semantics { heading() },
                    fontSize = 24.sp, lineHeight = 31.sp, fontWeight = FontWeight.Bold,
                )
                Text(
                    stringResource(R.string.library_downloaded_media) + " · " +
                        pluralStringResource(R.plurals.library_count, count, count),
                    Modifier.padding(top = 3.dp), fontSize = 14.sp, lineHeight = 20.sp,
                    color = colors.onSurfaceVariant, letterSpacing = 0.sp,
                )
                FlowRow(
                    Modifier.padding(top = 8.dp, bottom = 5.dp).selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MediaFilter.entries.forEach { option ->
                        val active = filter == option
                        Box(
                            Modifier.heightIn(min = 48.dp).selectable(active, role = Role.Tab) {
                                filter = option
                                focus.clearFocus()
                            },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                stringResource(option.label),
                                modifier = Modifier.then(
                                    if (active) Modifier.background(colors.primaryContainer, CircleShape)
                                    else Modifier.border(1.dp, colors.outlineVariant, CircleShape),
                                ).padding(horizontal = 13.dp, vertical = 7.dp),
                                fontSize = 14.sp, lineHeight = 18.sp, letterSpacing = 0.sp,
                                color = if (active) colors.onPrimaryContainer else colors.onSurface,
                            )
                        }
                    }
                }
                val hint = stringResource(if (playlists) R.string.playlist_links else R.string.library_search)
                var focused by remember { mutableStateOf(false) }
                BasicTextField(
                    value = query, onValueChange = { query = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = hint }
                        .onFocusChanged { focused = it.isFocused },
                    textStyle = TextStyle(color = colors.onSurface, fontSize = 16.sp),
                    cursorBrush = SolidColor(colors.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                    decorationBox = { editor ->
                        Box(contentAlignment = Alignment.Center) {
                            Box(
                                Modifier.matchParentSize().padding(vertical = 4.dp)
                                    .border(1.dp, if (focused) colors.primary else colors.outlineVariant, RoundedCornerShape(8.dp)),
                            )
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Default.Search, null, Modifier.size(22.dp), colors.onSurfaceVariant)
                                Box(Modifier.weight(1f).padding(horizontal = 9.dp, vertical = 10.dp)) {
                                    if (query.isEmpty()) Text(hint, fontSize = 16.sp, color = colors.onSurfaceVariant, letterSpacing = 0.sp)
                                    editor()
                                }
                                if (query.isNotEmpty()) {
                                    IconButton(onClick = { query = "" }) {
                                        Icon(Icons.Default.Close, stringResource(R.string.library_clear_search))
                                    }
                                }
                            }
                        }
                    },
                )
            }
        }
        if (media.isEmpty() && bookmarks.isEmpty() && !showHistory) {
            item {
                val empty = filter == MediaFilter.All && term.isEmpty()
                EmptyStateCard(
                    title = stringResource(when {
                        empty -> R.string.library_empty_title
                        playlists && term.isEmpty() -> R.string.library_no_playlists
                        else -> R.string.library_no_results
                    }),
                    body = stringResource(when {
                        empty -> R.string.library_empty_body
                        playlists && term.isEmpty() -> R.string.library_playlist_hint
                        else -> R.string.library_adjust_search
                    }),
                    icon = Icons.AutoMirrored.Filled.List,
                )
            }
        }
        items(media, key = { "download:${it.id}" }) { download ->
            CompletedMediaRow(
                download, library = true,
                onOpen = { onOpenDownload(download) }, onRemove = { onRemoveDownload(download.id) },
            )
        }

        if (bookmarks.isNotEmpty()) {
            item {
                SectionTitle(
                    title = stringResource(if (playlists) R.string.playlist_links else R.string.library_bookmarks),
                    count = bookmarks.size,
                )
            }
            items(
                items = bookmarks,
                key = { bookmark -> "bookmark:${bookmark.url}" },
            ) { bookmark ->
                LibraryEntryCard(
                    title = bookmark.title,
                    removeLabel = stringResource(R.string.library_remove_bookmark, bookmark.title),
                    url = bookmark.url,
                    leadingIcon = {
                        Icon(
                            Icons.Filled.Star,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    },
                    onOpen = { onOpenUrl(bookmark.url) },
                    onDelete = { onRemoveBookmark(bookmark.url) },
                )
            }
        }

        if (showHistory) {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SectionTitle(
                        title = stringResource(R.string.library_history),
                        count = uiState.history.size,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onClearHistory) {
                        Text(stringResource(R.string.library_clear_history))
                    }
                }
            }
            items(
                items = uiState.history,
                key = { historyEntry -> "history:${historyEntry.url}" },
            ) { historyEntry ->
                val resources = LocalResources.current
                val visited = remember(historyEntry.visitedAt) {
                    DateFormat.getDateTimeInstance(
                        DateFormat.MEDIUM,
                        DateFormat.SHORT,
                    ).format(Date(historyEntry.visitedAt))
                }
                LibraryEntryCard(
                    title = historyEntry.title,
                    removeLabel = stringResource(R.string.library_remove_history, historyEntry.title),
                    url = historyEntry.url,
                    supportingText = "$visited · ${
                        resources.getQuantityString(
                            R.plurals.library_visits,
                            historyEntry.visitCount,
                            historyEntry.visitCount,
                        )
                    }",
                    onOpen = { onOpenUrl(historyEntry.url) },
                    onDelete = { onDeleteHistory(historyEntry.url) },
                )
            }
        }

        item {
            androidx.compose.foundation.layout.Spacer(
                modifier = Modifier.height(20.dp),
            )
        }
    }
}

@Composable
private fun SectionTitle(
    title: String,
    count: Int,
    modifier: Modifier = Modifier,
) {
    Text(
        text = "$title · $count",
        modifier = modifier.padding(vertical = 8.dp).semantics { heading() },
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
    )
}

@Composable
private fun LibraryEntryCard(
    title: String,
    url: String,
    removeLabel: String,
    supportingText: String? = null,
    leadingIcon: (@Composable () -> Unit)? = null,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
) {
    val open = stringResource(R.string.downloads_open)
    Card(
        onClick = onOpen,
        modifier = Modifier.fillMaxWidth().semantics { onClick(label = open, action = null) },
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            leadingIcon?.invoke()
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = if (leadingIcon == null) 0.dp else 12.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = url,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
                supportingText?.let {
                    Text(
                        text = it,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
        Column(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 8.dp)) {
            ItemActions(
                title = title,
                primary = R.string.downloads_open to onOpen,
                primaryIsCardAction = true,
                secondaryLabel = R.string.action_remove,
                secondaryDescription = removeLabel,
                confirmRemoval = false,
                onSecondary = onDelete,
            )
        }
    }
}
