package com.pebblefetch.net

import android.content.ContentValues
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import com.pebblefetch.core.Prefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

enum class DownloadStatus { QUEUED, RUNNING, PAUSED, DONE, ERROR, CANCELLED }

/** One file the user asked for, from the moment it is queued to the moment it lands in Downloads. */
data class FetchTask(
    val id: String,
    val url: String,
    val name: String,
    val kind: LinkKind = LinkKind.FILE,
    val pageUrl: String = "",
    val pageTitle: String = "",
    val mime: String = "",
    /** Headers the file host insists on — a `Referer` for a site that signs its links. */
    val headers: Map<String, String> = emptyMap(),
    val total: Long = 0,
    val done: Long = 0,
    val speed: Long = 0,
    val eta: Long = 0,
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val error: String = "",
    val savedName: String = "",
    val savedUri: String = "",
    val createdAt: Long = 0,
) {
    val fraction: Float get() = if (total <= 0) 0f else (done.toFloat() / total).coerceIn(0f, 1f)
    val finished: Boolean
        get() = status == DownloadStatus.DONE || status == DownloadStatus.ERROR || status == DownloadStatus.CANCELLED
    val active: Boolean get() = status == DownloadStatus.QUEUED || status == DownloadStatus.RUNNING

    /** A stream is counted in segments, not in bytes. */
    val segments: Boolean get() = kind == LinkKind.PLAYLIST
}

/**
 * The queue, and the engine behind it.
 *
 * A task is downloaded into a `.part` file in the app's cache first, so a paused or interrupted
 * download picks up from where it stopped (the next request asks for `Range: bytes=N-`), and only a
 * finished file is published into the public Downloads folder. Nothing half-written ever shows up in
 * the user's gallery or file manager.
 */
object Downloads {
    private lateinit var app: Context

    private val _tasks = MutableStateFlow<List<FetchTask>>(emptyList())
    val tasks: StateFlow<List<FetchTask>> = _tasks

    /** Called whenever something starts or stops, so the service can come and go with the work. */
    var onActivityChanged: (() -> Unit)? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<String, Job>()

    /** null or absent = run, true = cancel, false = pause. */
    private val flags = ConcurrentHashMap<String, Boolean>()

    fun init(context: Context) {
        app = context.applicationContext
        restore()
        pump()
    }

    /* ----------------------------------------------------------------- queue */

    fun add(
        url: String,
        name: String,
        kind: LinkKind,
        pageUrl: String = "",
        pageTitle: String = "",
        mime: String = "",
        headers: Map<String, String> = emptyMap(),
    ): String {
        val id = UUID.randomUUID().toString()
        val clean = safeName(name.ifBlank { Http.fileName(url) })
        val finalName = if (kind == LinkKind.PLAYLIST && !clean.endsWith(".ts", ignoreCase = true)) "$clean.ts" else clean
        val task =
            FetchTask(
                id = id,
                url = url,
                name = finalName,
                kind = kind,
                pageUrl = pageUrl,
                pageTitle = pageTitle,
                mime = mime,
                headers = headers,
                createdAt = System.currentTimeMillis(),
            )
        _tasks.value = _tasks.value + task
        persist()
        pump()
        return id
    }

    fun pause(id: String) {
        val task = find(id) ?: return
        if (task.status != DownloadStatus.RUNNING && task.status != DownloadStatus.QUEUED) return
        flags[id] = false
        jobs[id]?.cancel()
        update(id) { it.copy(status = DownloadStatus.PAUSED, speed = 0, eta = 0) }
        notifyActivity()
        pump()
    }

    fun resume(id: String) {
        val task = find(id) ?: return
        if (task.status != DownloadStatus.PAUSED && task.status != DownloadStatus.ERROR && task.status != DownloadStatus.CANCELLED) return
        flags.remove(id)
        update(id) { it.copy(status = DownloadStatus.QUEUED, error = "", speed = 0, eta = 0) }
        persist()
        pump()
    }

