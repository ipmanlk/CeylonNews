package xyz.navinda.ceylonnews.data.feed

import androidx.paging.LoadState
import androidx.paging.PagingData
import androidx.paging.PagingDataEvent
import androidx.paging.PagingDataPresenter
import androidx.room3.withWriteTransaction
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import xyz.navinda.ceylonnews.data.article.RawCopyStore
import xyz.navinda.ceylonnews.data.catalog.CatalogStore
import xyz.navinda.ceylonnews.data.settings.UserSettings
import xyz.navinda.ceylonnews.data.store.CoverageStore
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.store.StoredArticleEntity
import xyz.navinda.ceylonnews.ingest.engine.ArticleRunner
import xyz.navinda.ceylonnews.ingest.engine.ListRunner
import xyz.navinda.ceylonnews.ingest.timeline.CoverageRange
import xyz.navinda.ceylonnews.ingest.timeline.Cursor
import xyz.navinda.ceylonnews.ingest.timeline.EndEvidence
import xyz.navinda.ceylonnews.ingest.timeline.FeedScreen
import xyz.navinda.ceylonnews.ingest.timeline.NetworkState
import xyz.navinda.ceylonnews.ingest.timeline.PipelineGate
import xyz.navinda.ceylonnews.ingest.timeline.WalkLimits

/** Mutable seams shared by the feed session, refresh and paging tests. */
internal class SessionRig(
    val database: NewsDatabase,
    val clock: TestClock,
    val catalog: CatalogStore,
    val lists: ListRunner,
    val articles: ArticleRunner = StubArticles(),
    var settings: UserSettings = testSettings(),
    var network: NetworkState = NetworkState.READY,
    var limits: WalkLimits = WalkLimits(),
    var rawCopies: RawCopyStore? = null
) {
    val refresh: RefreshService
        get() = RefreshService(
            lists = lists,
            articles = articles,
            database = database,
            catalog = catalog,
            clock = clock,
            settings = { settings },
            network = { network },
            limits = RefreshLimits()
        )

    fun sessions(
        scope: CoroutineScope,
        limits: WalkLimits = this.limits,
        gate: PipelineGate = PipelineGate.shared
    ): FeedSessions = FeedSessions(
        database = database,
        catalog = catalog,
        lists = lists,
        clock = clock,
        settings = { settings },
        network = { network },
        scope = CoroutineScope(scope.coroutineContext + Dispatchers.Default),
        limits = limits,
        gate = gate,
        rawCopies = rawCopies
    )

    suspend fun refreshPass(force: Boolean = true): RefreshReport =
        refresh.refresh(RefreshRequest(force = force))
}

/** Inserts one story and returns its row id. */
internal suspend fun NewsDatabase.insertStory(
    articleId: String,
    pipelineId: String = TEST_PIPELINE,
    at: Instant = TEST_NOW.minusSeconds(600),
    origin: String? = null,
    pendingSortAt: Long? = null,
    url: String? = null,
    title: String = "Headline $articleId"
): Long {
    val sourceId = pipelineId.substringBefore('/')
    val language = pipelineId.substringAfter('/')
    return articleDao().insert(
        StoredArticleEntity(
            articleId = articleId,
            pipelineId = pipelineId,
            sourceId = sourceId,
            sourceName = sourceId.replaceFirstChar { it.uppercase() },
            language = language,
            url = url ?: "https://$sourceId.example/$articleId",
            title = title,
            excerpt = "Excerpt $articleId",
            sortAt = at.toEpochMilli(),
            firstSeenAt = at.toEpochMilli(),
            origin = origin,
            pendingSortAt = pendingSortAt
        )
    )
}

/** Inserts [count] stories with descending times and returns their row ids. */
internal suspend fun NewsDatabase.insertStories(
    prefix: String,
    count: Int,
    pipelineId: String = TEST_PIPELINE,
    newestAt: Instant = TEST_NOW.minusSeconds(600),
    stepSeconds: Long = 3_600,
    origin: String? = "latest",
    startIndex: Int = 0
): List<Long> {
    val rows = mutableListOf<Long>()
    withWriteTransaction {
        for (index in startIndex until startIndex + count) {
            val at = newestAt.minusSeconds(stepSeconds * index)
            rows += insertStory(
                articleId = "$prefix-$index",
                pipelineId = pipelineId,
                at = at,
                origin = origin
            )
        }
    }
    return rows
}

/** Writes one coverage range for a list. */
internal suspend fun NewsDatabase.saveCoverage(
    pipelineId: String = TEST_PIPELINE,
    listId: String = "main",
    newestAt: Instant = TEST_NOW,
    oldestAt: Instant = TEST_NOW.minusSeconds(4 * 3_600),
    cursor: Cursor? = null,
    end: EndEvidence? = null,
    updatedAt: Instant = newestAt
) {
    CoverageStore(this).saveList(
        pipelineId = pipelineId,
        listId = listId,
        ranges = listOf(
            CoverageRange(
                listId = listId,
                newestAt = newestAt,
                oldestAt = oldestAt,
                cursor = cursor,
                end = end
            )
        ),
        updatedAt = updatedAt.toEpochMilli()
    )
}

