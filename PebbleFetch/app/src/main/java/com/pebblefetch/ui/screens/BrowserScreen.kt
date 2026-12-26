package com.pebblefetch.ui.screens

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.viewinterop.AndroidView
import com.pebblefetch.core.Prefs
import com.pebblefetch.net.AdBlock
import com.pebblefetch.net.Downloads
import com.pebblefetch.net.Http
import com.pebblefetch.net.LinkKind
import com.pebblefetch.ui.pebble.PebbleCard
import com.pebblefetch.ui.pebble.PebbleDim
import com.pebblefetch.ui.pebble.PebbleIcons
import com.pebblefetch.ui.pebble.PebbleNavRow
import com.pebblefetch.ui.pebble.PebblePill
import com.pebblefetch.ui.pebble.PebbleRoundButton
import com.pebblefetch.ui.pebble.PebbleSheet
import com.pebblefetch.ui.pebble.PebbleSheetTitle
import com.pebblefetch.ui.pebble.PebbleTextField
import com.pebblefetch.ui.pebble.PebbleTopBar
import com.pebblefetch.ui.pebble.ToastTone
import com.pebblefetch.ui.theme.PebbleType
import com.pebblefetch.ui.theme.pebble
import org.json.JSONArray
import java.io.ByteArrayInputStream

/** Where the browser tab was left, so switching tabs does not throw the page away. */
object BrowserState {
    var url by mutableStateOf("")
    var title by mutableStateOf("")
    var found by mutableStateOf<List<String>>(emptyList())
}

/** The selector list the page's leftovers are hidden with, once their script is blocked. */
private const val COSMETIC_JS =
    """(function(){
var sels=['ins.adsbygoogle','.adsbygoogle','[id*="google_ads"]','[id^="ad-"]','[id*="div-gpt-ad"]','[class*="ad-banner"]','[class^="ads"]','[class*="sponsored"]','[data-ad]','iframe[src*="doubleclick"]','iframe[src*="googlesyndication"]','iframe[src*="adservice"]','[aria-label="Advertisement"]'];
sels.forEach(function(s){document.querySelectorAll(s).forEach(function(e){e.style.setProperty('display','none','important')})});
document.querySelectorAll('div,section,aside').forEach(function(e){var cs=getComputedStyle(e);if((cs.position==='fixed'||cs.position==='sticky')&&e.offsetHeight>innerHeight*0.35&&e.querySelector('iframe,a')){e.style.setProperty('display','none','important')}});
})();"""

/** Collects the files a page is holding, for the list under the page. */
private const val COLLECT_JS =
    """(function(){
var out=[];
document.querySelectorAll('video,audio,source,img').forEach(function(e){var s=e.currentSrc||e.src||e.getAttribute('data-src')||'';if(s.indexOf('http')===0)out.push(s)});
document.querySelectorAll('a[href]').forEach(function(a){var h=a.href;if(/\.(apk|zip|pdf|mp4|mp3|rar|7z|iso|epub|docx?|xlsx?|pptx?)(\?|$)/i.test(h))out.push(h)});
return JSON.stringify(out);})()"""

