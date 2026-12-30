package com.mytube.android.ui.settings

import android.os.Build
import android.os.Environment
import android.text.format.Formatter
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.mytube.android.R
import com.mytube.android.data.download.DownloadFormatPreset
import com.mytube.android.ui.browser.AccountLinks
import com.mytube.android.ui.theme.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SettingsScreen(
    suggestCopiedLinks: Boolean,
    onSuggestCopiedLinksChanged: (Boolean) -> Unit,
    themeMode: ThemeMode,
    blockThirdPartyCookies: Boolean,
    saveBrowsingHistory: Boolean,
    detectPageImages: Boolean,
    defaultDownloadFormat: DownloadFormatPreset,
    onThemeModeSelected: (ThemeMode) -> Unit,
    onBlockThirdPartyCookiesChanged: (Boolean) -> Unit,
    onSaveBrowsingHistoryChanged: (Boolean) -> Unit,
    onDetectPageImagesChanged: (Boolean) -> Unit,
    onDefaultDownloadFormatSelected: (DownloadFormatPreset) -> Unit,
    reselected: Flow<*> = emptyFlow<Unit>(),
) {
    val colors = MaterialTheme.colorScheme
    val scroll = rememberScrollState()
    // A drag cancels the scroll. In its own coroutine, that does not stop the collecting.
    LaunchedEffect(Unit) { reselected.collect { launch { scroll.animateScrollTo(0) } } }
    Column(Modifier.fillMaxSize().background(colors.background)) {
        Box(
            modifier = Modifier.fillMaxWidth().background(colors.surface)
                .heightIn(min = 53.dp).padding(horizontal = 16.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(
                text = stringResource(R.string.settings_title),
                modifier = Modifier.semantics { heading() },
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                lineHeight = 30.sp,
            )
        }
        HorizontalDivider(color = colors.onSurface.copy(alpha = 0.1f))
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(scroll)
                .padding(horizontal = 16.dp, vertical = 17.dp),
            verticalArrangement = Arrangement.spacedBy(17.dp),
        ) {
            SettingsCard(
                title = stringResource(R.string.settings_appearance),
                icon = { PaletteIcon() },
            ) {
                if (LocalDensity.current.fontScale > 1.2f) {
                    // Three labels side by side get cut off once text is enlarged.
                    Column(Modifier.selectableGroup().padding(top = 8.dp, bottom = 8.dp)) {
                        ThemeMode.entries.forEach { mode ->
                            SettingsChoice(stringResource(mode.label), themeMode == mode) { onThemeModeSelected(mode) }
                        }
                    }
                } else SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 14.dp)) {
                    ThemeMode.entries.forEachIndexed { index, mode ->
                        SegmentedButton(
                            selected = themeMode == mode,
                            onClick = { onThemeModeSelected(mode) },
                            shape = SegmentedButtonDefaults.itemShape(index, ThemeMode.entries.size),
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text(stringResource(mode.label), maxLines = 1)
                        }
                    }
                }
            }
            SettingsCard(
                title = stringResource(R.string.settings_downloads),
                icon = {
                    Icon(
                        painterResource(R.drawable.ic_download), null,
                        modifier = Modifier.size(20.dp), tint = colors.onSurfaceVariant,
                    )
                },
            ) {
                Text(
                    text = stringResource(R.string.settings_format_label),
                    modifier = Modifier.padding(start = 27.dp, top = 1.dp),
                    fontSize = 14.sp,
                    lineHeight = 19.sp,
                    color = colors.onSurfaceVariant,
                )
                Column(Modifier.selectableGroup().padding(top = 8.dp)) {
                    DownloadFormatPreset.entries.filter(DownloadFormatPreset::userSelectable).forEach { format ->
                        SettingsChoice(format.displayName, defaultDownloadFormat == format) {
                            onDefaultDownloadFormatSelected(format)
                        }
                    }
                }
                StorageMeter()
            }
            SettingsCard(
                title = stringResource(R.string.settings_browsing),
                icon = {
                    Icon(
                        painterResource(R.drawable.ic_globe), null,
                        modifier = Modifier.size(20.dp), tint = colors.onSurfaceVariant,
                    )
                },
            ) {
                Column(Modifier.padding(top = 6.dp, bottom = 10.dp)) {
                    if (Build.VERSION.SDK_INT >= 31) {
                        SettingSwitch(
                            title = stringResource(R.string.suggest_copied_links),
                            summary = stringResource(R.string.suggest_copied_links_summary),
                            checked = suggestCopiedLinks,
                            onCheckedChange = onSuggestCopiedLinksChanged,
                        )
                    }
                    SettingSwitch(
                        title = stringResource(R.string.settings_detect_page_images),
                        summary = stringResource(R.string.settings_gallery_hint),
                        fullSummary = stringResource(R.string.settings_detect_page_images_summary),
                        checked = detectPageImages,
                        onCheckedChange = onDetectPageImagesChanged,
                    )
                }
            }
            SettingsCard(
                title = stringResource(R.string.account_settings),
                icon = { Icon(Icons.Filled.AccountCircle, null, Modifier.size(20.dp), tint = colors.onSurfaceVariant) },
            ) {
                AccountLinks()
            }
            SettingsCard(
                title = stringResource(R.string.settings_privacy),
                icon = {
                    Icon(
                        Icons.Filled.Lock, null,
                        modifier = Modifier.size(18.dp), tint = colors.onSurfaceVariant,
                    )
                },
            ) {
                Column(Modifier.padding(top = 6.dp, bottom = 10.dp)) {
                    SettingSwitch(
                        title = stringResource(R.string.settings_save_history),
                        summary = stringResource(R.string.settings_save_history_summary),
                        checked = saveBrowsingHistory,
                        onCheckedChange = onSaveBrowsingHistoryChanged,
                    )
                    SettingSwitch(
                        title = stringResource(R.string.settings_block_third_party_cookies),
                        summary = stringResource(R.string.account_cookie_hint),
                        checked = blockThirdPartyCookies,
                        onCheckedChange = onBlockThirdPartyCookiesChanged,
                    )
                }
            }
        }
    }
}

