package xyz.navinda.ceylonnews.data.store

import androidx.room3.ColumnInfo
import androidx.room3.Dao
import androidx.room3.Query

/**
 * The one feed condition. The paged read, the single page used by tests and decisions,
 * and the position of a story all come from this text so the three cannot drift.
 */
internal object FeedSql {
    const val CONDITION = """a.language = :language
        AND (:allPipelines = 1 OR a.pipeline_id IN (:pipelines))
        AND a.row_id <= :snapshotRow
        AND instr(:held, ',' || a.row_id || ',') = 0
        AND a.sort_at > :horizon
        AND (:hideRead = 0 OR NOT EXISTS(
          SELECT 1 FROM read_history history
          WHERE history.article_row = a.row_id
            AND history.first_read_at < :readBefore
        ))"""

    /** The same session condition for a stored pipeline lookup that names pipelines directly. */
    const val STORED = """a.pipeline_id = :pipelineId
        AND a.row_id <= :snapshotRow
        AND instr(:held, ',' || a.row_id || ',') = 0
        AND a.sort_at > :horizon
        AND (:maxSortAt IS NULL OR a.sort_at <= :maxSortAt)
        AND (:hideRead = 0 OR NOT EXISTS(
          SELECT 1 FROM read_history history
          WHERE history.article_row = a.row_id
            AND history.first_read_at < :readBefore
        ))"""

    const val STORED_STORY = """SELECT a.row_id AS row_id, a.pipeline_id AS pipeline_id,
          a.sort_at AS sort_at, a.url AS url, a.origin AS origin,
          history.first_read_at AS first_read_at
        FROM articles a
        LEFT JOIN read_history history ON history.article_row = a.row_id
        WHERE $STORED"""

    const val STORED_COUNT = "SELECT COUNT(*) FROM articles a WHERE $STORED"

    const val RANKED_STORED = "$STORED_STORY ORDER BY a.sort_at DESC, a.row_id DESC LIMIT :limit"

    const val ORDER = "ORDER BY a.sort_at DESC, a.row_id DESC"

    const val FEED = "SELECT * FROM articles a WHERE $CONDITION $ORDER"

    const val PAGE = FEED + " LIMIT :pageSize"

    const val COUNT = "SELECT COUNT(*) FROM articles a WHERE $CONDITION"

    const val AFTER = """AND (
        a.sort_at < :lastSortAt
        OR (a.sort_at = :lastSortAt AND a.row_id < :lastRowId)
    )"""

    const val PAGE_AFTER = "SELECT * FROM articles a WHERE $CONDITION $AFTER $ORDER LIMIT :pageSize"

    const val STORY_AT_OFFSET = FEED + " LIMIT 1 OFFSET :offset"

    const val POSITION = """SELECT COUNT(*) FROM articles a
        WHERE $CONDITION
          AND (
            a.sort_at > (
              SELECT anchor.sort_at FROM articles anchor WHERE anchor.id = :articleId
                AND anchor.language = :language
                AND (:allPipelines = 1 OR anchor.pipeline_id IN (:pipelines))
                AND anchor.row_id <= :snapshotRow
                AND instr(:held, ',' || anchor.row_id || ',') = 0
                AND anchor.sort_at > :horizon
                AND (:hideRead = 0 OR NOT EXISTS(
                  SELECT 1 FROM read_history h
                  WHERE h.article_row = anchor.row_id
                    AND h.first_read_at < :readBefore
                ))
            )
            OR (
              a.sort_at = (
                SELECT anchor.sort_at FROM articles anchor WHERE anchor.id = :articleId
                  AND anchor.language = :language
                  AND (:allPipelines = 1 OR anchor.pipeline_id IN (:pipelines))
                  AND anchor.row_id <= :snapshotRow
                  AND instr(:held, ',' || anchor.row_id || ',') = 0
                  AND anchor.sort_at > :horizon
                  AND (:hideRead = 0 OR NOT EXISTS(
                    SELECT 1 FROM read_history h
                    WHERE h.article_row = anchor.row_id
                      AND h.first_read_at < :readBefore
                  ))
              )
              AND a.row_id > (
                SELECT anchor.row_id FROM articles anchor WHERE anchor.id = :articleId
                  AND anchor.language = :language
                  AND (:allPipelines = 1 OR anchor.pipeline_id IN (:pipelines))
                  AND anchor.row_id <= :snapshotRow
                  AND instr(:held, ',' || anchor.row_id || ',') = 0
                  AND anchor.sort_at > :horizon
                  AND (:hideRead = 0 OR NOT EXISTS(
                    SELECT 1 FROM read_history h
                    WHERE h.article_row = anchor.row_id
                      AND h.first_read_at < :readBefore
                  ))
              )
            )
          )"""

