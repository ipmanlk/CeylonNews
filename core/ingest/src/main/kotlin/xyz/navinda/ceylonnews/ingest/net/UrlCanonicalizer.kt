package xyz.navinda.ceylonnews.ingest.net

import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/** Canonical forms of web addresses and the publisher host check used with them. */
object UrlCanonicalizer {
    /** Removes fragments and common click identifiers from an HTTP URL. */
    fun canonicalize(raw: String, baseUrl: String? = null): String? = runCatching {
        val base = baseUrl?.let(::URI)
        val resolved = base?.resolve(raw) ?: URI(raw)
        val scheme = resolved.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        val host = resolved.host?.lowercase() ?: return null
        if (!resolved.rawUserInfo.isNullOrEmpty()) return null
        val tracking = setOf(
            "fbclid",
            "gclid",
            "dclid",
            "mc_cid",
            "mc_eid",
            "traffic_source",
            "igshid",
            "s_cid"
        )
        val query = resolved.rawQuery
            ?.split('&')
            ?.filterNot { part ->
                val key = URLDecoder.decode(part.substringBefore('='), StandardCharsets.UTF_8)
                    .lowercase()
                key.startsWith("utm_") || key in tracking
            }
            ?.takeIf { it.isNotEmpty() }
            ?.joinToString("&")
        val canonical = URI(scheme, null, host, resolved.port, resolved.path, null, null)
            .normalize()
            .toASCIIString()
        if (query == null) canonical else "$canonical?$query"
    }.getOrNull()

    /** True when [url] belongs to [publisherHost] or one of its subdomains. */
    fun matchesPublisher(url: String, publisherHost: String): Boolean = runCatching {
        val host = URI(url).host?.lowercase() ?: return false
        val expected = publisherHost.lowercase()
        host == expected || host.endsWith(".$expected")
    }.getOrDefault(false)
}
