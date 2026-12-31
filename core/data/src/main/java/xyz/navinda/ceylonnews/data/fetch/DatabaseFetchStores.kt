package xyz.navinda.ceylonnews.data.fetch

import androidx.room3.withWriteTransaction
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import xyz.navinda.ceylonnews.data.store.HostStateEntity
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.store.RobotsEntity
import xyz.navinda.ceylonnews.ingest.net.DailyHistoryStore
import xyz.navinda.ceylonnews.ingest.net.HostPauseStore
import xyz.navinda.ceylonnews.ingest.net.HostScope
import xyz.navinda.ceylonnews.ingest.net.RobotsRecord
import xyz.navinda.ceylonnews.ingest.net.RobotsStore

/**
 * The publisher pause each host and source pair carries across restarts. The key is
 * `host|sourceId`, because two publishers may share one host and a pause on one must
 * not stop the other.
 */
class DatabaseHostPauseStore(private val database: NewsDatabase, private val now: () -> Instant) :
    HostPauseStore {
    private val hosts = database.hostStateDao()

    override suspend fun pausedUntil(scope: HostScope): Instant? {
        val until = hosts.byHost(key(scope))?.pausedUntil ?: return null
        return Instant.ofEpochMilli(until).takeIf { it.isAfter(now()) }
    }

    override suspend fun pause(scope: HostScope, until: Instant) {
        database.withWriteTransaction {
            val current = hosts.byHost(key(scope))
            val existing = current?.pausedUntil?.let(Instant::ofEpochMilli)
            val latest = when {
                existing == null -> until
                existing.isAfter(until) -> existing
                else -> until
            }
            hosts.save(
                (current ?: HostStateEntity(key(scope))).copy(pausedUntil = latest.toEpochMilli())
            )
        }
    }

    /** The stored key for one host and source, matching the daily counter's key. */
    fun key(scope: HostScope): String = "${scope.host}|${scope.sourceId}"
}

/** The older-story requests one host and source pair already made today. */
class DatabaseDailyHistoryStore(private val database: NewsDatabase) : DailyHistoryStore {
    private val hosts = database.hostStateDao()

    override suspend fun count(scope: HostScope, day: LocalDate): Int {
        val row = hosts.byHost(key(scope)) ?: return 0
        return if (row.day == day.toEpochDay().toInt()) row.historyRequests else 0
    }

    override suspend fun record(scope: HostScope, day: LocalDate): Int {
        val key = key(scope)
        val dayNumber = day.toEpochDay().toInt()
        return database.withWriteTransaction {
            if (hosts.countHistoryRequest(key, dayNumber) > 0) {
                hosts.byHost(key)?.historyRequests ?: 1
            } else {
                hosts.save(
                    HostStateEntity(key, day = dayNumber, historyRequests = 1)
                )
                1
            }
        }
    }

    fun key(scope: HostScope): String = "${scope.host}|${scope.sourceId}"
}

/** The last robots.txt answer for a host, kept so a restart does not download it again. */
class DatabaseRobotsStore(private val database: NewsDatabase) : RobotsStore {
    private val robots = database.robotsDao()

    override suspend fun read(host: String): RobotsRecord? {
        val row = robots.byHost(host) ?: return null
        return RobotsRecord(
            body = row.body,
            fetchedAt = row.fetchedAt?.let(Instant::ofEpochMilli),
            failingSince = row.failingSince?.let(Instant::ofEpochMilli)
        )
    }

    override suspend fun write(host: String, record: RobotsRecord) {
        robots.save(
            RobotsEntity(
                host = host,
                body = record.body,
                fetchedAt = record.fetchedAt?.toEpochMilli(),
                failingSince = record.failingSince?.toEpochMilli()
            )
        )
    }
}

/** The day a stored request count belongs to, as the epoch day used by the table. */
fun historyDay(instant: Instant): LocalDate = instant.atZone(ZoneOffset.UTC).toLocalDate()
