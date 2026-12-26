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
)

/** What one scan came back with. [error] is set instead of [items] when the page could not be read. */
data class ScanResult(
    val pageUrl: String,
    val title: String = "",
    val items: List<FoundLink> = emptyList(),
    val ignored: Int = 0,
    val direct: Boolean = false,
    val error: String? = null,
)

/**
 * Reads a page and lists the files it is hiding.
 *
 * Nothing is downloaded here: the scanner fetches the page's HTML, keeps every link that names a
 * file — from `<video src>`, from Open Graph tags, and from the inline scripts the page's own player
 * reads — drops the ad and tracker hosts, and hands back a list for the user to pick from.
 */
object Scanner {
    private val TITLE = Regex("""<title[^>]*>(.*?)</title>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val MEDIA_TAG = Regex("""<(video|audio|source|embed)\b[^>]*>""", RegexOption.IGNORE_CASE)
    private val SRC = Regex("""(?:src|data-src|data-file)\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val META_TAG = Regex("""<meta\b[^>]*>""", RegexOption.IGNORE_CASE)
    private val ATTR = Regex("""([\w:.-]+)\s*=\s*["']([^"']*)["']""")
    private val ATTR_URL = Regex("""(?:src|href|data-src|data-file|data-url|data-video|data-href|poster|content)\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val ANY_URL = Regex("""https?:(?:\\?/){2}[^\s"'<>]+""")
    private val ORDER = mapOf(LinkKind.VIDEO to 0, LinkKind.PLAYLIST to 1, LinkKind.AUDIO to 2, LinkKind.IMAGE to 3, LinkKind.FILE to 4)

    suspend fun scan(input: String): ScanResult = withContext(Dispatchers.IO) { scanNow(input) }

    private fun scanNow(input: String): ScanResult {
        val url = normalize(input)
            ?: return ScanResult(input, error = "That is not a link. Paste one that starts with http.")
        var conn: HttpURLConnection? = null
        try {
            conn =
                Http.open(
                    url,
                    headers =
                        mapOf(
                            "Accept" to "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
                            "Accept-Language" to "en-US,en;q=0.9",
                        ),
                )
            val code = conn.responseCode
            if (code !in 200..299) return ScanResult(url, error = "The site answered HTTP $code.")
            val type = (conn.contentType ?: "").lowercase()
            val finalUrl = conn.url.toString()
            val isPage = type.contains("html") || type.contains("xml") || type.isEmpty()
            if (!isPage) {
                // The link itself is the file: no page to read.
                val name = Http.fileName(finalUrl)
                val size = conn.contentLengthLong
                return ScanResult(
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
                )
            }
            return parse(finalUrl, Http.read(conn))
        } catch (t: Throwable) {
            return ScanResult(url, error = t.message ?: t.javaClass.simpleName)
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
