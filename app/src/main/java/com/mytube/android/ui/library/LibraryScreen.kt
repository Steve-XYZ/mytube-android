package com.mytube.android.ui.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mytube.android.R
import com.mytube.android.data.download.DownloadFormatPreset
import com.mytube.android.data.download.DownloadTask
import com.mytube.android.ui.components.EmptyStateCard
import com.mytube.android.ui.components.ItemActions
import java.text.DateFormat
import java.util.Date

@Composable
fun LibraryScreen(
    viewModel: LibraryViewModel,
    onOpenUrl: (String) -> Unit,
    onOpenDownload: (DownloadTask) -> Unit,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Text(
                text = stringResource(R.string.library_title),
                modifier = Modifier.padding(top = 16.dp).semantics { heading() },
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
        }

        if (uiState.downloads.isEmpty() && uiState.bookmarks.isEmpty() && uiState.history.isEmpty()) {
            item {
                EmptyStateCard(
                    title = stringResource(R.string.library_empty_title),
                    body = stringResource(R.string.library_empty_body),
                    icon = Icons.AutoMirrored.Filled.List,
                )
            }
        }

        if (uiState.downloads.isNotEmpty()) {
            item {
                SectionTitle(
                    title = stringResource(R.string.library_downloaded_media),
                    count = uiState.downloads.size,
                )
            }
            items(
                items = uiState.downloads,
                key = { download -> "download:${download.id}" },
            ) { download ->
                val downloadedAt = remember(download.updatedAt) {
                    DateFormat.getDateTimeInstance(
                        DateFormat.MEDIUM,
                        DateFormat.SHORT,
                    ).format(Date(download.updatedAt))
                }
                LibraryEntryCard(
                    title = download.title,
                    isMedia = true,
                    removeLabel = stringResource(R.string.library_remove_download, download.title),
                    url = download.fileName ?: download.sourceUrl,
                    supportingText = "${download.formatPreset.displayName} · $downloadedAt",
                    leadingIcon = {
                        if (download.formatPreset == DownloadFormatPreset.ImageOriginal ||
                            download.outputMimeType?.startsWith("image/") == true
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_images),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        } else {
                            Icon(
                                Icons.Filled.PlayArrow,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    },
                    onOpen = { onOpenDownload(download) },
                    onDelete = { viewModel.removeDownload(download.id) },
                )
            }
        }

        if (uiState.bookmarks.isNotEmpty()) {
            item {
                SectionTitle(
                    title = stringResource(R.string.library_bookmarks),
                    count = uiState.bookmarks.size,
                )
            }
            items(
                items = uiState.bookmarks,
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
                    onDelete = { viewModel.removeBookmark(bookmark.url) },
                )
            }
        }

        if (uiState.history.isNotEmpty()) {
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
                    TextButton(onClick = viewModel::clearHistory) {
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
                    onDelete = { viewModel.deleteHistoryEntry(historyEntry.url) },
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
    isMedia: Boolean = false,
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
                confirmRemoval = isMedia,
                onSecondary = onDelete,
            )
        }
    }
}
