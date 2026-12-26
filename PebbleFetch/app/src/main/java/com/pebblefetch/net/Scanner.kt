package com.pebblefetch.net

import com.pebblefetch.core.Fmt
import com.pebblefetch.core.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/** One link the scanner found on a page, ready to be downloaded. */
data class FoundLink(
    val url: String,
    val kind: LinkKind,
    val label: String,
    val host: String,
    val note: String = "",
    /** Headers the file host insists on — a `Referer` for a site that signs its links. */
    val headers: Map<String, String> = emptyMap(),
)

/** What one scan came back with. [error] is set instead of [items] when the page could not be read. */
data class ScanResult(
    val pageUrl: String,
    val title: String = "",
    val items: List<FoundLink> = emptyList(),
    val ignored: Int = 0,
    val direct: Boolean = false,
    val error: String? = null,
    /** True when the files came from the site's own API rather than from the page's HTML. */
    val resolved: Boolean = false,
)

/**
 * Reads a page and lists the files it is hiding.
 *
 * Nothing is downloaded here: the scanner fetches the page's HTML, keeps every link that names a
 * file — from `<video src>`, from Open Graph tags, and from the inline scripts the page's own player
 * reads — drops the ad and tracker hosts, and hands back a list for the user to pick from.
 *
 * A page that leads nowhere useful is followed through up to two meta-refresh or script redirects,
 * because on an ad-filled site the file is usually one hop past the page you were given.
 */
