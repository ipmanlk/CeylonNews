package xyz.navinda.ceylonnews.ingest.net

import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import xyz.navinda.ceylonnews.ingest.engine.FailureKind

data class RobotsDecision(
    val allowed: Boolean,
    val crawlDelayMillis: Long = 0,
    val retryAt: Instant? = null,
    val failure: FetchResult.Failed? = null
)

fun interface RobotsDownloader {
    suspend fun download(url: String): FetchResult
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
                    if (character == '*') {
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

/**
 * Applies RFC 9309 robots rules with a durable copy of each host's file. A fresh copy is
 * kept for 24 hours; an unreachable host keeps using its last good copy for up to 7 days.
 */
class RobotsPolicy(
    private val store: RobotsStore = InMemoryRobotsStore(),
    private val userAgent: String = "CeylonNews/1.0",
    private val clock: Clock = Clock.systemUTC(),
    private val cacheTtlMillis: Long = DEFAULT_CACHE_TTL_MILLIS,
    private val staleLimitMillis: Long = DEFAULT_STALE_LIMIT_MILLIS,
    private val failureBaseMillis: Long = DEFAULT_FAILURE_BASE_MILLIS,
    private val networkFailureBaseMillis: Long = DEFAULT_NETWORK_FAILURE_BASE_MILLIS,
    private val failureMaxMillis: Long = DEFAULT_FAILURE_MAX_MILLIS
) {
    private val hostMutexes = ConcurrentHashMap<String, Mutex>()
    private val failures = ConcurrentHashMap<String, FailureState>()
    private val parsedRules = ConcurrentHashMap<String, Pair<String, RobotsRules>>()

    suspend fun decision(
        targetUrl: String,
        ignored: Boolean,
        download: RobotsDownloader
    ): RobotsDecision {
        if (ignored) return RobotsDecision(true, 0)
        val target = targetUrl.toHttpUrlOrNull()
            ?: return RobotsDecision(true, 0)
        if (target.scheme != "http" && target.scheme != "https") {
            return RobotsDecision(true, 0)
        }
        val hostKey = target.host.lowercase()
        val path = target.encodedPath.ifEmpty { "/" } +
            target.encodedQuery?.let { "?$it" }.orEmpty()
        return hostMutexes.computeIfAbsent(hostKey) { Mutex() }.withLock {
            evaluateLocked(target, hostKey, path, download)
        }
    }

    private suspend fun evaluateLocked(
        target: okhttp3.HttpUrl,
        hostKey: String,
        path: String,
        download: RobotsDownloader
    ): RobotsDecision {
        val now = clock.instant()
        val record = store.read(hostKey)
        if (record != null && isFresh(record, now)) {
            return fromRules(hostKey, record.body.orEmpty(), path)
        }
        val failure = failures[hostKey]
        if (failure != null && now.isBefore(failure.nextAttemptAt)) {
            return staleDecision(hostKey, record, now, failure.nextAttemptAt, path)
        }
        val robotsUrl = target.resolve("/robots.txt")?.toString()
        val fetched = if (robotsUrl == null) {
            FetchResult.Failed(FailureKind.NETWORK, detail = "robots_url")
        } else {
            download.download(robotsUrl)
        }
        val success = fetched as? FetchResult.Success
        if (success != null && success.status in 200..299) {
            val body = success.bodyText()
            store.write(hostKey, RobotsRecord(body = body, fetchedAt = now, failingSince = null))
            failures.remove(hostKey)
            return fromRules(hostKey, body, path)
        }
        if (success != null && success.status in 400..499) {
            store.write(hostKey, RobotsRecord(body = "", fetchedAt = now, failingSince = null))
            failures.remove(hostKey)
            return RobotsDecision(true, 0)
        }
        if (success != null) {
            return recordFailure(
                hostKey = hostKey,
                record = record,
                now = now,
                failureAttempts = (failure?.attempts ?: 0) + 1,
                baseMillis = failureBaseMillis,
                path = path,
                reported = null
            )
        }
        if (fetched is FetchResult.Failed) {
            if (fetched.kind == FailureKind.NETWORK || fetched.kind == FailureKind.TIMEOUT) {
                return recordFailure(
                    hostKey = hostKey,
                    record = record,
                    now = now,
                    failureAttempts = (failure?.attempts ?: 0) + 1,
                    baseMillis = networkFailureBaseMillis,
                    path = path,
                    reported = fetched
                )
            }
            return localFailureDecision(hostKey, record, now, fetched, path)
        }
        return RobotsDecision(false)
    }

    private suspend fun recordFailure(
        hostKey: String,
        record: RobotsRecord?,
        now: Instant,
        failureAttempts: Int,
        baseMillis: Long,
        path: String,
        reported: FetchResult.Failed?
    ): RobotsDecision {
        val nextAttempt = now.plusMillis(failureBackoff(failureAttempts, baseMillis))
        failures[hostKey] = FailureState(failureAttempts, nextAttempt)
        val updated = RobotsRecord(
            body = record?.body,
            fetchedAt = record?.fetchedAt,
            failingSince = record?.failingSince ?: now
        )
        store.write(hostKey, updated)
        val failure = reported?.copy(retryAt = nextAttempt)
        return staleDecision(hostKey, updated, now, nextAttempt, path, failure)
    }

    private fun localFailureDecision(
        hostKey: String,
        record: RobotsRecord?,
        now: Instant,
        failure: FetchResult.Failed,
        path: String
    ): RobotsDecision {
        if (!hasUsableStale(record, now)) {
            return RobotsDecision(false, retryAt = failure.retryAt, failure = failure)
        }
        val decision = fromRules(hostKey, record?.body.orEmpty(), path)
        return decision.copy(
            retryAt = failure.retryAt,
            failure = failure
        )
    }

    private fun isFresh(record: RobotsRecord, now: Instant): Boolean {
        val fetchedAt = record.fetchedAt ?: return false
        if (record.body == null) return false
        return Duration.between(fetchedAt, now).toMillis() in 0 until cacheTtlMillis
    }

    private fun hasUsableStale(record: RobotsRecord?, now: Instant): Boolean {
        if (record?.body == null) return false
        val fetchedAt = record.fetchedAt ?: return false
        return !now.isAfter(fetchedAt.plusMillis(staleLimitMillis))
    }

    private fun staleDecision(
        hostKey: String,
        record: RobotsRecord?,
        now: Instant,
        retryAt: Instant?,
        path: String,
        failure: FetchResult.Failed? = null
    ): RobotsDecision {
        if (!hasUsableStale(record, now)) {
            return RobotsDecision(false, 0, retryAt, failure)
        }
        val decision = fromRules(hostKey, record?.body.orEmpty(), path)
        return decision.copy(retryAt = retryAt, failure = failure)
    }

    private fun fromRules(hostKey: String, body: String, path: String): RobotsDecision {
        val rules = parsedRules[hostKey]
            ?.takeIf { it.first == body }
            ?.second
            ?: RobotsRules.parse(body, userAgent).also {
                parsedRules[hostKey] = body to it
            }
        return RobotsDecision(rules.allows(path), rules.crawlDelayMillis)
    }

    private fun failureBackoff(attempts: Int, baseMillis: Long): Long {
        val shift = (attempts - 1).coerceIn(0, 10)
        val delay = baseMillis shl shift
        return minOf(delay, failureMaxMillis)
    }

    private data class FailureState(val attempts: Int, val nextAttemptAt: Instant)

    private companion object {
        const val DEFAULT_CACHE_TTL_MILLIS = 24L * 60 * 60 * 1_000
        const val DEFAULT_STALE_LIMIT_MILLIS = 7L * 24 * 60 * 60 * 1_000
        const val DEFAULT_FAILURE_BASE_MILLIS = 15L * 60 * 1_000
        const val DEFAULT_NETWORK_FAILURE_BASE_MILLIS = 30L * 1_000
        const val DEFAULT_FAILURE_MAX_MILLIS = 6L * 60 * 60 * 1_000
    }
}
