package xyz.navinda.ceylonnews.data.feed

import androidx.paging.PagingConfig
import androidx.paging.PagingSource
import androidx.paging.PagingState
import java.time.Instant
import kotlin.coroutines.cancellation.CancellationException
import xyz.navinda.ceylonnews.data.store.FeedDao
import xyz.navinda.ceylonnews.data.store.FeedSql
import xyz.navinda.ceylonnews.data.store.StoredArticleEntity
import xyz.navinda.ceylonnews.ingest.timeline.FeedScreen
import xyz.navinda.ceylonnews.ingest.timeline.FooterState
import xyz.navinda.ceylonnews.ingest.timeline.NetworkState
import xyz.navinda.ceylonnews.ingest.timeline.SessionView

/** The session condition in the form the paging source and tests share. */
internal data class FeedQuery(
    val language: String,
    val pipelines: List<String>,
    val allPipelines: Boolean,
    val snapshotRow: Long,
    val held: Set<Long>,
    val horizon: Instant,
    val readBefore: Instant,
    val hideRead: Boolean
) {
    val sqlPipelines: List<String> get() = pipelines.ifEmpty { listOf("") }
    val all: Int get() = if (allPipelines) 1 else 0
    val heldText: String get() = FeedSql.heldText(held)
    val horizonMs: Long get() = horizon.toSqlBound()
    val readBeforeMs: Long get() = readBefore.toSqlBound()

    companion object {
        fun of(
            language: String,
            pipelines: List<String>,
            allPipelines: Boolean,
            view: SessionView,
            hideRead: Boolean
        ): FeedQuery = FeedQuery(
            language = language,
            pipelines = pipelines,
            allPipelines = allPipelines,
            snapshotRow = view.snapshotRow,
            held = view.held,
            horizon = view.horizon,
            readBefore = view.readBefore,
            hideRead = hideRead
        )
    }
}

/** The cursor of one row in newest-first order. */
internal data class FeedCursor(val sortAt: Long, val rowId: Long)

internal fun Instant.toSqlBound(): Long =
    when (this) {
        Instant.MIN -> Long.MIN_VALUE
        Instant.MAX -> Long.MAX_VALUE
        else -> toEpochMilli()
    }

/**
 * Coordinates one screen's pager across session changes. A new session resets the
 * loaded count; a same-session change keeps the rows already shown and only extends
 * the page loaded on the next refresh.
 */
internal class FeedPagingCoordinator(private val onLoaded: (Int) -> Unit) {
    private val lock = Any()
    private var query: FeedQuery? = null
    private var generation: Long = 0
    private var loadedCount: Int = 0
    private var refreshMinimum: Int = 0
    private var active: FeedPagingSource? = null

    fun setQuery(
        newQuery: FeedQuery,
        resetLoaded: Boolean,
        refreshMinimum: Int = 0,
        force: Boolean = false
    ) {
        var invalidate: FeedPagingSource? = null
        synchronized(lock) {
            if (!force && query == newQuery && !resetLoaded &&
                this.refreshMinimum == refreshMinimum
            ) {
                return
            }
            query = newQuery
            generation++
            if (resetLoaded) loadedCount = 0
            this.refreshMinimum = refreshMinimum.coerceAtLeast(0)
            invalidate = active
            active = null
        }
        invalidate?.invalidate()
        onLoaded(currentLoadedCount())
    }

    fun current(): Snapshot? = synchronized(lock) {
        val current = query ?: return null
        Snapshot(generation, current)
    }

    fun attach(source: FeedPagingSource, atGeneration: Long) = synchronized(lock) {
        if (atGeneration == generation && active == null) active = source
    }

    fun isCurrent(atGeneration: Long, atQuery: FeedQuery?): Boolean = synchronized(lock) {
        atQuery != null && atGeneration == generation && query == atQuery
    }

    fun refreshSize(base: Int): Int = synchronized(lock) {
        maxOf(base, refreshMinimum, loadedCount)
    }

    fun commitLoaded(
        atGeneration: Long,
        atQuery: FeedQuery,
        refresh: Boolean,
        count: Int
    ): Boolean {
        val loaded = synchronized(lock) {
            if (atGeneration != generation || query != atQuery) return false
            loadedCount = if (refresh) count else loadedCount + count
            loadedCount
        }
        onLoaded(loaded)
        return true
    }

    fun currentLoadedCount(): Int = synchronized(lock) { loadedCount }

    data class Snapshot(val generation: Long, val query: FeedQuery)
}

