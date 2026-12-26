package com.pebblefetch.net

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume

/**
 * Fetches a URL through the system's own browser engine.
 *
 * Some sites — and the CDN in front of them — refuse a plain HTTP client with 403 whatever its
 * headers say, because what they check is the engine itself: its TLS handshake, its HTTP/2
 * fingerprint, the cookies a real page load leaves behind, and whether it runs the script their
 * challenge page is made of. A WebView passes all of that for free, so when the plain request is
 * turned away this opens a page of the same site, runs a `fetch()` from inside it (same origin, so
 * nothing is blocked by CORS), and hands the body back as a string.
 *
 * A challenge page ("Just a moment…") is given time to solve itself and the request is tried again,
 * up to three times, because the cookie the challenge sets is what makes the next try succeed.
 */
object WebFetch {
    private var app: Context? = null

    fun init(context: Context) {
        app = context.applicationContext
    }

    /**
     * Fetches [url] as the browser would, from a page of [origin]. Returns null when the browser
     * could not read it either, or took too long.
     */
    suspend fun text(
        url: String,
        origin: String,
    ): String? {
        val ctx = app ?: return null
        return withTimeoutOrNull(40_000) {
            withContext(Dispatchers.Main) {
                fetch(ctx, url, origin)
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun fetch(
        ctx: Context,
        url: String,
        origin: String,
    ): String? =
        suspendCancellableCoroutine { cont: CancellableContinuation<String?> ->
            val web = WebView(ctx)
            val answered = AtomicBoolean(false)
            val attempts = AtomicInteger(0)
            val handler = Handler(Looper.getMainLooper())

            fun finish(value: String?) {
                if (answered.compareAndSet(false, true)) {
                    handler.removeCallbacksAndMessages(null)
                    runCatching { web.destroy() }
                    if (cont.isActive) cont.resume(value)
                }
            }

            fun attempt() {
                if (answered.get()) return
                val script =
                    "(function(){try{fetch(" + JSONObject.quote(url) +
                        ",{credentials:'include'})" +
                        ".then(function(r){return r.text()})" +
                        ".then(function(t){PebbleFetch.post(t)})" +
                        ".catch(function(e){PebbleFetch.post('ERR:'+e)})" +
                        "}catch(e){PebbleFetch.post('ERR:'+e)}})()"
                web.evaluateJavascript(script, null)
            }

            web.settings.javaScriptEnabled = true
            web.settings.domStorageEnabled = true
            web.settings.userAgentString = Http.userAgent()
            web.addJavascriptInterface(
                object {
                    @JavascriptInterface
                    fun post(value: String) {
                        web.post {
                            val refused = value.startsWith("ERR:")
                            val challenge =
                                value.contains("Just a moment") ||
                                    value.contains("cf-chl") ||
                                    value.contains("Attention Required") ||
                                    value.contains("Checking your browser")
                            if ((refused || challenge) && attempts.incrementAndGet() <= 3) {
                                // The challenge is still solving itself; ask again in a moment.
                                handler.postDelayed({ attempt() }, 2_500)
                            } else {
                                finish(if (refused) null else value)
                            }
                        }
                    }
                },
                "PebbleFetch",
            )
            web.webViewClient =
                object : WebViewClient() {
                    override fun onPageFinished(view: WebView, pageUrl: String?) {
                        // A moment for a challenge page to settle before the first ask.
                        handler.postDelayed({ attempt() }, 1_200)
                    }

                    override fun onReceivedError(
                        view: WebView,
                        request: WebResourceRequest,
                        error: WebResourceError,
                    ) {
                        if (request.isForMainFrame) finish(null)
                    }
                }
            web.loadUrl(origin)
            cont.invokeOnCancellation { web.post { runCatching { web.destroy() } } }
        }
}
