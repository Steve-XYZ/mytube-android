package com.mytube.android.ui.browser

import android.graphics.Canvas
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.createBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mytube.android.R
import com.mytube.android.data.download.DownloadFormatPreset
import com.mytube.android.ui.downloads.BrowserDownloadSheet
import com.mytube.android.ui.downloads.DownloadsViewModel
import com.mytube.android.ui.downloads.downloadPermissionGate

private data class Selection(val format: DownloadFormatPreset, val name: String?)

// The real page is kept attached. A review is never saved, restored or reused for another tab.
@Composable
internal fun BrowserReview(
    source: BrowserTab,
    session: BrowserSession,
    browser: BrowserViewModel,
    downloads: DownloadsViewModel,
    defaultFormat: DownloadFormatPreset,
    onDismiss: () -> Unit,
    onQueued: (Boolean) -> Unit,
) {
    val media = source.detectedMedia ?: return
    val state by browser.uiState.collectAsStateWithLifecycle()
    val page = session.reviewPage(source)
    fun matches(current: BrowserUiState) = !current.showHome && current.activeTabId == source.id &&
        current.activeTab.url == source.url && current.activeTab.detectedMedia == media &&
        current.activeTab.errorMessage == null && !current.activeTab.rendererGone
    if (page == null || !matches(state)) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }
    DisposableEffect(page) {
        val previous = page.importantForAccessibility
        page.clearFocus()
        page.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        onDispose { page.importantForAccessibility = previous }
    }
    // Only a confirmed site and its own media page can supply a preview. No new network
    // request, DOM access or disk cache. Direct resources can have a different host.
    val samePage = media.url == source.url && source.destination() != null
    var preview by remember(source) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(source, page) {
        if (!samePage) return@LaunchedEffect
        // Let the sheet render before sampling the visible page, then recheck its identity.
        withFrameNanos { }
        if (!matches(browser.uiState.value) || session.reviewPage(source) !== page ||
            page.width <= 0 || page.height <= 0) return@LaunchedEffect
        preview = runCatching {
            val image = createBitmap(240, 135)
            val canvas = Canvas(image)
            val scale = 240f / page.width
            canvas.scale(scale, scale)
            canvas.translate(-page.scrollX.toFloat(), -page.scrollY.toFloat())
            page.draw(canvas)
            image.asImageBitmap()
        }.getOrNull()
    }
    var submitting by remember { mutableStateOf(false) }
    var queued by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val storageDenied = stringResource(R.string.notice_storage_denied)
    val submit = downloadPermissionGate<Selection>(
        onDenied = {
            submitting = false
            error = storageDenied
        },
    ) { selection, muted ->
        if (!matches(browser.uiState.value) || session.reviewPage(source) !== page) {
            onDismiss()
        } else {
            downloads.enqueueConfirmed(media.url, selection.format, selection.name) { failure ->
                if (failure == null) {
                    // Stay disabled while the sheet leaves, so a second tap cannot queue again.
                    queued = true
                    onQueued(muted)
                } else {
                    submitting = false
                    error = failure
                }
            }
        }
    }
    BrowserDownloadSheet(
        url = media.url,
        title = source.title.takeIf { samePage && it != source.url && it != "New tab" },
        defaultFormat = defaultFormat,
        thumbnail = preview,
        submitting = submitting,
        finished = queued,
        error = error,
        onFormatChanged = { error = null },
        onDismiss = onDismiss,
        onConfirm = { format, name ->
            if (!submitting) {
                submitting = true
                error = null
                submit(Selection(format, name))
            }
        },
    )
}