    fun cancel(id: String) {
        val task = find(id) ?: return
        flags[id] = true
        jobs[id]?.cancel()
        if (task.status == DownloadStatus.RUNNING || task.status == DownloadStatus.QUEUED) {
            update(id) { it.copy(status = DownloadStatus.CANCELLED, speed = 0, eta = 0) }
        }
        scope.launch {
            runCatching { partFile(id).delete() }
            runCatching { countFile(id).delete() }
        }
        persist()
        notifyActivity()
        pump()
    }

    fun remove(id: String) {
        flags[id] = true
        jobs[id]?.cancel()
        _tasks.value = _tasks.value.filterNot { it.id == id }
        scope.launch {
            runCatching { partFile(id).delete() }
            runCatching { countFile(id).delete() }
        }
        persist()
        notifyActivity()
    }

    fun clearFinished() {
        _tasks.value = _tasks.value.filter { !it.finished }
        persist()
        notifyActivity()
    }

    fun hasActive(): Boolean = _tasks.value.any { it.active }

    /* ---------------------------------------------------------------- engine */

    private fun pump() {
        if (!::app.isInitialized) return
        if (Prefs.wifiOnly && !onWifi()) {
            notifyActivity()
            return
        }
        val limit = Prefs.maxConcurrent
        var running = _tasks.value.count { it.status == DownloadStatus.RUNNING }
        for (task in _tasks.value.filter { it.status == DownloadStatus.QUEUED }.sortedBy { it.createdAt }) {
            if (running >= limit) break
            if (jobs.containsKey(task.id)) continue
            launchTask(task.id)
            running++
        }
        notifyActivity()
    }

    private fun launchTask(id: String) {
        if (jobs.containsKey(id)) return
        val job =
            scope.launch {
                try {
                    runTask(id)
                } catch (c: CancellationException) {
                    val pause = flags[id] == false
                    update(id) {
                        it.copy(
                            status = if (pause) DownloadStatus.PAUSED else DownloadStatus.CANCELLED,
                            speed = 0,
                            eta = 0,
                        )
                    }
                    throw c
                } catch (t: Throwable) {
                    update(id) {
                        it.copy(
                            status = DownloadStatus.ERROR,
                            error = t.message ?: t.javaClass.simpleName,
                            speed = 0,
                            eta = 0,
                        )
                    }
                    persist()
                    Notifier.failed(app, find(id)?.name ?: "Download", t.message ?: "The download failed.")
                } finally {
                    flags.remove(id)
                    jobs.remove(id)
                    notifyActivity()
                    pump()
                }
            }
        jobs[id] = job
    }

    private suspend fun runTask(id: String) {
        val task = find(id) ?: return
        update(id) { it.copy(status = DownloadStatus.RUNNING, error = "", speed = 0, eta = 0) }
        notifyActivity()
        if (task.kind == LinkKind.PLAYLIST) runPlaylist(task) else runFile(task)
    }

