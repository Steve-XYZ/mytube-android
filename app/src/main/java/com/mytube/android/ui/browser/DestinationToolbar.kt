package com.mytube.android.ui.browser

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextGeometricTransform
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mytube.android.R
import com.mytube.android.ui.theme.Motion

// This belongs to the active tab, never to a site. It cannot supply the origin or Copy target.
internal class AddressDraft {
    var value by mutableStateOf<TextFieldValue?>(null)

    fun editPlainText(text: String) {
        value = TextFieldValue(text, TextRange(text.length))
    }
}

@OptIn(ExperimentalLayoutApi::class)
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
    onAddTab: (() -> Unit)? = null,
    canAddTab: Boolean = true,
    onCloseTab: (() -> Unit)? = null,
    tabs: (@Composable () -> Unit)?,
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
    val colors = MaterialTheme.colorScheme
    val title = when {
        point == null -> "Opening…"
        tab.title.isBlank() || tab.title == "New tab" ||
            tab.title == tab.url || tab.title.startsWith("https://", ignoreCase = true) -> point.name
        else -> tab.title
    }
    val regular = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.sp, fontWeight = FontWeight.Normal)
    val condensed = regular.copy(textGeometricTransform = TextGeometricTransform(scaleX = 0.82f))
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val (regularWidth, condensedWidth) = remember(origin, regular, measurer, density) {
        with(density) {
            measurer.measure(origin, regular).size.width.toDp() to
                measurer.measure(origin, condensed).size.width.toDp()
        }
    }
    Surface(color = colors.surfaceContainerLowest) {
        Column {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                // Reserve the entire origin before allocating secondary actions. Only the
                // untrusted page title can ellipsize. Very large text wraps inside the tab.
                val download = tab.detectedMedia != null
                val close = onCloseTab != null || editing || expanded
                val fixed = 8.dp + 48.dp + (if (close) 48.dp else 0.dp) +
                    (if (download) 48.dp else 0.dp)
                val actions = 48.dp + (if (onAddTab != null) 48.dp else 0.dp) +
                    (if (onScan != null) 48.dp else 0.dp)
                val space = maxWidth - fixed - actions
                // A condensed face can keep the last shortcut visible at phone widths.
                // Never reduce text height or truncate the host to fit another button.
                val useCondensed = !expanded && !editing && space >= condensedWidth && space < regularWidth
                val free = maxWidth - fixed - (if (useCondensed) condensedWidth else regularWidth)
                val add = onAddTab != null && !expanded && !editing && free >= 48.dp
                val star = !expanded && !editing && free >= (if (add) 96.dp else 48.dp)
                val scan = onScan != null && !expanded && !editing && free >= (if (add) 144.dp else 96.dp)
                Row(
                    Modifier.fillMaxWidth().padding(start = 6.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val shape = MaterialTheme.shapes.small
                    Row(
                        Modifier.weight(1f).clip(shape)
                            .background(colors.surface)
                            .border(1.dp, colors.outline.copy(alpha = 0.4f), shape),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(
                            onClick = {
                                if (editing) collapse()
                                expanded = !expanded
                            },
                            modifier = Modifier.semantics { contentDescription = "Page controls and tabs" },
                        ) {
                            if (point == null) {
                                Icon(Icons.Default.MoreVert, null)
                            } else {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (point.icon == R.drawable.brand_play) {
                                        Image(
                                            painterResource(point.icon), null,
                                            Modifier.size(20.dp, 14.dp)
                                                .background(Color(0xFFFF0033), RoundedCornerShape(4.dp)),
                                        )
                                    } else {
                                        Image(painterResource(point.icon), null, Modifier.size(19.dp))
                                    }
                                    Icon(Icons.Default.ArrowDropDown, null, Modifier.size(14.dp))
                                }
                            }
                        }
                        Column(
                            Modifier.weight(1f)
                                .heightIn(min = 48.dp)
                                .combinedClickable(
                                    role = Role.Button,
                                    onClickLabel = "Edit address",
                                    onClick = {
                                        expanded = false
                                        editing = true
                                    },
                                    onLongClickLabel = "Copy page link",
                                    onLongClick = onCopy.takeIf { point != null },
                                )
                                .semantics { contentDescription = "Edit address, $origin" }
                                .padding(vertical = 4.dp),
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Text(
                                text = title,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                fontWeight = FontWeight.Medium,
                                style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 0.sp),
                            )
                            Text(
                                origin,
                                style = if (useCondensed) condensed else regular,
                                color = colors.onSurfaceVariant,
                            )
                        }
                        if (close) {
                            IconButton(onClick = {
                                if (editing || expanded) collapse() else onCloseTab?.invoke()
                            }) {
                                val label = when {
                                    editing -> "Cancel editing"
                                    expanded -> "Close page controls"
                                    else -> "Close $title"
                                }
                                Icon(Icons.Default.Close, label, Modifier.size(18.dp))
                            }
                        }
                    }
                    if (add) {
                        IconButton(enabled = canAddTab, onClick = requireNotNull(onAddTab)) {
                            Icon(Icons.Filled.Add, "New tab", Modifier.size(21.dp))
                        }
                    }
                    if (star) BookmarkAction(bookmarked, onBookmark)
                    if (scan) GalleryAction(requireNotNull(onScan))
                    if (editing && point != null) CopyAction(onCopy)
                    if (download) SiteDownloadAction {
                        expanded = false
                        focus.clearFocus()
                        onDownload()
                    }
                }
            }
            if (editing) {
                DestinationEditor(
                    draft, address, Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 8.dp),
                ) { if (onSubmit(it)) collapse() }
            }
            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(tween(Motion.Enter, easing = Motion.Arrive)) + fadeIn(tween(Motion.Standard)),
                exit = shrinkVertically(tween(Motion.Exit)) + fadeOut(tween(Motion.Quick)),
            ) { Column {
                // The address above already names a lone tab. A strip would say it twice.
                tabs?.invoke()
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    IconButton(onClick = { collapse(); onHome() }) { Icon(Icons.Default.Home, "Home") }
                    IconButton(enabled = tab.canGoBack, onClick = { collapse(); onBack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
                    }
                    IconButton(enabled = tab.canGoForward, onClick = { collapse(); onForward() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowForward, "Forward")
                    }
                    IconButton(onClick = { collapse(); onReload() }) {
                        if (tab.isLoading) Icon(painterResource(R.drawable.ic_stop), "Stop")
                        else Icon(Icons.Default.Refresh, "Reload")
                    }
                    if (tabs == null && onAddTab != null) {
                        IconButton(enabled = canAddTab, onClick = { collapse(); onAddTab() }) {
                            Icon(Icons.Filled.Add, "New tab")
                        }
                    }
                    if (point != null) CopyAction { collapse(); onCopy() }
                    if (point != null) SiteBrowserAction(origin)
                    BookmarkAction(bookmarked, onBookmark)
                    if (onScan != null) GalleryAction { collapse(); onScan() }
                }
            } }
            HorizontalDivider(color = colors.outlineVariant)
        }
    }
}

