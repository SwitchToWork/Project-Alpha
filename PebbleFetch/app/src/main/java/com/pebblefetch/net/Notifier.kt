package com.pebblefetch.net

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.pebblefetch.MainActivity
import com.pebblefetch.R

/**
 * The notifications the app posts: one ongoing row while files download, and one row per finished
 * or failed file.
 *
 * They are the only surface the app has while it is in the background, so they carry the same words
 * the screens do — a file name, a percentage, a speed — rather than a bare "Downloading…".
 */
object Notifier {
    const val CH_FETCH = "fetch"
    const val CH_DONE = "done"
    const val ID_ONGOING = 1001
    private const val ID_DONE_BASE = 2000

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(CH_FETCH, "Downloads", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Progress while a file downloads."
                setShowBadge(false)
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(CH_DONE, "Finished", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "A file finished downloading, or could not be downloaded."
            },
        )
    }

    private fun openApp(context: Context): PendingIntent {
        val intent =
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
        return PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    /** The single row that stays up while anything is moving. */
    fun ongoing(
        context: Context,
        title: String,
        text: String,
        progress: Int?,
    ): Notification {
        val builder =
            NotificationCompat.Builder(context, CH_FETCH)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle(title)
                .setContentText(text)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(openApp(context))
                .setPriority(NotificationCompat.PRIORITY_LOW)
        if (progress != null) {
            builder.setProgress(100, progress.coerceIn(0, 100), false)
        } else {
            builder.setProgress(0, 0, true)
        }
        return builder.build()
    }

    fun postOngoing(
        context: Context,
        title: String,
        text: String,
        progress: Int?,
    ) {
        if (!allowed(context)) return
        runCatching {
            NotificationManagerCompat.from(context).notify(ID_ONGOING, ongoing(context, title, text, progress))
        }
    }

    /** A finished download: the notification opens the saved file. */
    fun downloadFinished(
        context: Context,
        name: String,
        uri: Uri,
    ) {
        if (!allowed(context)) return
        val open =
            if (uri.scheme == "content") {
                PendingIntent.getActivity(
                    context,
                    uri.hashCode(),
                    Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, context.contentResolver.getType(uri) ?: "*/*")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                    },
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
            } else {
                openApp(context)
            }
        val notification =
            NotificationCompat.Builder(context, CH_DONE)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle(name)
                .setContentText("Saved to Downloads/PebbleFetch")
                .setAutoCancel(true)
                .setContentIntent(open)
                .build()
        runCatching {
            NotificationManagerCompat.from(context).notify(ID_DONE_BASE + (name.hashCode() and 0xFF), notification)
        }
    }

    /** A failed download, said in one line with the reason the site gave. */
    fun failed(
        context: Context,
        name: String,
        reason: String,
    ) {
        if (!allowed(context)) return
        val notification =
            NotificationCompat.Builder(context, CH_DONE)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle(name)
                .setContentText(reason)
                .setStyle(NotificationCompat.BigTextStyle().bigText(reason))
                .setAutoCancel(true)
                .setContentIntent(openApp(context))
                .build()
        runCatching {
            NotificationManagerCompat.from(context).notify(ID_DONE_BASE + (name.hashCode() and 0xFF), notification)
        }
    }

    /** A finished .zip that has just been unpacked next to itself. */
    fun extracted(
        context: Context,
        name: String,
        count: Int,
    ) {
        if (!allowed(context)) return
        val notification =
            NotificationCompat.Builder(context, CH_DONE)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle(name)
                .setContentText("Unpacked into $count files")
                .setAutoCancel(true)
                .setContentIntent(openApp(context))
                .build()
        runCatching {
            NotificationManagerCompat.from(context).notify(ID_DONE_BASE + ((name + "unzip").hashCode() and 0xFF), notification)
        }
    }

    fun cancelOngoing(context: Context) {
        runCatching { NotificationManagerCompat.from(context).cancel(ID_ONGOING) }
    }

    /** Notifications are refused on Android 13 and up until the user allows them. */
    private fun allowed(context: Context): Boolean = NotificationManagerCompat.from(context).areNotificationsEnabled()
}
