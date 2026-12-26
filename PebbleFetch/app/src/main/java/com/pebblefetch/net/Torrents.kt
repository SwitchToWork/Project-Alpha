package com.pebblefetch.net

import android.content.Context
import android.os.Environment
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import org.libtorrent4j.SessionManager
import org.libtorrent4j.Sha1Hash
import org.libtorrent4j.swig.torrent_flags_t
import java.io.File
import java.util.UUID

enum class TorrentState { QUEUED, DOWNLOADING, SEEDING, PAUSED, DONE, ERROR }

/** One magnet link the user added, and where it has got to. */
data class TorrentTask(
    val id: String,
    val magnet: String,
    val name: String = "",
    val infoHash: String = "",
    val total: Long = 0,
    val done: Long = 0,
    val rate: Long = 0,
    val peers: Int = 0,
    val progress: Float = 0f,
    val state: TorrentState = TorrentState.QUEUED,
    val error: String = "",
) {
    val active: Boolean get() = state == TorrentState.QUEUED || state == TorrentState.DOWNLOADING
}

/**
 * BitTorrent, through libtorrent.
 *
 * A magnet link is handed to a libtorrent session, which fetches the metadata from the swarm, picks
 * the peers and writes the files into `Android/data/com.pebblefetch/files/Download/PebbleFetch/Torrents`.
 * The session runs inside the app's process: it is started when the first magnet is added and lives
 * as long as the app does.
 */
object Torrents {
    private lateinit var app: Context
    private var session: SessionManager? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var ticker: Job? = null

    private val _tasks = MutableStateFlow<List<TorrentTask>>(emptyList())
    val tasks: StateFlow<List<TorrentTask>> = _tasks

    fun init(context: Context) {
        app = context.applicationContext
        restore()
        if (_tasks.value.isNotEmpty()) startTicker()
    }

    /** Where the files land. App-specific, so it needs no storage permission. */
    private fun saveDir(): File {
        val root = app.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: app.filesDir
        return File(root, "PebbleFetch/Torrents").apply { mkdirs() }
    }

    private fun ensureSession(): SessionManager {
        session?.let { if (it.isRunning) return it }
        val manager = SessionManager()
        manager.start()
        session = manager
        return manager
    }

    /** Adds a magnet link. Returns null when the link carries no usable info hash. */
    fun add(magnet: String): String? {
        val hash = infoHashOf(magnet) ?: return null
        val id = UUID.randomUUID().toString()
        val task =
            TorrentTask(
                id = id,
                magnet = magnet.trim(),
                name = dnOf(magnet).ifBlank { hash },
                infoHash = hash,
                state = TorrentState.QUEUED,
            )
        _tasks.value = _tasks.value + task
        persist()
        startTicker()
        scope.launch {
            runCatching { ensureSession().download(task.magnet, saveDir(), torrent_flags_t()) }
                .onFailure { t -> update(id) { it.copy(state = TorrentState.ERROR, error = t.message ?: t.javaClass.simpleName) } }
        }
        return id
    }

    fun pause(id: String) {
        handleOf(id)?.let { runCatching { it.pause() } }
        update(id) { it.copy(state = TorrentState.PAUSED, rate = 0) }
    }

    fun resume(id: String) {
        handleOf(id)?.let { runCatching { it.resume() } }
        update(id) { it.copy(state = TorrentState.DOWNLOADING) }
    }

    fun remove(id: String) {
        handleOf(id)?.let { handle -> session?.let { runCatching { it.remove(handle) } } }
        _tasks.value = _tasks.value.filterNot { it.id == id }
        persist()
    }

    fun hasActive(): Boolean = _tasks.value.any { it.active }

    private fun handleOf(id: String) =
        runCatching {
            val task = _tasks.value.firstOrNull { it.id == id } ?: return null
            session?.find(Sha1Hash.parseHex(task.infoHash))
        }.getOrNull()

    private fun update(
        id: String,
        change: (TorrentTask) -> TorrentTask,
    ) {
        _tasks.value = _tasks.value.map { if (it.id == id) change(it) else it }
    }

    private fun startTicker() {
        if (ticker?.isActive == true) return
        ticker =
            scope.launch {
                while (isActive) {
                    delay(1000)
                    tick()
                }
            }
    }

    /** Reads each torrent's status out of libtorrent once a second. */
    private fun tick() {
        val manager = session ?: return
        if (_tasks.value.isEmpty()) return
        val next =
            _tasks.value.map { task ->
                if (task.state == TorrentState.PAUSED) return@map task
                val handle = runCatching { manager.find(Sha1Hash.parseHex(task.infoHash)) }.getOrNull() ?: return@map task
                val status = runCatching { handle.status() }.getOrNull() ?: return@map task
                task.copy(
                    name = runCatching { status.name() }.getOrNull().orEmpty().ifBlank { task.name },
                    total = status.totalWanted(),
                    done = status.totalWantedDone(),
                    rate = status.downloadRate().toLong(),
                    peers = status.numPeers(),
                    progress = status.progress(),
                    state =
                        when {
                            status.isSeeding() -> TorrentState.SEEDING
                            status.isFinished() -> TorrentState.DONE
                            else -> TorrentState.DOWNLOADING
                        },
                )
            }
        _tasks.value = next
    }

    /* ------------------------------------------------------------- magnets */

    /** The info hash out of a magnet link: `xt=urn:btih:` in hex (40) or base32 (32). */
    private fun infoHashOf(magnet: String): String? {
        val match = Regex("""xt=urn:btih:([A-Za-z0-9]+)""").find(magnet) ?: return null
        val raw = match.groupValues[1]
        return when (raw.length) {
            40 -> raw.lowercase()
            32 -> base32ToHex(raw)
            else -> null
        }
    }

    private fun dnOf(magnet: String): String =
        Regex("""[?&]dn=([^&]+)""").find(magnet)?.groupValues?.get(1)
            ?.let { runCatching { java.net.URLDecoder.decode(it.replace("+", "%2B"), "UTF-8") }.getOrDefault(it) }
            ?.trim()
            .orEmpty()

    private fun base32ToHex(text: String): String? {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
        val out = StringBuilder()
        var buffer = 0
        var bits = 0
        for (c in text.uppercase()) {
            val value = alphabet.indexOf(c)
            if (value < 0) return null
            buffer = (buffer shl 5) or value
            bits += 5
            while (bits >= 8) {
                out.append(String.format("%02x", (buffer shr (bits - 8)) and 0xFF))
                bits -= 8
            }
        }
        return out.toString().take(40)
    }

    /* ------------------------------------------------------------ storage */

    private fun persist() {
        if (!::app.isInitialized) return
        runCatching {
            val arr = JSONArray()
            for (t in _tasks.value) {
                arr.put(JSONObject().put("id", t.id).put("magnet", t.magnet).put("name", t.name).put("infoHash", t.infoHash))
            }
            File(app.filesDir, "torrents.json").writeText(arr.toString())
        }
    }

    private fun restore() {
        runCatching {
            val file = File(app.filesDir, "torrents.json")
            if (!file.exists()) return
            val arr = JSONArray(file.readText())
            val list = ArrayList<TorrentTask>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list +=
                    TorrentTask(
                        id = o.optString("id"),
                        magnet = o.optString("magnet"),
                        name = o.optString("name"),
                        infoHash = o.optString("infoHash"),
                        state = TorrentState.QUEUED,
                    )
            }
            _tasks.value = list
        }
    }
}
