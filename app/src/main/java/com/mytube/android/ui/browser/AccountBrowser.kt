package com.mytube.android.ui.browser

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.mytube.android.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun webIntent(url: String) = Intent(Intent.ACTION_VIEW, Uri.parse(url))
    .addCategory(Intent.CATEGORY_BROWSABLE)

// Resolve a generic browser, not a verified deep link into e.g. the native YouTube app.
// The probe is only used by PackageManager. Restrict even the chooser to browser packages.
@Suppress("DEPRECATION")
internal fun browserIntent(context: Context, origin: String): Intent? {
    if (pageOrigin(origin) != origin) return null
    val pm = context.packageManager
    val probe = webIntent("https://browser.invalid/")
    val flags = PackageManager.MATCH_DEFAULT_ONLY or PackageManager.GET_RESOLVED_FILTER
    val packages = pm.queryIntentActivities(probe, flags)
        .filter { it.filter?.countDataAuthorities() == 0 && it.activityInfo.exported }
        .map { it.activityInfo.packageName }
        .distinct()
    if (packages.isEmpty()) return null
    fun targeted(name: String) = webIntent("$origin/").setPackage(name)
    if (packages.size == 1) return targeted(packages.first())
    val preferred = pm.resolveActivity(probe, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
    if (preferred != null && preferred in packages) return targeted(preferred)
    return Intent.createChooser(targeted(packages.first()), null)
        .putExtra(Intent.EXTRA_INITIAL_INTENTS, packages.drop(1).map(::targeted).toTypedArray())
}

private suspend fun launchBrowser(context: Context, origin: String, lifecycle: Lifecycle): Boolean {
    return try {
        val intent = withContext(Dispatchers.IO) { browserIntent(context, origin) } ?: return false
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return false
        context.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}

@Composable
internal fun AccountShortcut(modifier: Modifier = Modifier) {
    var show by remember { mutableStateOf(false) }
    IconButton(onClick = { show = true }, modifier = modifier) {
        Icon(
            Icons.Default.AccountCircle, stringResource(R.string.account_google),
            modifier = Modifier.size(28.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (show) BrowserConsent(GOOGLE_ORIGIN) { show = false }
}

@Composable
internal fun AccountLinks() {
    var target by remember { mutableStateOf<String?>(null) }
    Text(
        stringResource(R.string.account_summary), Modifier.padding(top = 8.dp),
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    FlowRow(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        TextButton(onClick = { target = GOOGLE_ORIGIN }, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(stringResource(R.string.account_google))
        }
        TextButton(onClick = { target = YOUTUBE_ORIGIN }, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(stringResource(R.string.account_youtube))
        }
    }
    target?.let { BrowserConsent(it) { target = null } }
}

@Composable
internal fun SiteBrowserAction(origin: String) {
    var show by remember(origin) { mutableStateOf(false) }
    IconButton(onClick = { show = true }) {
        Icon(painterResource(R.drawable.ic_globe), stringResource(R.string.account_site), Modifier.size(21.dp))
    }
    if (show) BrowserConsent(origin) { show = false }
}

@Composable
internal fun CompactPageActions(origin: String, bookmarked: Boolean, onBookmark: () -> Unit) {
    var menu by remember(origin) { mutableStateOf(false) }
    var show by remember(origin) { mutableStateOf(false) }
    Box {
        IconButton(onClick = { menu = true }) {
            Icon(Icons.Default.MoreVert, stringResource(R.string.account_more))
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.account_site)) },
                onClick = { menu = false; show = true },
            )
            DropdownMenuItem(
                text = { Text(if (bookmarked) "Remove bookmark" else "Add bookmark") },
                onClick = { menu = false; onBookmark() },
            )
        }
    }
    if (show) BrowserConsent(origin) { show = false }
}

@Composable
internal fun BrowserConsent(origin: String, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var opening by remember(origin) { mutableStateOf(false) }
    var failed by remember(origin) { mutableStateOf(false) }
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    stringResource(R.string.account_title), Modifier.semantics { heading() },
                    style = MaterialTheme.typography.headlineSmall,
                )
                Text(origin, style = MaterialTheme.typography.titleMedium)
                Text(
                    stringResource(if (origin == GOOGLE_ORIGIN) R.string.account_explanation else R.string.account_site_explanation),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (failed) Text(
                    stringResource(R.string.account_error),
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium,
                )
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.action_cancel))
                    }
                    Button(
                        enabled = !opening, modifier = Modifier.heightIn(min = 48.dp),
                        onClick = {
                            if (!opening) {
                                opening = true
                                scope.launch {
                                    if (launchBrowser(context, origin, lifecycle)) onDismiss() else {
                                        opening = false
                                        failed = true
                                    }
                                }
                            }
                        },
                    ) {
                        Text(stringResource(if (opening) R.string.account_opening else R.string.account_open))
                    }
                }
            }
        }
    }
}
