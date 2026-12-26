package xyz.navinda.ceylonnews.data.store

import androidx.room3.ColumnInfo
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

    /** Pipeline ids that currently have stored stories in one language. */
    @Query("SELECT DISTINCT pipeline_id FROM articles WHERE language = :language")
    suspend fun pipelineIdsIn(language: String): List<String>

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

    /** Every pipeline a stored story still names, so cleanup can find a removed source. */
    @Query("SELECT DISTINCT pipeline_id FROM articles ORDER BY pipeline_id")
    suspend fun pipelineIds(): List<String>

    /**
     * Every story a restore may drop from a pipeline the current catalog no longer has:
     * unsaved and never read. Saved and read stories stay readable.
     */
    @Query(
        """
        SELECT row_id FROM articles
        WHERE pipeline_id = :pipelineId
          AND id NOT IN (SELECT article_id FROM saved_articles)
          AND row_id NOT IN (SELECT article_row FROM read_history)
        """
    )
    suspend fun restoreCandidates(pipelineId: String): List<Long>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertKey(key: ArticleKeyEntity): Long

    @Query("SELECT article_row FROM article_keys WHERE key = :key")
    suspend fun rowIdForKey(key: String): Long?

    /** The stored story named by a URL or publisher key. */
    @Query(
        "SELECT article.* FROM articles article " +
            "INNER JOIN article_keys article_key ON article_key.article_row = article.row_id " +
            "WHERE article_key.key = :key LIMIT 1"
    )
    suspend fun byKey(key: String): StoredArticleEntity?

    @Query("SELECT key FROM article_keys WHERE article_row = :articleRow ORDER BY key")
    suspend fun keysFor(articleRow: Long): List<String>

    @Query("DELETE FROM article_keys WHERE article_row = :articleRow")
    suspend fun deleteKeysFor(articleRow: Long): Int

    @Query("UPDATE articles SET card_dirty = 1 WHERE pipeline_id = :pipelineId")
    suspend fun markCardsDirty(pipelineId: String): Int

    /** Row and URL of every stored story of a pipeline, for a host move. */
    @Query("SELECT row_id, url FROM articles WHERE pipeline_id = :pipelineId ORDER BY row_id")
    suspend fun urlsForPipeline(pipelineId: String): List<ArticleUrlRow>

    /**
     * Moves every stored story URL of a pipeline from [oldHead] to [newHead], keeping the
     * path after it. [match] is [oldHead] followed by a slash and a wildcard, so only the
     * exact host matches and a host that merely starts the same does not.
     */
    @Query(
        "UPDATE articles SET url = :newHead || substr(url, :keepFrom) " +
            "WHERE pipeline_id = :pipelineId AND (url = :oldHead OR url LIKE :match)"
    )
    suspend fun rewriteUrlHead(
        pipelineId: String,
        oldHead: String,
        newHead: String,
        match: String,
        keepFrom: Int
    ): Int

    @Query(
        "SELECT * FROM articles WHERE pipeline_id = :pipelineId AND card_dirty = 1 " +
            "ORDER BY row_id LIMIT :limit"
    )
    suspend fun dirtyCards(pipelineId: String, limit: Int): List<StoredArticleEntity>

    /** Writes the cleaned card and clears the pending mark in the same statement. */
    @Query(
        "UPDATE articles SET title = :title, excerpt = :excerpt, card_dirty = 0 " +
            "WHERE row_id = :rowId"
    )
    suspend fun saveCleanedCard(rowId: Long, title: String, excerpt: String?): Int

    @Query("UPDATE articles SET card_dirty = 1 WHERE row_id = :rowId")
    suspend fun markCardDirty(rowId: Long): Int

    @Query("SELECT DISTINCT pipeline_id FROM articles WHERE card_dirty = 1")
    suspend fun dirtyPipelines(): List<String>

    @Query("SELECT COUNT(*) FROM articles WHERE pipeline_id = :pipelineId AND card_dirty = 1")
    suspend fun countDirty(pipelineId: String): Int

    /** Whether a story with this opaque id is stored. */
    @Query("SELECT EXISTS(SELECT 1 FROM articles WHERE id = :articleId)")
    suspend fun existsById(articleId: String): Boolean

    /** The oldest stored story time in a pipeline, used to measure how far coverage reached. */
    @Query(
        "SELECT MIN(sort_at) FROM articles WHERE pipeline_id = :pipelineId"
    )
    suspend fun oldestSortAt(pipelineId: String): Long?

    /** The newest stored story time, which cleanup uses as a clock-independent age anchor. */
    @Query("SELECT MAX(sort_at) FROM articles WHERE pipeline_id = :pipelineId")
    suspend fun newestSortAt(pipelineId: String): Long?

    /** The languages that still have stored stories or bodies, for per-language text limits. */
    @Query("SELECT DISTINCT language FROM articles ORDER BY language")
    suspend fun languages(): List<String>

    /** Newest stories of a pipeline that did not arrive through history. */
    @Query(
        """
        SELECT * FROM articles
        WHERE pipeline_id = :pipelineId
          AND (origin IS NULL OR origin != 'history')
        ORDER BY sort_at DESC, row_id DESC
        LIMIT :limit
        """
    )
    suspend fun newestNonHistory(pipelineId: String, limit: Int): List<StoredArticleEntity>

    /** How many stories of each pipeline sit in read history, used to order prefetch. */
    @Query(
        """
        SELECT a.pipeline_id AS pipeline_id, COUNT(*) AS reads
        FROM read_history h
        INNER JOIN articles a ON a.row_id = h.article_row
        GROUP BY a.pipeline_id
        """
    )
    suspend fun pipelineReadCounts(): List<PipelineReadCount>
}

/** One pipeline and the number of its stories in read history. */
data class PipelineReadCount(
    @ColumnInfo(name = "pipeline_id")
    val pipelineId: String,
    @ColumnInfo(name = "reads")
    val reads: Int
)
