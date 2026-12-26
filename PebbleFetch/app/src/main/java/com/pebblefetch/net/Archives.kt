package com.pebblefetch.net

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.util.zip.ZipInputStream

/**
 * Unpacks a finished `.zip` next to itself.
 *
 * The archive stays where it is and the files land in a folder named after it —
 * `Downloads/PebbleFetch/<archive>/…` — with the archive's own folder structure kept. Entries that
 * try to climb out of that folder (`..`) are skipped, and a zip with an unreasonable number of
 * entries is cut off rather than followed.
 */
object Archives {
    private const val MAX_FILES = 2000

    /** Returns how many files were written. */
    fun extract(
        context: Context,
        uri: Uri,
        archiveName: String,
    ): Int {
        val folder = archiveName.substringBeforeLast('.').ifBlank { "archive" }
        var written = 0
        context.contentResolver.openInputStream(uri)?.use { raw ->
            ZipInputStream(raw).use { zip ->
                var entry = zip.nextEntry
                while (entry != null && written < MAX_FILES) {
                    val path = entry.name.replace('\\', '/').trimStart('/')
                    if (!entry.isDirectory && path.isNotBlank() && !path.contains("..")) {
                        val dir = path.substringBeforeLast('/', "")
                        val name = path.substringAfterLast('/')
                        if (name.isNotBlank()) {
                            runCatching { write(context, folder, dir, name, zip) }
                            written++
                        }
                    }
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }
        }
        return written
    }

    private fun write(
        context: Context,
        folder: String,
        dir: String,
        name: String,
        zip: ZipInputStream,
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val relative =
                listOf(Environment.DIRECTORY_DOWNLOADS, "PebbleFetch", folder, dir)
                    .filter { it.isNotBlank() }
                    .joinToString("/")
            val values =
                ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, relative)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
            val target = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return
            context.contentResolver.openOutputStream(target)?.use { out -> zip.copyTo(out, 128 * 1024) }
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            context.contentResolver.update(target, values, null, null)
        } else {
            val root = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir
            val out = File(File(root, "PebbleFetch/$folder/$dir").apply { mkdirs() }, name)
            out.outputStream().use { o -> zip.copyTo(o, 128 * 1024) }
        }
    }
}
