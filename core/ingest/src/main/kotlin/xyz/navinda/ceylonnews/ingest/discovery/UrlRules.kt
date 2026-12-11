package xyz.navinda.ceylonnews.ingest.discovery

import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import xyz.navinda.ceylonnews.ingest.config.PrependCondition
import xyz.navinda.ceylonnews.ingest.config.Re2Regex
import xyz.navinda.ceylonnews.ingest.config.UrlRule
import xyz.navinda.ceylonnews.ingest.config.UrlRuleType

/** Applies publisher URL filters before URL rewrites. */
object UrlRules {
    fun apply(
        urls: List<String>,
        rules: List<UrlRule>
    ): List<String> = applyWithSource(urls, rules) { it }.map { it.second }

    fun <T> applyWithSource(
        values: List<T>,
        rules: List<UrlRule>,
        url: (T) -> String
    ): List<Pair<T, String>> {
        var current = values.map { it to url(it) }
        rules.filter { it.type.isFilter() }.forEach { rule ->
            current = current.filter { filter(listOf(it.second), rule).isNotEmpty() }
        }
        rules.filterNot { it.type.isFilter() }.forEach { rule ->
            current = current.map { value ->
                value.first to transform(listOf(value.second), rule).first()
            }
        }
        return current
    }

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

    private fun filter(urls: List<String>, rule: UrlRule): List<String> = when (rule.type) {
        UrlRuleType.FilterPrefix -> urls.filter { it.startsWith(rule.value) }

        UrlRuleType.FilterNotPrefix -> if (rule.value.isEmpty()) {
            urls
        } else {
            urls.filterNot { it.startsWith(rule.value) }
        }

        UrlRuleType.FilterContains -> if (rule.value.isEmpty()) {
            urls
        } else {
            urls.filter { it.contains(rule.value) }
        }

        UrlRuleType.FilterNotContains -> if (rule.value.isEmpty()) {
            urls
        } else {
            urls.filterNot { it.contains(rule.value) }
        }

        UrlRuleType.FilterRegex -> regex(rule.value)?.let { pattern ->
            urls.filter(pattern::containsMatchIn)
        }
            ?: urls

        else -> urls
    }

    private fun transform(urls: List<String>, rule: UrlRule): List<String> = when (rule.type) {
        UrlRuleType.Prepend -> urls.map { url ->
            when (rule.condition) {
                PrependCondition.Always -> rule.value + url

                PrependCondition.IfRelative -> if (url.startsWith("/")) rule.value + url else url

                PrependCondition.IfProtocolRelative ->
                    if (url.startsWith("//")) rule.value + url else url
            }
        }

        UrlRuleType.Append -> urls.map { it + rule.value }

        UrlRuleType.RegexReplace -> regex(rule.pattern)?.let { pattern ->
            urls.map { pattern.replace(it, rule.replacement) }
        } ?: urls

        UrlRuleType.Normalize -> urls.map { url ->
            url.removeSuffix("/").replace(Regex("^HTTP://"), "http://")
                .replace(Regex("^HTTPS://"), "https://")
        }

        else -> urls
    }

    private fun regex(pattern: String) =
        pattern.takeIf(String::isNotEmpty)?.let { runCatching { Re2Regex.compile(it) }.getOrNull() }

    private fun UrlRuleType.isFilter(): Boolean = when (this) {
        UrlRuleType.FilterPrefix,
        UrlRuleType.FilterNotPrefix,
        UrlRuleType.FilterContains,
        UrlRuleType.FilterNotContains,
        UrlRuleType.FilterRegex -> true

        else -> false
    }
}
