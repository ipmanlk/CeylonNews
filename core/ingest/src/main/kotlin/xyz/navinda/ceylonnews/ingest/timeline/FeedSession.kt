package xyz.navinda.ceylonnews.ingest.timeline

import java.time.Instant

/** The horizon and set-aside marks a session starts with. */
data class InitialParticipation(val horizon: Instant, val aside: Map<String, AsideReason>)

/**
 * The horizon a session starts with. Sources without current coverage, and sources far
 * older than the others, start aside so their missing stories cannot hide the feed.
 * When none can take part, the session opens just below the newest [WalkLimits.want]
 * stored stories so joining catches up to an opening screen.
 */
suspend fun initialParticipation(
    sources: List<WalkSource>,
    screen: FeedScreen,
    feed: StoredStories,
    clock: WalkClock,
    limits: WalkLimits = WalkLimits()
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
    val active = eligible.filter { it.id !in aside }
    val horizon = if (active.isEmpty()) {
        val stored = feed.stories(sources.map { it.id }.toSet())
        openingHorizon(stored, limits.want, clock.now())
    } else {
        initialHorizon(active, screen)
    }
    return InitialParticipation(horizon, aside)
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
    val hideRead: Boolean
) {
    val displayIds: Set<String> = sources.map { it.id }.toSet()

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
        val late = feed.stories(displayIds).filter {
            it.rowId > old.snapshotRow && it.sortAt > old.horizon
        }
        val nextHorizon = minOf(old.horizon, outcome.horizon)
        val next = old.copy(
            snapshotRow = feed.snapshotRow(),
            held = old.held + late.map { it.rowId },
            horizon = nextHorizon,
            aside = outcome.aside,
            onlineHorizon = null
        )
        return FeedSession(next, outcome.sources, screen, hideRead)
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
        val online = view.onlineHorizon ?: view.horizon
        return copyOf(
            view.copy(
                snapshotRow = feed.snapshotRow(),
                held = emptySet(),
                horizon = Instant.MIN,
                aside = blocked,
                onlineHorizon = online
            )
        )
    }

    /**
     * Puts the old horizon back when the reader stayed above it. A reader who went
     * below keeps the list and is offered a refresh instead.
     */
    fun reconnect(deepestSeenAt: Instant?): ReconnectOutcome {
        val online = view.onlineHorizon ?: return ReconnectOutcome(this, FooterState.None)
        if (deepestSeenAt != null && deepestSeenAt <= online) {
            return ReconnectOutcome(this, FooterState.BackOnline)
        }
        val next = copyOf(
            view.copy(
                horizon = online,
                aside = view.aside.filterValues { it != AsideReason.BLOCKED },
                onlineHorizon = null
            )
        )
        return ReconnectOutcome(next, FooterState.None)
    }

    private fun copyOf(next: SessionView): FeedSession =
        FeedSession(next, sources, screen, hideRead)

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
            limits: WalkLimits = WalkLimits()
        ): FeedSession {
            val participation = initialParticipation(sources, screen, feed, clock, limits)
            val view = SessionView(
                snapshotRow = feed.snapshotRow(),
                held = emptySet(),
                horizon = participation.horizon,
                readBefore = readBefore ?: clock.now(),
                aside = participation.aside
            )
            return FeedSession(view, sources, screen, hideRead)
        }
    }
}
