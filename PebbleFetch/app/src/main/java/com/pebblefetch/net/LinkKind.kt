package com.pebblefetch.net

/** What a link points at, guessed from its extension and its Content-Type. */
enum class LinkKind(val label: String) {
    VIDEO("Video"),
    PLAYLIST("Stream"),
    AUDIO("Audio"),
    IMAGE("Image"),
    FILE("File"),
    ;

    companion object {
        private val video = setOf("mp4", "webm", "mkv", "mov", "m4v", "avi", "flv", "ts", "3gp", "mpg", "mpeg", "wmv")
        private val audio = setOf("mp3", "m4a", "aac", "ogg", "opus", "flac", "wav", "wma", "amr")
        private val image = setOf("jpg", "jpeg", "png", "gif", "webp", "avif", "bmp", "svg")
        private val stream = setOf("m3u8", "mpd")
        private val other =
            setOf(
                "pdf", "zip", "rar", "7z", "tar", "gz", "apk", "iso", "epub", "exe", "bin", "dmg",
                "doc", "docx", "xls", "xlsx", "ppt", "pptx", "csv", "txt", "json", "srt", "vtt",
                "msi", "img", "deb", "rpm", "torrent", "epub",
            )

        fun extOf(url: String): String {
            val path = url.substringBefore('#').substringBefore('?')
            val seg = path.substringAfterLast('/')
            val dot = seg.lastIndexOf('.')
            return if (dot < 0 || dot == seg.length - 1) "" else seg.substring(dot + 1).lowercase()
        }

        fun of(url: String, mime: String = ""): LinkKind {
            val e = extOf(url)
            return when {
                e in stream -> PLAYLIST
                e in video -> VIDEO
                e in audio -> AUDIO
                e in image -> IMAGE
                mime.startsWith("video/") -> VIDEO
                mime.startsWith("audio/") -> AUDIO
                mime.startsWith("image/") -> IMAGE
                else -> FILE
            }
        }

        /** True when the link names a file we can fetch — the scanner's one admission rule. */
        fun isDownloadable(url: String): Boolean {
            val e = extOf(url)
            return e in video || e in audio || e in image || e in stream || e in other
        }
    }
}

/**
 * The shelf a found file sits on, for the grouped list the Scan page shows.
 *
 * A page offers a dozen kinds of thing at once — a video, a poster image, a thumbnail, an APK, a zip
 * of assets, a PDF — and a flat list of them is unreadable. Each link is put on one shelf by its
 * extension first, then by the kind the scanner guessed.
 */
enum class Shelf(val label: String) {
    VIDEO("Video"),
    STREAM("Streams"),
    AUDIO("Audio"),
    IMAGE("Images"),
    APK("APK"),
    ARCHIVE("Archives"),
    DOCUMENT("Documents"),
    OTHER("Other files"),
    ;

    companion object {
        private val apks = setOf("apk", "apks", "xapk", "apkm", "aab")
        private val archives = setOf("zip", "rar", "7z", "tar", "gz", "bz2", "xz", "iso")
        private val documents =
            setOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "csv", "epub", "json", "srt", "vtt", "md", "xml")

        fun of(url: String, kind: LinkKind): Shelf {
            val ext = LinkKind.extOf(url)
            return when {
                ext in apks -> APK
                ext in archives -> ARCHIVE
                ext in documents -> DOCUMENT
                kind == LinkKind.VIDEO -> VIDEO
                kind == LinkKind.PLAYLIST -> STREAM
                kind == LinkKind.AUDIO -> AUDIO
                kind == LinkKind.IMAGE -> IMAGE
                else -> OTHER
            }
        }
    }
}