object Scanner {
    private val TITLE = Regex("""<title[^>]*>(.*?)</title>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val MEDIA_TAG = Regex("""<(video|audio|source|embed)\b[^>]*>""", RegexOption.IGNORE_CASE)
    private val SRC = Regex("""(?:src|data-src|data-file)\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val META_TAG = Regex("""<meta\b[^>]*>""", RegexOption.IGNORE_CASE)
    private val ATTR = Regex("""([\w:.-]+)\s*=\s*["']([^"']*)["']""")
    private val ATTR_URL = Regex("""(?:src|href|data-src|data-file|data-url|data-video|data-href|poster|content)\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val ANY_URL = Regex("""https?:(?:\\?/){2}[^\s"'<>]+""")
    private val META_REFRESH =
        Regex("""<meta[^>]+http-equiv\s*=\s*["']?refresh["']?[^>]*content\s*=\s*["'][^"']*url\s*=\s*([^"'>\s]+)""", RegexOption.IGNORE_CASE)
    private val JS_REDIRECT =
        Regex("""(?:window\.)?location(?:\.href)?\s*=\s*["']([^"']+)["']|location\.replace\(\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val ORDER = mapOf(LinkKind.VIDEO to 0, LinkKind.PLAYLIST to 1, LinkKind.AUDIO to 2, LinkKind.IMAGE to 3, LinkKind.FILE to 4)

    suspend fun scan(input: String): ScanResult = withContext(Dispatchers.IO) { scanNow(input) }

    private suspend fun scanNow(input: String): ScanResult {
        var url =
            normalize(input)
                ?: return ScanResult(input, error = "That is not a link. Paste one that starts with http.")
        var siteError: String? = null
        var hops = 0
        while (true) {
            // A site with an API of its own is asked there first: two requests, no waiting screen,
            // no adverts, and the file's real address rather than a link to another page.
            if (hops == 0 && Sites.matches(url)) {
                val site = Sites.resolve(url)
                if (site != null && site.error == null && site.files.isNotEmpty()) {
                    val items =
                        site.files.map { file ->
                            FoundLink(
                                url = file.url,
                                kind = LinkKind.of(file.url),
                                label = file.name,
                                host = Http.host(file.url),
                                note = file.note,
                                headers = file.headers,
                            )
                        }
                    return ScanResult(pageUrl = url, title = site.title, items = items, resolved = true)
                }
                siteError = site?.error
            }

            val page = readPage(url)
            if (page.error != null) {
                val reason = page.error
                val advice =
                    if (reason.contains("403") || reason.contains("503")) {
                        " The site refuses apps; open the link once in the Browser tab, then scan again."
                    } else {
                        ""
                    }
                return ScanResult(url, error = (siteError ?: reason) + advice)
            }
            page.direct?.let { return it }

            val result = parse(page.url, page.html)
            if (result.items.isNotEmpty() || siteError != null || hops >= 2) {
                return if (result.items.isEmpty() && siteError != null) ScanResult(url, error = siteError) else result
            }

            // Nothing on this page. A meta refresh or a script redirect may be the way through.
            val next = redirectOf(page.html) ?: return result
            url = next
            hops++
        }
    }

    /** What one fetch of a URL gave back: a page's HTML, or a direct file, or why neither. */
    private class Page(
        val url: String = "",
        val html: String = "",
        val direct: ScanResult? = null,
        val error: String? = null,
    )

    private suspend fun readPage(url: String): Page {
        var conn: HttpURLConnection? = null
        try {
            conn = Http.open(url, headers = Http.browserHeaders(referer = url))
            val code = conn.responseCode
            // Some sites turn a plain HTTP client away whatever its headers say. The browser engine
            // gets through those, so a refusal is tried again there before it is reported.
            if (code == 403 || code == 503 || code == 429) {
                val viaBrowser = WebFetch.text(url, origin = url)
                if (!viaBrowser.isNullOrBlank()) return Page(url, viaBrowser)
            }
            if (code !in 200..299) return Page(error = "The site answered HTTP $code.")
            val type = (conn.contentType ?: "").lowercase()
            val finalUrl = conn.url.toString()
            val isPage = type.contains("html") || type.contains("xml") || type.isEmpty()
            if (!isPage) {
                // The link itself is the file: no page to read.
                val name = Http.fileName(finalUrl)
                val size = conn.contentLengthLong
                return Page(
                    url = finalUrl,
                    direct =
                        ScanResult(
                            pageUrl = finalUrl,
                            title = name,
                            items =
                                listOf(
                                    FoundLink(
                                        url = finalUrl,
                                        kind = LinkKind.of(finalUrl, type),
                                        label = name,
                                        host = Http.host(finalUrl),
                                        note = if (size > 0) Fmt.size(size) else "Direct file",
                                    ),
                                ),
                            direct = true,
                        ),
                )
            }
            return Page(finalUrl, Http.read(conn))
        } catch (t: Throwable) {
            return Page(error = t.message ?: t.javaClass.simpleName)
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    private fun parse(pageUrl: String, html: String): ScanResult {
        val title = TITLE.find(html)?.groupValues?.getOrNull(1)?.let { plain(it) }?.takeIf { it.isNotBlank() } ?: Http.host(pageUrl)
        val found = LinkedHashMap<String, FoundLink>()
        var ignored = 0

        fun offer(raw: String, kind: LinkKind?, note: String) {
            val url = Http.resolve(pageUrl, unescape(raw)) ?: return
            if (!url.startsWith("http")) return
            if (Prefs.blockTrackers && AdBlock.isAd(url)) {
                ignored++
                return
            }
            if (kind == null && !LinkKind.isDownloadable(url)) return
            if (found.containsKey(url)) return
            found[url] =
                FoundLink(
                    url = url,
                    kind = kind ?: LinkKind.of(url),
                    label = Http.fileName(url),
                    host = Http.host(url),
                    note = note,
                )
        }

        // 1. A src inside a media tag is a media file whatever its name looks like.
        for (m in MEDIA_TAG.findAll(html)) {
            val tag = m.value
            val kind = if (tag.startsWith("<audio", ignoreCase = true)) LinkKind.AUDIO else LinkKind.VIDEO
            SRC.findAll(tag).forEach { s -> offer(s.groupValues[1], kind, "Media tag") }
        }

        // 2. Open Graph and Twitter cards: the preview the page itself shares.
        for (m in META_TAG.findAll(html)) {
            val attrs = ATTR.findAll(m.value).associate { it.groupValues[1].lowercase() to it.groupValues[2] }
            val key = attrs["property"] ?: attrs["name"] ?: ""
            val content = attrs["content"]
            if (content != null) {
                when {
                    key.startsWith("og:video") || key == "twitter:player:stream" ->
                        offer(content, LinkKind.VIDEO, "Shared video")
                    key.startsWith("og:audio") -> offer(content, LinkKind.AUDIO, "Shared audio")
                    key.startsWith("og:image") || key.startsWith("twitter:image") ->
                        offer(content, LinkKind.IMAGE, "Preview image")
                }
            }
        }

        // 3. Every link in an attribute — relative ones included.
        for (m in ATTR_URL.findAll(html)) offer(m.groupValues[1], null, "Found on the page")

        // 4. Every absolute URL in the page's inline scripts and JSON blobs.
        for (m in ANY_URL.findAll(html)) {
            val raw = m.value.trimEnd('.', ',', ';', ')', ']', '}')
            if (raw.length <= 2048) offer(raw, null, "Found in the page's scripts")
        }

        val items =
            found.values
                .sortedWith(compareBy({ ORDER[it.kind] ?: 9 }, { it.label.lowercase() }))
                .take(80)
        return ScanResult(pageUrl = pageUrl, title = title, items = items, ignored = ignored)
    }

    /** The next URL a page sends the browser to, if it sends it anywhere. */
    private fun redirectOf(html: String): String? {
        META_REFRESH.find(html)?.groupValues?.getOrNull(1)?.let { raw ->
            val link = unescape(raw.trim().trim('"', '\''))
            if (link.startsWith("http")) return link
        }
        JS_REDIRECT.find(html)?.let { m ->
            val link = unescape(m.groupValues.drop(1).firstOrNull { it.isNotBlank() } ?: "")
            if (link.startsWith("http")) return link
        }
        return null
    }

    private fun normalize(input: String): String? {
        val text = input.trim().trim('"', '\'', '<', '>', ' ')
        if (text.isEmpty()) return null
        val candidate = if (text.startsWith("http://") || text.startsWith("https://")) text else "https://$text"
        return runCatching { URL(candidate).toString() }.getOrNull()?.takeIf { it.startsWith("http") }
    }

    private fun unescape(text: String): String =
        text
            .replace("\\/", "/")
            .replace("\\u002F", "/")
            .replace("\\u002f", "/")
            .replace("\\u0026", "&")
            .replace("\\u003D", "=")
            .replace("\\u003d", "=")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .trim()

    private fun plain(text: String): String =
        text
            .replace(Regex("<[^>]+>"), " ")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&nbsp;", " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(120)
}
