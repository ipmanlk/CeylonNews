package xyz.navinda.ceylonnews.ingest.timeline

import java.time.Duration
import java.time.Instant
import xyz.navinda.ceylonnews.ingest.engine.Item
import xyz.navinda.ceylonnews.ingest.engine.ListResult

/** Which feed a walk serves. Home takes fewer sources than a source's own screen. */
enum class FeedScreen {
    HOME,
    SOURCE
}

/** What a pipeline's history can do, if it has one. */
enum class HistoryKind {
    /** No older-story list at all. Its stored stories still appear. */
    NONE,

    /** Older stories cost one request per title, so Home does not walk it. */
    COSTLY,

    /** A normal older-story list. */
    FULL
}

/** Where a list stands against a session's refresh mark. */
fun ListCoverage.frontierAt(refreshMark: Instant?): Frontier {
    val top = top ?: return Frontier.Uncovered
    if (refreshMark != null && top.newestAt < refreshMark) return Frontier.Uncovered
    return if (top.ended) Frontier.Ended else Frontier.At(top.oldestAt)
}

/** One list a pipeline can walk, with the coverage that belongs to it. */
data class WalkList(
    val id: String,
    val rules: HistoryRules,
    val coverage: ListCoverage,
    /**
     * A list joined in the last half hour that latest has not moved since counts as
     * covered for the session it was judged in.
     */
    val coveredForSession: Boolean = false
) {
    init {
        require(coverage.listId == id) { "Coverage must belong to the list" }
    }

    /**
     * A covered-for-session list is current even when its top predates the refresh. A
     * dated list is judged by the period that contains the refresh mark: a page read in
     * place of a newer missing issue reaches exactly to that point, while an older issue
     * does not.
     */
    fun frontier(refreshMark: Instant?): Frontier {
        val top = coverage.top ?: return Frontier.Uncovered
        if (coveredForSession) {
            return if (top.ended) Frontier.Ended else Frontier.At(top.oldestAt)
        }
        if (refreshMark != null) {
            val pager = rules.pager
            val coveredTo = if (pager is HistoryPager.Dates) {
                pager.periodStart(refreshMark, rules.zone)
            } else {
                refreshMark
            }
            if (top.newestAt < coveredTo) return Frontier.Uncovered
        }
        return if (top.ended) Frontier.Ended else Frontier.At(top.oldestAt)
    }
}

/**
 * One pipeline as the walker sees it. The source supplies pages, the host that keeps
 * parallel requests apart, and the coverage of each older-story list.
 */
data class WalkSource(
    val id: String,
    val name: String,
    val host: String,
    val historyKind: HistoryKind = HistoryKind.FULL,
    val joinsHome: Boolean = true,
    /** When the pipeline last refreshed successfully, or null when it never has. */
    val lastOkAt: Instant? = null,
    val lists: List<WalkList> = emptyList()
) {
    init {
        require(lists.map { it.id }.toSet().size == lists.size) {
            "Each list id may appear once"
        }
    }

    /** The newest frontier among the lists that can be walked. */
    fun frontier(): Frontier = newestFrontier(lists.map { it.frontier(lastOkAt) })

    fun hasHistory(): Boolean = historyKind != HistoryKind.NONE && lists.isNotEmpty()

    fun takesPart(screen: FeedScreen): Boolean =
        when (screen) {
            FeedScreen.HOME -> historyKind == HistoryKind.FULL && joinsHome && hasHistory()
            FeedScreen.SOURCE -> hasHistory()
        }
}

/** Why a pipeline is not taking part in this session. */
enum class AsideReason {
    /** It still has a list without current coverage and must join first. */
    NOT_COVERED,

    /** Its last successful check is far older than the other sources. */
    OUT_OF_DATE,

    /** A request failed, returned the wrong page or was too slow. */
    FAILED,

    /** The phone is offline, mobile data is off or Data Saver is on. */
    BLOCKED,

    /** The publisher's daily request limit was reached. */
    DAILY_LIMIT,

    /** A step neither moved a frontier nor ended a list. */
    NO_PROGRESS
}

/** How the phone can reach the network at this moment. */
enum class NetworkState {
    READY,
    OFFLINE,
    MOBILE_DATA_OFF,
    DATA_SAVER
}

/** What the list footer should show after a load. */
sealed interface FooterState {
    /** Nothing to say; more stories may still load. */
    data object None : FooterState

    /** A load is still possible and the footer can show a spinner. */
    data object Loading : FooterState

    /** Some sources are not answering, while the rest keep loading. */
    data class SomeSetAside(val sources: List<String>) : FooterState

    /** No request can be made until the connection is allowed again. */
    data class Blocked(val network: NetworkState) : FooterState

