package xyz.navinda.ceylonnews.ingest.timeline

import java.time.Instant

/** The horizon and set-aside marks a session starts with. */
data class InitialParticipation(val horizon: Instant, val aside: Map<String, AsideReason>)

/**
 * The horizon a session starts with. Sources without current coverage, and sources far
 * older than the others, start aside so their missing stories cannot hide the feed.
 * So does a source whose newest page proves so little that the others would be hidden.
 * When none can take part, the session opens just below the newest [WalkLimits.want]
 * stored stories so joining catches up to an opening screen.
 */
suspend fun initialParticipation(
    sources: List<WalkSource>,
    screen: FeedScreen,
    feed: StoredStories,
    clock: WalkClock,
    limits: WalkLimits = WalkLimits(),
    displayIds: Set<String> = sources.map { it.id }.toSet()
): InitialParticipation {
    val eligible = sources.filter { it.takesPart(screen) }
    val newestCheck = eligible.mapNotNull { it.lastOkAt }.maxOrNull()
    val aside = mutableMapOf<String, AsideReason>()
    for (source in eligible) {
        val last = source.lastOkAt
        if (last != null && newestCheck != null &&
            last < newestCheck.minus(limits.outOfDateAfter)
        ) {
            aside[source.id] = AsideReason.OUT_OF_DATE
        } else if (source.frontier() == Frontier.Uncovered) {
            aside[source.id] = AsideReason.NOT_COVERED
        }
    }
    val active = eligible.filter { it.id !in aside }.toMutableList()
    val stored = feed.visibleCount(displayIds, Instant.MIN)
    val shallow = mutableSetOf<String>()
    while (active.isNotEmpty()) {
        val horizon = initialHorizon(active, screen)
        // The last source keeps its place while it shows anything, so its gap stays walkable.
        val enough = if (active.size > 1 && stored >= limits.opening) limits.opening else 1
        if (stored == 0 || feed.visibleCount(displayIds, horizon) >= enough) {
            if (shallow.isEmpty()) return InitialParticipation(horizon, aside)
            // Opening no deeper than one screen lets a shallow source catch up soon.
            val opening = openingHorizon(feed, displayIds, limits.want, clock.now())
            return InitialParticipation(maxOf(horizon, opening), aside)
        }
        val shallowest = active.maxBy { frontierAt(it.frontier()) }
        active.remove(shallowest)
        shallow += shallowest.id
        aside[shallowest.id] = AsideReason.NOT_COVERED
    }
    return InitialParticipation(
        openingHorizon(feed, displayIds, limits.want, clock.now()),
        aside
    )
}

/** The horizon of an opening screen, read without loading every stored story. */
suspend fun openingHorizon(
    feed: StoredStories,
    pipelines: Set<String>,
    want: Int,
    now: Instant
): Instant {
    if (pipelines.isEmpty()) return now
    val count = feed.visibleCount(pipelines, Instant.MIN)
    if (count == 0) return now
    val index = if (want <= 0) 0 else minOf(want - 1, count - 1)
    val at = feed.rankedStory(pipelines, Instant.MIN, null, index)?.sortAt ?: return now
    return if (at == Instant.MIN) Instant.MIN else at.minusNanos(1)
}

/** The horizon of an opening screen: just below the [want]-th newest stored story. */
fun openingHorizon(stories: List<StoredStory>, want: Int, now: Instant): Instant {
    if (stories.isEmpty()) return now
    val ordered = stories.sortedWith(
        compareByDescending<StoredStory> { it.sortAt }.thenByDescending { it.rowId }
    )
    val at = ordered.getOrNull(want - 1)?.sortAt ?: ordered.last().sortAt
    return if (at == Instant.MIN) Instant.MIN else at.minusNanos(1)
}

/** The result of loading older stories: the updated session and what the footer says. */
data class LoadOutcome(
    val session: FeedSession,
    val footer: FooterState,
    val stop: WalkStop,
    val requests: Int,
    val joinRequests: Int
)

/** The result of returning from the offline saved view. */
data class ReconnectOutcome(val session: FeedSession, val footer: FooterState)

/**
 * One continuous read of a feed. The view holds which stored stories show and which
 * arrived above the horizon; the sources hold the coverage the walker updates.
 */