    const val RELATED = """SELECT * FROM articles a
        WHERE $CONDITION AND a.id != :articleId $ORDER LIMIT :limit"""

    const val NEXT_STORY = """SELECT * FROM articles a
        WHERE $CONDITION
          AND a.id != :articleId
          AND (
            a.sort_at < (SELECT sort_at FROM articles WHERE id = :articleId)
            OR (
              a.sort_at = (SELECT sort_at FROM articles WHERE id = :articleId)
              AND a.row_id < (SELECT row_id FROM articles WHERE id = :articleId)
            )
          )
        $ORDER LIMIT 1"""

    /** Counts visible stories strictly ahead of an anchor time, even when its row is gone. */
    const val POSITION_BEFORE = """SELECT COUNT(*) FROM articles a
        WHERE $CONDITION
          AND (
            a.sort_at > :anchorSortAt
            OR (
              a.sort_at = :anchorSortAt
              AND (:anchorRowId IS NOT NULL AND a.row_id > :anchorRowId)
            )
          )"""

    /** Encodes held rows for the single text parameter the condition compares against. */
    fun heldText(held: Collection<Long>): String =
        if (held.isEmpty()) "" else held.joinToString(separator = ",", prefix = ",", postfix = ",")
}

/** One pipeline and publisher pair that has stored stories in a language. */
data class StoredPipelineRow(
    @ColumnInfo(name = "pipeline_id")
    val pipelineId: String,
    @ColumnInfo(name = "source_id")
    val sourceId: String
)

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
    @ColumnInfo(name = "origin")
    val origin: String? = null,
    @ColumnInfo(name = "first_read_at")
    val firstReadAt: Long? = null
)

/**
 * The feed query of a session. Stories inserted after [snapshotRow], stories above
 * [horizon], held stories and stories read before the session began are left out.
 */
@Dao
interface FeedDao {
    @Query(
        """
        SELECT a.row_id AS row_id, a.pipeline_id AS pipeline_id, a.sort_at AS sort_at,
          a.url AS url, a.origin AS origin, history.first_read_at AS first_read_at
        FROM articles a
        LEFT JOIN read_history history ON history.article_row = a.row_id
        WHERE a.pipeline_id IN (:pipelineIds)
        """
    )
    suspend fun readStories(pipelineIds: List<String>): List<StoredStoryRow>

    @Query(
        "SELECT DISTINCT pipeline_id AS pipeline_id, source_id AS source_id FROM articles WHERE language = :language"
    )
    suspend fun storedPipelineRows(language: String): List<StoredPipelineRow>

    @Query(
        """SELECT EXISTS(
          SELECT 1 FROM articles
          WHERE pipeline_id = :pipelineId
            AND origin = 'latest'
            AND sort_at > :sortAt
        )"""
    )
    suspend fun hasLatestAfter(pipelineId: String, sortAt: Long): Boolean

    @Query(FeedSql.STORED_COUNT)
    suspend fun countStored(
        pipelineId: String,
        snapshotRow: Long,
        held: String,
        horizon: Long,
        maxSortAt: Long?,
        hideRead: Int,
        readBefore: Long
    ): Int

    @Query(FeedSql.RANKED_STORED)
    suspend fun rankedStored(
        pipelineId: String,
        snapshotRow: Long,
        held: String,
        horizon: Long,
        maxSortAt: Long?,
        hideRead: Int,
        readBefore: Long,
        limit: Int
    ): List<StoredStoryRow>

