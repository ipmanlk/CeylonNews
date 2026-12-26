package xyz.navinda.ceylonnews.data.store

import androidx.paging.PagingSource
import androidx.room3.ColumnInfo
import androidx.room3.Dao
import androidx.room3.DaoReturnTypeConverters
import androidx.room3.Query
import androidx.room3.paging.PagingSourceDaoReturnTypeConverter

/**
 * The one feed condition. The paged read, the single page used by tests and decisions,
 * and the position of a story all come from this text so the three cannot drift.
 */
internal object FeedSql {
    const val CONDITION = """a.language = :language
        AND (:allPipelines = 1 OR a.pipeline_id IN (:pipelines))
        AND a.row_id <= :snapshotRow
        AND a.row_id NOT IN (:held)
        AND a.sort_at > :horizon
        AND (:hideRead = 0 OR NOT EXISTS(
          SELECT 1 FROM read_history history
          WHERE history.article_row = a.row_id
            AND history.first_read_at < :readBefore
        ))"""

    const val ORDER = "ORDER BY a.sort_at DESC, a.row_id DESC"

    const val FEED = "SELECT * FROM articles a WHERE $CONDITION $ORDER"

    const val PAGE = FEED + " LIMIT :pageSize"

    const val POSITION = """SELECT COUNT(*) FROM articles a
        WHERE $CONDITION
          AND (
            a.sort_at > (SELECT sort_at FROM articles WHERE id = :articleId)
            OR (
              a.sort_at = (SELECT sort_at FROM articles WHERE id = :articleId)
              AND a.row_id > (SELECT row_id FROM articles WHERE id = :articleId)
            )
          )"""
}

/** One stored story as a walk reads it: its row, pipeline, place and first read time. */
data class StoredStoryRow(
    @ColumnInfo(name = "row_id")
    val rowId: Long,
    @ColumnInfo(name = "pipeline_id")
    val pipelineId: String,
    @ColumnInfo(name = "sort_at")
    val sortAt: Long,
    @ColumnInfo(name = "url")
    val url: String,
    @ColumnInfo(name = "first_read_at")
    val firstReadAt: Long? = null
)

/**
 * The feed query of a session. Stories inserted after [snapshotRow], stories above
 * [horizon], held stories and stories read before the session began are left out.
 */
@Dao
@DaoReturnTypeConverters(PagingSourceDaoReturnTypeConverter::class)
interface FeedDao {
    @Query(
        """
        SELECT a.row_id AS row_id, a.pipeline_id AS pipeline_id, a.sort_at AS sort_at,
          a.url AS url, history.first_read_at AS first_read_at
        FROM articles a
        LEFT JOIN read_history history ON history.article_row = a.row_id
        WHERE a.pipeline_id IN (:pipelineIds)
        """
    )
    suspend fun readStories(pipelineIds: List<String>): List<StoredStoryRow>

    @Query(FeedSql.FEED)
    fun paging(
        language: String,
        pipelines: List<String>,
        allPipelines: Int,
        snapshotRow: Long,
        held: List<Long>,
        horizon: Long,
        hideRead: Int,
        readBefore: Long
    ): PagingSource<Int, StoredArticleEntity>

    @Query(FeedSql.PAGE)
    suspend fun page(
        language: String,
        pipelines: List<String>,
        allPipelines: Int,
        snapshotRow: Long,
        held: List<Long>,
        horizon: Long,
        hideRead: Int,
        readBefore: Long,
        pageSize: Int
    ): List<StoredArticleEntity>

    /** Rows ahead of [articleId] in the same order, for restoring a scrolled position. */
    @Query(FeedSql.POSITION)
    suspend fun positionOf(
        articleId: String,
        language: String,
        pipelines: List<String>,
        allPipelines: Int,
        snapshotRow: Long,
        held: List<Long>,
        horizon: Long,
        hideRead: Int,
        readBefore: Long
    ): Int
}
