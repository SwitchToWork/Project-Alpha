package com.pebblefetch.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pebblefetch.BuildConfig
import com.pebblefetch.core.Fmt
import com.pebblefetch.net.DownloadStatus
import com.pebblefetch.net.Downloads
import com.pebblefetch.net.FetchTask
import com.pebblefetch.net.TorrentState
import com.pebblefetch.net.TorrentTask
import com.pebblefetch.net.Torrents
import com.pebblefetch.ui.pebble.PebbleCard
import com.pebblefetch.ui.pebble.PebbleDim
import com.pebblefetch.ui.pebble.PebbleEmptyState
import com.pebblefetch.ui.pebble.PebbleIcons
import com.pebblefetch.ui.pebble.PebblePill
import com.pebblefetch.ui.pebble.PebblePopIn
import com.pebblefetch.ui.pebble.PebbleProgressBar
import com.pebblefetch.ui.pebble.PebbleProgressRing
import com.pebblefetch.ui.pebble.PebbleSheet
import com.pebblefetch.ui.pebble.PebbleSheetTitle
import com.pebblefetch.ui.pebble.PebbleTextField
import com.pebblefetch.ui.pebble.PebbleRoundButton
import com.pebblefetch.ui.pebble.PebbleSpinner
import com.pebblefetch.ui.pebble.PebbleTextField
import com.pebblefetch.ui.pebble.PebbleTopBar
import com.pebblefetch.ui.pebble.ToastTone
import com.pebblefetch.ui.theme.PebbleType
import com.pebblefetch.ui.theme.pebble

/**
 * The Downloads page: everything the queue holds, newest state first.
 *
 * A running row shows a ring, a bar, the speed and the time left; a paused row says how much is
 * already on disk; a finished row opens the file. The queue itself lives in [Downloads], so leaving
 * this page — or the app — does not stop anything.
 */
