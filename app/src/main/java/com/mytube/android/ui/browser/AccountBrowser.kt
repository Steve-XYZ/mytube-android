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
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.mytube.android.R
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun webIntent(url: String) = Intent(Intent.ACTION_VIEW, Uri.parse(url))
    .addCategory(Intent.CATEGORY_BROWSABLE)

// Never substitute another browser if the selected package disappears while the list is open.
internal fun browserCandidates(packages: List<String>, preferred: String?, selected: String?): List<String> =
    when {
        selected != null -> listOfNotNull(selected.takeIf { it in packages })
        preferred != null && preferred in packages -> listOf(preferred)
        else -> packages.distinct()
    }

private data class BrowserOption(val packageName: String, val label: String?)

// The probe is only used by PackageManager. Never resolve a site-specific app link.
@Suppress("DEPRECATION")
private fun browsers(context: Context, origin: String, selected: String?): List<BrowserOption> {
    if (pageOrigin(origin) != origin) return emptyList()
    val pm = context.packageManager
    val probe = webIntent("https://browser.invalid/")
    val flags = PackageManager.MATCH_DEFAULT_ONLY or PackageManager.GET_RESOLVED_FILTER
    val handlers = pm.queryIntentActivities(probe, flags)
        .filter { it.filter?.countDataAuthorities() == 0 && it.activityInfo.exported }
        .associateBy { it.activityInfo.packageName }
    val preferred = if (selected == null && handlers.size > 1) {
        pm.resolveActivity(probe, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
    } else null
    val packages = browserCandidates(handlers.keys.toList(), preferred, selected)
    return packages.map { name ->
        // Load labels only when a choice is necessary. Always show the package separately.
        val label = if (packages.size > 1) {
            handlers.getValue(name).activityInfo.applicationInfo.loadLabel(pm).toString()
                .take(64).filterNot { it.isISOControl() || it.category == CharCategory.FORMAT }
                .trim().takeIf { it.isNotBlank() && it != name }
        } else null
        BrowserOption(name, label)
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
    var pending by remember(origin) { mutableStateOf<Job?>(null) }
    var options by remember(origin) { mutableStateOf(emptyList<BrowserOption>()) }
    var problem by remember(origin) { mutableStateOf<Int?>(null) }
    fun stopLookup() {
        pending?.cancel()
        pending = null
    }
    LifecycleResumeEffect(origin) {
        onPauseOrDispose { stopLookup() }
    }
    fun cancel() {
        stopLookup()
        onDismiss()
    }
    fun open(selected: String? = null) {
        if (pending != null || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        problem = null
        // A fast lookup can complete inline on an immediate dispatcher. Publish the
        // job first so its finally block can never be overwritten by a completed job.
        val lookup = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val result = withContext(Dispatchers.IO) { browsers(context, origin, selected) }
                if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@launch
                val browser = result.singleOrNull()
                if (browser == null) {
                    options = result
                    if (result.isEmpty()) {
                        problem = if (selected == null) R.string.account_error else R.string.account_lost
                    }
                } else {
                    context.startActivity(webIntent("$origin/").setPackage(browser.packageName))
                    onDismiss()
                }
            } catch (_: ActivityNotFoundException) {
                problem = R.string.account_lost
            } catch (_: SecurityException) {
                problem = R.string.account_lost
            } finally {
                if (isActive) {
                    if (problem != null) options = emptyList()
                    pending = null
                }
            }
        }
        pending = lookup
        lookup.start()
    }
    val choosing = options.isNotEmpty()
    Dialog(onDismissRequest = ::cancel) {
        Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    stringResource(if (choosing) R.string.account_choose else R.string.account_title),
                    Modifier.semantics { heading() },
                    style = MaterialTheme.typography.headlineSmall,
                )
                Text(origin, style = MaterialTheme.typography.titleSmall)
                if (choosing) {
                    for (option in options) {
                        OutlinedButton(
                            onClick = { open(option.packageName) },
                            enabled = pending == null,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            shape = MaterialTheme.shapes.medium,
                            contentPadding = PaddingValues(12.dp),
                        ) {
                            Column(Modifier.fillMaxWidth()) {
                                option.label?.let { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                                Text(option.packageName, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                } else Text(
                    stringResource(if (origin == GOOGLE_ORIGIN) R.string.account_explanation else R.string.account_site_explanation),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                problem?.let { message ->
                    Text(
                        stringResource(message),
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium,
                    )
                }
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = ::cancel, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.action_cancel))
                    }
                    if (!choosing) Button(
                        onClick = { open() },
                        enabled = pending == null,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(if (pending != null) R.string.account_opening else R.string.account_open))
                    }
                }
            }
        }
    }
}
