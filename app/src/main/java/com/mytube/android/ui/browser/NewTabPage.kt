package com.mytube.android.ui.browser

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ripple
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mytube.android.R
import com.mytube.android.data.browser.Bookmark
import com.mytube.android.ui.theme.Motion
import com.mytube.android.ui.theme.pressScale

@Composable
internal fun OpenTabsButton(uiState: BrowserUiState, onSelect: (Long) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val count = uiState.tabs.size
    val label = pluralStringResource(R.plurals.browser_open_tabs, count, count)
    Box {
        IconButton(onClick = { expanded = true }, modifier = Modifier.semantics { contentDescription = label }) {
            Box(
                Modifier.sizeIn(minWidth = 19.dp, minHeight = 19.dp)
                    .border(1.5.dp, MaterialTheme.colorScheme.onSurface, RoundedCornerShape(4.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Text(count.toString(), Modifier.clearAndSetSemantics {}, fontSize = 11.sp,
                    lineHeight = 13.sp, fontWeight = FontWeight.Bold)
            }
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            uiState.tabs.forEachIndexed { index, tab ->
                DropdownMenuItem(
                    modifier = Modifier.semantics { selected = tab.id == uiState.activeTabId },
                    text = {
                        Column {
                            Text("${index + 1}. ${tab.title}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            pageOrigin(tab.url)?.let { OriginText(it, Modifier) }
                        }
                    },
                    onClick = {
                        expanded = false
                        onSelect(tab.id)
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NewTabPage(
    tabId: Long,
    address: String,
    onAddressChanged: (String) -> Unit,
    onGo: () -> Unit,
    onOpenStartingPoint: (String) -> Unit,
    onMessage: (String) -> Unit,
    onPaste: () -> Unit,
    bookmarks: List<Bookmark> = emptyList(),
    onOpenBookmark: (String) -> Unit = {},
) {
    val compact = LocalDensity.current.fontScale > 1.2f
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = if (compact) 8.dp else 32.dp, bottom = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        BrandWordmark()
        if (!compact) {
            Spacer(Modifier.height(5.dp))
            Text(
                stringResource(R.string.browser_intro),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium.copy(letterSpacing = 0.sp),
                textAlign = TextAlign.Center,
            )
        }
        Spacer(Modifier.height(if (compact) 10.dp else 24.dp))
        HomeSearch(tabId, address, onAddressChanged, onGo, onPaste, onMessage)
        Spacer(Modifier.height(if (compact) 8.dp else 21.dp))
        Text(
            stringResource(R.string.browser_starting_points),
            modifier = Modifier.fillMaxWidth().semantics { heading() },
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(if (compact) 6.dp else 11.dp))
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columns = if (maxWidth >= 148.dp + 182.dp * LocalDensity.current.fontScale) 2 else 1
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                maxItemsInEachRow = columns,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(13.dp),
            ) {
                startingPoints.forEach { point ->
                    StartingPointCard(
                        point,
                        modifier = Modifier.weight(1f),
                        onClick = { onOpenStartingPoint(point.url) },
                    )
                }
            }
        }
        if (bookmarks.isNotEmpty()) BookmarkLinks(bookmarks, onOpenBookmark)
    }
}

/** The newest few. The full list, with removal, is in Library. */
@Composable
private fun BookmarkLinks(bookmarks: List<Bookmark>, onOpen: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    Text(
        stringResource(R.string.library_bookmarks),
        Modifier.fillMaxWidth().padding(top = 22.dp, bottom = 10.dp).semantics { heading() },
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
    )
    Column(Modifier.fillMaxWidth().clip(shape).background(colors.surface).border(1.dp, colors.outlineVariant, shape)) {
        bookmarks.take(5).forEachIndexed { index, bookmark ->
            if (index > 0) HorizontalDivider(color = colors.outlineVariant)
            Row(
                Modifier.fillMaxWidth().clickable(role = Role.Button) { onOpen(bookmark.url) }
                    .heightIn(min = 52.dp).padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(painterResource(R.drawable.ic_star), null, Modifier.size(18.dp), tint = colors.primary)
                Column(Modifier.padding(start = 12.dp)) {
                    Text(bookmark.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    pageOrigin(bookmark.url)?.let { OriginText(it.removePrefix("https://")) }
                }
            }
        }
    }
}

private val brandGradient = Brush.linearGradient(listOf(Color(0xFFFA514F), Color(0xFFEA305F)))

@Composable
private fun BrandWordmark() {
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val density = LocalDensity.current
        val size = with(density) { minOf(40.sp.toPx(), (maxWidth - 152.dp).coerceAtLeast(56.dp).toPx() / 3.8f).toSp() }
        AccountShortcut(Modifier.align(Alignment.CenterEnd))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                painterResource(R.drawable.brand_play), null,
                Modifier.size(42.dp, 31.dp).background(brandGradient, RoundedCornerShape(8.dp)),
                tint = Color.White,
            )
            Spacer(Modifier.width(11.dp))
            Text(
                text = buildAnnotatedString {
                    append("My")
                    withStyle(SpanStyle(brush = brandGradient)) { append("Tube") }
                },
                fontWeight = FontWeight.Bold,
                fontSize = size,
                letterSpacing = (-0.8).sp,
                lineHeight = size * 1.2f,
            )
        }
    }
}

@Composable
private fun HomeSearch(
    tabId: Long,
    address: String,
    onAddressChanged: (String) -> Unit,
    onGo: () -> Unit,
    onPaste: () -> Unit,
    onMessage: (String) -> Unit,
) {
    val requester = remember { FocusRequester() }
    val focus = LocalFocusManager.current
    var editing by remember { mutableStateOf(false) }
    val hint = stringResource(R.string.browser_address_hint)
    val unavailable = stringResource(R.string.browser_voice_unavailable)
    val empty = stringResource(R.string.browser_voice_empty)
    var listeningTab by rememberSaveable { mutableStateOf<Long?>(null) }
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val current = listeningTab == tabId
        listeningTab = null
        if (current && result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull { it.isNotBlank() }
            // Dictation fills the field for review. Opening the query still requires Go.
            if (spoken != null) onAddressChanged(spoken) else onMessage(empty)
            requester.requestFocus()
        }
    }
    val submit = {
        focus.clearFocus()
        onGo()
    }
    BackHandler(enabled = editing) { focus.clearFocus() }
    // Empty field: ways to fill it. Filled field: clear it or go. Never all four at once.
    val filled = address.isNotBlank()
    val actions: @Composable () -> Unit = {
        AnimatedContent(
            targetState = filled,
            transitionSpec = {
                (fadeIn(tween(Motion.Standard)) + scaleIn(tween(Motion.Standard), initialScale = 0.8f))
                    .togetherWith(fadeOut(tween(Motion.Quick)))
            },
            contentAlignment = Alignment.CenterEnd,
            label = "search actions",
        ) { hasText -> Row(verticalAlignment = Alignment.CenterVertically) {
            if (!hasText) {
            IconButton(onClick = {
                focus.clearFocus()
                onPaste()
            }) {
                Icon(painterResource(R.drawable.ic_clipboard), stringResource(R.string.browser_paste_link),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = {
                fun fallback() {
                    listeningTab = null
                    onMessage(unavailable)
                    requester.requestFocus()
                }
                listeningTab = tabId
                try {
                    voice.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                    })
                } catch (_: ActivityNotFoundException) {
                    fallback()
                } catch (_: SecurityException) {
                    fallback()
                }
            }) {
                Icon(painterResource(R.drawable.brand_mic), stringResource(R.string.browser_voice),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            } else {
            IconButton(onClick = {
                onAddressChanged("")
                requester.requestFocus()
            }) {
                Icon(Icons.Default.Close, stringResource(R.string.browser_clear_address),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = submit) {
                Box(Modifier.size(40.dp).background(brandGradient, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, stringResource(R.string.content_description_go),
                        tint = Color.White)
                }
            }
            }
        } }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val separateActions = maxWidth < 120.dp + 145.dp * LocalDensity.current.fontScale
        val colors = MaterialTheme.colorScheme
        Column(horizontalAlignment = Alignment.End) {
            OutlinedTextField(
                value = address,
                onValueChange = onAddressChanged,
                modifier = Modifier.fillMaxWidth().focusRequester(requester)
                    .onFocusChanged { editing = it.isFocused }.semantics { contentDescription = hint },
                placeholder = {
                    Text(hint, Modifier.clearAndSetSemantics {}, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        letterSpacing = 0.sp)
                },
                colors = OutlinedTextFieldDefaults.colors(
                    unfocusedContainerColor = colors.surface,
                    focusedContainerColor = colors.surface,
                    unfocusedBorderColor = colors.onSurface.copy(alpha = 0.18f),
                ),
                shape = CircleShape,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { submit() }),
                trailingIcon = if (separateActions) null else actions,
            )
            if (separateActions) actions()
        }
    }
}

private data class LinkArt(val icon: Int, val gradient: Brush)

private val linkArt = mapOf(
    "YouTube" to LinkArt(R.drawable.brand_youtube, Brush.linearGradient(
        listOf(Color(0xFF50121A), Color(0xFF651319), Color(0xFF921719)))),
    "Instagram" to LinkArt(R.drawable.brand_instagram, Brush.linearGradient(
        listOf(Color(0xFF4B53B9), Color(0xFFA73289), Color(0xFFC02C63)))),
    "TikTok" to LinkArt(R.drawable.brand_tiktok, Brush.linearGradient(
        listOf(Color(0xFF0E3539), Color(0xFF0B0B12), Color(0xFF4A0E20)))),
    "X" to LinkArt(R.drawable.brand_x, Brush.linearGradient(
        listOf(Color(0xFF09090B), Color(0xFF26252B), Color(0xFF17161C)))),
    "Vimeo" to LinkArt(R.drawable.brand_vimeo, Brush.horizontalGradient(
        listOf(Color(0xFF176180), Color(0xFF0D7494), Color(0xFF107899)))),
    "Facebook" to LinkArt(R.drawable.brand_facebook, Brush.linearGradient(
        listOf(Color(0xFF204693), Color(0xFF155EBF)))),
)

@Composable
private fun StartingPointCard(point: StartingPoint, modifier: Modifier, onClick: () -> Unit) {
    val art = linkArt.getValue(point.name)
    val shape = RoundedCornerShape(12.dp)
    // Keep the warm highlight mostly under the icon, leaving both labels on the darker gradient.
    val highlight = if (art.icon == R.drawable.brand_instagram) {
        Modifier.drawWithCache {
            val glow = Brush.radialGradient(
                0f to Color(0xFFFFAD4A),
                0.38f to Color(0xDDC53542),
                1f to Color.Transparent,
                center = Offset(34.dp.toPx(), size.height + 18.dp.toPx()),
                radius = 94.dp.toPx(),
            )
            onDrawBehind { drawRect(glow) }
        }
    } else Modifier
    val touches = remember { MutableInteractionSource() }
    Row(
        modifier = modifier.pressScale(touches).heightIn(min = 73.dp)
            .clip(shape).background(art.gradient).then(highlight)
            .border(1.dp, Color.White.copy(alpha = 0.18f), shape)
            .clickable(touches, ripple(color = Color.White), role = Role.Button, onClick = onClick)
            .padding(horizontal = 15.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(painterResource(art.icon), contentDescription = null, modifier = Modifier.size(36.dp))
        Spacer(Modifier.width(10.dp))
        Column {
            Text(point.name, color = Color.White, fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.bodyLarge.copy(letterSpacing = 0.sp, lineHeight = 22.sp))
            Text(point.capabilities, color = Color.White,
                style = MaterialTheme.typography.bodySmall.copy(letterSpacing = 0.sp))
        }
    }
}
