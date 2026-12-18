package com.mytube.android.ui.downloads

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.mytube.android.R
import com.mytube.android.data.download.DownloadFormatPreset

@Composable
internal fun CopiedLinkBar(format: DownloadFormatPreset, onDownload: () -> Unit, onDismiss: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(
        Modifier.fillMaxWidth().background(colors.primaryContainer, MaterialTheme.shapes.medium)
            .padding(start = 16.dp, top = 6.dp, bottom = 6.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        val stacked = maxWidth < 310.dp * LocalDensity.current.fontScale
        val download = @Composable {
            Button(
                modifier = Modifier.heightIn(min = 48.dp),
                onClick = onDownload,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            ) {
                Text(stringResource(R.string.download_copied_link))
            }
        }
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        stringResource(R.string.clipboard_prompt),
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.onPrimaryContainer,
                    )
                    Text(format.displayName, style = MaterialTheme.typography.bodySmall, color = colors.onPrimaryContainer)
                }
                if (!stacked) download()
                IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Default.Close, stringResource(R.string.dismiss_suggestion), Modifier.size(20.dp), colors.onPrimaryContainer)
                }
            }
            if (stacked) download()
        }
    }
}