class FeedSession private constructor(
    val view: SessionView,
    val sources: List<WalkSource>,
    val screen: FeedScreen,
    val hideRead: Boolean,
    val displayIds: Set<String>
) {

    /** Every story the session shows, newest first, ordered as the feed query orders them. */
    suspend fun visible(feed: StoredStories): List<StoredStory> =
        feed.stories(displayIds)
            .asSequence()
            .filter { it.rowId <= view.snapshotRow }
            .filter { it.rowId !in view.held }
            .filter { it.sortAt > view.horizon }
            .filter { unread(it) }
            .sortedWith(
                compareByDescending<StoredStory> {
                    it.sortAt
                }.thenByDescending { it.rowId }
            )
            .toList()

    /** Loads older stories and applies the walk to this session. */
    suspend fun loadOlder(
        walker: LoadOlderWalker,
        feed: StoredStories,
        network: NetworkState = NetworkState.READY,
        key: String? = null
    ): LoadOutcome {
        if (network != NetworkState.READY) {
            val saved = showSaved(feed, network)
            return LoadOutcome(saved, FooterState.Blocked(network), WalkStop.BLOCKED, 0, 0)
        }
        val outcome = walker.loadOlder(
            WalkRequest(
                session = view,
                sources = sources,
                screen = screen,
                hideRead = hideRead,
                network = network,
                key = key
            )
        )
        val next = afterWalk(outcome, feed)
        return LoadOutcome(
            next,
            outcome.footer,
            outcome.stop,
            outcome.requests,
            outcome.joinRequests
        )
    }

    /**
     * Applies one walk. Stories inserted during it and newer than the old horizon are
     * held, then the snapshot and horizon move together. The horizon never moves newer.
     */
    suspend fun afterWalk(outcome: WalkOutcome, feed: StoredStories): FeedSession {
        val old = view
        val nextSnapshot = feed.snapshotRow()
        val late = feed.arrivalsAfter(
            displayIds,
            old.snapshotRow,
            nextSnapshot,
            old.horizon
        )
        val nextHorizon = minOf(old.horizon, outcome.horizon)
        val next = old.copy(
            snapshotRow = nextSnapshot,
            held = old.held + late.map { it.rowId },
            horizon = nextHorizon,
            aside = outcome.aside,
            onlineHorizon = null,
            onlineSnapshotRow = null,
            onlineHeld = emptySet()
        )
        return FeedSession(next, outcome.sources, screen, hideRead, displayIds)
    }

    /** Moves the horizon newer without touching the snapshot or held rows. */
    fun withHorizon(horizon: Instant): FeedSession =
        copyOf(view.copy(horizon = horizon))

    /**
     * Captures stories inserted since the snapshot as held, without moving the horizon
     * or changing what the list shows now.
     */
    suspend fun holdArrivals(feed: StoredStories): FeedSession {
        val old = view
        val nextSnapshot = feed.snapshotRow()
        val late = feed.arrivalsAfter(displayIds, old.snapshotRow, nextSnapshot, old.horizon)
        if (late.isEmpty() && nextSnapshot == old.snapshotRow) return this
        val next = old.copy(
            snapshotRow = nextSnapshot,
            held = old.held + late.map { it.rowId }
        )
        return copyOf(next)
    }

    /** Accepts every held story at the top of the list. */
    suspend fun release(feed: StoredStories): FeedSession =
        copyOf(
            view.copy(
                snapshotRow = feed.snapshotRow(),
                held = emptySet()
            )
        )

    /** Shows every stored story while no request can be made. */
    suspend fun showSaved(feed: StoredStories, network: NetworkState): FeedSession {
        val blocked = sources
            .filter { it.takesPart(screen) }
            .associate { it.id to AsideReason.BLOCKED }
        if (view.onlineHorizon != null) {
            return copyOf(view.copy(aside = blocked))
        }
        return copyOf(
            view.copy(
                snapshotRow = feed.snapshotRow(),
                held = emptySet(),
                horizon = Instant.MIN,
                aside = blocked,
                onlineHorizon = view.horizon,
                onlineSnapshotRow = view.snapshotRow,
                onlineHeld = view.held
            )
        )
    }

    /**
     * Puts the old horizon and list back when the reader stayed above it. A reader who
     * went below keeps the saved list and is offered a refresh instead.
     */
    fun reconnect(deepestSeenAt: Instant?): ReconnectOutcome {
        val online = view.onlineHorizon ?: return ReconnectOutcome(this, FooterState.None)
        if (deepestSeenAt != null && deepestSeenAt <= online) {
            return ReconnectOutcome(this, FooterState.BackOnline)
        }
        val next = copyOf(
            view.copy(
                snapshotRow = view.onlineSnapshotRow ?: view.snapshotRow,
                held = view.onlineHeld,
                horizon = online,
                aside = view.aside.filterValues { it != AsideReason.BLOCKED },
                onlineHorizon = null,
                onlineSnapshotRow = null,
                onlineHeld = emptySet()
            )
        )
        return ReconnectOutcome(next, FooterState.None)
    }

    private fun copyOf(next: SessionView): FeedSession =
        FeedSession(next, sources, screen, hideRead, displayIds)

    private fun unread(story: StoredStory): Boolean =
        !hideRead ||
            story.firstReadAt == null ||
            !story.firstReadAt.isBefore(view.readBefore)

    companion object {
        /** Starts a session with the newest frontier among sources that can take part. */
        suspend fun start(
            sources: List<WalkSource>,
            screen: FeedScreen,
            feed: StoredStories,
            clock: WalkClock,
            hideRead: Boolean = false,
            readBefore: Instant? = null,
            limits: WalkLimits = WalkLimits(),
            extraDisplayIds: Set<String> = emptySet()
        ): FeedSession {
            val displayIds = sources.map { it.id }.toSet() + extraDisplayIds
            val participation = initialParticipation(
                sources,
                screen,
                feed,
                clock,
                limits,
                displayIds = displayIds
            )
            val view = SessionView(
                snapshotRow = feed.snapshotRow(),
                held = emptySet(),
                horizon = participation.horizon,
                readBefore = readBefore ?: clock.now(),
                aside = participation.aside
            )
            return FeedSession(view, sources, screen, hideRead, displayIds)
        }
    }
}
