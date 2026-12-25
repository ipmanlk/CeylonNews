package xyz.navinda.ceylonnews.ingest.net

import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap

/** Durable host pauses, keyed per host and source. */
interface HostPauseStore {
    suspend fun pausedUntil(scope: HostScope): Instant?

    suspend fun pause(scope: HostScope, until: Instant)
}

/** Keeps host pauses for the lifetime of the process. */
class InMemoryHostPauseStore : HostPauseStore {
    private val pauses = ConcurrentHashMap<HostScope, Instant>()

    override suspend fun pausedUntil(scope: HostScope): Instant? = pauses[scope]

    override suspend fun pause(scope: HostScope, until: Instant) {
        pauses.merge(scope, until) { old, new -> if (new.isAfter(old)) new else old }
    }
}

/** Counts older-story requests per host scope and day. */
interface DailyHistoryStore {
    suspend fun count(scope: HostScope, day: LocalDate): Int

    suspend fun record(scope: HostScope, day: LocalDate): Int
}

/** Keeps daily history counts for the lifetime of the process. */
class InMemoryDailyHistoryStore : DailyHistoryStore {
    private val counts = ConcurrentHashMap<Pair<HostScope, LocalDate>, Int>()

    override suspend fun count(scope: HostScope, day: LocalDate): Int =
        counts[scope to day] ?: 0

    override suspend fun record(scope: HostScope, day: LocalDate): Int {
        val key = scope to day
        while (true) {
            val current = counts[key] ?: 0
            val next = current + 1
            if (counts.replace(key, current, next) ||
                (current == 0 && counts.putIfAbsent(key, next) == null)
            ) {
                return next
            }
        }
    }
}

/** One host's cached robots policy. */
data class RobotsRecord(
    val body: String? = null,
    val fetchedAt: Instant? = null,
    val failingSince: Instant? = null
)

/** Durable storage for the cached robots.txt body. */
interface RobotsStore {
    suspend fun read(host: String): RobotsRecord?

    suspend fun write(host: String, record: RobotsRecord)
}

/** Keeps robots copies for the lifetime of the process. */
class InMemoryRobotsStore : RobotsStore {
    private val records = ConcurrentHashMap<String, RobotsRecord>()

    override suspend fun read(host: String): RobotsRecord? = records[host]

    override suspend fun write(host: String, record: RobotsRecord) {
        records[host] = record
    }
}
