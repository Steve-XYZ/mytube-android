package com.mytube.android.download

import android.app.ActivityManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.mytube.android.MainActivity
import com.mytube.android.R

/** Says how a download ended when nobody is looking at the app. The open app shows it itself. */
internal object FinishedNotifier {
    private const val ChannelId = "finished_downloads"

    fun saved(context: Context, id: String, title: String) =
        post(context, id, R.string.notify_saved, title, android.R.drawable.stat_sys_download_done, MainActivity.OpenLibrary)

    fun failed(context: Context, id: String, title: String) =
        post(context, id, R.string.notify_failed, title, android.R.drawable.stat_notify_error, MainActivity.OpenDownloads)

    /** Every download notification lands on the screen that shows the download. */
    fun openApp(context: Context, action: String): PendingIntent = PendingIntent.getActivity(
        context,
        action.hashCode(),
        Intent(context, MainActivity::class.java).setAction(action).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP,
        ),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun post(context: Context, id: String, heading: Int, title: String, icon: Int, action: String) {
        val process = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(process)
        // A visible activity is more important than the foreground service doing the work.
        if (process.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND) return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                ChannelId, context.getString(R.string.notify_channel), NotificationManager.IMPORTANCE_DEFAULT,
            ),
        )
        // Android drops this silently when the user has not allowed notifications.
        manager.notify(
            id, 1,
            NotificationCompat.Builder(context, ChannelId)
                .setSmallIcon(icon)
                .setContentTitle(context.getString(heading))
                .setContentText(title)
                .setContentIntent(openApp(context, action))
                .setAutoCancel(true)
                .build(),
        )
    }
}
