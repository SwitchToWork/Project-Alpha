package com.pebblefetch.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.pebblefetch.BuildConfig
import com.pebblefetch.ui.pebble.PebbleDim
import com.pebblefetch.ui.pebble.PebbleGroup
import com.pebblefetch.ui.pebble.PebbleTopBar
import com.pebblefetch.ui.theme.PebbleType
import com.pebblefetch.ui.theme.pebble

/** The About page: what PebbleFetch is, how it reads a page, and whose work it is built on. */
@Composable
fun AboutScreen(onBack: () -> Unit) {
    val pal = pebble
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 32.dp),
    ) {
        item {
            PebbleTopBar(
                eyebrow = "Version ${BuildConfig.VERSION_NAME}",
                title = "About",
                onBack = onBack,
            )
        }

        item {
            Column(Modifier.padding(horizontal = PebbleDim.gutter)) {
                PebbleGroup(header = "What it does") {
                    Column(Modifier.padding(PebbleDim.cardPad)) {
                        Text(
                            "Paste a link — or share one into PebbleFetch — and it reads the page, drops the " +
                                "adverts and trackers, and offers you the real files underneath: video, audio, " +
                                "images, streams and plain files.",
                            style = PebbleType.body,
                            color = pal.ink,
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "A chosen file downloads into Downloads/PebbleFetch. Pause it, close the app, come " +
                                "back: it picks up from where it stopped.",
                            style = PebbleType.body,
                            color = pal.ink,
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))

                PebbleGroup(header = "How it reads a page") {
                    Column(Modifier.padding(PebbleDim.cardPad)) {
                        Text(
                            "1.  The page's HTML is fetched once, as a browser would fetch it.",
                            style = PebbleType.body,
                            color = pal.ink,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "2.  Links are collected from <video> and <audio> tags, from Open Graph and " +
                                "Twitter cards, and from the page's own inline scripts.",
                            style = PebbleType.body,
                            color = pal.ink,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "3.  Ad, tracker and analytics hosts are left out, and each remaining link is " +
                                "labelled by its kind.",
                            style = PebbleType.body,
                            color = pal.ink,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "4.  An HLS stream (.m3u8) is fetched segment by segment into one file. Encrypted " +
                                "streams are refused — PebbleFetch does not break DRM.",
                            style = PebbleType.body,
                            color = pal.ink,
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))

                PebbleGroup(header = "Credits") {
                    Column(Modifier.padding(PebbleDim.cardPad)) {
                        Text(
                            "PebbleFetch is built on the Pebble design system: the palettes, the type scale and " +
                                "the components come from Uplixa and PebbleTube, by the same author.",
                            style = PebbleType.body,
                            color = pal.ink,
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "PebbleFetch (C) 2026 · Licensed under GPL-3.0",
                            style = PebbleType.caption,
                            color = pal.muted,
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))

                PebbleGroup(header = "What it will not do") {
                    Column(Modifier.padding(PebbleDim.cardPad)) {
                        Text(
                            "It downloads only what a page serves to anyone who opens it. It does not sign in, " +
                                "does not pay for anything, and does not remove copy protection.",
                            style = PebbleType.body,
                            color = pal.ink,
                        )
                    }
                }
                Spacer(Modifier.height(20.dp))
                Text(
                    "Build ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                    style = PebbleType.caption,
                    color = pal.muted,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
        }
    }
}