/** The story ids a screen's session query returns, newest first. */
internal suspend fun FeedHandle.visibleIds(pageSize: Int = 1_000): List<String> {
    val query = sessions.sessionQuery(resolved, session)
    return sessions.feedDao.page(
        language = query.language,
        pipelines = query.sqlPipelines,
        allPipelines = query.all,
        snapshotRow = query.snapshotRow,
        held = query.heldText,
        horizon = query.horizonMs,
        hideRead = if (query.hideRead) 1 else 0,
        readBefore = query.readBeforeMs,
        pageSize = pageSize
    ).map { it.articleId }
}

/** A scroll over stories whose row times fill the position and deepest fields. */
internal fun scrollAt(
    ids: List<String>,
    firstIndex: Int,
    lastIndex: Int = firstIndex,
    atTop: Boolean = false,
    viewport: List<String> = ids.drop(firstIndex).take(maxOf(lastIndex - firstIndex + 1, 8))
): FeedScroll = FeedScroll(
    firstVisibleId = ids.getOrNull(firstIndex),
    lastVisibleId = ids.getOrNull(lastIndex),
    firstVisibleIndex = firstIndex,
    lastVisibleIndex = lastIndex,
    totalCount = ids.size,
    atTop = atTop,
    visibleArticleIds = viewport
)

/** The visible stories in a scroll-shaped value for footer and paging tests. */
internal fun scrollFor(
    ids: List<String>,
    total: Int = ids.size,
    atTop: Boolean = false,
    firstIndex: Int = 0,
    lastIndex: Int = ids.lastIndex.coerceAtLeast(0)
): FeedScroll {
    val first = ids.getOrNull(firstIndex)
    val last = ids.getOrNull(lastIndex)
    return FeedScroll(
        firstVisibleId = first,
        lastVisibleId = last,
        firstVisibleIndex = firstIndex,
        lastVisibleIndex = lastIndex,
        totalCount = total,
        atTop = atTop,
        visibleArticleIds = ids,
        lastVisibleSortAt = last?.let { TEST_NOW.minusSeconds(600) }
    )
}

/** Collects every list the pager presents, so tests can see exactly what was shown. */
internal class RecordingPresenter(
    mainContext: kotlin.coroutines.CoroutineContext = Dispatchers.Unconfined
) : PagingDataPresenter<StoredArticleEntity>(mainContext, PagingData.empty()) {
    val shown = CopyOnWriteArrayList<List<String>>()
    val events = CopyOnWriteArrayList<String>()

    override suspend fun presentPagingDataEvent(
        event: PagingDataEvent<StoredArticleEntity>
    ) {
        events += event.javaClass.simpleName
        shown += snapshot().items.map { it.articleId }
    }

    suspend fun awaitIdle(timeoutMillis: Long = 15_000) {
        withContext(Dispatchers.Default) {
            withTimeout(timeoutMillis) {
                loadStateFlow.first { state ->
                    shown.isNotEmpty() &&
                        state != null &&
                        state.refresh is LoadState.NotLoading &&
                        state.append is LoadState.NotLoading &&
                        state.prepend is LoadState.NotLoading
                }
            }
        }
    }

    suspend fun awaitShown(timeoutMillis: Long = 15_000, condition: () -> Boolean) {
        withContext(Dispatchers.Default) {
            withTimeout(timeoutMillis) {
                while (!condition()) delay(10)
            }
        }
    }
}

/** One live pager collection and its recording presenter. */
internal class PagingCollector(val presenter: RecordingPresenter, private val job: Job) {
    suspend fun awaitIdle() = presenter.awaitIdle()

    fun stop() {
        job.cancel()
    }
}

/** Starts collecting a handle's paging flow and recording every emitted list. */
internal fun startCollecting(handle: FeedHandle): PagingCollector {
    val presenter = RecordingPresenter()
    val job = CoroutineScope(Dispatchers.Unconfined + SupervisorJob()).launch {
        handle.paging.collectLatest { data -> presenter.collectFrom(data) }
    }
    return PagingCollector(presenter, job)
}

/** A request for the default Home slot. */
internal fun feedRequest(
    screen: FeedScreen = FeedScreen.HOME,
    language: String? = null,
    sourceId: String? = null,
    selectedSources: Set<String>? = null,
    hideRead: Boolean? = null,
    restoreArticleId: String? = null,
    restoreAnchor: FeedAnchor? = null,
    slot: String = FeedRequest.DEFAULT_SLOT
): FeedRequest = FeedRequest(
    slot = slot,
    screen = screen,
    language = language,
    sourceId = sourceId,
    selectedSources = selectedSources,
    hideRead = hideRead,
    restoreArticleId = restoreArticleId,
    restoreAnchor = restoreAnchor
)
