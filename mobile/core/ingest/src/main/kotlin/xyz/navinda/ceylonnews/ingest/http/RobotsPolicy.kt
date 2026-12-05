package xyz.navinda.ceylonnews.ingest.http

import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

data class RobotsDecision(val allowed: Boolean, val crawlDelayMillis: Long)

fun interface RobotsEvaluator {
    suspend fun evaluate(targetUrl: String, ignored: Boolean): RobotsDecision
}

/** Parsed allow and disallow rules for the selected crawler group. */
class RobotsRules private constructor(private val rules: List<Rule>, val crawlDelayMillis: Long) {
    fun allows(pathAndQuery: String): Boolean {
        if (rules.isEmpty()) return true
        var longestMatch = -1
        var allowed = true
        rules.forEach { rule ->
            if (!rule.matches(pathAndQuery)) return@forEach
            if (rule.specificity > longestMatch ||
                (rule.specificity == longestMatch && rule.allow)
            ) {
                longestMatch = rule.specificity
                allowed = rule.allow
            }
        }
        return allowed
    }

    private data class Rule(val allow: Boolean, val pattern: Regex, val specificity: Int) {
        fun matches(path: String) = pattern.containsMatchIn(path)
    }

    companion object {
        fun parse(body: String, userAgent: String): RobotsRules {
            val groups = parseGroups(body)
            val token = userAgent.substringBefore('/').substringBefore(' ').lowercase()
            val selectedAgent = groups.flatMap { it.agents }
                .filter { agent -> agent == "*" || token.startsWith(agent) }
                .maxByOrNull { if (it == "*") 0 else it.length }
                ?: return RobotsRules(emptyList(), 0)
            val matching = groups.filter { selectedAgent in it.agents }
            val rules = matching.flatMap { it.rules }
            val delay = matching.firstNotNullOfOrNull { it.crawlDelayMillis } ?: 0
            return RobotsRules(rules, delay)
        }

        private fun parseGroups(body: String): List<Group> {
            val groups = mutableListOf<Group>()
            var current: Group? = null
            var hasRule = false
            body.lineSequence().forEach { raw ->
                val line = raw.substringBefore('#').trim()
                if (line.isEmpty()) return@forEach
                val separator = line.indexOf(':')
                if (separator < 0) return@forEach
                val name = line.substring(0, separator).trim().lowercase()
                val value = line.substring(separator + 1).trim()
                when (name) {
                    "user-agent" -> {
                        if (current == null || hasRule) {
                            current = Group()
                            groups += current
                        }
                        if (value.isNotEmpty()) current.agents.add(value.lowercase())
                        hasRule = false
                    }

                    "allow", "disallow" -> {
                        if (current == null) {
                            current = Group()
                            groups += current
                        }
                        if (value.isNotEmpty()) {
                            current.rules.add(rule(name == "allow", value))
                        }
                        hasRule = true
                    }

                    "crawl-delay" -> {
                        if (current == null) {
                            current = Group()
                            groups += current
                        }
                        val seconds = value.toDoubleOrNull()
                        if (seconds != null && seconds > 0) {
                            current.crawlDelayMillis = (seconds * 1_000).toLong()
                                .coerceAtMost(MAX_CRAWL_DELAY_MILLIS)
                        }
                        hasRule = true
                    }
                }
            }
            return groups
        }

        private fun rule(allow: Boolean, value: String): Rule {
            val anchored = value.endsWith('$')
            val body = value.removeSuffix("$").ifEmpty { "/" }
                .let { pattern ->
                    if (pattern.startsWith("/") || pattern.startsWith("*")) {
                        pattern
                    } else {
                        "/$pattern"
                    }
                }
            val expression = buildString {
                append('^')
                body.forEach { character ->
                    if (character ==
                        '*'
                    ) {
                        append(".*")
                    } else {
                        append(Regex.escape(character.toString()))
                    }
                }
                if (anchored) append('$')
            }
            val specificity = body.count { it != '*' }
            return Rule(allow, Regex(expression), specificity)
        }

        private const val MAX_CRAWL_DELAY_MILLIS = 24L * 60 * 60 * 1_000
    }

    private class Group(
        val agents: MutableList<String> = mutableListOf(),
        val rules: MutableList<Rule> = mutableListOf(),
        var crawlDelayMillis: Long? = null
    )
}

/** Fetches and caches robots policy for a host, allowing requests on fetch failure. */
class RobotsCache(
    private val fetcher: HttpFetcher,
    private val userAgent: String,
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val cacheTtlMillis: Long = DEFAULT_CACHE_TTL_MILLIS,
    private val failureTtlMillis: Long = FAILURE_CACHE_TTL_MILLIS
) : RobotsEvaluator {
    private val entries = ConcurrentHashMap<String, Entry>()
    private val mutexes = ConcurrentHashMap<String, Mutex>()

    override suspend fun evaluate(targetUrl: String, ignored: Boolean): RobotsDecision {
        if (ignored) return RobotsDecision(true, 0)
        val target = runCatching { URI(targetUrl) }.getOrNull()
            ?: return RobotsDecision(true, 0)
        if (target.host.isNullOrBlank() || target.scheme !in setOf("http", "https")) {
            return RobotsDecision(true, 0)
        }
        val origin = "${target.scheme}://${target.rawAuthority}"
        val rules = rulesFor(origin)
        val path = target.rawPath.ifEmpty { "/" } + target.rawQuery?.let { "?$it" }.orEmpty()
        return RobotsDecision(rules.allows(path), rules.crawlDelayMillis)
    }

    suspend fun evaluate(targetUrl: String): RobotsDecision = evaluate(targetUrl, false)

    private suspend fun rulesFor(origin: String): RobotsRules = mutexes
        .computeIfAbsent(origin) { Mutex() }
        .withLock {
            entries[origin]?.takeIf { it.expiresAt > nowMillis() }?.let { return it.rules }
            val originUrl = origin.toHttpUrlOrNull()
            val publisherHost = originUrl?.topPrivateDomain() ?: originUrl?.host
            val result = runCatching {
                fetcher.get("$origin/robots.txt", publisherHost = publisherHost)
            }
            val response = result.getOrNull()
            val failed = result.isFailure || response?.status in 500..599
            val rules = if (failed || response?.status == 404 || response?.status == 410) {
                RobotsRules.parse("", userAgent)
            } else {
                RobotsRules.parse(response?.body?.decodeToString().orEmpty(), userAgent)
            }
            entries[origin] = Entry(
                rules,
                nowMillis() + if (failed) failureTtlMillis else cacheTtlMillis
            )
            rules
        }

    private data class Entry(val rules: RobotsRules, val expiresAt: Long)

    private companion object {
        const val DEFAULT_CACHE_TTL_MILLIS = 24L * 60 * 60 * 1_000
        const val FAILURE_CACHE_TTL_MILLIS = 60L * 1_000
    }
}
