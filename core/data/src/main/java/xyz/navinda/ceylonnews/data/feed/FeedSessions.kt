package xyz.navinda.ceylonnews.data.feed

import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import xyz.navinda.ceylonnews.data.article.RawCopyStore
import xyz.navinda.ceylonnews.data.catalog.CatalogStore
import xyz.navinda.ceylonnews.data.settings.UserSettings
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.store.ScreenPresence
import xyz.navinda.ceylonnews.data.store.StoredArticleEntity
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.ingest.engine.ListRunner
import xyz.navinda.ceylonnews.ingest.timeline.FeedSession
import xyz.navinda.ceylonnews.ingest.timeline.LoadOlderWalker
import xyz.navinda.ceylonnews.ingest.timeline.NetworkState
import xyz.navinda.ceylonnews.ingest.timeline.PipelineGate
import xyz.navinda.ceylonnews.ingest.timeline.WalkClock
import xyz.navinda.ceylonnews.ingest.timeline.WalkHub
import xyz.navinda.ceylonnews.ingest.timeline.WalkLimits

/** A newly built session and the restored position it opens at. */
internal data class BuiltSession(
    val resolved: ResolvedFeed,
    val request: FeedRequest,
    val session: FeedSession,
    val query: FeedQuery,
    val restorePosition: Int,
    val restoreStoryId: String?,
    val anchor: FeedAnchor?,
    val totalVisible: Int
)

/**
 * Owns the open feed screens and their shared walker. Each screen has one handle and one
 * pager; walks with the same display set share one hub walk across screens.
 */
