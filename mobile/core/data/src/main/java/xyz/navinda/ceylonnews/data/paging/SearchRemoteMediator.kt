package xyz.navinda.ceylonnews.data.paging

import androidx.paging.ExperimentalPagingApi
import androidx.paging.LoadType
import androidx.paging.PagingState
import androidx.paging.RemoteMediator
import androidx.paging.RemoteMediator.MediatorResult
import androidx.room3.withWriteTransaction
import kotlin.coroutines.cancellation.CancellationException
import xyz.navinda.ceylonnews.data.db.CnDatabase
import xyz.navinda.ceylonnews.data.db.SearchResultItem
import xyz.navinda.ceylonnews.data.db.entity.ArticleEntity
import xyz.navinda.ceylonnews.data.db.entity.FeedMetaEntity
import xyz.navinda.ceylonnews.data.db.entity.RemoteKeyEntity
import xyz.navinda.ceylonnews.data.db.entity.SearchResultEntity
import xyz.navinda.ceylonnews.data.db.upsertSummaries
import xyz.navinda.ceylonnews.data.mapper.toEntity
import xyz.navinda.ceylonnews.data.network.ApiCall
import xyz.navinda.ceylonnews.data.network.ApiError
import xyz.navinda.ceylonnews.data.network.CeylonNewsApi
import xyz.navinda.ceylonnews.data.network.dto.ArticleDto
import xyz.navinda.ceylonnews.data.network.dto.ListEnvelope
import xyz.navinda.ceylonnews.data.time.Clock

/**
 * Fills one search from the server page by page, writing the articles and their
 * ranking order into Room. Each query is a new list, so no query can resume from
 * another query's cursor.
 */
@OptIn(ExperimentalPagingApi::class)
class SearchRemoteMediator(
    private val api: CeylonNewsApi,
    private val database: CnDatabase,
    private val clock: Clock,
    private val listKey: String,
    private val query: String,
    private val language: String?,
    private val sourceIds: List<String> = emptyList(),
    private val pageSize: Int = 20
) : RemoteMediator<Int, SearchResultItem>() {
    override suspend fun initialize(): InitializeAction = InitializeAction.LAUNCH_INITIAL_REFRESH

    override suspend fun load(
        loadType: LoadType,
        state: PagingState<Int, SearchResultItem>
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
        MediatorResult.Error(error)
    } catch (error: Exception) {
        MediatorResult.Error(error)
    }

    /** Writes the first page and reports whether the server has another one. */
    private suspend fun refresh(): Boolean {
        val envelope = fetch(cursor = null)
        val now = clock.nowMillis()
        val entities = envelope.items.mapNotNull { it.toEntity(now) }
        val snippets = envelope.items.associate { it.id to it.snippet }
        database.withWriteTransaction {
            database.searchDao().clear(listKey)
            database.articleDao().upsertSummaries(entities)
            database.searchDao().insertAll(
                entities.mapIndexed { index, entity ->
                    SearchResultEntity(listKey, entity.id, index, snippets[entity.id])
                }
            )
            database.remoteKeyDao().clearList(listKey)
            database.remoteKeyDao().upsertAll(remoteKeys(envelope, entities))
            database.feedMetaDao().upsert(
                FeedMetaEntity(
                    listKey = listKey,
                    lastRefreshedAt = now,
                    endOfPagination = !envelope.hasMore
                )
            )
        }
        return envelope.hasMore
    }

    private suspend fun append(): MediatorResult {
        val cursor = database.remoteKeyDao().nextCursor(listKey)
            ?: return MediatorResult.Success(endOfPaginationReached = true)
        val envelope = fetch(cursor = cursor)
        val now = clock.nowMillis()
        val entities = envelope.items.mapNotNull { it.toEntity(now) }
        if (entities.isEmpty()) {
            return MediatorResult.Success(endOfPaginationReached = !envelope.hasMore)
        }
        val offset = database.searchDao().count(listKey)
        database.withWriteTransaction {
            database.articleDao().upsertSummaries(entities)
            val snippets = envelope.items.associate { it.id to it.snippet }
            database.searchDao().insertAll(
                entities.mapIndexed { index, entity ->
                    SearchResultEntity(listKey, entity.id, offset + index, snippets[entity.id])
                }
            )
            database.remoteKeyDao().upsertAll(remoteKeys(envelope, entities))
        }
        return MediatorResult.Success(endOfPaginationReached = !envelope.hasMore)
    }

    private suspend fun fetch(cursor: String?): ListEnvelope<ArticleDto> = ApiCall.safe {
        api.search(
            query = query,
            cursor = cursor,
            pageSize = pageSize,
            language = language,
            sourceIds = sourceIds.takeIf { it.isNotEmpty() }?.joinToString(",")
        )
    }.getOrThrow()

    private fun remoteKeys(
        envelope: ListEnvelope<ArticleDto>,
        entities: List<ArticleEntity>
    ): List<RemoteKeyEntity> {
        if (entities.isEmpty()) return emptyList()
        return entities.mapIndexed { index, entity ->
            RemoteKeyEntity(
                listKey = listKey,
                articleId = entity.id,
                prevCursor = null,
                nextCursor = if (index == entities.lastIndex) {
                    envelope.nextCursor
                } else {
                    entities[index + 1].id
                }
            )
        }
    }
}
