package com.pebblefetch.net

import android.content.Context
import android.webkit.CookieManager
import com.pebblefetch.core.Prefs
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder

/**
 * The HTTP the whole app uses: `HttpURLConnection`, no client library.
 *
 * One place sets the timeouts, the redirects and the User-Agent, so the scanner and the downloader
 * always ask a site the same way.
 */
object Http {
    /** The browser string used when the device's own cannot be read. */
    const val UA =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

    /**
     * The device's own browser string, read once at start-up.
     *
     * A WebView that claims a Chrome version it is not gets challenged over and over by the bot
     * checks, and a cookie won in the browser tab is only valid for the string it was won with. So
     * the app wears the browser the phone actually has, and every request — the plain HTTP client
     * and the WebView alike — carries the same one.
     */
    @Volatile
    private var deviceUa: String = UA

    fun detectUa(context: Context) {
        val raw = runCatching { android.webkit.WebSettings.getDefaultUserAgent(context) }.getOrNull() ?: return
        val clean =
            raw.replace(Regex(""" Build/[^;)]+"""), "")
                .replace("; wv", "")
                .replace("Version/4.0 ", "")
                .trim()
        if (clean.startsWith("Mozilla/")) deviceUa = clean
    }

    fun userAgent(): String = Prefs.userAgent.ifBlank { deviceUa }

    fun open(
        url: String,
        method: String = "GET",
        headers: Map<String, String> = emptyMap(),
    ): HttpURLConnection {
        val conn = URL(encode(url)).openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = 20_000
        conn.readTimeout = 60_000
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", userAgent())
        conn.setRequestProperty("Accept", "*/*")
        headers.forEach { (key, value) -> conn.setRequestProperty(key, value) }
        // A site that has already been through the browser tab has its cookies there: send them, so
        // a page that only answers a browser (a challenge cookie, a session) answers this too.
        val cookie = runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()
        if (!cookie.isNullOrBlank() && !headers.containsKey("Cookie")) {
            conn.setRequestProperty("Cookie", cookie)
        }
        return conn
    }

    /**
     * The headers a browser sends on a page load or a `fetch()`, so a site that looks for them finds
     * them. [referer] is the page the request is made from; [json] switches the Accept and the
     * Sec-Fetch pair to the ones a script's own request carries.
     */
    fun browserHeaders(
        referer: String? = null,
        json: Boolean = false,
    ): Map<String, String> {
        val headers = LinkedHashMap<String, String>()
        headers["Accept"] =
            if (json) {
                "application/json, text/plain, */*"
            } else {
                "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8"
            }
        headers["Accept-Language"] = "en-US,en;q=0.9"
        headers["Sec-Fetch-Dest"] = if (json) "empty" else "document"
        headers["Sec-Fetch-Mode"] = if (json) "cors" else "navigate"
        headers["Sec-Fetch-Site"] = "same-origin"
        if (!json) headers["Upgrade-Insecure-Requests"] = "1"
        if (!referer.isNullOrBlank()) headers["Referer"] = referer
        return headers
    }

    /**
     * Percent-encodes what a URL may not carry: a space in a file name, most of all.
     *
     * File hosts name the file after the app — "OneUI 9.5 Icons v1.1 (Patched).apk" — and those
     * spaces go straight into the link. A request line with a raw space in it is not a request the
     * server can read, so the link is encoded here, once, for every caller.
     */
    fun encode(url: String): String {
        val out = StringBuilder(url.length + 16)
        for (c in url) {
            when {
                c == ' ' -> out.append("%20")
                c.code < 0x21 || c.code > 0x7E -> {
                    for (b in c.toString().toByteArray(Charsets.UTF_8)) {
                        out.append('%').append(String.format("%02X", b.toInt() and 0xFF))
                    }
                }
                c == '"' || c == '<' || c == '>' || c == '\\' || c == '^' || c == '`' || c == '{' || c == '|' || c == '}' ->
                    out.append('%').append(String.format("%02X", c.code))
                else -> out.append(c)
            }
        }
        return out.toString()
    }

    /** Reads a reply's body, including the body of an error reply — that is where sites explain. */
    fun read(conn: HttpURLConnection, limit: Int = 4 * 1024 * 1024): String {
        val stream: InputStream? =
            try {
                conn.inputStream
            } catch (t: Throwable) {
                conn.errorStream
            }
        if (stream == null) return ""
        val out = ByteArrayOutputStream()
        stream.use { input ->
            val buf = ByteArray(16 * 1024)
            while (out.size() < limit) {
                val n = input.read(buf)
                if (n <= 0) break
                out.write(buf, 0, n)
            }
        }
        return out.toString(Charsets.UTF_8.name())
    }

    /** One GET whose body is wanted whole — the JSON the site resolvers read. */
    fun getText(
        url: String,
        headers: Map<String, String> = emptyMap(),
    ): String {
        val conn = open(url, headers = headers)
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                // The body says which kind of refusal it is: a bot check is a page, not an error.
                val body = runCatching { read(conn, 32 * 1024) }.getOrDefault("")
                throw java.io.IOException(refusal(code, body))
            }
            return read(conn)
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    /** An error line that names what actually refused the request. */
    fun refusal(
        code: Int,
        body: String = "",
    ): String {
        val challenge =
            body.contains("Just a moment") ||
                body.contains("cf-chl") ||
                body.contains("Attention Required") ||
                body.contains("Checking your browser") ||
                body.contains("Enable JavaScript and cookies")
        return if (challenge) {
            "The site's bot check answered HTTP $code (Cloudflare challenge)."
        } else {
            "The site answered HTTP $code."
        }
    }

    fun host(url: String): String = runCatching { URL(url).host }.getOrDefault("").removePrefix("www.")

    /** A file name from a link's last path segment, cleaned so it can be saved. */
    fun fileName(url: String): String {
        val path = url.substringBefore('#').substringBefore('?')
        val seg = path.substringAfterLast('/')
        val decoded = runCatching { URLDecoder.decode(seg, "UTF-8") }.getOrDefault(seg)
        return decoded.ifBlank { "file" }.replace(Regex("[\\\\/:*?\"<>|]"), "_").take(120)
    }

    /** Joins a link found on a page with the page's own address. */
    fun resolve(base: String, link: String): String? {
        val clean = link.trim()
        if (clean.isEmpty() || clean.startsWith("data:") || clean.startsWith("javascript:")) return null
        if (clean.startsWith("http://") || clean.startsWith("https://")) return clean
        return runCatching { URL(URL(base), clean).toString() }.getOrNull()
    }
}
