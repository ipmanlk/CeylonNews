package xyz.navinda.ceylonnews.ui.article

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** YouTube ids are exactly eleven URL-safe characters. */
private val YOUTUBE_ID = Regex("[A-Za-z0-9_-]{11}")

/** True when [value] is a complete YouTube video id. */
internal fun isYouTubeId(value: String?): Boolean = value != null && YOUTUBE_ID.matches(value)

/** The video id when url is a YouTube watch, embed, shorts, live or youtu.be link. */
fun youtubeVideoId(raw: String): String? {
    val url = parseYouTubeUrl(raw) ?: return null
    val host = url.host.lowercase()
    val segments = url.pathSegments.filter { it.isNotEmpty() }
    return when {
        isYouTubeDomain(
            host,
            "youtube.com"
        ) || isYouTubeDomain(host, "youtube-nocookie.com") -> when {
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

private fun parseYouTubeUrl(raw: String): HttpUrl? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    val normalized = if (trimmed.startsWith("//")) "https:$trimmed" else trimmed
    return normalized.toHttpUrlOrNull()
}

private fun isYouTubeDomain(host: String, domain: String): Boolean =
    host == domain || host.endsWith(".$domain")

private fun youtubeId(value: String): String? = truncateId(value)?.takeIf(::isYouTubeId)

private fun truncateId(value: String): String? {
    var id = value.trim('/')
    val cut = id.indexOfFirst { it == '/' || it == '?' || it == '&' }
    if (cut >= 0) id = id.substring(0, cut)
    return id.ifEmpty { null }
}
