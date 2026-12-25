package xyz.navinda.ceylonnews.data.store

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import androidx.room3.Update

/** Stored stories and the keys that name them. */
@Dao
interface ArticleDao {
    @Insert
    suspend fun insert(article: StoredArticleEntity): Long

    @Update
    suspend fun update(article: StoredArticleEntity): Int

    @Query("SELECT row_id FROM articles WHERE id = :articleId")
    suspend fun rowIdById(articleId: String): Long?

    @Query("SELECT * FROM articles WHERE id = :articleId")
    suspend fun byId(articleId: String): StoredArticleEntity?

    @Query("SELECT * FROM articles WHERE row_id = :rowId")
    suspend fun byRowId(rowId: Long): StoredArticleEntity?

    @Query("SELECT COUNT(*) FROM articles")
    suspend fun count(): Int

    @Query("SELECT COUNT(*) FROM articles WHERE pipeline_id = :pipelineId")
    suspend fun countInPipeline(pipelineId: String): Int

    @Query("SELECT MAX(row_id) FROM articles")
    suspend fun maxRowId(): Long?

    @Query(
        "SELECT sort_at FROM articles WHERE pipeline_id = :pipelineId " +
            "ORDER BY sort_at DESC, row_id DESC LIMIT 1 OFFSET :offset"
    )
    suspend fun sortAtAtOffset(pipelineId: String, offset: Int): Long?

    @Query("DELETE FROM articles WHERE row_id = :rowId")
    suspend fun deleteRow(rowId: Long): Int

    @Query("DELETE FROM articles WHERE row_id IN (:rowIds)")
    suspend fun deleteRows(rowIds: List<Long>): Int

    /** Moves a story to the date the recipe finally chose, once a session is free to show it. */
    @Query(
        "UPDATE articles SET sort_at = pending_sort_at, pending_sort_at = NULL " +
            "WHERE pending_sort_at IS NOT NULL AND pending_sort_at != sort_at"
    )
    suspend fun applyPendingSort(): Int

    /**
     * Stories cleanup may delete: older than the cut, and neither saved nor in read
     * history. The newest stories stay even when the pipeline has more than its budget.
     */
    @Query(
        """
        SELECT row_id FROM articles
        WHERE pipeline_id = :pipelineId
          AND sort_at <= :cut
          AND id NOT IN (SELECT article_id FROM saved_articles)
          AND row_id NOT IN (SELECT article_row FROM read_history)
          AND row_id NOT IN (
            SELECT row_id FROM articles
            WHERE pipeline_id = :pipelineId
            ORDER BY sort_at DESC, row_id DESC
            LIMIT :keepNewest
          )
        """
    )
    suspend fun cleanupCandidates(pipelineId: String, cut: Long, keepNewest: Int): List<Long>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertKey(key: ArticleKeyEntity): Long

    @Query("SELECT article_row FROM article_keys WHERE key = :key")
    suspend fun rowIdForKey(key: String): Long?

    @Query("SELECT key FROM article_keys WHERE article_row = :articleRow ORDER BY key")
    suspend fun keysFor(articleRow: Long): List<String>

    @Query("DELETE FROM article_keys WHERE article_row = :articleRow")
    suspend fun deleteKeysFor(articleRow: Long): Int

    /** Whether a story with this opaque id is stored. */
    @Query("SELECT EXISTS(SELECT 1 FROM articles WHERE id = :articleId)")
    suspend fun existsById(articleId: String): Boolean

    /** The oldest stored story time in a pipeline, used to measure how far coverage reached. */
    @Query(
        "SELECT MIN(sort_at) FROM articles WHERE pipeline_id = :pipelineId"
    )
    suspend fun oldestSortAt(pipelineId: String): Long?
}
