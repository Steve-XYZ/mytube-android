package com.mytube.android.ui.browser

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mytube.android.MyTubeApplication
import com.mytube.android.R
import com.mytube.android.download.DirectFileException
import java.net.URI
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PageImageGallerySheet(
    state: ImageGalleryUiState,
    onDismiss: () -> Unit,
    onDownload: (DetectedPageImage) -> Unit,
    onViewDownloads: () -> Unit,
) {
    val context = LocalContext.current.applicationContext
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        key(state.session) {
            ImageGalleryContent(state, onDismiss, onDownload, onViewDownloads) { url ->
                val engine = (context as MyTubeApplication).container.imageDownloadEngine
                engine.preview(url, context.cacheDir)
            }
        }
    }
}

// Never reload the page's images in another browser. Only the chosen preview makes
// an anonymous request. Keep one bitmap in this sheet, never a saved URL or token.
@Composable
internal fun ImageGalleryContent(
    state: ImageGalleryUiState,
    onDismiss: () -> Unit,
    onDownload: (DetectedPageImage) -> Unit,
    onViewDownloads: () -> Unit,
    preview: suspend (String) -> Bitmap,
) {
    var selected by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var denied by remember { mutableStateOf(emptyMap<String, String>()) }
    var bitmap by remember(selected, attempt) { mutableStateOf<Bitmap?>(null) }
    var failure by remember(selected, attempt) { mutableStateOf<String?>(null) }
    val unavailable = stringResource(R.string.picture_preview_unavailable)
    LaunchedEffect(selected, attempt) {
        val url = selected ?: return@LaunchedEffect
        try {
            bitmap = withContext(Dispatchers.IO) { preview(url) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: DirectFileException) {
            if (error.canRetry) failure = error.reason
            else denied = denied + (url to error.reason)
        } catch (_: Exception) {
            failure = unavailable
        }
    }
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.picture_title), Modifier.weight(1f).semantics { heading() },
                style = MaterialTheme.typography.titleLarge,
            )
            if (state.added > 0) {
                TextButton(onClick = onViewDownloads) { Text(stringResource(R.string.action_view)) }
            }
            IconButton(onClick = onDismiss) {
                Icon(Icons.Default.Close, stringResource(R.string.picture_close))
            }
        }
        val status = when {
            state.isScanning -> stringResource(R.string.picture_scanning)
            state.errorMessage != null -> state.errorMessage
            state.images.isEmpty() -> stringResource(R.string.picture_none)
            state.saveError != null -> state.saveError
            state.added > 0 -> pluralStringResource(R.plurals.gallery_added, state.added, state.added)
            else -> pluralStringResource(R.plurals.gallery_found, state.images.size, state.images.size)
        }
        Text(
            status, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.bodyMedium,
            color = if (state.saveError != null || state.errorMessage != null) colors.error else colors.onSurfaceVariant,
        )
        LazyColumn(
            Modifier.fillMaxWidth(), contentPadding = PaddingValues(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (state.images.isNotEmpty()) item {
                Text(
                    stringResource(R.string.picture_destination, stringResource(R.string.direct_destination)),
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                )
            }
            itemsIndexed(state.images) { index, image ->
                val origin = remember(image.url) { pageOrigin(image.url) } ?: return@itemsIndexed
                val label = remember(image) { image.publicLabel() } ?: stringResource(R.string.picture_index, index + 1)
                val expanded = selected == image.url
                val added = image.url in state.queuedImages
                val refusal = denied[image.url]
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(label, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(origin, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        if (image.width > 0 && image.height > 0) {
                            Text("${image.width} × ${image.height} px", style = MaterialTheme.typography.bodySmall)
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            val toggle = stringResource(when {
                                !expanded || refusal != null -> R.string.picture_preview
                                failure != null -> R.string.downloads_retry
                                bitmap == null -> R.string.action_cancel
                                else -> R.string.picture_hide
                            })
                            val toggleLabel = stringResource(R.string.action_item, toggle, label)
                            OutlinedButton(
                                enabled = refusal == null,
                                onClick = {
                                    if (expanded && failure != null) {
                                        attempt++
                                    } else selected = if (expanded) null else image.url
                                },
                                modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = toggleLabel },
                            ) {
                                Text(toggle)
                            }
                            val action = stringResource(if (added) R.string.picture_added else R.string.picture_save)
                            val actionLabel = stringResource(R.string.action_item, action, label)
                            Button(
                                enabled = !added && refusal == null, onClick = { onDownload(image) },
                                modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = actionLabel },
                            ) {
                                Text(action)
                            }
                        }
                        if (expanded || refusal != null) {
                            val data = bitmap
                            val message = refusal ?: failure
                            when {
                                message != null -> Text(
                                    message, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                                    style = MaterialTheme.typography.bodyMedium, color = colors.error,
                                )
                                data != null -> Image(
                                    data.asImageBitmap(), label, Modifier.fillMaxWidth().height(184.dp),
                                    contentScale = ContentScale.Fit,
                                )
                                else -> CircularProgressIndicator(Modifier.size(28.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun DetectedPageImage.publicLabel(): String? {
    // The alt attribute may itself be a signed URL. Show neither query values
    // nor directional overrides in action labels. Render page text as text.
    val text = alt.filterNot { it.isISOControl() || it.category == CharCategory.FORMAT }.trim()
    if (text.isNotBlank() && '?' !in text && "://" !in text && '=' !in text) return text
    return URI(url).rawPath.substringAfterLast('/').takeIf { name ->
        name.length in 1..80 && name.all { it.isLetterOrDigit() || it in "-_." } && '.' in name
    }
}