private val StartingPoint.icon: Int
    get() = when (name) {
        "YouTube" -> R.drawable.brand_play
        "Instagram" -> R.drawable.brand_instagram
        "TikTok" -> R.drawable.brand_tiktok
        "Facebook" -> R.drawable.brand_facebook
        "X" -> R.drawable.brand_x
        "Vimeo" -> R.drawable.brand_vimeo
        else -> R.drawable.ic_images
    }

@Composable
private fun CopyAction(onCopy: () -> Unit) {
    IconButton(onClick = onCopy) {
        Icon(painterResource(R.drawable.ic_copy_link), "Copy page link")
    }
}

@Composable
internal fun BookmarkAction(bookmarked: Boolean, onBookmark: () -> Unit) {
    IconButton(onClick = onBookmark) {
        AnimatedContent(
            targetState = bookmarked,
            transitionSpec = {
                (scaleIn(spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMedium), initialScale = 0.5f) + fadeIn(tween(Motion.Quick)))
                    .togetherWith(fadeOut(tween(Motion.Quick)))
            },
            label = "bookmark",
        ) { saved ->
            // Shape as well as colour tells the two states apart.
            Icon(
                painterResource(if (saved) R.drawable.ic_star else R.drawable.ic_star_outline),
                if (saved) "Remove bookmark" else "Add bookmark",
                modifier = Modifier.size(22.dp),
                tint = if (saved) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun GalleryAction(onScan: () -> Unit) {
    IconButton(onClick = onScan) {
        Icon(
            painterResource(R.drawable.ic_images), "Scan page images", Modifier.size(20.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun SiteDownloadAction(onDownload: () -> Unit) {
    // This is the one action the whole page is about, and it appears while the user looks at
    // the video. Arrive with a bounce and a single ring, then stay still.
    val pop = remember { Animatable(0.4f) }
    val ring = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        pop.animateTo(1f, spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessMediumLow))
        ring.animateTo(1f, tween(700, easing = Motion.Arrive))
    }
    IconButton(onClick = onDownload) {
        Box(
            Modifier.graphicsLayer { scaleX = pop.value; scaleY = pop.value }
                .drawBehind {
                    if (ring.value > 0f && ring.value < 1f) drawCircle(
                        Color(0xFFFF384E).copy(alpha = 0.55f * (1f - ring.value)),
                        radius = size.minDimension / 2 * (1f + 0.6f * ring.value),
                    )
                }
                .size(34.dp)
                .shadow(5.dp, CircleShape, ambientColor = Color.Red, spotColor = Color.Red)
                .background(Brush.linearGradient(listOf(Color(0xFFFF384E), Color(0xFFD71E31))), CircleShape)
                .border(1.dp, Color.White.copy(alpha = 0.35f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(R.drawable.ic_download), "Download detected media", Modifier.size(18.dp), tint = Color.White)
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
    modifier: Modifier = Modifier,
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
