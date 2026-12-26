package com.pebblefetch.core

import java.util.Locale
import kotlin.math.abs

/** Numbers the way the screens print them: sizes, speeds, times left, percentages. */
object Fmt {
    private val units = listOf("B", "KB", "MB", "GB", "TB")

    fun size(bytes: Long): String {
        if (bytes <= 0) return "0 B"
        var value = bytes.toDouble()
        var unit = 0
        while (value >= 1024 && unit < units.lastIndex) {
            value /= 1024
            unit++
        }
        return if (unit == 0) "$bytes B" else String.format(Locale.US, "%.1f %s", value, units[unit])
    }

    fun speed(bytesPerSecond: Long): String =
        if (bytesPerSecond <= 0) "" else "${size(bytesPerSecond)}/s"

    fun eta(seconds: Long): String {
        if (seconds <= 0) return ""
        val s = seconds
        return when {
            s < 60 -> "${s}s left"
            s < 3600 -> "${s / 60}m ${s % 60}s left"
            else -> "${s / 3600}h ${(s % 3600) / 60}m left"
        }
    }

    fun percent(done: Long, total: Long): Int =
        if (total <= 0) 0 else ((done.toDouble() / total) * 100).toInt().coerceIn(0, 100)

    /** The kind tile's short label: the file's extension, or its kind when it has none. */
    fun kindOf(name: String): String {
        val dot = name.lastIndexOf('.')
        if (dot < 0 || dot == name.length - 1) return "?"
        val ext = name.substring(dot + 1).uppercase(Locale.US)
        return if (ext.length <= 4) ext else ext.substring(0, 4)
    }

    fun ago(millis: Long): String {
        val s = abs(System.currentTimeMillis() - millis) / 1000
        return when {
            s < 60 -> "just now"
            s < 3600 -> "${s / 60}m ago"
            s < 86400 -> "${s / 3600}h ago"
            else -> "${s / 86400}d ago"
        }
    }
}