    @Query(
        """SELECT row_id FROM articles
        WHERE instr(:held, ',' || row_id || ',') > 0
          AND origin = 'latest'
          AND pipeline_id IN (:pipelineIds)"""
    )
    suspend fun latestHeld(pipelineIds: List<String>, held: String): List<Long>

    @Query(
        """SELECT a.row_id AS row_id, a.pipeline_id AS pipeline_id, a.sort_at AS sort_at,
          a.url AS url, a.origin AS origin, history.first_read_at AS first_read_at
        FROM articles a
        LEFT JOIN read_history history ON history.article_row = a.row_id
        WHERE a.pipeline_id IN (:pipelineIds)
          AND a.row_id > :afterRow
          AND a.row_id <= :upToRow
          AND a.sort_at > :horizon"""
    )
    suspend fun arrivals(
        pipelineIds: List<String>,
        afterRow: Long,
        upToRow: Long,
        horizon: Long
    ): List<StoredStoryRow>

    @Query(FeedSql.PAGE)
    suspend fun page(
        language: String,
        pipelines: List<String>,
        allPipelines: Int,
        snapshotRow: Long,
        held: String,
        horizon: Long,
        hideRead: Int,
        readBefore: Long,
        pageSize: Int
    ): List<StoredArticleEntity>

    @Query(FeedSql.COUNT)
    suspend fun countVisible(
        language: String,
        pipelines: List<String>,
        allPipelines: Int,
        snapshotRow: Long,
        held: String,
        horizon: Long,
        hideRead: Int,
        readBefore: Long
    ): Int

    /** The next page after a keyset cursor in newest-first order. */
    @Query(FeedSql.PAGE_AFTER)
    suspend fun pageAfter(
        language: String,
        pipelines: List<String>,
        allPipelines: Int,
        snapshotRow: Long,
        held: String,
        horizon: Long,
        hideRead: Int,
        readBefore: Long,
        lastSortAt: Long,
        lastRowId: Long,
        pageSize: Int
    ): List<StoredArticleEntity>

    @Query(FeedSql.STORY_AT_OFFSET)
    suspend fun storyAtOffset(
        language: String,
        pipelines: List<String>,
        allPipelines: Int,
        snapshotRow: Long,
        held: String,
        horizon: Long,
        hideRead: Int,
        readBefore: Long,
        offset: Int
    ): StoredArticleEntity?

    /** Rows ahead of a saved time and row, even when the anchor story is gone. */
    @Query(FeedSql.POSITION_BEFORE)
    suspend fun positionBefore(
        anchorSortAt: Long,
        anchorRowId: Long?,
        language: String,
        pipelines: List<String>,
        allPipelines: Int,
        snapshotRow: Long,
        held: String,
        horizon: Long,
        hideRead: Int,
        readBefore: Long
    ): Int

    /** Rows ahead of [articleId] in the same order, for restoring a scrolled position. */
    @Query(FeedSql.POSITION)
    suspend fun positionOf(
        articleId: String,
        language: String,
        pipelines: List<String>,
        allPipelines: Int,
        snapshotRow: Long,
        held: String,
        horizon: Long,
        hideRead: Int,
        readBefore: Long
    ): Int

    /** Related stories from the same feed session, in the session's order. */
    @Query(FeedSql.RELATED)
    suspend fun related(
        articleId: String,
        language: String,
        pipelines: List<String>,
        allPipelines: Int,
        snapshotRow: Long,
        held: String,
        horizon: Long,
        hideRead: Int,
        readBefore: Long,
        limit: Int
    ): List<StoredArticleEntity>

    /** The story right after [articleId] in the feed session order. */
    @Query(FeedSql.NEXT_STORY)
    suspend fun nextStory(
        articleId: String,
        language: String,
        pipelines: List<String>,
        allPipelines: Int,
        snapshotRow: Long,
        held: String,
        horizon: Long,
        hideRead: Int,
        readBefore: Long
    ): StoredArticleEntity?
}
