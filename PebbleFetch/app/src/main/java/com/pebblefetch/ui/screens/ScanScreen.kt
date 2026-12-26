package com.pebblefetch.ui.screens

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pebblefetch.core.Prefs
import com.pebblefetch.net.Downloads
import com.pebblefetch.net.FoundLink
import com.pebblefetch.net.Http
import com.pebblefetch.net.Torrents
import com.pebblefetch.net.LinkKind
import com.pebblefetch.net.ScanResult
import com.pebblefetch.net.Scanner
import com.pebblefetch.net.Shelf
import com.pebblefetch.ui.LinkInbox
import com.pebblefetch.ui.pebble.PebbleCard
import com.pebblefetch.ui.pebble.PebbleDim
import com.pebblefetch.ui.pebble.PebbleIcons
import com.pebblefetch.ui.pebble.PebblePill
import com.pebblefetch.ui.pebble.PebblePopIn
import com.pebblefetch.ui.pebble.PebblePrimaryButton
import com.pebblefetch.ui.pebble.PebbleRoundButton
import com.pebblefetch.ui.pebble.PebbleSectionLabel
import com.pebblefetch.ui.pebble.PebbleSecondaryButton
import com.pebblefetch.ui.pebble.PebbleSpinner
import com.pebblefetch.ui.pebble.PebbleTextField
import com.pebblefetch.ui.pebble.PebbleTopBar
import com.pebblefetch.ui.pebble.ToastTone
import com.pebblefetch.ui.theme.PebbleType
import com.pebblefetch.ui.theme.pebble
import kotlinx.coroutines.launch

/**
 * What the Scan page is showing.
 *
 * Kept outside the composition so switching to Downloads and back does not throw the found links
 * away: a scan costs a network round trip, and the list is the page's whole point.
 */
object ScanState {
    var url by mutableStateOf("")
    var scanning by mutableStateOf(false)
    var result by mutableStateOf<ScanResult?>(null)
    var error by mutableStateOf("")
    /** Which shelf of the found list is being shown; null is all of them. */
    var filter by mutableStateOf<Shelf?>(null)
}

private val LINK = Regex("""https?://[^\s"']+""")

/**
 * The Scan page: one field, one button, and the list of files the page is hiding.
 *
 * A pasted link is read once, its ad and tracker links are dropped, and what is left is offered as
 * a list of real files — video, audio, image, stream or plain file — each with its own download
 * button.
 */