class FeedSessions(
    val database: NewsDatabase,
    val catalog: CatalogStore,
    private val lists: ListRunner,
    val clock: Clock,
    private val settings: suspend () -> UserSettings = { UserSettings() },
    val network: suspend () -> NetworkState = { NetworkState.READY },
    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    val limits: WalkLimits = WalkLimits(),
    val gate: PipelineGate = PipelineGate.shared,
    rawCopies: RawCopyStore? = null
) : FeedOrderLookup {
    internal val feedDao = database.feedDao()
    internal val articleDao = database.articleDao()
    internal val pipelineDao = database.pipelineDao()
    internal val stories = DatabaseStoredStories(database)
    internal val walkClock = WalkClock { Instant.ofEpochMilli(clock.nowMillis()) }
    private val sourceResolver = FeedSources(database, clock)
    private val pages = DatabaseWalkPages(lists, catalog, database, clock)
    private val saver = DatabaseWalkSaver(database, catalog, clock, rawCopies)
    private val walker = LoadOlderWalker(pages, saver, stories, walkClock, limits, gate)
    internal val hub = WalkHub(scope, walker)

    private val mutex = Mutex()
    private val slots = ConcurrentHashMap<String, FeedHandle>()
    private val anchors = ConcurrentHashMap<String, FeedAnchor>()

    /** Opens a screen's handle, reusing the slot when it is already open. */
    suspend fun open(request: FeedRequest): FeedHandle {
        val existing = mutex.withLock {
            slots[request.slot]?.takeIf { !it.isClosed }
        }
        if (existing != null) {
            existing.reconfigure(request)
            return existing
        }
        var created: FeedHandle? = null
        val found = mutex.withLock {
            val current = slots[request.slot]?.takeIf { !it.isClosed }
            if (current != null) {
                current
            } else {
                val built = buildLocked(
                    slot = request.slot,
                    request = request,
                    anchorOverride = null,
                    applyPending = true
                )
                val networkNow = network()
                val handle = FeedHandle(this, request.slot, built, networkNow)
                slots[request.slot] = handle
                ScreenPresence.feedOpened()
                if (built.anchor !=
                    null
                ) {
                    anchors[request.slot] = built.anchor
                } else {
                    anchors.remove(request.slot)
                }
                created = handle
                null
            }
        }
        if (found != null) {
            found.reconfigure(request)
            return found
        }
        return checkNotNull(created)
    }

    /** Opens a new session in the existing slot, for refresh, resume, or a changed feed. */
    internal suspend fun restart(
        handle: FeedHandle,
        request: FeedRequest,
        anchorOverride: FeedAnchor?
    ): BuiltSession = mutex.withLock {
        if (handle.isClosed) error("The feed screen is closed")
        val built = buildLocked(
            slot = handle.slot,
            request = request,
            anchorOverride = anchorOverride,
            applyPending = true
        )
        if (handle.isClosed) error("The feed screen is closed")
        if (built.anchor !=
            null
        ) {
            anchors[handle.slot] = built.anchor
        } else {
            anchors.remove(handle.slot)
        }
        built
    }

    /** Resolves a request without starting a session, so an unchanged request stays put. */
    internal suspend fun resolveRequest(request: FeedRequest): ResolvedFeed {
        val state = catalog.state.value ?: catalog.load()
        return sourceResolver.resolve(state, settings(), request)
    }

    internal suspend fun removeHandle(slot: String, handle: FeedHandle) {
        mutex.withLock {
            if (slots[slot] === handle) {
                slots.remove(slot)
                ScreenPresence.feedClosed()
            }
        }
    }

    internal fun recordAnchor(slot: String, anchor: FeedAnchor) {
        anchors[slot] = anchor
    }

    internal fun anchorFor(slot: String): FeedAnchor? = anchors[slot]

    /** The open feed order for a screen's slot, so an article uses its session window. */
    override suspend fun orderFor(feedId: String): FeedOrder? {
        val query = slots[feedId]?.takeIf { !it.isClosed }?.querySnapshot() ?: return null
        return FeedOrder(
            language = query.language,
            pipelines = query.sqlPipelines,
            allPipelines = query.all,
            snapshotRow = query.snapshotRow,
            held = query.held.sorted(),
            horizon = query.horizonMs,
            hideRead = if (query.hideRead) 1 else 0,
            readBefore = query.readBeforeMs
        )
    }

    private suspend fun buildLocked(
        slot: String,
        request: FeedRequest,
        anchorOverride: FeedAnchor?,
        applyPending: Boolean
    ): BuiltSession {
        if (applyPending && noOtherSlotOpen(slot)) {
            articleDao.applyPendingSort()
        }
        val state = catalog.state.value ?: catalog.load()
        val resolved = sourceResolver.resolve(state, settings(), request)
        val now = walkClock.now()
        val started = FeedSession.start(
            sources = resolved.sources,
            screen = request.screen,
            feed = stories,
            clock = walkClock,
            hideRead = resolved.identity.hideRead,
            readBefore = now,
            limits = limits,
            extraDisplayIds = resolved.extraDisplayIds
        )
        val restoredAnchor = restoreAnchor(slot, request, anchorOverride, resolved)
        var session = started
        if (restoredAnchor != null && restoredAnchor.sortAt <= started.view.horizon) {
            val adjusted = if (restoredAnchor.sortAt == Instant.MIN) {
                Instant.MIN
            } else {
                restoredAnchor.sortAt.minusNanos(1)
            }
            session = started.withHorizon(adjusted)
        }
        val query = sessionQuery(resolved, session)
        val total = feedDao.countVisible(
            language = query.language,
            pipelines = query.sqlPipelines,
            allPipelines = query.all,
            snapshotRow = query.snapshotRow,
            held = query.heldText,
            horizon = query.horizonMs,
            hideRead = if (query.hideRead) 1 else 0,
            readBefore = query.readBeforeMs
        )
        val rawPosition = if (restoredAnchor == null || total == 0) {
            0
        } else {
            feedDao.positionBefore(
                anchorSortAt = restoredAnchor.sortAt.toSqlBound(),
                anchorRowId = restoredAnchor.rowId,
                language = query.language,
                pipelines = query.sqlPipelines,
                allPipelines = query.all,
                snapshotRow = query.snapshotRow,
                held = query.heldText,
                horizon = query.horizonMs,
                hideRead = if (query.hideRead) 1 else 0,
                readBefore = query.readBeforeMs
            )
        }
        val position = if (total == 0) 0 else rawPosition.coerceIn(0, total - 1)
        val storyId = if (restoredAnchor != null && total > 0) {
            feedDao.storyAtOffset(
                language = query.language,
                pipelines = query.sqlPipelines,
                allPipelines = query.all,
                snapshotRow = query.snapshotRow,
                held = query.heldText,
                horizon = query.horizonMs,
                hideRead = if (query.hideRead) 1 else 0,
                readBefore = query.readBeforeMs,
                offset = position
            )?.articleId
        } else {
            null
        }
        val effectiveAnchor = if (restoredAnchor == null) {
            null
        } else {
            FeedAnchor(
                storyId ?: restoredAnchor.articleId,
                restoredAnchor.sortAt,
                restoredAnchor.rowId
            )
        }
        return BuiltSession(
            resolved = resolved,
            request = request,
            session = session,
            query = query,
            restorePosition = position,
            restoreStoryId = storyId,
            anchor = effectiveAnchor,
            totalVisible = total
        )
    }

    private fun noOtherSlotOpen(slot: String): Boolean =
        slots.none { (id, handle) -> id != slot && !handle.isClosed }

    private suspend fun restoreAnchor(
        slot: String,
        request: FeedRequest,
        override: FeedAnchor?,
        resolved: ResolvedFeed
    ): FeedAnchor? {
        val requestedId = request.restoreArticleId
        val preferred = requestedId ?: override?.articleId ?: request.restoreAnchor?.articleId
        val row = preferred?.let { articleDao.byId(it) }
        if (row != null) {
            return if (belongsTo(row, resolved)) row.toAnchor() else null
        }
        val cached = anchors[slot]
        val fallback = when {
            requestedId != null && cached?.articleId == requestedId -> cached

            requestedId != null && override?.articleId == requestedId -> override

            requestedId != null && request.restoreAnchor?.articleId == requestedId ->
                request.restoreAnchor

            requestedId == null && override != null -> override

            requestedId == null -> request.restoreAnchor

            else -> null
        }
        return fallback
    }

    private fun belongsTo(row: StoredArticleEntity, resolved: ResolvedFeed): Boolean {
        if (row.language != resolved.identity.language) return false
        if (resolved.allPipelines) return true
        return row.pipelineId in resolved.displayIds
    }

    private fun StoredArticleEntity.toAnchor(): FeedAnchor = FeedAnchor(
        articleId = articleId,
        sortAt = Instant.ofEpochMilli(sortAt),
        rowId = rowId
    )

    internal fun sessionQuery(resolved: ResolvedFeed, session: FeedSession): FeedQuery =
        FeedQuery.of(
            language = resolved.identity.language,
            pipelines = resolved.queryPipelines,
            allPipelines = resolved.allPipelines,
            view = session.view,
            hideRead = resolved.identity.hideRead
        )
}
