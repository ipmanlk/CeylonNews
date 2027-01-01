package xyz.navinda.ceylonnews.ui.common.feed

import androidx.paging.PagingData
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import xyz.navinda.ceylonnews.data.article.ArticleService
import xyz.navinda.ceylonnews.data.feed.FeedHandle
import xyz.navinda.ceylonnews.data.feed.FeedRequest
import xyz.navinda.ceylonnews.data.feed.FeedScroll
import xyz.navinda.ceylonnews.data.feed.FeedSessions
import xyz.navinda.ceylonnews.data.feed.FeedState
import xyz.navinda.ceylonnews.data.feed.RefreshProgress
import xyz.navinda.ceylonnews.data.feed.RefreshReport
import xyz.navinda.ceylonnews.data.feed.RefreshRequest
import xyz.navinda.ceylonnews.data.feed.RefreshService
import xyz.navinda.ceylonnews.data.model.ResumeEntry
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.store.ReadHistoryDao
import xyz.navinda.ceylonnews.data.store.StoreWork
import xyz.navinda.ceylonnews.data.store.StoredArticleEntity
import xyz.navinda.ceylonnews.ingest.timeline.NetworkState

/** A view model's view of the open feed handles. */
fun interface FeedGateway {
    suspend fun open(request: FeedRequest): FeedScreenHandle
}

/** The feed actions a screen controller can call without knowing the feed service. */
interface FeedScreenHandle {
    val state: StateFlow<FeedState>
    val paging: Flow<PagingData<StoredArticleEntity>>

    suspend fun reconfigure(request: FeedRequest)

    suspend fun loadOlder()

    suspend fun retry()

    suspend fun keepLooking()

    suspend fun releaseHeld()

    suspend fun syncArrivals()

    suspend fun pullRefresh()

    suspend fun showSaved()

    suspend fun onScroll(scroll: FeedScroll)

    suspend fun onNetworkChanged(network: NetworkState)

    suspend fun onPause()

    suspend fun onResume()

    suspend fun close()

    suspend fun positionOf(articleId: String): Int?
}

/** Wraps the process-wide feed sessions as a gateway. */
class SessionsFeedGateway @Inject constructor(private val sessions: FeedSessions) : FeedGateway {
    override suspend fun open(request: FeedRequest): FeedScreenHandle =
        SessionFeedScreenHandle(sessions.open(request))
}

private class SessionFeedScreenHandle(private val handle: FeedHandle) : FeedScreenHandle {
    override val state: StateFlow<FeedState> get() = handle.state

    override val paging: Flow<PagingData<StoredArticleEntity>> get() = handle.paging

    override suspend fun reconfigure(request: FeedRequest) = handle.reconfigure(request)

    override suspend fun loadOlder() = handle.loadOlder()

    override suspend fun retry() = handle.retry()

    override suspend fun keepLooking() = handle.keepLooking()

    override suspend fun releaseHeld() = handle.releaseHeld()

    override suspend fun syncArrivals() = handle.syncArrivals()

    override suspend fun pullRefresh() = handle.pullRefresh()

    override suspend fun showSaved() = handle.showSaved()

    override suspend fun onScroll(scroll: FeedScroll) = handle.onScroll(scroll)

    override suspend fun onNetworkChanged(network: NetworkState) =
        handle.onNetworkChanged(network)

    override suspend fun onPause() = handle.onPause()

    override suspend fun onResume() = handle.onResume()

    override suspend fun close() = handle.close()

    override suspend fun positionOf(articleId: String): Int? = handle.positionOf(articleId)
}

/** The refresh pass and its progress, as the screen controller sees them. */
interface FeedRefreshGateway {
    val progress: StateFlow<RefreshProgress>

    /** Emits when a new story row is stored, for a waiting first-load reveal. */
    val arrivals: Flow<Unit> get() = flowOf()

    suspend fun refresh(request: RefreshRequest): RefreshReport
}

/**
 * Wraps the refresh service as a gateway. A refresh shares the store with other work, and
 * the newest articles are fetched afterwards when the reader's settings allow it, without
 * holding the feed back.
 */
@Singleton
class ServiceFeedRefreshGateway @Inject constructor(
    private val service: RefreshService,
    private val articles: ArticleService,
    private val database: NewsDatabase,
    private val appScope: CoroutineScope
) : FeedRefreshGateway {
    override val progress: StateFlow<RefreshProgress> get() = service.progress

    override val arrivals: Flow<Unit> = database.articleDao().observeMaxRowId()
        .distinctUntilChanged()
        .map { }

    override suspend fun refresh(request: RefreshRequest): RefreshReport {
        val report = StoreWork.shared { service.refresh(request) }
        if (!report.completeFailure) {
            appScope.launch {
                try {
                    StoreWork.shared { articles.prefetch(foreground = true) }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                }
            }
        }
        return report
    }
}

/** Reads which stored article rows have a read mark. */
fun interface FeedReadLookup {
    suspend fun readRows(rows: List<Long>): List<Long>

    /** All read rows, so pages can mark stories without one query per row. */
    fun observeRows(): Flow<List<Long>> = flowOf(emptyList())
}

/** Reads read marks from the stored history table. */
class DaoFeedReadLookup @Inject constructor(private val dao: ReadHistoryDao) : FeedReadLookup {
    override suspend fun readRows(rows: List<Long>): List<Long> =
        if (rows.isEmpty()) emptyList() else dao.readRows(rows.distinct())

    override fun observeRows(): Flow<List<Long>> = dao.observeRows()
}

/** The connection state feed screens act on. */
interface FeedNetwork {
    val state: StateFlow<NetworkState>

    suspend fun current(): NetworkState
}

/** The newest unfinished story for the home resume card. */
fun interface ResumeSource {
    fun observe(): Flow<ResumeEntry?>
}
