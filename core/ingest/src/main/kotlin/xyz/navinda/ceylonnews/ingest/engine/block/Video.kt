package xyz.navinda.ceylonnews.ingest.engine.block

import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** A playable video source found on an article page. */
data class VideoEmbed(val provider: VideoProvider, val url: String) {
    val direct: Boolean get() = provider == VideoProvider.Direct
}

enum class VideoProvider(val wire: String) {
    YouTube("youtube"),
    Facebook("facebook"),
    Vimeo("vimeo"),
    Direct("")
}

object Video {
    private val directExtensions = setOf("mp4", "webm", "m3u8", "mpd", "mov", "m4v")

    /** YouTube ids are exactly eleven URL-safe characters. */
    private val youtubeId = Regex("[A-Za-z0-9_-]{11}")

    /** True when [value] is a complete YouTube video id. */
    fun isYouTubeId(value: String?): Boolean = value != null && youtubeId.matches(value)

    /** Recognises YouTube, Facebook, Vimeo and direct media files. */
    fun parse(raw: String): VideoEmbed? {
        youTubeVideoId(raw)?.let {
            return VideoEmbed(VideoProvider.YouTube, "https://www.youtube.com/watch?v=$it")
        }
        facebookVideoUrl(raw)?.let { return VideoEmbed(VideoProvider.Facebook, it) }
        vimeoVideoUrl(raw)?.let { return VideoEmbed(VideoProvider.Vimeo, it) }
        directVideoUrl(raw)?.let { return VideoEmbed(VideoProvider.Direct, it) }
        return null
    }

    fun youTubeVideoId(raw: String): String? {
        val url = parseUrl(raw) ?: return null
        val host = url.host.lowercase()
        val segments = url.pathSegments.filter { it.isNotEmpty() }
        return when {
            isDomain(host, "youtube.com") || isDomain(host, "youtube-nocookie.com") -> when {
                segments.size == 2 && segments[0] == "embed" -> youtubeId(segments[1])

                segments.size == 2 && segments[0] == "e" -> youtubeId(segments[1])

                segments.size == 2 && segments[0] == "live" -> youtubeId(segments[1])

                segments.size == 2 && segments[0] == "v" -> youtubeId(segments[1])

                segments.size == 2 && segments[0] == "watch" -> youtubeId(segments[1])

                segments.size == 1 && segments[0] == "embed" -> youtubeId(
                    url.queryParameter("videoId").orEmpty()
                )

                segments.size == 1 && segments[0] == "watch" -> youtubeId(
                    url.queryParameter("v").orEmpty()
                )

                segments.size == 2 && segments[0] == "shorts" -> youtubeId(segments[1])

                else -> null
            }

            host == "youtu.be" && segments.size == 1 -> youtubeId(segments[0])

            else -> null
        }
    }

    /**
     * Every recognised Facebook source resolves to the plugin player, the one
     * page that plays a video without a Facebook login.
     */
    fun facebookVideoUrl(raw: String): String? {
        val url = parseUrl(raw) ?: return null
        if (!isDomain(url.host.lowercase(), "facebook.com")) return null
        val segments = url.pathSegments.filter { it.isNotEmpty() }
        val permalink = when {
            segments.size >= 2 && segments[0] == "plugins" && segments[1] == "video.php" -> {
                val href = url.queryParameter("href").orEmpty()
                val hrefUrl = parseUrl(href) ?: return null
                if (!isDomain(hrefUrl.host.lowercase(), "facebook.com")) return null
                href
            }

            segments.size == 2 && segments[0] == "reel" -> {
                val id = truncateId(segments[1]) ?: return null
                "https://www.facebook.com/reel/$id"
            }

            segments.size == 1 && segments[0] == "watch" -> {
                val id = url.queryParameter("v").orEmpty()
                if (id.isEmpty()) return null
                "https://www.facebook.com/watch?v=${encode(id)}"
            }

            else -> return null
        }
        return "https://www.facebook.com/plugins/video.php?href=${encode(
            permalink
        )}&show_text=false"
    }

    fun vimeoVideoUrl(raw: String): String? {
        val url = parseUrl(raw) ?: return null
        val host = url.host.lowercase()
        val segments = url.pathSegments.filter { it.isNotEmpty() }
        val id = when {
            host == "player.vimeo.com" -> {
                if (segments.size != 2 || segments[0] != "video") return null
                segments[1]
            }

            host == "vimeo.com" -> {
                val last = segments.lastOrNull() ?: return null
                if (segments.size >= 2) {
                    val previous = segments[segments.size - 2]
                    if (previous == "groups" || previous == "channels") return null
                }
                last
            }

            else -> return null
        }
        if (!id.all { it.isDigit() }) return null
        return "https://vimeo.com/$id"
    }

    /** Returns the media URL with an explicit scheme for protocol-relative input. */
    fun directVideoUrl(raw: String): String? {
        val url = parseUrl(raw) ?: return null
        val name = url.pathSegments.lastOrNull().orEmpty()
        val extension = name.substringAfterLast('.', "").lowercase()
        if (extension !in directExtensions) return null
        return url.toString()
    }

    private fun parseUrl(raw: String): HttpUrl? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val normalized = if (trimmed.startsWith("//")) "https:$trimmed" else trimmed
        return normalized.toHttpUrlOrNull()
    }

    private fun isDomain(host: String, domain: String): Boolean =
        host == domain || host.endsWith(".$domain")

    private fun truncateId(value: String): String? {
        var id = value.trim('/')
        val cut = id.indexOfFirst { it == '/' || it == '?' || it == '&' }
        if (cut >= 0) id = id.substring(0, cut)
        return id.ifEmpty { null }
    }

    private fun youtubeId(value: String): String? = truncateId(value)?.takeIf(::isYouTubeId)

    private fun encode(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8)
}
