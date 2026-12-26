package com.pebblefetch.net

import com.pebblefetch.core.Fmt
import org.json.JSONArray
import org.json.JSONObject
import java.net.URL
import java.util.Base64

/** A file a site resolver found, with the headers the file host insists on. */
data class SiteFile(
    val url: String,
    val name: String,
    val note: String = "",
    val headers: Map<String, String> = emptyMap(),
)

/** What a site resolver came back with. [error] is set instead of [files] when it could not read. */
data class SiteResult(
    val title: String = "",
    val files: List<SiteFile> = emptyList(),
    val error: String? = null,
)

/**
 * The sites PebbleFetch can read straight from the source instead of from the page.
 *
 * A page that hides its file behind a countdown, a "please wait" screen and a stack of pop-unders is
 * still just a front for an API that lists the real files. Where the site has one, a resolver here
 * asks that API — two requests, no waiting screen, no adverts, no redirects, and a link to the file
 * itself rather than to another page.
 */
object Sites {
    private val liteapksHosts = setOf("liteapks.com", "www.liteapks.com")
    private val githubHosts = setOf("github.com", "www.github.com")
    private val fdroidHosts = setOf("f-droid.org", "www.f-droid.org")

    /** True when [pageUrl] is on a site that has a resolver. */
    fun matches(pageUrl: String): Boolean = resolverFor(pageUrl) != null

    /** Reads the site's own listing. Returns null for a site with no resolver. */
    suspend fun resolve(pageUrl: String): SiteResult? = resolverFor(pageUrl)?.resolve(pageUrl)

    private fun resolverFor(pageUrl: String): SiteResolver? =
        when (hostOf(pageUrl)) {
            in liteapksHosts -> LiteApks
            in githubHosts -> GitHub
            in fdroidHosts -> FDroid
            else -> null
        }

    /**
     * Makes a link downloadable right now.
     *
     * Some file hosts sign a link with a token that runs out: the token has to be minted when the
     * download starts, not when the link was found. Anything that needs no signing is returned as
     * it came in.
     */
    fun prepare(
        url: String,
        headers: Map<String, String>,
    ): Pair<String, Map<String, String>> {
        if (!headers.containsKey("Referer")) return url to headers
        if (!url.contains("liteapks")) return url to headers
        return LiteApks.sign(url) to headers
    }

    private fun hostOf(pageUrl: String): String = runCatching { URL(pageUrl).host.lowercase() }.getOrDefault("")
}

/**
 * LiteAPKs.
 *
 * The site is a WordPress install with two JSON endpoints of its own: the slug of a post answers
 * with the post's id, and the id answers with the app's versions and, under each one, the file's
 * real address on the download host. The download host wants a token in the query string — the
 * Unix time three hours ahead, base64'd twice — and the page as the `Referer`.
 */
/** One site PebbleFetch can read without opening its page. */
private interface SiteResolver {
    suspend fun resolve(pageUrl: String): SiteResult
}

/**
 * Reads one of a site's URLs, the way its own page would ask for it.
 *
 * The headers are a browser's, and a site that still turns the request away — some check the engine
 * rather than the headers — is asked again through the system browser engine ([WebFetch]).
 */
private suspend fun readSite(
    url: String,
    pageUrl: String,
    json: Boolean = true,
): String =
    try {
        Http.getText(url, headers = Http.browserHeaders(referer = pageUrl, json = json))
    } catch (t: Throwable) {
        WebFetch.text(url, origin = pageUrl) ?: throw t
    }

private object LiteApks : SiteResolver {
    private const val TOKEN_LIFE_SECONDS = 3 * 3600

