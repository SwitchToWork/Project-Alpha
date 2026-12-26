package com.pebblefetch.net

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
    /** The browser string sent when the user has not set one of their own. */
    const val UA =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

    fun userAgent(): String = Prefs.userAgent.ifBlank { UA }

    fun open(
        url: String,
        method: String = "GET",
        headers: Map<String, String> = emptyMap(),
    ): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = 20_000
        conn.readTimeout = 60_000
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", userAgent())
        conn.setRequestProperty("Accept", "*/*")
        headers.forEach { (key, value) -> conn.setRequestProperty(key, value) }
        return conn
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
            if (code !in 200..299) throw java.io.IOException("The site answered HTTP $code.")
            return read(conn)
        } finally {
            runCatching { conn.disconnect() }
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
