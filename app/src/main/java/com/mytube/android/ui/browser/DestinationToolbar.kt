package com.mytube.android.ui.browser

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mytube.android.R

// This belongs to the active tab, never to a site. It cannot supply the origin or Copy target.
internal class AddressDraft {
    var value by mutableStateOf<TextFieldValue?>(null)

    fun editPlainText(text: String) {
        value = TextFieldValue(text, TextRange(text.length))
    }
}

@Composable
internal fun DestinationToolbar(
    point: StartingPoint?,
    tab: BrowserTab,
    bookmarked: Boolean,
    onHome: () -> Unit,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onReload: () -> Unit,
    onSubmit: (String) -> Boolean,
    onCopy: () -> Unit,
    onDownload: () -> Unit,
    onBookmark: () -> Unit,
    onScan: (() -> Unit)?,
    draft: AddressDraft = remember { AddressDraft() },
    tabs: @Composable () -> Unit,
) {
    val origin = requireNotNull(tab.committedOrigin ?: tab.openingOrigin())
    val address = requireNotNull(tab.url)
    val focus = LocalFocusManager.current
    var editing by remember { mutableStateOf(draft.value != null) }
    var expanded by remember { mutableStateOf(false) }
    fun collapse() {
        focus.clearFocus()
        editing = false
        draft.value = null
        expanded = false
    }
    BackHandler(enabled = editing || expanded) { collapse() }
    Surface(color = MaterialTheme.colorScheme.surface) {
        Column {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val separateOrigin = LocalDensity.current.fontScale > 1.15f || maxWidth < 350.dp
                val actionsWidth = if (tab.detectedMedia == null) 96.dp else 144.dp
                val barHeight = if (separateOrigin) 48.dp else 64.dp
                val topPadding = if (separateOrigin) 0.dp else 8.dp
                Box(Modifier.padding(top = topPadding)) {
                    when {
                        editing || expanded -> IconButton(onClick = { collapse() }) {
                            Icon(Icons.Default.Close, if (editing) "Cancel editing" else "Close page controls")
                        }
                        tab.canGoBack -> IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
                        }
                        else -> IconButton(onClick = onHome) { Icon(Icons.Default.Home, "Home") }
                    }
                }
                // At large text the origin spans the width below the icons. Keep it in the edit target.
                Column(
                    Modifier.padding(start = 48.dp, end = if (separateOrigin) 8.dp else actionsWidth)
                        .fillMaxWidth().heightIn(min = barHeight)
                        .clickable(role = Role.Button, onClickLabel = "Edit address") {
                            expanded = false
                            editing = true
                        }
                        .semantics { contentDescription = "Edit address, $origin" },
                    verticalArrangement = Arrangement.Center,
                ) {
                    Row(
                        modifier = if (separateOrigin) {
                            Modifier.heightIn(min = 48.dp).padding(end = actionsWidth - 8.dp)
                        } else Modifier,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            point?.name ?: "Opening…",
                            modifier = Modifier.weight(1f, fill = false),
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Icon(
                            Icons.Default.Edit, null, Modifier.padding(start = 4.dp).size(16.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                    OriginText(origin, Modifier.padding(bottom = if (separateOrigin) 6.dp else 0.dp))
                }
                Row(Modifier.align(Alignment.TopEnd).padding(top = topPadding)) {
                    IconButton(enabled = point != null, onClick = onCopy) {
                        Icon(painterResource(R.drawable.ic_copy_link), "Copy page link")
                    }
                    if (tab.detectedMedia != null) {
                        FilledIconButton(onClick = onDownload) {
                            Icon(painterResource(R.drawable.ic_download), "Download detected media")
                        }
                    }
                    IconButton(onClick = {
                        if (editing) collapse()
                        expanded = !expanded
                    }) {
                        Icon(Icons.Default.MoreVert, "Page controls and tabs")
                    }
                }
            }
            if (editing) {
                DestinationEditor(draft, address) { if (onSubmit(it)) collapse() }
            }
            if (expanded) {
                tabs()
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    IconButton(onClick = onHome) { Icon(Icons.Default.Home, "Home") }
                    IconButton(enabled = tab.canGoForward, onClick = { collapse(); onForward() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowForward, "Forward")
                    }
                    IconButton(onClick = { collapse(); onReload() }) {
                        if (tab.isLoading) Icon(painterResource(R.drawable.ic_stop), "Stop")
                        else Icon(Icons.Default.Refresh, "Reload")
                    }
                    IconButton(onClick = onBookmark) {
                        Icon(Icons.Default.Star, if (bookmarked) "Remove bookmark" else "Add bookmark",
                            tint = if (bookmarked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (onScan != null) IconButton(onClick = { collapse(); onScan() }) {
                        Icon(painterResource(R.drawable.ic_images), "Scan page images")
                    }
                }
            }
        }
    }
}

@Composable
internal fun OriginText(origin: String, modifier: Modifier = Modifier) {
    Text(
        text = origin,
        modifier = modifier,
        style = MaterialTheme.typography.bodySmall.copy(letterSpacing = 0.sp),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
internal fun DestinationEditor(
    draft: AddressDraft,
    address: String,
    modifier: Modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 8.dp),
    onSubmit: (String) -> Unit,
) {
    // Selection and IME events alone must never pin an old URL across a redirect.
    var selection by remember(address) { mutableStateOf(TextFieldValue(address, TextRange(0, address.length))) }
    val value = draft.value ?: selection
    val requester = remember { FocusRequester() }
    OutlinedTextField(
        value = value,
        onValueChange = {
            if (draft.value == null && it.text == address) selection = it else draft.value = it
        },
        modifier = modifier.focusRequester(requester).semantics { contentDescription = "Search or type URL" },
        shape = MaterialTheme.shapes.large,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = { onSubmit(value.text) }),
        trailingIcon = {
            FilledIconButton(onClick = { onSubmit(value.text) }) {
                Icon(Icons.AutoMirrored.Filled.ArrowForward, "Open address")
            }
        },
    )
    LaunchedEffect(Unit) { requester.requestFocus() }
}