@Composable
fun DownloadsScreen(toast: (String, ToastTone) -> Unit) {
    val pal = pebble
    val context = LocalContext.current
    val tasks by Downloads.tasks.collectAsStateWithLifecycle()
    val torrents by Torrents.tasks.collectAsStateWithLifecycle()
    var showMagnet by remember { mutableStateOf(false) }
    var magnetDraft by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(QueueFilter.ALL) }

    val active = tasks.count { it.active }
    val done = tasks.count { it.status == DownloadStatus.DONE }
    val shown =
        tasks.filter { task ->
            (query.isBlank() || task.name.contains(query.trim(), ignoreCase = true)) &&
                when (filter) {
                    QueueFilter.ALL -> true
                    QueueFilter.ACTIVE -> task.active || task.status == DownloadStatus.PAUSED
                    QueueFilter.DONE -> task.status == DownloadStatus.DONE
                    QueueFilter.FAILED -> task.status == DownloadStatus.ERROR || task.status == DownloadStatus.CANCELLED
                }
        }

    fun open(task: FetchTask) {
        val uri = Uri.parse(task.savedUri)
        val intent =
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, context.contentResolver.getType(uri) ?: "*/*")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        runCatching { context.startActivity(intent) }
            .onFailure { toast("No app can open that file", ToastTone.Bad) }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = PebbleDim.navClearance + 16.dp),
    ) {
        item {
            PebbleTopBar(
                eyebrow = when {
                    tasks.isEmpty() -> "Nothing queued"
                    active > 0 -> "$active downloading"
                    else -> "${tasks.size} in the list"
                },
                title = "Downloads",
                actions = {
                    if (tasks.any { it.finished }) {
                        PebbleRoundButton(
                            icon = PebbleIcons.Close,
                            description = "Clear finished",
                            onClick = { Downloads.clearFinished() },
                            iconSize = 18.dp,
                        )
                    }
                },
            )
        }

        if (tasks.isEmpty()) {
            item {
                PebbleEmptyState(
                    icon = PebbleIcons.Download,
                    title = "Nothing downloading",
                    body = "Scan a link on the Scan page and tap the download button on anything it finds.",
                    modifier = Modifier.padding(horizontal = PebbleDim.gutter),
                )
            }
        } else {
            item {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = PebbleDim.gutter),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    StatTile("$active", "Downloading", Modifier.weight(1f))
                    StatTile("$done", "Finished", Modifier.weight(1f))
                    StatTile("${tasks.size}", "In the list", Modifier.weight(1f))
                }
                Spacer(Modifier.height(12.dp))
            }

            item {
                Column(Modifier.padding(horizontal = PebbleDim.gutter)) {
                    PebbleTextField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = "Search the queue",
                        leading = PebbleIcons.Search,
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        QueueFilter.entries.forEach { option ->
                            PebblePill(
                                text = option.label,
                                onClick = { filter = option },
                                selected = filter == option,
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (tasks.any { it.active }) {
                            PebblePill("Pause all", onClick = { Downloads.pauseAll() }, icon = PebbleIcons.Pause)
                        }
                        if (tasks.any { it.status == DownloadStatus.PAUSED || it.status == DownloadStatus.ERROR || it.status == DownloadStatus.CANCELLED }) {
                            PebblePill("Resume all", onClick = { Downloads.resumeAll() }, selected = true, icon = PebbleIcons.Play)
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                }
            }

            if (shown.isEmpty()) {
                item {
                    Text(
                        "Nothing matches that.",
                        style = PebbleType.body,
                        color = pal.muted,
                        modifier = Modifier.padding(horizontal = PebbleDim.gutter, vertical = 8.dp),
                    )
                }
            }

            itemsIndexed(shown, key = { _, task -> task.id }) { index, task ->
                Box(Modifier.padding(horizontal = PebbleDim.gutter, vertical = 5.dp)) {
                    PebblePopIn(index = index) {
                        TaskCard(
                            task = task,
                            onPause = { Downloads.pause(task.id) },
                            onResume = { Downloads.resume(task.id) },
                            onCancel = { Downloads.cancel(task.id) },
                            onRemove = { Downloads.remove(task.id) },
                            onOpen = { open(task) },
                            onCopy = {
                                copyDetails(context, task)
                                toast("Details copied", ToastTone.Ok)
                            },
                        )
                    }
                }
            }
        }

        item {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = PebbleDim.gutter, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Torrents",
                    style = PebbleType.section,
                    color = pal.muted,
                    modifier = Modifier.weight(1f),
                )
                PebblePill("Add magnet", onClick = { showMagnet = true }, icon = PebbleIcons.AddLink)
            }
        }

        if (torrents.isEmpty()) {
            item {
                Text(
                    "A magnet link is handed to libtorrent and lands in Android/data/com.pebblefetch/files/Download/PebbleFetch/Torrents.",
                    style = PebbleType.caption,
                    color = pal.muted,
                    modifier = Modifier.padding(horizontal = PebbleDim.gutter, vertical = 4.dp),
                )
            }
        } else {
            items(torrents, key = { "torrent-" + it.id }) { torrent ->
                Box(Modifier.padding(horizontal = PebbleDim.gutter, vertical = 5.dp)) {
                    TorrentCard(
                        torrent = torrent,
                        onPause = { Torrents.pause(torrent.id) },
                        onResume = { Torrents.resume(torrent.id) },
                        onRemove = { Torrents.remove(torrent.id) },
                    )
                }
            }
        }
    }

    if (showMagnet) {
        PebbleSheet(onDismiss = { showMagnet = false }) {
            PebbleSheetTitle(
                title = "Add a magnet",
                subtitle = "Paste a magnet link. The files come down through libtorrent.",
            )
            PebbleTextField(
                value = magnetDraft,
                onValueChange = { magnetDraft = it },
                placeholder = "magnet:?xt=urn:btih:…",
                onSubmit = {
                    val added = Torrents.add(magnetDraft)
                    if (added == null) {
                        toast("That does not look like a magnet link", ToastTone.Bad)
                    } else {
                        magnetDraft = ""
                        showMagnet = false
                        toast("Torrent added", ToastTone.Ok)
                    }
                },
            )
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun TorrentCard(
    torrent: TorrentTask,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRemove: () -> Unit,
) {
    val pal = pebble
    PebbleCard {
        Column(
            Modifier
                .animateContentSize()
                .padding(horizontal = PebbleDim.cardPad, vertical = 14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ExtTile(torrent.name)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        torrent.name,
                        style = PebbleType.row,
                        color = pal.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        torrentLine(torrent),
                        style = PebbleType.body,
                        color = if (torrent.state == TorrentState.ERROR) pal.danger else pal.muted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(10.dp))
                PebbleProgressRing(torrent.progress, size = 42.dp, stroke = 4.dp) {
                    Text("${(torrent.progress * 100).toInt()}%", style = PebbleType.tab, color = pal.ink)
                }
            }
            if (torrent.active) {
                Spacer(Modifier.height(12.dp))
                PebbleProgressBar(torrent.progress)
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                when (torrent.state) {
                    TorrentState.PAUSED ->
                        PebblePill("Resume", onClick = onResume, selected = true, icon = PebbleIcons.Play)
                    TorrentState.DONE, TorrentState.SEEDING ->
                        PebblePill("Pause", onClick = onPause, icon = PebbleIcons.Pause)
                    else ->
                        PebblePill("Pause", onClick = onPause, icon = PebbleIcons.Pause)
                }
                PebblePill("Remove", onClick = onRemove, icon = PebbleIcons.Trash)
            }
        }
    }
}

private fun torrentLine(torrent: TorrentTask): String =
    when (torrent.state) {
        TorrentState.QUEUED -> "Waiting for metadata from the swarm"
        TorrentState.PAUSED -> "Paused"
        TorrentState.ERROR -> torrent.error.ifBlank { "The torrent failed" }
        TorrentState.DONE -> "Finished · ${Fmt.size(torrent.total)}"
        TorrentState.SEEDING -> "Seeding · ${Fmt.size(torrent.total)}"
        TorrentState.DOWNLOADING ->
            buildString {
                append(Fmt.size(torrent.done))
                if (torrent.total > 0) append(" of ${Fmt.size(torrent.total)}")
                if (torrent.rate > 0) append(" · ${Fmt.speed(torrent.rate)}")
                append(" · ${torrent.peers} peers")
            }
    }

@Composable
private fun StatTile(
    value: String,
    label: String,
    modifier: Modifier = Modifier,
) {
    PebbleCard(modifier) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Text(value, style = PebbleType.stat, color = pebble.ink)
            Text(label, style = PebbleType.statLabel, color = pebble.muted)
        }
    }
}

