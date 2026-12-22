package com.mytube.android.ui.downloads

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat

/** A permission result belongs to just the form which requested it. Never restore a pending submit. */
@Composable
internal fun <T : Any> downloadPermissionGate(
    onDenied: (request: T) -> Unit,
    onReady: (request: T, notificationsDisabled: Boolean) -> Unit,
): (T) -> Unit {
    val context = LocalContext.current
    var pending by remember { mutableStateOf<T?>(null) }
    fun missingPermission(): String? {
        val permission = when {
            Build.VERSION.SDK_INT <= Build.VERSION_CODES.P -> Manifest.permission.WRITE_EXTERNAL_STORAGE
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> Manifest.permission.POST_NOTIFICATIONS
            else -> return null
        }
        return permission.takeUnless {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        val request = pending
        pending = null
        // Recheck the actual grant, including when the prompt was cancelled.
        if (request != null) {
            when (missingPermission()) {
                Manifest.permission.WRITE_EXTERNAL_STORAGE -> onDenied(request)
                else -> onReady(request, missingPermission() != null)
            }
        }
    }
    return { request ->
        if (pending == null) {
            val permission = missingPermission()
            if (permission == null) {
                onReady(request, false)
            } else {
                pending = request
                launcher.launch(permission)
            }
        }
    }
}
