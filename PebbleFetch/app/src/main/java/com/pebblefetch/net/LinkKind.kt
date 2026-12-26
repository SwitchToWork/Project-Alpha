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