@Composable
private fun TaskCard(
    task: FetchTask,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onRemove: () -> Unit,
    onOpen: () -> Unit,
    onCopy: () -> Unit,
) {
    val pal = pebble
    PebbleCard {
        Column(
            Modifier
                .animateContentSize()
                .padding(horizontal = PebbleDim.cardPad, vertical = 14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ExtTile(task.name)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        task.name,
                        style = PebbleType.row,
                        color = pal.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        subtitle(task),
                        style = PebbleType.body,
                        color = if (task.status == DownloadStatus.ERROR) pal.danger else pal.muted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(10.dp))
                when (task.status) {
                    DownloadStatus.RUNNING ->
                        PebbleProgressRing(task.fraction, size = 42.dp, stroke = 4.dp) {
                            Text("${(task.fraction * 100).toInt()}%", style = PebbleType.tab, color = pal.ink)
                        }
                    DownloadStatus.QUEUED -> PebbleSpinner(size = 20.dp)
                    DownloadStatus.PAUSED ->
                        PebbleRoundButton(
                            icon = PebbleIcons.Play,
                            description = "Resume",
                            onClick = onResume,
                            size = 38.dp,
                            iconSize = 18.dp,
                        )
                    DownloadStatus.DONE ->
                        PebbleRoundButton(
                            icon = PebbleIcons.Check,
                            description = "Open",
                            onClick = onOpen,
                            filled = true,
                            size = 38.dp,
                            iconSize = 18.dp,
                        )
                    DownloadStatus.ERROR, DownloadStatus.CANCELLED ->
                        PebbleRoundButton(
                            icon = PebbleIcons.Refresh,
                            description = "Retry",
                            onClick = onResume,
                            size = 38.dp,
                            iconSize = 18.dp,
                        )
                }
            }

            if (task.status == DownloadStatus.RUNNING) {
                Spacer(Modifier.height(12.dp))
                PebbleProgressBar(task.fraction)
            }

            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                when (task.status) {
                    DownloadStatus.RUNNING, DownloadStatus.QUEUED -> {
                        PebblePill("Pause", onClick = onPause, icon = PebbleIcons.Pause)
                        PebblePill("Cancel", onClick = onCancel, icon = PebbleIcons.Close)
                    }
                    DownloadStatus.PAUSED -> {
                        PebblePill("Resume", onClick = onResume, selected = true, icon = PebbleIcons.Play)
                        PebblePill("Cancel", onClick = onCancel, icon = PebbleIcons.Close)
                    }
                    DownloadStatus.DONE -> {
                        PebblePill("Open", onClick = onOpen, selected = true, icon = PebbleIcons.Folder)
                        PebblePill("Clear", onClick = onRemove, icon = PebbleIcons.Trash)
                    }
                    DownloadStatus.ERROR, DownloadStatus.CANCELLED -> {
                        PebblePill("Retry", onClick = onResume, icon = PebbleIcons.Refresh)
                        PebblePill("Copy details", onClick = onCopy, icon = PebbleIcons.ContentCopy)
                        PebblePill("Clear", onClick = onRemove, icon = PebbleIcons.Trash)
                    }
                }
            }
        }
    }
}