/** A keyset paging source over the session query. */
internal class FeedPagingSource(
    private val dao: FeedDao,
    private val coordinator: FeedPagingCoordinator
) : PagingSource<FeedCursor, StoredArticleEntity>() {
    private val snapshot: FeedPagingCoordinator.Snapshot? = coordinator.current()
    private val generation: Long = snapshot?.generation ?: -1L
    private val query: FeedQuery? = snapshot?.query

    init {
        if (query != null) coordinator.attach(this, generation)
    }

    override suspend fun load(
        params: LoadParams<FeedCursor>
    ): LoadResult<FeedCursor, StoredArticleEntity> {
        val current = query ?: return LoadResult.Page(emptyList(), null, null)
        if (!coordinator.isCurrent(generation, current)) {
            return LoadResult.Invalid()
        }
        return try {
            when (params) {
                is LoadParams.Refresh -> loadRefresh(current, params.loadSize)
                is LoadParams.Append -> loadAppend(current, params)
                is LoadParams.Prepend -> LoadResult.Page(emptyList(), null, params.key)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            LoadResult.Error(error)
        }
    }

    private suspend fun loadRefresh(
        current: FeedQuery,
        baseSize: Int
    ): LoadResult<FeedCursor, StoredArticleEntity> {
        val size = coordinator.refreshSize(baseSize)
        val rows = dao.page(
            language = current.language,
            pipelines = current.sqlPipelines,
            allPipelines = current.all,
            snapshotRow = current.snapshotRow,
            held = current.heldText,
            horizon = current.horizonMs,
            hideRead = if (current.hideRead) 1 else 0,
            readBefore = current.readBeforeMs,
            pageSize = size
        )
        if (!coordinator.isCurrent(generation, current)) return LoadResult.Invalid()
        if (!coordinator.commitLoaded(generation, current, refresh = true, count = rows.size)) {
            return LoadResult.Invalid()
        }
        val next = if (rows.size >= size) rows.lastOrNull()?.cursor() else null
        return LoadResult.Page(data = rows, prevKey = null, nextKey = next)
    }

    private suspend fun loadAppend(
        current: FeedQuery,
        params: LoadParams.Append<FeedCursor>
    ): LoadResult<FeedCursor, StoredArticleEntity> {
        val key = params.key
        val rows = dao.pageAfter(
            language = current.language,
            pipelines = current.sqlPipelines,
            allPipelines = current.all,
            snapshotRow = current.snapshotRow,
            held = current.heldText,
            horizon = current.horizonMs,
            hideRead = if (current.hideRead) 1 else 0,
            readBefore = current.readBeforeMs,
            lastSortAt = key.sortAt,
            lastRowId = key.rowId,
            pageSize = params.loadSize
        )
        if (!coordinator.isCurrent(generation, current)) return LoadResult.Invalid()
        if (!coordinator.commitLoaded(generation, current, refresh = false, count = rows.size)) {
            return LoadResult.Invalid()
        }
        val next = if (rows.size >= params.loadSize) rows.lastOrNull()?.cursor() else null
        return LoadResult.Page(data = rows, prevKey = null, nextKey = next)
    }

    override fun getRefreshKey(state: PagingState<FeedCursor, StoredArticleEntity>): FeedCursor? =
        null
}

private fun StoredArticleEntity.cursor(): FeedCursor = FeedCursor(sortAt = sortAt, rowId = rowId)

/** The default pager settings every screen uses: 30 per page, 60 first, ask at 15 left. */
internal fun feedPagingConfig(): PagingConfig = PagingConfig(
    pageSize = 30,
    initialLoadSize = 60,
    prefetchDistance = 15,
    enablePlaceholders = false
)

/** Counts the visible rows of a session query. */
internal suspend fun FeedDao.countVisible(query: FeedQuery): Int = countVisible(
    language = query.language,
    pipelines = query.sqlPipelines,
    allPipelines = query.all,
    snapshotRow = query.snapshotRow,
    held = query.heldText,
    horizon = query.horizonMs,
    hideRead = if (query.hideRead) 1 else 0,
    readBefore = query.readBeforeMs
)

/** A saved-view divider count over the current session query. */
internal suspend fun savedDividerPosition(
    dao: FeedDao,
    query: FeedQuery,
    onlineHorizon: Instant
): Int = dao.countVisible(
    language = query.language,
    pipelines = query.sqlPipelines,
    allPipelines = query.all,
    snapshotRow = query.snapshotRow,
    held = "",
    horizon = onlineHorizon.toSqlBound(),
    hideRead = if (query.hideRead) 1 else 0,
    readBefore = query.readBeforeMs
)

/** A query with the given network view and no held stories, for the saved list. */
internal fun FeedQuery.savedView(view: SessionView): FeedQuery = copy(
    snapshotRow = view.snapshotRow,
    held = view.held,
    horizon = view.horizon,
    readBefore = view.readBefore
)

/** The source list state a screen starts with before any scroll. */
internal fun initialFeedState(
    slot: String,
    screen: FeedScreen,
    language: String,
    session: SessionView,
    request: FeedRequest,
    displayIds: Set<String>,
    hideRead: Boolean,
    footer: FooterState,
    network: NetworkState,
    restorePosition: Int,
    restoreStoryId: String?,
    deepestSeenAt: Instant?,
    anchor: FeedAnchor?,
    totalVisible: Int
): FeedState = FeedState(
    slot = slot,
    screen = screen,
    language = language,
    session = session,
    request = request,
    displayIds = displayIds,
    hideRead = hideRead,
    footer = footer,
    footerAction = footerActionFor(footer),
    restorePosition = restorePosition,
    restoreStoryId = restoreStoryId,
    deepestSeenAt = deepestSeenAt,
    anchor = anchor,
    totalVisible = totalVisible,
    loadedCount = 0,
    atTop = restorePosition == 0,
    canShowSaved = network != NetworkState.READY,
    blocked = network != NetworkState.READY,
    network = network
)
