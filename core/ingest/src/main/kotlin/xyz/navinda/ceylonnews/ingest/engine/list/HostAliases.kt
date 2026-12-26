package xyz.navinda.ceylonnews.ingest.engine.list

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Host aliases follow a chain, so an address stored before two moves still reaches the
 * publisher's current host. Both names are exact, and a line for `www.` is kept when the
 * publisher used one.
 */
object HostAliases {
    private const val MAX_STEPS = 16

    /** The final new host for [host], or null when none of [aliases] applies. */
    fun target(host: String, aliases: Map<String, String>?): String? {
        if (aliases.isNullOrEmpty() || host.isBlank()) return null
        var current = host
        var changed = false
        val seen = mutableSetOf(current.lowercase())
        repeat(MAX_STEPS) {
            val next = aliases.entries
                .firstOrNull { (old, _) -> old.equals(current, ignoreCase = true) }
                ?.value?.trim()?.takeIf { it.isNotEmpty() }
                ?: return if (changed) current else null
            if (!seen.add(next.lowercase())) return if (changed) current else null
            current = next
            changed = true
        }
        return if (changed) current else null
    }
}

/** The part of a stored URL before its path, and the same part with the moved host. */
data class UrlHead(val old: String, val new: String)

/**
 * Rewrites the URL key of a stored story when the publisher moved host. A key keeps the
 * host followed by the path, without a scheme or a leading `www.`, so only the host part
 * changes. Publisher-id keys are left alone.
 */
object StoredUrlKeys {
    /** The stored URL key for a publisher address, without tracking or fragments. */
    fun key(rawUrl: String): String? {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return null
        val normalized = if (trimmed.startsWith("//")) "https:$trimmed" else trimmed
        val parsed = normalized.toHttpUrlOrNull() ?: return null
        if (parsed.scheme != "http" && parsed.scheme != "https") return null
        if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) return null
        return LinkRules.urlKey(LinkRules.stripTracking(parsed))
    }

    fun rewrite(key: String, aliases: Map<String, String>?): String? {
        if (aliases.isNullOrEmpty() || key.isBlank()) return null
        val slash = key.indexOf('/')
        val host = if (slash < 0) key else key.substring(0, slash)
        if (host.isEmpty()) return null
        val target = HostAliases.target(host, aliases)
            ?: HostAliases.target("www.$host", aliases)
            ?: return null
        val clean = target.removePrefix("www.")
        if (clean.equals(host, ignoreCase = true)) return null
        return clean + key.substring(host.length)
    }

    /**
     * Splits a stored story URL at its path: [UrlHead.old] is the scheme and host it starts
     * with and [UrlHead.new] the same part on the new host. Null when no alias applies.
     */
    fun urlMove(url: String, aliases: Map<String, String>?): UrlHead? {
        if (aliases.isNullOrEmpty() || url.isBlank()) return null
        val mark = url.indexOf(SCHEME_END)
        if (mark < 0) return null
        val hostStart = mark + SCHEME_END.length
        val pathStart = url.indexOf('/', hostStart).let { if (it < 0) url.length else it }
        val head = url.substring(0, pathStart)
        val host = url.substring(hostStart, pathStart)
        val bare = host.removePrefix("www.")
        val target = HostAliases.target(host, aliases)
            ?: HostAliases.target(bare, aliases)
            ?: return null
        val newHost = target.removePrefix("www.")
        if (newHost.equals(bare, ignoreCase = true)) return null
        return UrlHead(head, url.substring(0, hostStart) + newHost)
    }

    private const val SCHEME_END = "://"
}
