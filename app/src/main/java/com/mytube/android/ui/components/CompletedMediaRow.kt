package com.mytube.android.ui.components

import android.text.format.DateUtils
import android.text.format.Formatter
import android.icu.text.MeasureFormat
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mytube.android.R
import com.mytube.android.data.download.DownloadFormatPreset
import com.mytube.android.data.download.DownloadTask
import java.text.DateFormat
import java.util.Date

@Composable
internal fun CompletedMediaRow(
    task: DownloadTask,
    library: Boolean,
    onOpen: () -> Unit,
    onRemove: () -> Unit,
    onShare: () -> Unit,
    onOpenSource: () -> Unit,
) {
    val image = task.formatPreset == DownloadFormatPreset.ImageOriginal || task.outputMimeType?.startsWith("image/") == true
    val audio = task.formatPreset.audioOnly || task.outputMimeType?.startsWith("audio/") == true
    val open = if (image) R.string.downloads_open else R.string.play_download
    val preview = mediaPreview(task)
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val size = remember(preview.bytes, locale) {
        preview.bytes?.let {
            // Android switches to GB above 900 MB. Keep whole MB up to the decimal boundary.
            if (it in 900_000_000L until 1_000_000_000L) {
                MeasureFormat.getInstance(locale, MeasureFormat.FormatWidth.SHORT)
                    .format(Measure(it / 1_000_000L, MeasureUnit.MEGABYTE))
            } else Formatter.formatShortFileSize(context, it)
        }
    }
    val extension = task.fileName?.substringAfterLast('.', "")?.takeIf { it.length in 1..5 }?.uppercase()
    val label = when {
        image && extension != null -> stringResource(R.string.picture_file_type, extension)
        audio && extension != null -> stringResource(R.string.audio_file_type, extension)
        else -> task.formatPreset.displayName
    }
    // Show the actual name assigned by storage when it differs, including
    // duplicate-name suffixes. Library searches match that exact name.
    val savedAs = task.fileName?.takeIf {
        (image || audio) && !it.equals(task.title, true) && !it.substringBeforeLast('.').equals(task.title, true)
    }
    val date = remember(library, task.updatedAt, LocalConfiguration.current.locales) {
        if (library) DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(task.updatedAt)).replace(' ', '\u00a0') else null
    }
    val tag = if (library) {
        preview.durationMs?.let { DateUtils.formatElapsedTime(it / 1000) }
    } else {
        preview.resolution?.let { "${it}p" } ?: extension
    }
    BoxWithConstraints(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(
        role = Role.Button, onClickLabel = stringResource(open), onClick = onOpen,
    )) {
        val large = LocalDensity.current.fontScale > 1.25f
        val width = minOf(128.dp, maxWidth * if (large) 0.29f else 0.355f)
        // At large text sizes the badge would cover the play symbol, so the caption takes over.
        val fitsBadge = !large && width >= (16.dp + 8.dp * (tag?.length ?: 0) * LocalDensity.current.fontScale)
        val caption = listOfNotNull(
            label, date, size?.replace(' ', '\u00a0')?.takeIf { library },
            // "Audio · MP3" already names its type, and so does a badge.
            extension?.takeUnless { it in label || (fitsBadge && it == tag) },
        ).joinToString("\u00a0· ")
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.width(width).aspectRatio(128f / 76).clip(RoundedCornerShape(10.dp))
                    .background(colors.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                val bitmap = preview.thumbnail
                when {
                    bitmap != null -> {
                        Image(bitmap.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        // The whole row plays. This says so without a second button.
                        if (!image) Icon(
                            Icons.Default.PlayArrow, null,
                            Modifier.size(32.dp).background(Color.Black.copy(alpha = .55f), CircleShape).padding(5.dp),
                            tint = Color.White,
                        )
                    }
                    image -> Icon(painterResource(R.drawable.ic_images), null, tint = colors.onSurfaceVariant)
                    audio ->
                        Icon(painterResource(R.drawable.ic_audio), null, Modifier.size(28.dp), colors.onSurfaceVariant)
                    else -> Icon(Icons.Default.PlayArrow, null, Modifier.size(32.dp), colors.onSurfaceVariant)
                }
                if (!tag.isNullOrEmpty() && fitsBadge) {
                    Text(
                        tag,
                        Modifier.align(if (library) Alignment.BottomEnd else Alignment.TopEnd)
                            .padding(4.dp).background(Color.Black.copy(alpha = .78f), RoundedCornerShape(4.dp))
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                        color = Color.White, fontSize = 12.sp, lineHeight = 15.sp,
                        fontWeight = FontWeight.Medium, letterSpacing = 0.sp,
                    )
                }
            }
            Column(Modifier.weight(1f)) {
                Text(
                    task.title, fontSize = 15.sp, lineHeight = 19.sp, letterSpacing = 0.sp,
                    maxLines = 3, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium,
                )
                if (savedAs != null) {
                    Text(
                        savedAs, maxLines = 1, overflow = TextOverflow.StartEllipsis,
                        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                    )
                }
                if (!library) {
                    val dark = colors.background.luminance() < .5f
                    Text(
                        listOfNotNull(stringResource(R.string.downloads_completed), size).joinToString(" · "),
                        Modifier.padding(top = 3.dp)
                            .background(if (dark) Color(0xFF0C3023) else Color(0xFFD3F6DD), RoundedCornerShape(4.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                        color = if (dark) Color(0xFF96EDB9) else Color(0xFF11502C),
                        fontSize = 13.sp, lineHeight = 16.sp, letterSpacing = 0.sp,
                    )
                }
                val preset = task.formatPreset
                val hasVideoBadge = preview.resolution != null && preset != DownloadFormatPreset.BestVideo
                if (library || !fitsBadge || !hasVideoBadge) {
                    Text(
                        if (!fitsBadge && tag != null && tag != extension) "$caption · $tag" else caption,
                        Modifier.padding(top = 3.dp), color = colors.onSurfaceVariant,
                        fontSize = 13.sp, lineHeight = 16.sp, letterSpacing = 0.sp,
                    )
                }
            }
            MediaMenu(
                title = task.title,
                removeDescription = stringResource(
                    if (library) R.string.library_remove_download else R.string.downloads_remove, task.title,
                ),
                onShare = onShare,
                onOpenSource = onOpenSource,
                onRemove = onRemove,
            )
        }
    }
}