/**
 * The Browser tab: a real page, with the adverts taken out, and everything a thumb needs at the
 * foot of the screen.
 *
 * Every request the page makes is checked against the same blocklist the scanner uses and, when it
 * matches, answered with an empty reply — so the advert's script never runs. The boxes those scripts
 * would have filled are hidden afterwards by a stylesheet rule set, because a blocked advert leaves a
 * hole in the layout. Files the page links to are collected in a sheet under the page.
 *
 * The address field and the three round buttons sit at the bottom, the way a one-handed browser
 * does it: nothing this tab is for needs a stretch to the top of the screen.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BrowserScreen(toast: (String, ToastTone) -> Unit) {
    val pal = pebble
    val context = LocalContext.current
    var address by remember { mutableStateOf(BrowserState.url) }
    var loading by remember { mutableStateOf(false) }
    var blocking by remember { mutableStateOf(Prefs.browserBlockAds) }
    var found by remember { mutableStateOf(BrowserState.found) }
    var showFound by remember { mutableStateOf(false) }
    var web by remember { mutableStateOf<WebView?>(null) }

    fun go(target: String) {
        val clean = target.trim()
        if (clean.isBlank()) return
        val url = if (clean.startsWith("http://") || clean.startsWith("https://")) clean else "https://$clean"
        address = url
        BrowserState.url = url
        web?.loadUrl(url)
    }

    fun queue(link: String) {
        Downloads.add(link, Http.fileName(link), LinkKind.of(link), pageUrl = BrowserState.url)
        toast("Added ${Http.fileName(link)} to the queue", ToastTone.Ok)
    }

    Column(Modifier.fillMaxSize()) {
        PebbleTopBar(
            eyebrow = if (blocking) "Ad blocking on" else "Ad blocking off",
            title = "Browser",
            actions = {
                PebbleRoundButton(
                    icon = if (blocking) PebbleIcons.Shield else PebbleIcons.Block,
                    description = if (blocking) "Turn ad blocking off for this page" else "Turn ad blocking on",
                    onClick = {
                        blocking = !blocking
                        toast(if (blocking) "Ad blocking on" else "Ad blocking off for this visit", ToastTone.Plain)
                        web?.reload()
                    },
                    filled = blocking,
                    iconSize = 18.dp,
                )
                PebbleRoundButton(
                    icon = PebbleIcons.Refresh,
                    description = "Reload",
                    onClick = { web?.reload() },
                    iconSize = 18.dp,
                )
            },
        )

        Box(
            Modifier
                .padding(horizontal = PebbleDim.gutter)
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(PebbleDim.card))
                .background(pal.card),
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.loadWithOverviewMode = true
                        settings.useWideViewPort = true
                        settings.builtInZoomControls = true
                        settings.displayZoomControls = false
                        settings.userAgentString = Http.userAgent()
                        setBackgroundColor(android.graphics.Color.TRANSPARENT)
                        webViewClient =
                            object : WebViewClient() {
                                override fun shouldInterceptRequest(
                                    view: WebView,
                                    request: WebResourceRequest,
                                ): WebResourceResponse? {
                                    val target = request.url.toString()
                                    if (blocking && AdBlock.isAd(target)) return blockedReply()
                                    return super.shouldInterceptRequest(view, request)
                                }

                                override fun shouldOverrideUrlLoading(
                                    view: WebView,
                                    request: WebResourceRequest,
                                ): Boolean {
                                    val target = request.url.toString()
                                    if (LinkKind.isDownloadable(target)) {
                                        queue(target)
                                        return true
                                    }
                                    return false
                                }

                                override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                                    loading = true
                                    address = url.orEmpty()
                                }

                                override fun onPageFinished(view: WebView, url: String?) {
                                    loading = false
                                    address = url.orEmpty()
                                    BrowserState.url = url.orEmpty()
                                    BrowserState.title = view.title.orEmpty()
                                    if (Prefs.browserHidePlaceholders) view.evaluateJavascript(COSMETIC_JS, null)
                                    view.evaluateJavascript(COLLECT_JS) { raw ->
                                        val list =
                                            runCatching {
                                                val text = raw.trim().removeSurrounding("\"").replace("\\\"", "\"")
                                                val array = JSONArray(text)
                                                (0 until array.length()).map { array.getString(it) }.distinct().take(40)
                                            }.getOrDefault(emptyList())
                                        found = list
                                        BrowserState.found = list
                                    }
                                }
                            }
                        webChromeClient =
                            object : WebChromeClient() {
                                override fun onProgressChanged(view: WebView, newProgress: Int) {
                                    loading = newProgress < 100
                                }
                            }
                        web = this
                        if (BrowserState.url.isNotBlank()) loadUrl(BrowserState.url)
                    }
                },
            )
        }

        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = PebbleDim.gutter, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text =
                    when {
                        loading -> "Loading…"
                        found.isEmpty() -> "No files spotted on this page yet."
                        else -> "${found.size} files on this page"
                    },
                style = PebbleType.caption,
                color = pal.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (found.isNotEmpty()) {
                PebblePill("Show files", onClick = { showFound = true }, icon = PebbleIcons.Download)
            }
        }

        // The command bar: the field, then back, forward and go — all under the thumb.
        Column(
            Modifier
                .fillMaxWidth()
                .padding(bottom = PebbleDim.navClearance),
        ) {
            Column(Modifier.background(pal.bg).padding(horizontal = PebbleDim.gutter)) {
                PebbleCard {
                    Column(Modifier.padding(PebbleDim.cardPad)) {
                        PebbleTextField(
                            value = address,
                            onValueChange = { address = it },
                            placeholder = "https://a-page-you-want-to-read",
                            leading = PebbleIcons.Globe,
                            onSubmit = { go(address) },
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            PebbleRoundButton(
                                icon = PebbleIcons.ArrowBackIosNew,
                                description = "Back",
                                onClick = { web?.let { if (it.canGoBack()) it.goBack() } },
                                iconSize = 18.dp,
                            )
                            PebbleRoundButton(
                                icon = PebbleIcons.ArrowForwardIos,
                                description = "Forward",
                                onClick = { web?.let { if (it.canGoForward()) it.goForward() } },
                                iconSize = 18.dp,
                            )
                            PebbleRoundButton(
                                icon = PebbleIcons.Refresh,
                                description = "Reload",
                                onClick = { web?.reload() },
                                iconSize = 18.dp,
                            )
                            PebbleRoundButton(
                                icon = PebbleIcons.Search,
                                description = "Go to the address",
                                onClick = { go(address) },
                                filled = true,
                                iconSize = 18.dp,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
        }
    }

    if (showFound) {
        PebbleSheet(onDismiss = { showFound = false }) {
            PebbleSheetTitle(
                title = "Files on this page",
                subtitle = "Tap one to queue it. Nothing is downloaded until you do.",
            )
            LazyColumn(Modifier.height(420.dp)) {
                items(found, key = { it }) { link ->
                    PebbleNavRow(
                        title = Http.fileName(link),
                        subtitle = Http.host(link),
                        icon = PebbleIcons.Download,
                        trailing = {
                            PebbleRoundButton(
                                icon = PebbleIcons.Download,
                                description = "Download ${Http.fileName(link)}",
                                onClick = {
                                    queue(link)
                                    showFound = false
                                },
                                filled = true,
                                size = 36.dp,
                                iconSize = 16.dp,
                            )
                        },
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

/** The reply an advert's request gets: a valid, empty one, so nothing errors in the console. */
private fun blockedReply(): WebResourceResponse =
    WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