    /** A plain file: one GET, resumable with a Range header. */
    private suspend fun runFile(task: FetchTask) {
        val part = partFile(task.id)
        part.parentFile?.mkdirs()
        val existing = if (part.exists()) part.length() else 0L
        // A link that is signed gets a fresh token now, not when it was found.
        val (url, given) = Sites.prepare(task.url, task.headers)
        val headers = given.toMutableMap()
        headers["Accept"] = "*/*"
        if (existing > 0) headers["Range"] = "bytes=$existing-"
        val conn = Http.open(url, headers = headers)
        try {
            val code = conn.responseCode
            if (code != 200 && code != 206 && code != 416) throw IOException("The site answered HTTP $code.")
            if (code == 416) {
                // The partial file is already the whole file.
                update(task.id) { it.copy(done = existing, total = existing) }
                publish(task, part)
                return
            }
            val append = code == 206 && existing > 0
            val start = if (append) existing else 0L
            if (!append && existing > 0) part.delete()
            val length = conn.contentLengthLong
            val total = if (length > 0) length + start else 0L
            update(task.id) { it.copy(total = total) }
            RandomAccessFile(part, "rw").use { raf ->
                raf.seek(start)
                val input = conn.inputStream
                val buf = ByteArray(64 * 1024)
                var done = start
                var lastTick = System.currentTimeMillis()
                var lastBytes = done
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(buf)
                    if (n <= 0) break
                    raf.write(buf, 0, n)
                    done += n
                    val now = System.currentTimeMillis()
                    if (now - lastTick >= 400) {
                        val speed = ((done - lastBytes) * 1000.0 / (now - lastTick)).toLong()
                        val eta = if (total > done && speed > 0) (total - done) / speed else 0
                        update(task.id) { it.copy(done = done, total = if (total > 0) total else done, speed = speed, eta = eta) }
                        notifyActivity()
                        lastTick = now
                        lastBytes = done
                    }
                }
                input.close()
                update(task.id) { it.copy(done = done, total = if (total > 0) total else done, speed = 0, eta = 0) }
            }
            publish(task, part)
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    /**
     * An HLS playlist: the `.m3u8` is read, every segment is fetched in order and appended to one
     * file. Encrypted playlists (AES-128 keys) are refused rather than guessed at.
     */
    private suspend fun runPlaylist(task: FetchTask) {
        val text = fetchText(task.url, task.headers)
        val urls = ArrayList<String>()
        var encrypted = false
        for (line in text.lines().map { it.trim() }) {
            if (line.isEmpty()) continue
            if (line.startsWith("#")) {
                if (line.startsWith("#EXT-X-KEY") && line.contains("METHOD=AES")) encrypted = true
                continue
            }
            Http.resolve(task.url, line)?.let { urls += it }
        }
        if (encrypted) throw IOException("This stream is encrypted; PebbleFetch does not break DRM.")
        if (urls.isEmpty()) throw IOException("The playlist has no segments in it.")
        val part = partFile(task.id)
        part.parentFile?.mkdirs()
        val count = countFile(task.id)
        var index = if (part.exists() && count.exists()) count.readText().trim().toIntOrNull() ?: 0 else 0
        if (index > urls.size) {
            part.delete()
            index = 0
        }
        update(task.id) { it.copy(total = urls.size.toLong(), done = index.toLong()) }
        while (index < urls.size) {
            currentCoroutineContext().ensureActive()
            part.appendBytes(fetchBytes(urls[index], task.headers))
            index++
            count.writeText(index.toString())
            update(task.id) { it.copy(done = index.toLong(), total = urls.size.toLong()) }
            notifyActivity()
        }
        count.delete()
        publish(task, part)
    }

    private fun fetchText(
        url: String,
        headers: Map<String, String> = emptyMap(),
    ): String {
        val conn = Http.open(url, headers = headers)
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("The stream answered HTTP $code.")
            return Http.read(conn, 2 * 1024 * 1024)
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    private fun fetchBytes(
        url: String,
        headers: Map<String, String> = emptyMap(),
    ): ByteArray {
        val conn = Http.open(url, headers = headers)
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("A segment answered HTTP $code.")
            return conn.inputStream.use { it.readBytes() }
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    /** Moves a finished `.part` into the public Downloads folder. */
    private fun publish(task: FetchTask, part: File) {
        val name = safeName(task.name)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = app.contentResolver
            val values =
                ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                    put(MediaStore.MediaColumns.MIME_TYPE, mimeOf(name, task.mime))
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/PebbleFetch")
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
            val uri =
                resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: throw IOException("Android would not create $name in Downloads.")
            resolver.openOutputStream(uri)?.use { out -> part.inputStream().use { it.copyTo(out, 128 * 1024) } }
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            part.delete()
            finish(task.id, name, uri.toString())
            Notifier.downloadFinished(app, name, uri)
        } else {
            val dir = File(app.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "PebbleFetch").apply { mkdirs() }
            val dest = File(dir, name)
            part.inputStream().use { input -> dest.outputStream().use { input.copyTo(it) } }
            part.delete()
            val uri = Uri.fromFile(dest)
            finish(task.id, name, uri.toString())
            Notifier.downloadFinished(app, name, uri)
        }
    }

    private fun finish(id: String, name: String, uri: String) {
        update(id) {
            it.copy(
                status = DownloadStatus.DONE,
                savedName = name,
                savedUri = uri,
                done = if (it.total > 0) it.total else it.done,
                speed = 0,
                eta = 0,
                error = "",
            )
        }
        persist()
    }

    /* ----------------------------------------------------------------- files */

    private fun partFile(id: String): File = File(File(app.cacheDir, "fetch").apply { mkdirs() }, "$id.part")

    private fun countFile(id: String): File = File(File(app.cacheDir, "fetch").apply { mkdirs() }, "$id.count")

    private fun mimeOf(name: String, hint: String): String {
        if (hint.isNotBlank()) return hint
        val ext = LinkKind.extOf(name)
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
    }

    private fun safeName(name: String): String =
        name.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().ifBlank { "file" }.take(120)

    private fun onWifi(): Boolean {
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    /* --------------------------------------------------------------- storage */

    private fun find(id: String): FetchTask? = _tasks.value.firstOrNull { it.id == id }

    private fun update(id: String, change: (FetchTask) -> FetchTask) {
        _tasks.value = _tasks.value.map { if (it.id == id) change(it) else it }
    }

    private fun notifyActivity() {
        onActivityChanged?.invoke()
    }

    private fun headersOf(o: JSONObject?): Map<String, String> {
        if (o == null) return emptyMap()
        val map = HashMap<String, String>()
        for (key in o.keys()) map[key] = o.optString(key)
        return map
    }

    private fun persist() {
        if (!::app.isInitialized) return
        runCatching {
            val arr = JSONArray()
            for (t in _tasks.value) {
                arr.put(
                    JSONObject()
                        .put("id", t.id)
                        .put("url", t.url)
                        .put("name", t.name)
                        .put("kind", t.kind.name)
                        .put("pageUrl", t.pageUrl)
                        .put("pageTitle", t.pageTitle)
                        .put("mime", t.mime)
                        .put("headers", JSONObject(t.headers))
                        .put("total", t.total)
                        .put("done", t.done)
                        .put("status", t.status.name)
                        .put("error", t.error)
                        .put("savedName", t.savedName)
                        .put("savedUri", t.savedUri)
                        .put("createdAt", t.createdAt),
                )
            }
            File(app.filesDir, "tasks.json").writeText(arr.toString())
        }
    }

    private fun restore() {
        runCatching {
            val file = File(app.filesDir, "tasks.json")
            if (!file.exists()) return
            val arr = JSONArray(file.readText())
            val list = ArrayList<FetchTask>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val status =
                    runCatching { DownloadStatus.valueOf(o.optString("status", "QUEUED")) }
                        .getOrDefault(DownloadStatus.QUEUED)
                list +=
                    FetchTask(
                        id = o.optString("id"),
                        url = o.optString("url"),
                        name = o.optString("name", "file"),
                        kind = runCatching { LinkKind.valueOf(o.optString("kind", "FILE")) }.getOrDefault(LinkKind.FILE),
                        pageUrl = o.optString("pageUrl"),
                        pageTitle = o.optString("pageTitle"),
                        mime = o.optString("mime"),
                        headers = headersOf(o.optJSONObject("headers")),
                        total = o.optLong("total"),
                        done = o.optLong("done"),
                        // A download that was running when the app died goes back in the queue.
                        status =
                            when (status) {
                                DownloadStatus.RUNNING, DownloadStatus.QUEUED -> DownloadStatus.QUEUED
                                else -> status
                            },
                        error = o.optString("error"),
                        savedName = o.optString("savedName"),
                        savedUri = o.optString("savedUri"),
                        createdAt = o.optLong("createdAt"),
                    )
            }
            _tasks.value = list
        }
    }
}
