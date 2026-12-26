package com.pebblefetch.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pebblefetch.core.Prefs
import com.pebblefetch.ui.pebble.PebbleCard
import com.pebblefetch.ui.pebble.PebbleDim
import com.pebblefetch.ui.pebble.PebbleDivider
import com.pebblefetch.ui.pebble.PebbleGroup
import com.pebblefetch.ui.pebble.PebbleIcons
import com.pebblefetch.ui.pebble.PebbleNavRow
import com.pebblefetch.ui.pebble.PebbleSegmented
import com.pebblefetch.ui.pebble.PebbleSheet
import com.pebblefetch.ui.pebble.PebbleSheetTitle
import com.pebblefetch.ui.pebble.PebbleTextField
import com.pebblefetch.ui.pebble.PebbleToggleRow
import com.pebblefetch.ui.pebble.PebbleTopBar
import com.pebblefetch.ui.pebble.ToastTone
import com.pebblefetch.ui.theme.Accents
import com.pebblefetch.ui.theme.PaletteId
import com.pebblefetch.ui.theme.PebbleType
import com.pebblefetch.ui.theme.ThemeMode
import com.pebblefetch.ui.theme.pebble

/**
 * The Settings page: the room the app is drawn in, and the three rules the downloader follows.
 *
 * Everything here writes to [Prefs], which bumps a counter the whole app collects — so choosing a
 * palette repaints the app behind the sheet before the sheet has closed.
 */