    override suspend fun resolve(pageUrl: String): SiteResult {
        try {
            val slug = slugOf(pageUrl) ?: return SiteResult(error = "That LiteAPKs link has no app name in it.")
            val origin = originOf(pageUrl)

            val posts = JSONArray(readSite("$origin/wp-json/wp/v2/posts?slug=$slug", pageUrl))
            if (posts.length() == 0) return SiteResult(error = "LiteAPKs has no post for “$slug”.")
            val id = posts.getJSONObject(0).optLong("id", 0)
            if (id == 0L) return SiteResult(error = "LiteAPKs returned no post id for “$slug”.")

            val data = JSONObject(readSite("$origin/wp-json/v2/posts/$id", pageUrl)).optJSONObject("data")
                ?: return SiteResult(error = "LiteAPKs returned an unexpected reply.")
            val title = data.optString("title", slug).ifBlank { slug }
            val size = data.optString("size", "")
            val versions = data.optJSONArray("versions") ?: JSONArray()

            val files = ArrayList<SiteFile>()
            for (i in 0 until versions.length()) {
                val version = versions.optJSONObject(i) ?: continue
                val label = version.optString("version", "").trim().ifBlank { "Version ${i + 1}" }
                val downloads = version.optJSONArray("version_downloads") ?: continue
                for (j in 0 until downloads.length()) {
                    val link = downloads.optJSONObject(j)?.optString("version_download_link", "")?.trim().orEmpty()
                    if (link.isEmpty()) continue
                    files +=
                        SiteFile(
                            url = sign(link),
                            name = nameOf(link),
                            note = label,
                            headers = mapOf("Referer" to pageUrl),
                        )
                }
            }
            if (files.isEmpty()) return SiteResult(title, error = "LiteAPKs listed no files for “$title”.")
            return SiteResult(title = if (size.isBlank()) title else "$title · $size", files = files)
        } catch (t: Throwable) {
            return SiteResult(error = refused(t.message))
        }
    }

    /** Adds a fresh token to a download link, replacing any token it already carries. */
    fun sign(link: String): String {
        val clean = link.substringBefore("#").substringBefore("?token=")
        val token = token()
        return if (clean.contains("?")) "$clean&token=$token" else "$clean?token=$token"
    }

    private fun token(nowSeconds: Long = System.currentTimeMillis() / 1000): String {
        val inner =
            Base64.getEncoder()
                .encodeToString((nowSeconds + TOKEN_LIFE_SECONDS).toString().toByteArray(Charsets.UTF_8))
        return Base64.getEncoder()
            .encodeToString(inner.toByteArray(Charsets.UTF_8))
            .replace("=", "%3D")
    }

    /** The slug is the last path segment without its `.html`. */
    private fun slugOf(pageUrl: String): String? {
        val path = runCatching { URL(pageUrl).path }.getOrNull() ?: return null
        val last = path.trimEnd('/').substringAfterLast('/')
        return last.substringBefore('.').takeIf { it.isNotBlank() }
    }

    private fun originOf(pageUrl: String): String {
        val url = URL(pageUrl)
        val port = if (url.port > 0) ":${url.port}" else ""
        return "${url.protocol}://${url.host}$port"
    }

    /** The file's name, from the last path segment of the link. */
    private fun nameOf(link: String): String {
        val path = link.substringBefore('#').substringBefore('?')
        val segment = path.substringAfterLast('/')
        val decoded = runCatching { java.net.URLDecoder.decode(segment, "UTF-8") }.getOrDefault(segment)
        return decoded.ifBlank { "file.apk" }
    }
}

/**
 * GitHub.
 *
 * A repository link is answered by GitHub's own release API: the newest few releases, each with
 * its assets, their sizes and the direct download address. That skips the release page and its
 * "download" redirects entirely.
 */
private object GitHub : SiteResolver {
    private val REPO = Regex("""^https?://(?:www\.)?github\.com/([^/?#]+)/([^/?#]+)""")
    private val NOT_A_REPO =
        setOf(
            "features", "topics", "marketplace", "settings", "notifications", "explore", "sponsors",
            "orgs", "login", "join", "pricing", "about", "search", "apps", "collections", "trending",
            "enterprise", "readme", "security", "site", "contact", "pulls", "issues",
        )

