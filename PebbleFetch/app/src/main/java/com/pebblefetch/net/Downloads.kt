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
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.nio.ByteBuffer
import java.util.Calendar
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLongArray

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
    /** Other addresses the same file was offered at; tried in turn when this one fails. */
    val mirrors: List<String> = emptyList(),
    /** True once the page has been re-read to refresh an expired link for this task. */
    val refreshed: Boolean = false,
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
        // A queue held back by the schedule or by Wi-Fi only has to start by itself when the window
        // opens, so something has to look again every so often.
        scope.launch {
            while (true) {
                delay(30_000)
                if (_tasks.value.any { it.status == DownloadStatus.QUEUED }) pump()
            }
        }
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
        mirrors: List<String> = emptyList(),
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
                mirrors = mirrors,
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

    /** Stops everything that is moving or waiting. */
    fun pauseAll() {
        for (task in _tasks.value) {
            if (task.status == DownloadStatus.RUNNING || task.status == DownloadStatus.QUEUED) pause(task.id)
        }
    }

    /** Puts everything that is stopped back in the queue. */
    fun resumeAll() {
        for (task in _tasks.value) {
            if (task.status == DownloadStatus.PAUSED || task.status == DownloadStatus.ERROR || task.status == DownloadStatus.CANCELLED) {
                resume(task.id)
            }
        }
    }

    /* ---------------------------------------------------------------- engine */

    private fun pump() {
        if (!::app.isInitialized) return
        if (Prefs.wifiOnly && !onWifi()) {
            notifyActivity()
            return
        }
        if (Prefs.scheduleEnabled && !insideSchedule()) {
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
                    val failed = find(id)
                    val mirror = failed?.mirrors?.firstOrNull()
                    if (failed != null && mirror == null && refresh(failed, t)) {
                        // The link had expired; the page gave a fresh one and the task is queued again.
                    } else if (failed != null && mirror != null) {
                        // The same file was offered somewhere else: start again there.
                        runCatching { partFile(id).delete() }
                        update(id) {
                            it.copy(
                                url = mirror,
                                mirrors = it.mirrors.drop(1),
                                status = DownloadStatus.QUEUED,
                                error = "",
                                done = 0,
                                total = 0,
                                speed = 0,
                                eta = 0,
                            )
                        }
                    } else {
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
                    }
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

    /**
     * A plain file.
     *
     * One GET, or — when the server answers `Range` — the file split across up to
     * [Prefs.connections] connections, each writing its own slice of the same `.part` file at its
     * own offset. A server that refuses ranges, or a file too small to be worth splitting, falls
     * back to one stream.
     */
    private suspend fun runFile(task: FetchTask) {
        val part = partFile(task.id)
        part.parentFile?.mkdirs()
        val existing = if (part.exists()) part.length() else 0L
        // A link that is signed gets a fresh token now, not when it was found.
        val (url, given) = Sites.prepare(task.url, task.headers)
        val base = given.toMutableMap()
        base["Accept"] = "*/*"

        val probeHeaders = base.toMutableMap()
        probeHeaders["Range"] = "bytes=$existing-"
        val probe = Http.open(url, headers = probeHeaders)
        try {
            val code = probe.responseCode
            if (code == 416) {
                // The partial file is already the whole file.
                update(task.id) { it.copy(done = existing, total = existing) }
                publish(task, part)
                return
            }
            if (code != 200 && code != 206) throw IOException("The site answered HTTP $code.")
            val length = probe.contentLengthLong
            val start = if (code == 206) existing else 0L
            if (code == 200 && existing > 0) part.delete()
            val total = if (length > 0) length + start else 0L
            val wanted = Prefs.connections.coerceIn(1, 16)
            val split = code == 206 && total > 0 && wanted > 1 && total - start > 2 * 1024 * 1024
            update(task.id) { it.copy(total = total) }
            if (split) {
                runCatching { probe.disconnect() }
                runSplit(task, url, base, part, start, total, wanted)
            } else {
                runStream(task, probe, part, start, total)
            }
        } finally {
            runCatching { probe.disconnect() }
        }
    }

    /** One connection, from [start] to the end of the file. */
    private suspend fun runStream(
        task: FetchTask,
        conn: HttpURLConnection,
        part: File,
        start: Long,
        total: Long,
    ) {
        val limit = Prefs.speedLimitKb * 1024L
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
                if (limit > 0) throttle(n.toLong(), limit)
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
    }

    /** The file cut into [connections] slices, fetched at the same time into one preallocated file. */
    private suspend fun runSplit(
        task: FetchTask,
        url: String,
        headers: Map<String, String>,
        part: File,
        start: Long,
        total: Long,
        connections: Int,
    ) {
        val slice = (total - start) / connections
        val file = RandomAccessFile(part, "rw")
        file.setLength(total)
        val channel = file.channel
        val progress = AtomicLongArray(connections)
        val ceiling = if (Prefs.speedLimitKb > 0) (Prefs.speedLimitKb * 1024L) / connections else 0L
        try {
            coroutineScope {
                val workers =
                    (0 until connections).map { index ->
                        val first = start + index * slice
                        val last = if (index == connections - 1) total - 1 else first + slice - 1
                        launch(Dispatchers.IO) {
                            val conn = Http.open(url, headers = headers + mapOf("Range" to "bytes=$first-$last"))
                            try {
                                val code = conn.responseCode
                                if (code != 206) throw IOException("The site refused a range request (HTTP $code).")
                                conn.inputStream.use { input ->
                                    val buf = ByteArray(64 * 1024)
                                    var pos = first
                                    while (pos <= last) {
                                        currentCoroutineContext().ensureActive()
                                        val want = minOf(buf.size.toLong(), last - pos + 1).toInt()
                                        val n = input.read(buf, 0, want)
                                        if (n <= 0) break
                                        channel.write(ByteBuffer.wrap(buf, 0, n), pos)
                                        pos += n
                                        progress.set(index, pos - first)
                                        if (ceiling > 0) throttle(n.toLong(), ceiling)
                                    }
                                    if (pos <= last) throw IOException("A connection stopped short of its slice.")
                                }
                            } finally {
                                runCatching { conn.disconnect() }
                            }
                        }
                    }
                val monitor =
                    launch {
                        var lastBytes = start
                        var lastTick = System.currentTimeMillis()
                        while (isActive) {
                            delay(500)
                            var sum = start
                            for (i in 0 until connections) sum += progress.get(i)
                            val now = System.currentTimeMillis()
                            val speed = ((sum - lastBytes) * 1000.0 / maxOf(1L, now - lastTick)).toLong()
                            val eta = if (speed > 0 && total > sum) (total - sum) / speed else 0
                            update(task.id) { it.copy(done = sum, total = total, speed = speed, eta = eta) }
                            notifyActivity()
                            lastBytes = sum
                            lastTick = now
                        }
                    }
                workers.forEach { it.join() }
                monitor.cancel()
            }
        } finally {
            runCatching { file.close() }
        }
        update(task.id) { it.copy(done = total, speed = 0, eta = 0) }
        publish(task, part)
    }

    /** Holds a stream to a ceiling: sleeps for as long as the bytes just read would have taken. */
    private suspend fun throttle(
        bytes: Long,
        bytesPerSecond: Long,
    ) {
        if (bytesPerSecond <= 0) return
        val ms = (bytes * 1000) / bytesPerSecond
        if (ms > 0) delay(ms)
    }

    /** True while the clock is inside the download window. A window past midnight wraps. */
    private fun insideSchedule(): Boolean {
        val now = Calendar.getInstance()
        val minutes = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
        val from = Prefs.scheduleStart
        val to = Prefs.scheduleEnd
        return if (from <= to) minutes in from..to else minutes >= from || minutes <= to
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
            unpack(name, uri)
        } else {
            val dir = File(app.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "PebbleFetch").apply { mkdirs() }
            val dest = File(dir, name)
            part.inputStream().use { input -> dest.outputStream().use { input.copyTo(it) } }
            part.delete()
            val uri = Uri.fromFile(dest)
            finish(task.id, name, uri.toString())
            Notifier.downloadFinished(app, name, uri)
            unpack(name, uri)
        }
    }

    /**
     * An expired link, asked for again.
     *
     * File hosts sign their links with a token that runs out, and a task left in the queue long
     * enough comes back to a 403 or a 404. The page it was found on is read once more; if it still
     * offers a file with the same name, the task carries on with that address. Only once per task,
     * so a page that no longer has the file cannot loop.
     */
    private suspend fun refresh(
        task: FetchTask,
        cause: Throwable,
    ): Boolean {
        if (task.refreshed || task.pageUrl.isBlank()) return false
        val message = cause.message.orEmpty()
        val expired = message.contains("403") || message.contains("404") || message.contains("410")
        if (!expired) return false
        val page = runCatching { Scanner.scan(task.pageUrl) }.getOrNull() ?: return false
        val match =
            page.items.firstOrNull { it.label == task.name }
                ?: page.items.firstOrNull { it.label == task.name.substringBeforeLast('.') }
                ?: return false
        runCatching { partFile(task.id).delete() }
        update(task.id) {
            it.copy(
                url = match.url,
                headers = match.headers,
                refreshed = true,
                status = DownloadStatus.QUEUED,
                error = "",
                done = 0,
                total = 0,
                speed = 0,
                eta = 0,
            )
        }
        return true
    }

    /** A finished `.zip` is unpacked next to itself when the setting is on. */
    private fun unpack(
        name: String,
        uri: Uri,
    ) {
        if (!Prefs.autoExtract || !name.lowercase().endsWith(".zip")) return
        scope.launch {
            runCatching { Archives.extract(app, uri, name) }
                .onSuccess { count -> if (count > 0) Notifier.extracted(app, name, count) }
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

    private fun mirrorsOf(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        val list = ArrayList<String>()
        for (i in 0 until arr.length()) {
            val url = arr.optString(i, "")
            if (url.isNotBlank()) list += url
        }
        return list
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
                        .put("mirrors", JSONArray(t.mirrors))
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
                        mirrors = mirrorsOf(o.optJSONArray("mirrors")),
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
