package com.pebblefetch.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import androidx.core.content.ContextCompat
import com.pebblefetch.core.Fmt
import com.pebblefetch.net.DownloadStatus
import com.pebblefetch.net.Downloads
import com.pebblefetch.net.Notifier

/**
 * Keeps the process alive while a download runs, with one ongoing notification that says what is
 * moving.
 *
 * The queue owns the work; this service owns nothing but the reason Android keeps the process. It is
 * started when the first download starts and stops itself when the last one ends, so there is no
 * notification sitting in the shade for a phone with nothing to do.
 */
class FetchService : Service() {
    override fun onCreate() {
        super.onCreate()
        Notifier.ensureChannels(this)
        startForeground(
            Notifier.ID_ONGOING,
            Notifier.ongoing(this, "PebbleFetch", "Preparing…", null),
        )
        instance = this
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        refresh()
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    /** Repaints the ongoing row, or stops the service when there is nothing left to say. */
    fun refresh() {
        val task =
            Downloads.tasks.value.firstOrNull {
                it.status == DownloadStatus.RUNNING || it.status == DownloadStatus.QUEUED
            }
        if (task == null) {
            stopSelf()
            Notifier.cancelOngoing(this)
            return
        }
        val text =
            when {
                task.status == DownloadStatus.QUEUED -> "Waiting in the queue"
                task.segments -> "Downloading · ${task.done} of ${task.total} segments"
                task.total > 0 -> "Downloading · ${Fmt.percent(task.done, task.total)}% · ${Fmt.speed(task.speed)}"
                else -> "Downloading · ${Fmt.size(task.done)}"
            }
        val progress =
            when {
                task.segments -> Fmt.percent(task.done, task.total)
                task.total > 0 -> Fmt.percent(task.done, task.total)
                else -> null
            }
        Notifier.postOngoing(this, task.name, text, progress)
    }

    companion object {
        private var instance: FetchService? = null

        /** Starts the service if it is not already running. */
        fun start(context: Context) {
            runCatching {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, FetchService::class.java),
                )
            }
        }

        fun refresh(context: Context) {
            val running = instance
            if (running != null) {
                running.refresh()
            } else if (Downloads.hasActive()) {
                start(context)
            }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, FetchService::class.java)) }
        }
    }
}