    override suspend fun resolve(pageUrl: String): SiteResult {
        val match = REPO.find(pageUrl) ?: return SiteResult(error = "That is not a GitHub repository link.")
        val owner = match.groupValues[1]
        val repo = match.groupValues[2].removeSuffix(".git")
        if (owner.lowercase() in NOT_A_REPO) return SiteResult(error = "That GitHub link is not a repository.")
        try {
            val body =
                Http.getText(
                    "https://api.github.com/repos/$owner/$repo/releases?per_page=5",
                    headers = Http.browserHeaders(referer = pageUrl, json = true) +
                        mapOf("Accept" to "application/vnd.github+json"),
                )
            val releases = JSONArray(body)
            val files = ArrayList<SiteFile>()
            for (i in 0 until releases.length()) {
                val release = releases.optJSONObject(i) ?: continue
                val tag = release.optString("tag_name", "").ifBlank { release.optString("name", "") }
                val assets = release.optJSONArray("assets") ?: continue
                for (j in 0 until assets.length()) {
                    val asset = assets.optJSONObject(j) ?: continue
                    val link = asset.optString("browser_download_url", "")
                    if (link.isEmpty()) continue
                    val size = asset.optLong("size", 0)
                    files +=
                        SiteFile(
                            url = link,
                            name = asset.optString("name", "file"),
                            note = buildString {
                                if (tag.isNotBlank()) append(tag)
                                if (size > 0) {
                                    if (isNotEmpty()) append(" · ")
                                    append(Fmt.size(size))
                                }
                            },
                        )
                }
            }
            if (files.isEmpty()) return SiteResult("$owner/$repo", error = "$owner/$repo has no release files to download.")
            return SiteResult(title = "$owner/$repo", files = files)
        } catch (t: Throwable) {
            return SiteResult(error = refused(t.message))
        }
    }
}

/**
 * F-Droid.
 *
 * The package API lists every version of a package with its APK name, and the repository serves
 * that name straight from `/repo/`. No page, no mirror chooser.
 */
private object FDroid : SiteResolver {
    private val PKG = Regex("""f-droid\.org/(?:[a-z]{2}/)?packages/([A-Za-z0-9_.]+)""")

    override suspend fun resolve(pageUrl: String): SiteResult {
        val pkg = PKG.find(pageUrl)?.groupValues?.get(1) ?: return SiteResult(error = "That F-Droid link has no package name in it.")
        try {
            val root = JSONObject(readSite("https://f-droid.org/api/v1/packages/$pkg", pageUrl))
            val suggested = root.optInt("suggestedVersionCode", 0)
            val packages = root.optJSONArray("packages") ?: JSONArray()
            val files = ArrayList<SiteFile>()
            for (i in 0 until packages.length()) {
                val p = packages.optJSONObject(i) ?: continue
                val code = p.optInt("versionCode", 0)
                val apk = p.optString("apkName", "").ifBlank { "${pkg}_$code.apk" }
                val size = p.optLong("size", 0)
                files +=
                    SiteFile(
                        url = "https://f-droid.org/repo/$apk",
                        name = apk,
                        note = buildString {
                            append(p.optString("versionName", "version $code"))
                            if (code == suggested) append(" · newest")
                            if (size > 0) append(" · ${Fmt.size(size)}")
                        },
                    )
            }
            if (files.isEmpty()) return SiteResult(pkg, error = "F-Droid lists no builds for $pkg.")
            return SiteResult(title = pkg, files = files)
        } catch (t: Throwable) {
            return SiteResult(error = refused(t.message))
        }
    }
}

/** A refusal, said with the one thing that usually gets round it. */
private fun refused(message: String?): String {
    val base = message ?: "The site refused the request."
    return if (base.contains("403") || base.contains("503")) {
        "$base Open the link once in the Browser tab, then scan again."
    } else {
        base
    }
}