@Composable
fun SettingsScreen(
    toast: (String, ToastTone) -> Unit,
    onAbout: () -> Unit,
) {
    val pal = pebble
    // Collected so this page redraws when a setting changes.
    val version by Prefs.version.collectAsStateWithLifecycle()

    var showPalettes by remember { mutableStateOf(false) }
    var showAccents by remember { mutableStateOf(false) }
    var showAgent by remember { mutableStateOf(false) }
    var agentDraft by remember { mutableStateOf(Prefs.userAgent) }
    var showSpeed by remember { mutableStateOf(false) }
    var speedDraft by remember { mutableStateOf("") }
    var showSchedule by remember { mutableStateOf(false) }
    var startDraft by remember { mutableStateOf("") }
    var endDraft by remember { mutableStateOf("") }

    val palette = PaletteId.fromKey(Prefs.palette)
    val mode = ThemeMode.fromKey(Prefs.themeMode)
    val accent = Accents.fromKey(Prefs.accent)

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = PebbleDim.navClearance + 16.dp),
    ) {
        item {
            PebbleTopBar(eyebrow = "PebbleFetch", title = "Settings")
        }

        item {
            Column(Modifier.padding(horizontal = PebbleDim.gutter)) {
                PebbleGroup(header = "Look", footer = "Every page is drawn from this one palette.") {
                    PebbleNavRow(
                        title = "Palette",
                        subtitle = "${palette.label} — ${palette.blurb}",
                        icon = PebbleIcons.Palette,
                        chevron = true,
                        onClick = { showPalettes = true },
                    )
                    PebbleDivider(startInset = 58.dp)
                    PebbleNavRow(
                        title = "Accent",
                        subtitle = if (accent.hex == null) "The palette's own accent" else accent.label,
                        icon = PebbleIcons.Brush,
                        chevron = true,
                        onClick = { showAccents = true },
                    )
                    PebbleDivider(startInset = 58.dp)
                    Column(Modifier.padding(horizontal = PebbleDim.cardPad, vertical = 12.dp)) {
                        Text("Theme", style = PebbleType.row, color = pal.ink)
                        Spacer(Modifier.height(10.dp))
                        PebbleSegmented(
                            options = ThemeMode.entries.map { it.label },
                            selected = mode.ordinal,
                            onSelect = { Prefs.themeMode = ThemeMode.entries[it].key },
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))

                PebbleGroup(
                    header = "Fetching",
                    footer = "Ad and tracker links are dropped while the page is read, before anything is offered.",
                ) {
                    PebbleToggleRow(
                        icon = PebbleIcons.ContentCopy,
                        title = "Watch the clipboard",
                        subtitle = "Offer a copied link the moment the app opens",
                        checked = Prefs.clipboardWatch,
                        onCheckedChange = { Prefs.clipboardWatch = it },
                    )
                    PebbleDivider(startInset = 58.dp)
                    PebbleToggleRow(
                        icon = PebbleIcons.Shield,
                        title = "Block ad links",
                        subtitle = "Leave out adverts, trackers and analytics",
                        checked = Prefs.blockTrackers,
                        onCheckedChange = { Prefs.blockTrackers = it },
                    )
                    PebbleDivider(startInset = 58.dp)
                    PebbleToggleRow(
                        icon = PebbleIcons.Folder,
                        title = "Unpack .zip files",
                        subtitle = "When a zip finishes, unpack it into a folder beside it",
                        checked = Prefs.autoExtract,
                        onCheckedChange = { Prefs.autoExtract = it },
                    )
                    PebbleDivider(startInset = 58.dp)
                    PebbleToggleRow(
                        icon = PebbleIcons.Wifi,
                        title = "Wi-Fi only",
                        subtitle = "Wait for an unmetered network before downloading",
                        checked = Prefs.wifiOnly,
                        onCheckedChange = { Prefs.wifiOnly = it },
                    )
                    PebbleDivider(startInset = 58.dp)
                    Column(Modifier.padding(horizontal = PebbleDim.cardPad, vertical = 12.dp)) {
                        Text("Downloads at once", style = PebbleType.row, color = pal.ink)
                        Spacer(Modifier.height(10.dp))
                        PebbleSegmented(
                            options = listOf("1", "2", "3", "4"),
                            selected = Prefs.maxConcurrent - 1,
                            onSelect = { Prefs.maxConcurrent = it + 1 },
                        )
                    }
                    PebbleDivider(startInset = 58.dp)
                    Column(Modifier.padding(horizontal = PebbleDim.cardPad, vertical = 12.dp)) {
                        Text("Connections per file", style = PebbleType.row, color = pal.ink)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "One file split across this many connections. Only used when the server allows it.",
                            style = PebbleType.caption,
                            color = pal.muted,
                        )
                        Spacer(Modifier.height(10.dp))
                        PebbleSegmented(
                            options = listOf("1", "2", "4", "8", "16"),
                            selected = listOf(1, 2, 4, 8, 16).indexOf(Prefs.connections).coerceAtLeast(0),
                            onSelect = { Prefs.connections = listOf(1, 2, 4, 8, 16)[it] },
                        )
                    }
                    PebbleDivider(startInset = 58.dp)
                    PebbleNavRow(
                        title = "Speed limit",
                        subtitle = if (Prefs.speedLimitKb == 0) "No ceiling" else "${Prefs.speedLimitKb} KB/s",
                        icon = PebbleIcons.Speed,
                        chevron = true,
                        onClick = {
                            speedDraft = if (Prefs.speedLimitKb == 0) "" else Prefs.speedLimitKb.toString()
                            showSpeed = true
                        },
                    )
                    PebbleDivider(startInset = 58.dp)
                    PebbleToggleRow(
                        icon = PebbleIcons.Clock,
                        title = "Download window",
                        subtitle = "Only start downloads between the two times",
                        checked = Prefs.scheduleEnabled,
                        onCheckedChange = { Prefs.scheduleEnabled = it },
                    )
                    PebbleDivider(startInset = 58.dp)
                    PebbleNavRow(
                        title = "Window",
                        subtitle = "${clock(Prefs.scheduleStart)} – ${clock(Prefs.scheduleEnd)}",
                        icon = PebbleIcons.CalendarMonth,
                        chevron = true,
                        onClick = {
                            startDraft = clock(Prefs.scheduleStart)
                            endDraft = clock(Prefs.scheduleEnd)
                            showSchedule = true
                        },
                    )
                    PebbleDivider(startInset = 58.dp)
                    PebbleNavRow(
                        title = "User-Agent",
                        subtitle = if (Prefs.userAgent.isBlank()) "The built-in browser string" else Prefs.userAgent,
                        icon = PebbleIcons.Globe,
                        chevron = true,
                        onClick = {
                            agentDraft = Prefs.userAgent
                            showAgent = true
                        },
                    )
                }
                Spacer(Modifier.height(14.dp))

                PebbleGroup(
                    header = "Browser",
                    footer = "Blocked requests are answered with an empty reply, so the advert's script never runs; the boxes it would have filled are hidden afterwards. Turn blocking off from the shield button on the page if a site breaks.",
                ) {
                    PebbleToggleRow(
                        icon = PebbleIcons.Shield,
                        title = "Block adverts in the browser",
                        subtitle = "Ad, tracker and analytics requests never leave the page",
                        checked = Prefs.browserBlockAds,
                        onCheckedChange = { Prefs.browserBlockAds = it },
                    )
                    PebbleDivider(startInset = 58.dp)
                    PebbleToggleRow(
                        icon = PebbleIcons.Hidden,
                        title = "Hide empty ad boxes",
                        subtitle = "Collapse the placeholders a blocked advert leaves behind",
                        checked = Prefs.browserHidePlaceholders,
                        onCheckedChange = { Prefs.browserHidePlaceholders = it },
                    )
                }
                Spacer(Modifier.height(14.dp))

                PebbleGroup(header = "App") {
                    PebbleNavRow(
                        title = "About PebbleFetch",
                        subtitle = "Version, credits and the licence",
                        icon = PebbleIcons.Info,
                        chevron = true,
                        onClick = onAbout,
                    )
                }
                Spacer(Modifier.height(14.dp))

                Text(
                    "Downloads land in Downloads/PebbleFetch.",
                    style = PebbleType.caption,
                    color = pal.muted,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
                Spacer(Modifier.height(20.dp))
            }
        }
    }

    if (showPalettes) {
        PaletteSheet(
            current = palette.key,
            onPick = {
                Prefs.palette = it.key
                showPalettes = false
                toast("${it.label} it is", ToastTone.Plain)
            },
            onDismiss = { showPalettes = false },
        )
    }

    if (showAccents) {
        AccentSheet(
            current = accent.key,
            onPick = {
                Prefs.accent = it.key
                showAccents = false
                toast("Accent set to ${it.label}", ToastTone.Plain)
            },
            onDismiss = { showAccents = false },
        )
    }

    if (showSpeed) {
        PebbleSheet(onDismiss = { showSpeed = false }) {
            PebbleSheetTitle(
                title = "Speed limit",
                subtitle = "A ceiling for every download, in KB/s. Leave it empty for no ceiling.",
            )
            PebbleTextField(
                value = speedDraft,
                onValueChange = { speedDraft = it.filter { c -> c.isDigit() }.take(6) },
                placeholder = "e.g. 500",
                onSubmit = {
                    Prefs.speedLimitKb = speedDraft.toIntOrNull() ?: 0
                    showSpeed = false
                    toast(if (Prefs.speedLimitKb == 0) "No speed limit" else "Limited to ${Prefs.speedLimitKb} KB/s", ToastTone.Ok)
                },
            )
            Spacer(Modifier.height(12.dp))
            PebbleNavRow(
                title = "No limit",
                icon = PebbleIcons.Speed,
                onClick = {
                    Prefs.speedLimitKb = 0
                    showSpeed = false
                    toast("No speed limit", ToastTone.Plain)
                },
            )
            Spacer(Modifier.height(8.dp))
        }
    }

    if (showSchedule) {
        PebbleSheet(onDismiss = { showSchedule = false }) {
            PebbleSheetTitle(
                title = "Download window",
                subtitle = "A 24-hour clock, HH:MM. A window that starts after it ends runs past midnight.",
            )
            PebbleTextField(
                value = startDraft,
                onValueChange = { startDraft = it.take(5) },
                placeholder = "Start, e.g. 23:00",
            )
            Spacer(Modifier.height(10.dp))
            PebbleTextField(
                value = endDraft,
                onValueChange = { endDraft = it.take(5) },
                placeholder = "End, e.g. 06:00",
                onSubmit = {
                    val from = minutesOf(startDraft)
                    val to = minutesOf(endDraft)
                    if (from == null || to == null) {
                        toast("Write the times as HH:MM", ToastTone.Bad)
                    } else {
                        Prefs.scheduleStart = from
                        Prefs.scheduleEnd = to
                        Prefs.scheduleEnabled = true
                        showSchedule = false
                        toast("Downloads run ${clock(from)} – ${clock(to)}", ToastTone.Ok)
                    }
                },
            )
            Spacer(Modifier.height(8.dp))
        }
    }

    if (showAgent) {
        PebbleSheet(onDismiss = { showAgent = false }) {
            PebbleSheetTitle(
                title = "User-Agent",
                subtitle = "The browser string sent to sites. Blank uses PebbleFetch's own.",
            )
            PebbleTextField(
                value = agentDraft,
                onValueChange = { agentDraft = it },
                placeholder = "Mozilla/5.0 (Linux; Android 14) …",
                onSubmit = {
                    Prefs.userAgent = agentDraft.trim()
                    showAgent = false
                    toast("User-Agent saved", ToastTone.Ok)
                },
            )
            Spacer(Modifier.height(12.dp))
            PebbleNavRow(
                title = "Use the built-in one",
                icon = PebbleIcons.Undo,
                chevron = false,
                onClick = {
                    Prefs.userAgent = ""
                    showAgent = false
                    toast("Back to the built-in User-Agent", ToastTone.Plain)
                },
            )
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun PaletteSheet(
    current: String,
    onPick: (PaletteId) -> Unit,
    onDismiss: () -> Unit,
) {
    PebbleSheet(onDismiss = onDismiss) {
        PebbleSheetTitle(
            title = "Palette",
            subtitle = "Each one is a light room, a dark room and a black room.",
        )
        LazyColumn(Modifier.height(440.dp)) {
            items(PaletteId.entries, key = { it.key }) { id ->
                PickerRow(
                    title = id.label,
                    subtitle = id.blurb,
                    selected = id.key == current,
                    onClick = { onPick(id) },
                )
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun AccentSheet(
    current: String,
    onPick: (com.pebblefetch.ui.theme.AccentOption) -> Unit,
    onDismiss: () -> Unit,
) {
    PebbleSheet(onDismiss = onDismiss) {
        PebbleSheetTitle(
            title = "Accent",
            subtitle = "One colour, put on whichever palette you chose.",
        )
        LazyColumn(Modifier.height(400.dp)) {
            items(Accents.all, key = { it.key }) { option ->
                PickerRow(
                    title = option.label,
                    subtitle = option.hex ?: "The palette's own accent",
                    selected = option.key == current,
                    onClick = { onPick(option) },
                )
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun PickerRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val pal = pebble
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(PebbleDim.panel))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(if (selected) pal.accent else pal.panel),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Icon(PebbleIcons.Check, null, tint = pal.onAccent, modifier = Modifier.size(18.dp))
            } else {
                Text(title.take(1).uppercase(), style = PebbleType.pill, color = pal.muted)
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = PebbleType.row, color = pal.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = PebbleType.caption, color = pal.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Minutes from midnight as HH:MM. */
private fun clock(minutes: Int): String = "%02d:%02d".format(minutes / 60, minutes % 60)

/** HH:MM as minutes from midnight, or null when it is not a time. */
private fun minutesOf(text: String): Int? {
    val parts = text.trim().split(":")
    if (parts.size != 2) return null
    val hour = parts[0].toIntOrNull() ?: return null
    val minute = parts[1].toIntOrNull() ?: return null
    if (hour !in 0..23 || minute !in 0..59) return null
    return hour * 60 + minute
}