private fun subtitle(task: FetchTask): String =
    when (task.status) {
        DownloadStatus.QUEUED -> "Waiting in the queue"
        DownloadStatus.RUNNING ->
            if (task.segments) {
                "${task.done} of ${task.total} segments"
            } else {
                buildString {
                    append(Fmt.size(task.done))
                    if (task.total > 0) append(" of ${Fmt.size(task.total)}")
                    if (task.speed > 0) append(" · ${Fmt.speed(task.speed)}")
                    if (task.eta > 0) append(" · ${Fmt.eta(task.eta)}")
                }
            }
        DownloadStatus.PAUSED ->
            if (task.total > 0) "Paused at ${Fmt.percent(task.done, task.total)}%" else "Paused"
        DownloadStatus.DONE ->
            if (task.savedName.isNotBlank()) "Saved to Downloads/PebbleFetch/${task.savedName}" else "Saved to Downloads/PebbleFetch"
        DownloadStatus.ERROR -> task.error.ifBlank { "The download failed" }
        DownloadStatus.CANCELLED -> "Cancelled"
    }

@Composable
private fun ExtTile(name: String) {
    val pal = pebble
    Box(
        Modifier
            .size(42.dp)
            .clip(RoundedCornerShape(PebbleDim.tile))
            .background(pal.soft),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            Fmt.kindOf(name),
            style = PebbleType.label,
            color = pal.accentDeep,
            maxLines = 1,
        )
    }
}

/** Puts the whole story of a failed download on the clipboard, to be pasted somewhere it can be read. */
private fun copyDetails(
    context: Context,
    task: FetchTask,
) {
    val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    val text =
        buildString {
            appendLine("PebbleFetch ${BuildConfig.VERSION_NAME}")
            appendLine("name: ${task.name}")
            appendLine("url: ${task.url}")
            appendLine("status: ${task.status}")
            append("error: ${task.error}")
        }
    manager.setPrimaryClip(ClipData.newPlainText("PebbleFetch", text))
}

/** What the queue is being narrowed to. */
private enum class QueueFilter(val label: String) {
    ALL("All"),
    ACTIVE("Active"),
    DONE("Done"),
    FAILED("Failed"),
}
