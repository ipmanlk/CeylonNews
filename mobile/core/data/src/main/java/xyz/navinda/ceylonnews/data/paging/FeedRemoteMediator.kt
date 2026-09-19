package xyz.navinda.ceylonnews.data.paging

import androidx.paging.ExperimentalPagingApi
import androidx.paging.LoadType
import androidx.paging.PagingState
import androidx.paging.RemoteMediator
import androidx.paging.RemoteMediator.MediatorResult
import androidx.room3.withWriteTransaction
import kotlin.coroutines.cancellation.CancellationException
import xyz.navinda.ceylonnews.data.db.CnDatabase
import xyz.navinda.ceylonnews.data.db.FeedItem
import xyz.navinda.ceylonnews.data.db.entity.ArticleEntity
import xyz.navinda.ceylonnews.data.db.entity.FeedMetaEntity
import xyz.navinda.ceylonnews.data.db.entity.RemoteKeyEntity
import xyz.navinda.ceylonnews.data.db.upsertSummaries
import xyz.navinda.ceylonnews.data.mapper.toEntity
import xyz.navinda.ceylonnews.data.network.ApiCall
import xyz.navinda.ceylonnews.data.network.ApiError
import xyz.navinda.ceylonnews.data.network.CeylonNewsApi
import xyz.navinda.ceylonnews.data.network.dto.ArticleDto
import xyz.navinda.ceylonnews.data.network.dto.ListEnvelope
import xyz.navinda.ceylonnews.data.time.Clock

/**
 * Fills the feed from the server page by page, writing each page into Room
 * together with the cursor for the next one. A refresh asks for the top of the
 * list; an append resumes from the cursor the last page stored.
 */
@OptIn(ExperimentalPagingApi::class)
class FeedRemoteMediator(
    private val api: CeylonNewsApi,
    private val database: CnDatabase,
    private val clock: Clock,
    private val listKey: String,
    private val language: String,
    private val sourceIds: List<String>,
    private val pageSize: Int = 10
) : RemoteMediator<Int, FeedItem>() {
    override suspend fun initialize(): InitializeAction {
        val meta = database.feedMetaDao().get(listKey)
        val stale = Freshness.isStale(
            lastRefreshedAt = meta?.lastRefreshedAt,
            nowMillis = clock.nowMillis(),
            windowMillis = Freshness.FEED_MILLIS
        )
        return if (stale) {
            InitializeAction.LAUNCH_INITIAL_REFRESH
        } else {
            InitializeAction.SKIP_INITIAL_REFRESH
        }
    }

    override suspend fun load(
        loadType: LoadType,
        state: PagingState<Int, FeedItem>
    ): MediatorResult = try {
        when (loadType) {
            LoadType.REFRESH -> {
                val hasMore = refresh()
                MediatorResult.Success(endOfPaginationReached = !hasMore)
            }

            LoadType.APPEND -> append()

            LoadType.PREPEND -> MediatorResult.Success(endOfPaginationReached = true)
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: ApiError) {
        // A conditional refresh answers 304 when the stored page is still current.
        // There is nothing to write, so the cached rows simply stay.
        if (error is ApiError.Http && error.status == NOT_MODIFIED) {
            MediatorResult.Success(endOfPaginationReached = false)
        } else {
            MediatorResult.Error(error)
        }
    } catch (error: Exception) {
        // Any other failure is surfaced as a load error so the reader can retry
        // instead of crashing the paging pipeline.
        MediatorResult.Error(error)
    }

    /** Writes the first page and reports whether the server has another one. */
    private suspend fun refresh(): Boolean {
        val envelope = fetch(cursor = null, cacheControl = "no-cache")
        val now = clock.nowMillis()
        val entities = envelope.items.mapNotNull { it.toEntity(now) }
        database.withWriteTransaction {
            database.remoteKeyDao().clearList(listKey)
            database.articleDao().upsertSummaries(entities)
            database.remoteKeyDao().upsertAll(remoteKeys(envelope, entities, previous = null))
            database.feedMetaDao().upsert(
                FeedMetaEntity(
                    listKey = listKey,
                    lastRefreshedAt = now,
                    endOfPagination = !envelope.hasMore
                )
            )
            database.articleDao().prune(
                cutoff = now - RETENTION_WINDOW_MILLIS,
                keep = RETENTION_KEEP_COUNT
            )
        }
        return envelope.hasMore
    }

    private suspend fun append(): MediatorResult {
        val cursor = database.remoteKeyDao().nextCursor(listKey)
            ?: return MediatorResult.Success(endOfPaginationReached = true)
        val envelope = fetch(cursor = cursor, cacheControl = null)
        val now = clock.nowMillis()
        val entities = envelope.items.mapNotNull { it.toEntity(now) }
        if (entities.isEmpty()) {
            return MediatorResult.Success(endOfPaginationReached = !envelope.hasMore)
        }
        database.withWriteTransaction {
            database.articleDao().upsertSummaries(entities)
            database.remoteKeyDao().upsertAll(remoteKeys(envelope, entities, previous = null))
        }
        return MediatorResult.Success(endOfPaginationReached = !envelope.hasMore)
    }

    private suspend fun fetch(cursor: String?, cacheControl: String?): ListEnvelope<ArticleDto> =
        ApiCall.safe {
            api.feed(
                cursor = cursor,
                pageSize = pageSize,
                language = language,
                sourceIds = sourceIds.takeIf { it.isNotEmpty() }?.joinToString(","),
                cacheControl = cacheControl
            )
        }.getOrThrow()

    private fun remoteKeys(
        envelope: ListEnvelope<ArticleDto>,
        entities: List<ArticleEntity>,
        previous: String?
    ): List<RemoteKeyEntity> {
        if (entities.isEmpty()) return emptyList()
        return entities.mapIndexed { index, entity ->
            RemoteKeyEntity(
                listKey = listKey,
                articleId = entity.id,
                prevCursor = if (index == 0) previous else entities[index - 1].id,
                nextCursor = if (index == entities.lastIndex) {
                    envelope.nextCursor
                } else {
                    entities[index + 1].id
                }
            )
        }
    }

    private companion object {
        const val NOT_MODIFIED = 304

        /** Cached rows older than this, outside the newest [RETENTION_KEEP_COUNT], are dropped. */
        const val RETENTION_WINDOW_MILLIS = 7L * 24 * 60 * 60 * 1000

        /** The newest rows that are always kept, whatever their age. */
        const val RETENTION_KEEP_COUNT = 2_000
    }
}