@Composable
fun ScanScreen(
    toast: (String, ToastTone) -> Unit,
    onOpenBrowser: (String) -> Unit,
) {
    val pal = pebble
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val inbox by LinkInbox.link.collectAsStateWithLifecycle()

    fun runScan() {
        val text = ScanState.url.trim()
        if (text.isBlank()) {
            toast("Paste a link first", ToastTone.Bad)
            return
        }
        // A magnet link is not a page: it goes straight to the torrent engine.
        if (text.startsWith("magnet:", ignoreCase = true)) {
            if (Torrents.add(text) == null) {
                toast("That magnet link has no info hash in it", ToastTone.Bad)
            } else {
                ScanState.url = ""
                toast("Torrent added — see the Downloads page", ToastTone.Ok)
            }
            return
        }
        // Several links at once: every one that names a file is queued, the rest are left alone.
        val links = LINK.findAll(text).map { it.value }.distinct().toList()
        if (links.size > 1) {
            var added = 0
            for (link in links) {
                if (LinkKind.isDownloadable(link)) {
                    Downloads.add(link, Http.fileName(link), LinkKind.of(link))
                    added++
                }
            }
            if (added > 0) {
                ScanState.url = ""
                toast("$added links added to the queue", ToastTone.Ok)
                return
            }
        }
        ScanState.scanning = true
        ScanState.result = null
        ScanState.error = ""
        ScanState.filter = null
        scope.launch {
            val found = Scanner.scan(text)
            ScanState.scanning = false
            if (found.error != null) {
                ScanState.error = found.error
            } else {
                ScanState.result = found
                toast(
                    if (found.items.isEmpty()) "No files found on that page" else "${found.items.size} links found",
                    if (found.items.isEmpty()) ToastTone.Bad else ToastTone.Ok,
                )
            }
        }
    }

    // Queues one link, or a whole shelf of them, with any other address the same file was offered at.
    fun queueLinks(links: List<FoundLink>) {
        val page = ScanState.result ?: return
        if (links.isEmpty()) return
        for (item in links) {
            val mirrors =
                page.items
                    .filter { it.label == item.label && it.url != item.url }
                    .map { it.url }
            Downloads.add(
                url = item.url,
                name = item.label,
                kind = item.kind,
                pageUrl = page.pageUrl,
                pageTitle = page.title,
                headers = item.headers,
                mirrors = mirrors,
            )
        }
        toast(if (links.size == 1) "Added ${links.first().label} to the queue" else "${links.size} files queued", ToastTone.Ok)
    }

    // A link shared or opened from another app is scanned the moment this page sees it.
    LaunchedEffect(inbox) {
        val link = inbox ?: return@LaunchedEffect
        LinkInbox.clear()
        ScanState.url = link
        runScan()
    }

    // The clipboard is offered once, on the first look at an empty page.
    LaunchedEffect(Unit) {
        if (!Prefs.clipboardWatch) return@LaunchedEffect
        if (ScanState.url.isNotBlank() || ScanState.result != null) return@LaunchedEffect
        val text = readClipboard(context) ?: return@LaunchedEffect
        val link = LINK.find(text)?.value ?: return@LaunchedEffect
        ScanState.url = link
        toast("Link pasted from the clipboard", ToastTone.Plain)
    }

    val result = ScanState.result
    val grouped: List<Pair<Shelf, List<FoundLink>>> =
        result?.items?.groupBy { Shelf.of(it.url, it.kind) }?.let { byShelf ->
            Shelf.entries.mapNotNull { shelf -> byShelf[shelf]?.let { shelf to it } }
        } ?: emptyList()
    val shown = if (ScanState.filter == null) grouped else grouped.filter { it.first == ScanState.filter }

    Box(Modifier.fillMaxSize()) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = PebbleDim.navClearance + 190.dp),
    ) {
        item {
            PebbleTopBar(
                eyebrow = if (result != null) "${result.items.size} links" else "Paste a link",
                title = "PebbleFetch",
            )
        }

        if (ScanState.scanning) {
            item {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = PebbleDim.gutter, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PebbleSpinner(size = 20.dp)
                    Spacer(Modifier.width(12.dp))
                    Text("Reading the page…", style = PebbleType.body, color = pal.muted)
                }
            }
        }

        if (ScanState.error.isNotBlank()) {
            item {
                Box(Modifier.padding(horizontal = PebbleDim.gutter)) {
                    PebbleCard {
                        Column(Modifier.padding(PebbleDim.cardPad)) {
                            Text("Could not read that page", style = PebbleType.row, color = pal.danger)
                            Spacer(Modifier.height(4.dp))
                            Text(ScanState.error, style = PebbleType.body, color = pal.muted)
                            if (ScanState.error.contains("403") || ScanState.error.contains("bot check")) {
                                Spacer(Modifier.height(12.dp))
                                PebblePrimaryButton(
                                    text = "Open it in the Browser tab",
                                    icon = PebbleIcons.Globe,
                                    onClick = { onOpenBrowser(ScanState.url) },
                                )
                            }
                            Spacer(Modifier.height(10.dp))
                            PebbleSecondaryButton(
                                text = "Copy details",
                                icon = PebbleIcons.ContentCopy,
                                onClick = {
                                    copyText(context, "PebbleFetch ${com.pebblefetch.BuildConfig.VERSION_NAME}\nurl: ${ScanState.url}\nerror: ${ScanState.error}")
                                    toast("Details copied", ToastTone.Ok)
                                },
                            )
                        }
                    }
                }
            }
        }

        if (result != null) {
            item {
                Box(Modifier.padding(horizontal = PebbleDim.gutter, vertical = 4.dp)) {
                    PebbleCard {
                        Column(Modifier.padding(PebbleDim.cardPad)) {
                            Text(
                                result.title.ifBlank { result.pageUrl },
                                style = PebbleType.row,
                                color = pal.ink,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text =
                                    buildString {
                                        if (result.resolved) {
                                            append("Read from the site's own API — no waiting page, no adverts")
                                        } else {
                                            append(result.pageUrl.removePrefix("https://").removePrefix("http://").take(60))
                                            if (result.ignored > 0) append(" · ${result.ignored} ad links ignored")
                                        }
                                    },
                                style = PebbleType.caption,
                                color = pal.muted,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
            }

            if (result.items.isEmpty()) {
                item {
                    Box(Modifier.padding(horizontal = PebbleDim.gutter)) {
                        PebbleCard {
                            Column(Modifier.padding(PebbleDim.cardPad)) {
                                Text("Nothing downloadable here", style = PebbleType.row, color = pal.ink)
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    "The page's files may be loaded by a script after it opens. Open it in a browser, " +
                                        "long-press the file and share the link here instead.",
                                    style = PebbleType.body,
                                    color = pal.muted,
                                )
                            }
                        }
                    }
                }
            }

            // The shelves: one pill per kind of thing the page is holding, so a long list can be
            // narrowed with a thumb before it is read.
            item {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = PebbleDim.gutter, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PebblePill(
                        text = "All ${result.items.size}",
                        onClick = { ScanState.filter = null },
                        selected = ScanState.filter == null,
                    )
                    grouped.forEach { (shelf, links) ->
                        PebblePill(
                            text = "${shelf.label} ${links.size}",
                            onClick = { ScanState.filter = if (ScanState.filter == shelf) null else shelf },
                            selected = ScanState.filter == shelf,
                        )
                    }
                    PebblePill(
                        text = "Queue all",
                        onClick = { queueLinks(shown.flatMap { it.second }) },
                        icon = PebbleIcons.Download,
                    )
                }
            }

            shown.forEach { (shelf, links) ->
                item(key = "shelf-" + shelf.name) {
                    Box(Modifier.padding(horizontal = PebbleDim.gutter)) {
                        PebbleSectionLabel(
                            text = "${shelf.label} · ${links.size}",
                            trailing = {
                                PebblePill(
                                    text = "Get all",
                                    onClick = { queueLinks(links) },
                                    icon = PebbleIcons.Download,
                                )
                            },
                        )
                    }
                }
                itemsIndexed(links, key = { _, item -> item.url }) { index, item ->
                    Box(Modifier.padding(horizontal = PebbleDim.gutter, vertical = 5.dp)) {
                        PebblePopIn(index = index) {
                            FoundRow(
                                item = item,
                                onDownload = { queueLinks(listOf(item)) },
                            )
                        }
                    }
                }
            }
        }
    }

    // The command bar: the field and the two buttons, at the foot of the page where the thumb is.
    Column(
        Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .padding(bottom = PebbleDim.navClearance),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(24.dp)
                .background(
                    androidx.compose.ui.graphics.Brush.verticalGradient(
                        listOf(androidx.compose.ui.graphics.Color.Transparent, pebble.bg),
                    ),
                ),
        )
        Column(Modifier.background(pebble.bg).padding(horizontal = PebbleDim.gutter)) {
            PebbleCard {
                Column(Modifier.padding(PebbleDim.cardPad)) {
                    PebbleTextField(
                        value = ScanState.url,
                        onValueChange = { ScanState.url = it },
                        placeholder = "https://a-page, several links, or a magnet:",
                        leading = PebbleIcons.Link,
                        onSubmit = { runScan() },
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PebblePrimaryButton(
                            text = "Scan",
                            icon = PebbleIcons.Search,
                            onClick = { runScan() },
                            enabled = !ScanState.scanning,
                            modifier = Modifier.weight(1f),
                        )
                        PebbleSecondaryButton(
                            text = "Paste",
                            icon = PebbleIcons.ContentCopy,
                            onClick = {
                                val text = readClipboard(context)
                                val link = text?.let { LINK.find(it)?.value }
                                if (link == null) {
                                    toast("Nothing that looks like a link on the clipboard", ToastTone.Bad)
                                } else {
                                    ScanState.url = link
                                    toast("Link pasted", ToastTone.Ok)
                                }
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
    }
}

@Composable
private fun FoundRow(
    item: FoundLink,
    onDownload: () -> Unit,
) {
    val pal = pebble
    PebbleCard {
        Row(
            Modifier.padding(horizontal = PebbleDim.cardPad, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            KindTile(item.kind)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    item.label,
                    style = PebbleType.row,
                    color = pal.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    buildString {
                        append(item.kind.label)
                        if (item.host.isNotBlank()) append(" · ${item.host}")
                        if (item.note.isNotBlank()) append(" · ${item.note}")
                    },
                    style = PebbleType.caption,
                    color = pal.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(10.dp))
            PebbleRoundButton(
                icon = PebbleIcons.Download,
                description = "Download ${item.label}",
                onClick = onDownload,
                filled = true,
                size = 40.dp,
                iconSize = 18.dp,
            )
        }
    }
}

@Composable
private fun KindTile(kind: LinkKind) {
    val pal = pebble
    Box(
        Modifier
            .size(42.dp)
            .clip(RoundedCornerShape(PebbleDim.tile))
            .background(pal.soft),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = kindIcon(kind),
            contentDescription = kind.label,
            tint = pal.accentDeep,
            modifier = Modifier.size(20.dp),
        )
    }
}

private fun kindIcon(kind: LinkKind): ImageVector =
    when (kind) {
        LinkKind.VIDEO -> PebbleIcons.Videocam
        LinkKind.PLAYLIST -> PebbleIcons.Playlist
        LinkKind.AUDIO -> PebbleIcons.MusicNote
        LinkKind.IMAGE -> PebbleIcons.Image
        LinkKind.FILE -> PebbleIcons.Article
    }

private fun readClipboard(context: Context): String? {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
    val clip = cm.primaryClip ?: return null
    if (clip.itemCount == 0) return null
    return clip.getItemAt(0).coerceToText(context).toString().trim()
}

/** Puts text on the clipboard. */
private fun copyText(
    context: Context,
    text: String,
) {
    val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    manager.setPrimaryClip(android.content.ClipData.newPlainText("PebbleFetch", text))
}
