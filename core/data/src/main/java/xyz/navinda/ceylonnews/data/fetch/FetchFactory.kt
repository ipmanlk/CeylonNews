package xyz.navinda.ceylonnews.data.fetch

import java.time.Clock as JavaClock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.delay
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.time.Clock
import okhttp3.OkHttpClient
import xyz.navinda.ceylonnews.ingest.net.BotChecks
import xyz.navinda.ceylonnews.ingest.net.createDefaultClient
import xyz.navinda.ceylonnews.ingest.net.HttpFetcher
import xyz.navinda.ceylonnews.ingest.net.RequestScheduler
import xyz.navinda.ceylonnews.ingest.net.ResponseLimits
import xyz.navinda.ceylonnews.ingest.net.RobotsPolicy
import xyz.navinda.ceylonnews.ingest.net.RunBudget

/** The app's clock seen through the HTTP layer's clock type. */
fun dataClock(clock: Clock): JavaClock = object : JavaClock() {
    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId): JavaClock = this

    override fun instant(): Instant = Instant.ofEpochMilli(clock.nowMillis())
}

/**
 * The one HTTP path for the new database. Host pauses, robots copies and the daily
 * history count live in tables, so a restart keeps what the previous run learned.
 */
fun databaseHttpFetcher(
    database: NewsDatabase,
    clock: Clock,
    limits: ResponseLimits = ResponseLimits(),
    headers: Map<String, String> = HttpFetcher.DEFAULT_HEADERS,
    wait: suspend (Long) -> Unit = { delay(it) },
    botChecks: () -> BotChecks = { BotChecks() },
    baseClient: OkHttpClient = createDefaultClient()
): HttpFetcher {
    val now = dataClock(clock)
    return HttpFetcher(
        baseClient = baseClient,
        clock = now,
        wait = wait,
        scheduler = RequestScheduler(nowMillis = clock::nowMillis, wait = wait),
        robotsPolicy = RobotsPolicy(store = DatabaseRobotsStore(database), clock = now),
        pauseStore = DatabaseHostPauseStore(database) { now.instant() },
        historyStore = DatabaseDailyHistoryStore(database),
        limits = limits,
        defaultHeaders = headers,
        currentBotChecks = botChecks
    )
}

/** A fetch budget wide enough for one refresh until the caller supplies narrower limits. */
fun refreshBudget(maxBytes: Long): RunBudget = RunBudget(Int.MAX_VALUE, maxBytes)