private val ThemeMode.label: Int
    get() = when (this) {
        ThemeMode.System -> R.string.theme_system
        ThemeMode.Light -> R.string.theme_light
        ThemeMode.Dark -> R.string.theme_dark
    }

private val settingsAccent: Color
    @Composable get() = if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) {
        Color(0xFFF04563)
    } else {
        MaterialTheme.colorScheme.primary
    }

@Composable
private fun SettingsCard(
    title: String,
    icon: @Composable () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(13.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)),
    ) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) { icon() }
                Text(
                    text = title,
                    modifier = Modifier.semantics { heading() },
                    fontSize = 16.sp,
                    lineHeight = 22.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            content()
        }
    }
}

@Composable
private fun PaletteIcon() {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    val surface = MaterialTheme.colorScheme.surface
    Canvas(Modifier.size(20.dp)) {
        val unit = size.width / 20
        drawCircle(color, radius = unit * 8.5f)
        drawCircle(surface, radius = unit * 5, center = Offset(unit * 15, unit * 15))
        for ((x, y) in listOf(5 to 10, 7 to 6, 11 to 5, 15 to 8)) {
            drawCircle(surface, radius = unit * 1.3f, center = Offset(unit * x, unit * y))
        }
    }
}

@Composable
private fun SettingsChoice(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth()
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        RadioButton(
            selected = selected,
            onClick = null,
            modifier = Modifier.size(20.dp).scale(0.9f),
            colors = RadioButtonDefaults.colors(
                selectedColor = settingsAccent,
                unselectedColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
            ),
        )
        Text(text = label, fontSize = 15.sp, lineHeight = 20.sp, letterSpacing = 0.sp)
    }
}

@Composable
private fun SettingSwitch(
    title: String,
    summary: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    fullSummary: String = summary,
) {
    Row(
        modifier = Modifier.fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
            .heightIn(min = 48.dp).padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(text = title, fontSize = 15.sp, lineHeight = 20.sp, letterSpacing = 0.sp)
            Text(
                text = summary,
                modifier = Modifier.clearAndSetSemantics { contentDescription = fullSummary },
                fontSize = 12.sp,
                lineHeight = 17.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = null,
            modifier = Modifier.width(44.dp).wrapContentWidth(unbounded = true).scale(0.84f),
            colors = SwitchDefaults.colors(checkedTrackColor = settingsAccent, checkedThumbColor = Color.White),
        )
    }
}

private sealed interface StorageUsage {
    data object Loading : StorageUsage
    data object Unavailable : StorageUsage
    data class Reading(val used: Long, val total: Long) : StorageUsage
}

@Suppress("DEPRECATION") // The primary public Downloads volume on all supported Android versions.
private fun readStorageUsage(): StorageUsage {
    return try {
        val volume = Environment.getExternalStorageDirectory()
        val total = volume.totalSpace
        if (total > 0) {
            StorageUsage.Reading(total - volume.freeSpace.coerceIn(0, total), total)
        } else {
            StorageUsage.Unavailable
        }
    } catch (_: SecurityException) {
        StorageUsage.Unavailable
    }
}

@Composable
private fun StorageMeter() {
    val owner = LocalLifecycleOwner.current
    val context = LocalContext.current
    val usage by produceState<StorageUsage>(StorageUsage.Loading, owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                value = withContext(Dispatchers.IO) { readStorageUsage() }
                delay(30_000)
            }
        }
    }
    val reading = usage
    val label = when (reading) {
        StorageUsage.Loading -> stringResource(R.string.settings_storage_loading)
        StorageUsage.Unavailable -> stringResource(R.string.settings_storage_unavailable)
        is StorageUsage.Reading -> stringResource(
            R.string.settings_storage_usage,
            Formatter.formatShortFileSize(context, reading.used),
            Formatter.formatShortFileSize(context, reading.total),
        )
    }
    val location = stringResource(R.string.settings_download_location)
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.padding(top = 10.dp, bottom = 15.dp)) {
        Text(
            text = stringResource(
                R.string.settings_storage_location,
                Environment.DIRECTORY_DOWNLOADS,
                stringResource(R.string.download_directory),
            ),
            modifier = Modifier.clearAndSetSemantics { contentDescription = location },
            color = color,
            fontSize = 12.sp,
            lineHeight = 16.sp,
        )
        if (reading is StorageUsage.Reading) {
            val fraction = reading.used.toFloat() / reading.total
            Box(
                Modifier.padding(top = 7.dp).fillMaxWidth().height(8.dp)
                    .progressSemantics(fraction)
                    .clip(RoundedCornerShape(4.dp))
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)),
            ) {
                Box(Modifier.fillMaxWidth(fraction).height(8.dp).background(settingsAccent, RoundedCornerShape(4.dp)))
            }
        } else {
            Box(Modifier.height(15.dp))
        }
        Text(
            text = label,
            modifier = Modifier.padding(top = 6.dp),
            color = color,
            fontSize = 12.sp,
            lineHeight = 16.sp,
        )
    }
}
