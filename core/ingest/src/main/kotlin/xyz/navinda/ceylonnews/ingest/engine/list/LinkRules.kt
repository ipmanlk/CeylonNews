package xyz.navinda.ceylonnews.ingest.engine.list

import java.util.Locale
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import xyz.navinda.ceylonnews.ingest.engine.ArticleKey
import xyz.navinda.ceylonnews.ingest.engine.ArticleKeyKind
import xyz.navinda.ceylonnews.ingest.engine.extract.Patterns
import xyz.navinda.ceylonnews.ingest.net.isAllowedHost
import xyz.navinda.ceylonnews.ingest.recipe.LinkOp
import xyz.navinda.ceylonnews.ingest.recipe.Site

/**
 * Turns a card's address into the address a story is fetched from, and into the keys
 * that say whether two cards are the same story. Host aliases are applied first, the
 * tracking parameters are always removed, and every link step runs in written order.
 */
internal object LinkRules {
    private const val TRACKING_PREFIX = "utm_"
    private const val FACEBOOK_CLICK = "fbclid"
    private const val GOOGLE_CLICK = "gclid"

    /** Joins a relative card address to the list's base and keeps only web addresses. */
    fun absolute(raw: String, base: HttpUrl, site: Site): HttpUrl? {
        val value = raw.trim().takeIf { it.isNotEmpty() } ?: return null
        val resolved = runCatching { base.resolve(value) }.getOrNull() ?: return null
        if (resolved.scheme != "http" && resolved.scheme != "https") return null
        return aliased(resolved, site)?.takeIf { isStoryAddress(it, site) }
    }

    /**
     * The address after every link step, or null when a `keep` or `drop` step removes
     * the card. A replacement that leaves an unreadable or foreign address also removes it.
     */
    fun apply(url: HttpUrl, site: Site, links: List<LinkOp>?): HttpUrl? {
        var current = stripTracking(url)
        for (link in links.orEmpty()) {
            link.keep?.let { pattern ->
                if (Patterns.first(pattern, current.toString()) == null) return null
            }
            link.drop?.let { pattern ->
                if (Patterns.first(pattern, current.toString()) != null) return null
            }
            link.replace?.let { changes ->
                current = changes.fold(current.toString()) { value, change ->
                    Patterns.replace(change.pattern, change.text, value)
                }.let { replaced -> parseWeb(replaced) ?: return null }
            }
            link.stripParams?.let { names -> current = stripParameters(current, names) }
        }
        current = aliased(current, site) ?: return null
        return current.takeIf { isStoryAddress(it, site) }
    }

    /** The URL key and the publisher key a list card carries. */
    fun keys(url: HttpUrl, site: Site): List<ArticleKey> {
        val urlKey = ArticleKey(urlKey(url), ArticleKeyKind.URL)
        val identity = identityKey(url, site)
        return if (identity == null) {
            listOf(urlKey)
        } else {
            listOf(urlKey, ArticleKey(identity, ArticleKeyKind.PUBLISHER))
        }
    }

    /** The address without scheme, a leading `www.`, the fragment and its final slash. */
    fun urlKey(url: HttpUrl): String {
        val withoutFragment = url.newBuilder().fragment(null).build()
        val text = withoutFragment.toString()
        val schemeEnd = text.indexOf("://")
        val schemeLess = if (schemeEnd >= 0) text.substring(schemeEnd + 3) else text
        val withoutWww = if (schemeLess.startsWith("www.")) {
            schemeLess.substring(4)
        } else {
            schemeLess
        }
        return withoutWww.removeSuffix("/")
    }

    /** Group 1 of the first identity pattern that matches, or the whole match. */
    fun identityKey(url: HttpUrl, site: Site): String? =
        site.identity.orEmpty().firstNotNullOfOrNull { pattern ->
            Patterns.first(pattern, url.toString())?.trim()?.takeIf { it.isNotEmpty() }
        }

    /** An old host becomes the publisher's new host before requests and keys. */
    fun aliased(url: HttpUrl, site: Site): HttpUrl? {
        val target = HostAliases.target(url.host, site.hostAliases) ?: return url
        return runCatching { url.newBuilder().host(target).build() }.getOrNull()
    }

    /** Only the publisher's own hosts, and no sign-in details, which a fetch refuses too. */
    private fun isStoryAddress(url: HttpUrl, site: Site): Boolean =
        url.username.isEmpty() && url.password.isEmpty() && isAllowedHost(url.host, site)

    private fun parseWeb(raw: String): HttpUrl? {
        val parsed = runCatching { raw.toHttpUrlOrNull() }.getOrNull() ?: return null
        return parsed.takeIf { it.scheme == "http" || it.scheme == "https" }
    }

    internal fun stripTracking(url: HttpUrl): HttpUrl {
        val names = url.queryParameterNames.filter { name ->
            val lower = name.lowercase(Locale.ROOT)
            lower.startsWith(TRACKING_PREFIX) ||
                lower == FACEBOOK_CLICK ||
                lower == GOOGLE_CLICK
        }
        return stripParameters(url, names)
    }

    private fun stripParameters(url: HttpUrl, names: List<String>): HttpUrl {
        if (names.isEmpty() || url.querySize == 0) return url
        val lowerNames = names.map { it.lowercase(Locale.ROOT) }.toSet()
        val builder = url.newBuilder()
        url.queryParameterNames
            .filter { it.lowercase(Locale.ROOT) in lowerNames }
            .forEach { builder.removeAllQueryParameters(it) }
        return builder.build()
    }
}