    /** The connection returned after the reader kept reading below the old horizon. */
    data object BackOnline : FooterState

    /** No source answered. */
    data class Failed(val sources: List<String>) : FooterState

    /** A publisher asked the app to come back tomorrow. */
    data object DailyLimit : FooterState

    /** The reader hid read stories and this stretch has none left. */
    data object NothingUnread : FooterState

    /** Every source with history has ended. */
    data class End(val withoutHistory: List<String>) : FooterState
}

/** Why a load stopped. */
enum class WalkStop {
    ENOUGH,
    END,
    NOTHING_AVAILABLE,
    REQUEST_LIMIT,
    ROUND_LIMIT,
    TIME_LIMIT,
    HELD_LIMIT,
    BLOCKED
}

/** What a session shows of the stored stories. Every field changes with the others. */
data class SessionView(
    /** Stories inserted later stay invisible until a walk or a new session accepts them. */
    val snapshotRow: Long,
    /** Stories that arrived above the horizon under an open session. */
    val held: Set<Long>,
    /** Stories older than this are shown; [Instant.MIN] shows every stored story. */
    val horizon: Instant,
    /** Hide read only for stories first read before this instant. */
    val readBefore: Instant,
    val aside: Map<String, AsideReason>,
    /** The horizon that was in force before the offline saved view. */
    val onlineHorizon: Instant? = null,
    /** The newest row the online view showed before the offline saved view. */
    val onlineSnapshotRow: Long? = null,
    /** The stories held by the online view before the offline saved view. */
    val onlineHeld: Set<Long> = emptySet()
)

/** A story as stored, with the row, time and read history the feed needs. */
data class StoredStory(
    val rowId: Long,
    val pipelineId: String,
    val key: String,
    val sortAt: Instant,
    val firstReadAt: Instant? = null,
    /** Whether the story arrived through a newest list rather than history. */
    val latest: Boolean = false
)

/** Reads the stored stories of a set of pipelines. */
interface StoredStories {
    /** The highest inserted row, which bounds what an open session may show. */
    suspend fun snapshotRow(): Long

    /** Every stored story of the named pipelines, in any order. */
    suspend fun stories(pipelines: Set<String>): List<StoredStory>

    /**
     * Counts visible stories whose sort time is newer than [olderThan] and no newer than
     * [atOrOlderThan]. A null upper bound has no upper limit.
     */
    suspend fun visibleCount(
        pipelines: Set<String>,
        olderThan: Instant,
        atOrOlderThan: Instant? = null,
        snapshotRow: Long = Long.MAX_VALUE,
        held: Set<Long> = emptySet(),
        hideRead: Boolean = false,
        readBefore: Instant = Instant.MIN
    ): Int {
        if (pipelines.isEmpty()) return 0
        return stories(pipelines).count { story ->
            story.rowId <= snapshotRow &&
                story.rowId !in held &&
                story.sortAt > olderThan &&
                (atOrOlderThan == null || !story.sortAt.isAfter(atOrOlderThan)) &&
                (
                    !hideRead || story.firstReadAt == null ||
                        !story.firstReadAt.isBefore(readBefore)
                    )
        }
    }

    /**
     * Returns the story at zero-based [rank] in newest-first order among the same visible
     * stories [visibleCount] counts.
     */
    suspend fun rankedStory(
        pipelines: Set<String>,
        olderThan: Instant,
        atOrOlderThan: Instant?,
        rank: Int,
        snapshotRow: Long = Long.MAX_VALUE,
        held: Set<Long> = emptySet(),
        hideRead: Boolean = false,
        readBefore: Instant = Instant.MIN
    ): StoredStory? {
        if (rank < 0 || pipelines.isEmpty()) return null
        return stories(pipelines)
            .asSequence()
            .filter { it.rowId <= snapshotRow }
            .filter { it.rowId !in held }
            .filter { it.sortAt > olderThan }
            .filter { atOrOlderThan == null || !it.sortAt.isAfter(atOrOlderThan) }
            .filter {
                !hideRead || it.firstReadAt == null || !it.firstReadAt.isBefore(readBefore)
            }
            .sortedWith(
                compareByDescending<StoredStory> { it.sortAt }.thenByDescending { it.rowId }
            )
            .drop(rank)
            .firstOrNull()
    }

    /** Stories inserted after [afterRow], up to and including [upToRow], above [horizon]. */
    suspend fun arrivalsAfter(
        pipelines: Set<String>,
        afterRow: Long,
        upToRow: Long,
        horizon: Instant
    ): List<StoredStory> {
        if (pipelines.isEmpty() || upToRow <= afterRow) return emptyList()
        return stories(pipelines).filter {
            it.rowId > afterRow && it.rowId <= upToRow && it.sortAt > horizon
        }
    }

