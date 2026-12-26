package com.pebblefetch.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pebblefetch.core.Prefs
import com.pebblefetch.ui.pebble.LocalOverlayState
import com.pebblefetch.ui.pebble.OverlayState
import com.pebblefetch.ui.pebble.PebbleDim
import com.pebblefetch.ui.pebble.PebbleIcons
import com.pebblefetch.ui.pebble.PebbleNavBar
import com.pebblefetch.ui.pebble.PebblePage
import com.pebblefetch.ui.pebble.PebbleTab
import com.pebblefetch.ui.pebble.PebbleToast
import com.pebblefetch.ui.pebble.ToastTone
import com.pebblefetch.ui.screens.AboutScreen
import com.pebblefetch.ui.screens.BrowserScreen
import com.pebblefetch.ui.screens.BrowserState
import com.pebblefetch.ui.screens.DownloadsScreen
import com.pebblefetch.ui.screens.ScanScreen
import com.pebblefetch.ui.screens.SettingsScreen
import com.pebblefetch.ui.theme.PaletteId
import com.pebblefetch.ui.theme.PebbleFetchTheme
import com.pebblefetch.ui.theme.ThemeMode
import com.pebblefetch.ui.theme.pebble
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Where a shared or opened link waits until the Scan page is on screen.
 *
 * The activity hands a link over here, and the page picks it up once and clears it, so a
 * configuration change does not scan the same link twice.
 */
object LinkInbox {
    private val _link = MutableStateFlow<String?>(null)
    val link: StateFlow<String?> = _link

    private val LINK = Regex("""https?://[^\s"']+""")

    fun offer(intent: Intent?) {
        if (intent == null) return
        val text =
            when (intent.action) {
                Intent.ACTION_VIEW -> intent.dataString
                Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
                else -> null
            } ?: return
        val url = LINK.find(text)?.value ?: text.trim().takeIf { it.startsWith("http") } ?: return
        _link.value = url
    }

    fun clear() {
        _link.value = null
    }
}

/** The three pages, in the order the nav bar shows them. */
enum class Tab(
    val label: String,
    val icon: ImageVector,
) {
    SCAN("Scan", PebbleIcons.Search),
    BROWSER("Browser", PebbleIcons.Globe),
    DOWNLOADS("Downloads", PebbleIcons.Download),
    SETTINGS("Settings", PebbleIcons.Settings),
}

private data class ToastMessage(
    val text: String,
    val tone: ToastTone,
)

/**
 * The app: a page, a floating nav bar, and one voice for everything it has to say.
 *
 * The theme is read from the settings store here and nowhere else, so changing the palette repaints
 * the whole tree from one place. Tabs cross-fade rather than slide: a tab is a place, not a step.
 */
@Composable
fun PebbleFetchRoot() {
    val look by Prefs.look.collectAsStateWithLifecycle()

    PebbleFetchTheme(
        palette = PaletteId.fromKey(look.palette),
        mode = ThemeMode.fromKey(look.mode),
        accentKey = look.accent,
    ) {
        val overlay = remember { OverlayState() }
        var tab by remember { mutableStateOf(Tab.SCAN) }
        var showAbout by remember { mutableStateOf(false) }
        var toast by remember { mutableStateOf<ToastMessage?>(null) }

        val showToast: (String, ToastTone) -> Unit = { text, tone ->
            toast = ToastMessage(text, tone)
        }

        // Back is navigation before it is exit: from About back to the page it came from, from any
        // tab back to Scan, and only then out of the app.
        BackHandler(enabled = showAbout) { showAbout = false }
        BackHandler(enabled = tab != Tab.SCAN && !showAbout) { tab = Tab.SCAN }

        LaunchedEffect(toast) {
            if (toast != null) {
                delay(2_600)
                toast = null
            }
        }

        CompositionLocalProvider(LocalOverlayState provides overlay) {
            PebblePage {
                Box(Modifier.fillMaxSize()) {
                    AnimatedContent(
                        targetState = tab,
                        transitionSpec = {
                            (
                                fadeIn(tween(durationMillis = 280, delayMillis = 40)) +
                                    scaleIn(initialScale = 0.97f, animationSpec = tween(280))
                                ) togetherWith (
                                fadeOut(tween(120)) +
                                    scaleOut(targetScale = 1.02f, animationSpec = tween(120))
                                )
                        },
                        label = "tab",
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .statusBarsPadding(),
                    ) { current ->
                        when (current) {
                            Tab.SCAN -> ScanScreen(
                                toast = showToast,
                                onOpenBrowser = { link ->
                                    BrowserState.url = link
                                    tab = Tab.BROWSER
                                },
                            )
                            Tab.BROWSER -> BrowserScreen(toast = showToast)
                            Tab.DOWNLOADS -> DownloadsScreen(toast = showToast)
                            Tab.SETTINGS -> SettingsScreen(toast = showToast, onAbout = { showAbout = true })
                        }
                    }

                    AnimatedVisibility(
                        visible = !overlay.open && !showAbout,
                        enter = slideInVertically(tween(220)) { height -> height } + fadeIn(tween(160)),
                        exit = slideOutVertically(tween(180)) { height -> height } + fadeOut(tween(120)),
                        modifier = Modifier.align(Alignment.BottomCenter),
                    ) {
                        PebbleNavBar(
                            tabs = Tab.entries.map { PebbleTab(icon = it.icon, label = it.label) },
                            selected = tab.ordinal,
                            onSelect = { index -> tab = Tab.entries[index] },
                        )
                    }

                    if (showAbout) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .statusBarsPadding()
                                .background(pebble.bg),
                        ) {
                            AboutScreen(onBack = { showAbout = false })
                        }
                    }

                    toast?.let { message ->
                        PebbleToast(
                            text = message.text,
                            tone = message.tone,
                            modifier =
                                Modifier
                                    .align(Alignment.BottomCenter)
                                    .systemBarsPadding()
                                    .padding(bottom = PebbleDim.navClearance),
                        )
                    }
                }
            }
        }
    }
}