    /** Which of these rows arrived through a newest list, for the new-stories count. */
    suspend fun latestRows(pipelines: Set<String>, rows: Set<Long>): Set<Long> {
        if (pipelines.isEmpty() || rows.isEmpty()) return emptySet()
        return stories(pipelines).filter { it.rowId in rows && it.latest }.map { it.rowId }.toSet()
    }
}

/** Answers one newest or older page for a list. */
interface WalkPages {
    /**
     * Page one of a list. [fresh] asks the caller to drop cached validators, which a
     * `304` on a list without coverage requires.
     */
    suspend fun newest(source: WalkSource, listId: String, fresh: Boolean): ListResult

    /** The older page at [cursor], or the list's first address when it is null. */
    suspend fun history(source: WalkSource, listId: String, cursor: Cursor?): ListResult
}

/** What a save did with a list's coverage. */
sealed interface SaveAnswer {
    /** The coverage that was saved. */
    data object Saved : SaveAnswer

    /** Another write changed the list first; its coverage is now the current one. */
    data class Changed(val coverage: ListCoverage) : SaveAnswer
}

/**
 * Saves a step's coverage and items together, because the database must write both in
 * one transaction. A step reads [coverage] fresh before it starts and passes that range
 * to [save] as [from], so a newer write is never overwritten silently.
 */
interface WalkSaver {
    /** The current coverage of a list at the start of a step, or null when it has none. */
    suspend fun coverage(pipelineId: String, listId: String): ListCoverage?

    /**
     * Stores a step's items and the coverage it proves, unless another writer changed
     * the list after [from] was read. Items are stored even then.
     */
    suspend fun save(
        pipelineId: String,
        listId: String,
        from: ListCoverage,
        coverage: ListCoverage,
        items: List<Item>
    ): SaveAnswer
}

/** Reads the current time a session and its requests start at. */
fun interface WalkClock {
    fun now(): Instant
}

/** The limits a load-older walk obeys. */
data class WalkLimits(
    val want: Int = 30,
    val rounds: Int = 6,
    val requests: Int = 12,
    val joinRequests: Int = 24,
    val parallel: Int = 4,
    val total: Duration = Duration.ofSeconds(20),
    val perRequest: Duration = Duration.ofSeconds(8),
    val catchUpRounds: Int = 8,
    val outOfDateAfter: Duration = Duration.ofHours(6),
    /** The stretch used for the target when stored stories cannot estimate one. */
    val targetWindow: Duration = Duration.ofDays(1),
    val maxHeld: Int = 500
)

/** One request from a screen. */
data class WalkRequest(
    val session: SessionView,
    val sources: List<WalkSource>,
    val screen: FeedScreen = FeedScreen.HOME,
    val hideRead: Boolean = false,
    val network: NetworkState = NetworkState.READY,
    /** A stable name that lets a second screen join this walk. */
    val key: String? = null
)

/** Everything a load changed. */
data class WalkOutcome(
    val horizon: Instant,
    val aside: Map<String, AsideReason>,
    val footer: FooterState,
    val stop: WalkStop,
    val sources: List<WalkSource>,
    /** Requests made by the rounds that look for more stories. */
    val requests: Int,
    /** Requests made by joining and catching up set-aside sources. */
    val joinRequests: Int
)

/** Where a source's row lives and what the session already did with it. */
internal class MutableSource(val source: WalkSource) {
    val id: String get() = source.id
    var lists: MutableList<WalkList> = source.lists.toMutableList()

    fun asSource(): WalkSource = source.copy(lists = lists.toList())

    fun frontier(): Frontier = newestFrontier(lists.map { it.frontier(source.lastOkAt) })

    fun newestList(): WalkList? = lists.maxByOrNull { list ->
        when (val frontier = list.frontier(source.lastOkAt)) {
            Frontier.Uncovered -> Instant.MIN
            Frontier.Ended -> Instant.MIN
            is Frontier.At -> frontier.at
        }
    }
}

/** Turns a frontier into the instant the feed compares against. */
fun frontierAt(frontier: Frontier): Instant =
    when (frontier) {
        Frontier.Uncovered -> Instant.MIN
        Frontier.Ended -> Instant.MIN
        is Frontier.At -> frontier.at
    }

/** Whether a frontier is a real time that is still above [horizon]. */
internal fun Frontier.isAhead(horizon: Instant): Boolean =
    this is Frontier.At && at.isAfter(horizon)

/** The horizon at which a session starts: the newest frontier among sources that take part. */
fun initialHorizon(sources: List<WalkSource>, screen: FeedScreen): Instant {
    val active = sources.filter { it.takesPart(screen) }
    if (active.isEmpty()) return Instant.MIN
    return frontierAt(newestFrontier(active.map { it.frontier() }))
}
