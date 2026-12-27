package xyz.navinda.ceylonnews.data.store

import androidx.room3.ColumnInfo
import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Upsert

/** One raw-copy row with the story facts needed to keep and evict it. */
data class RawCopyRow(
    @ColumnInfo(name = "article_row")
    val articleRow: Long,
    @ColumnInfo(name = "file")
    val file: String,
    @ColumnInfo(name = "kind")
    val kind: String? = null,
    @ColumnInfo(name = "base_url")
    val baseUrl: String? = null,
    @ColumnInfo(name = "fetched_at")
    val fetchedAt: Long? = null,
    @ColumnInfo(name = "bytes")
    val bytes: Long? = null,
    @ColumnInfo(name = "article_id")
    val articleId: String,
    @ColumnInfo(name = "first_seen_at")
    val firstSeenAt: Long,
    @ColumnInfo(name = "sort_at")
    val sortAt: Long,
    @ColumnInfo(name = "saved")
    val saved: Int
)

/** One stale stored body with its raw copy, read to choose reprocessing work. */
data class ReprocessRow(
    @ColumnInfo(name = "article_row")
    val articleRow: Long,
    @ColumnInfo(name = "article_id")
    val articleId: String,
    @ColumnInfo(name = "pipeline_id")
    val pipelineId: String,
    @ColumnInfo(name = "sort_at")
    val sortAt: Long,
    @ColumnInfo(name = "saved")
    val saved: Int,
    @ColumnInfo(name = "article_hash")
    val articleHash: String? = null,
    @ColumnInfo(name = "failed_hash")
    val failedHash: String? = null,
    @ColumnInfo(name = "file")
    val file: String
)

/** Article bodies and the untouched copies used to reprocess them. */
@Dao
interface ArticleContentDao {
    @Upsert
    suspend fun saveBody(body: ArticleBodyEntity)

    @Query("SELECT * FROM article_bodies WHERE article_row = :articleRow")
    suspend fun bodyFor(articleRow: Long): ArticleBodyEntity?

    @Query("SELECT text FROM article_bodies WHERE article_row = :articleRow")
    suspend fun textFor(articleRow: Long): String?

    @Query("DELETE FROM article_bodies WHERE article_row = :articleRow")
    suspend fun deleteBody(articleRow: Long): Int

    /**
     * Applies the text age and count limits for one language, or for every language when
     * [language] is null. Saved bodies are kept, and read stories get the longer age.
     */
    @Query(
        """
        DELETE FROM article_bodies
        WHERE article_row IN (
          SELECT b.article_row FROM article_bodies b
          INNER JOIN articles a ON a.row_id = b.article_row
          LEFT JOIN read_history h ON h.article_row = b.article_row
          WHERE (:language IS NULL OR a.language = :language)
            AND a.id NOT IN (SELECT article_id FROM saved_articles)
            AND (
              (h.article_row IS NULL AND COALESCE(b.checked_at, b.fetched_at, 0) < :unreadCutoff)
              OR (h.article_row IS NOT NULL
                AND COALESCE(b.checked_at, b.fetched_at, 0) < :readCutoff)
              OR b.article_row NOT IN (
                SELECT recent.article_row
                FROM article_bodies recent
                INNER JOIN articles recent_article ON recent_article.row_id = recent.article_row
                WHERE (:language IS NULL OR recent_article.language = :language)
                  AND recent_article.id NOT IN (SELECT article_id FROM saved_articles)
                ORDER BY COALESCE(recent.checked_at, recent.fetched_at, 0) DESC,
                  recent_article.sort_at DESC, recent_article.id DESC
                LIMIT :keep
              )
            )
        )
        """
    )
    suspend fun pruneBodies(
        language: String?,
        unreadCutoff: Long,
        readCutoff: Long,
        keep: Int
    ): Int

    /** The bytes of cached text and page copies a cache clear would free; saved stories stay. */
    @Query(
        """
        SELECT COALESCE(SUM(cached.bytes), 0) FROM (
          SELECT article_row, bytes FROM article_bodies
          UNION ALL
          SELECT article_row, bytes FROM article_raw
        ) cached
        WHERE cached.article_row NOT IN (
          SELECT a.row_id FROM articles a
          INNER JOIN saved_articles s ON s.article_id = a.id
        )
        """
    )
    suspend fun unsavedBytes(): Long

    /** Drops every cached body except the saved stories, which keep their readable copy. */
    @Query(
        """
        DELETE FROM article_bodies
        WHERE article_row NOT IN (
          SELECT a.row_id FROM articles a
          INNER JOIN saved_articles s ON s.article_id = a.id
        )
        """
    )
    suspend fun deleteUnsavedBodies(): Int

    /** Marks every stored body of a pipeline as made under an older article part. */
    @Query(
        "UPDATE article_bodies SET article_hash = NULL WHERE article_row IN " +
            "(SELECT row_id FROM articles WHERE pipeline_id = :pipelineId)"
    )
    suspend fun markForReprocessing(pipelineId: String): Int

    @Query(
        "SELECT article_row FROM article_bodies WHERE article_hash IS NULL AND article_row IN " +
            "(SELECT row_id FROM articles WHERE pipeline_id = :pipelineId)"
    )
    suspend fun dueForReprocessing(pipelineId: String): List<Long>

    /** Stored bodies with a raw copy, without reading the body blocks. */
    @Query(
        """
        SELECT b.article_row, a.id AS article_id, a.pipeline_id, a.sort_at,
          CASE WHEN s.article_id IS NULL THEN 0 ELSE 1 END AS saved,
          b.article_hash, raw.failed_hash, raw.file
        FROM article_bodies b
        INNER JOIN articles a ON a.row_id = b.article_row
        INNER JOIN article_raw raw ON raw.article_row = b.article_row
        LEFT JOIN saved_articles s ON s.article_id = a.id
        ORDER BY a.sort_at DESC, a.row_id DESC
        """
    )
    suspend fun reprocessRows(): List<ReprocessRow>

    @Upsert
    suspend fun saveRaw(raw: ArticleRawEntity)

    @Query("SELECT * FROM article_raw WHERE article_row = :articleRow")
    suspend fun rawFor(articleRow: Long): ArticleRawEntity?

    @Query("DELETE FROM article_raw WHERE article_row = :articleRow")
    suspend fun deleteRaw(articleRow: Long): Int

    /** The files of the raw copies that belong to the given stories. */
    @Query("SELECT file FROM article_raw WHERE article_row IN (:articleRows)")
    suspend fun rawFilesForRows(articleRows: List<Long>): List<String>

    /** Removes the raw rows of stories whose files were already deleted. */
    @Query("DELETE FROM article_raw WHERE article_row IN (:articleRows)")
    suspend fun deleteRawRows(articleRows: List<Long>): Int

    /** Removes every raw row, for a reset that empties the whole cache. */
    @Query("DELETE FROM article_raw")
    suspend fun deleteAllRaw(): Int

    @Query("UPDATE article_raw SET failed_hash = :hash WHERE article_row = :articleRow")
    suspend fun markRawFailed(articleRow: Long, hash: String): Int

    @Query("UPDATE article_raw SET failed_hash = NULL WHERE article_row = :articleRow")
    suspend fun clearRawFailed(articleRow: Long): Int

    @Query("SELECT article_row FROM article_bodies ORDER BY bytes DESC LIMIT :limit")
    suspend fun largestBodies(limit: Int): List<Long>

    /** Every raw row joined to its story, with whether the story is saved. */
    @Query(
        """
        SELECT raw.article_row, raw.file, raw.kind, raw.base_url, raw.fetched_at,
          raw.bytes, a.id AS article_id, a.first_seen_at, a.sort_at,
          CASE WHEN s.article_id IS NULL THEN 0 ELSE 1 END AS saved
        FROM article_raw raw
        INNER JOIN articles a ON a.row_id = raw.article_row
        LEFT JOIN saved_articles s ON s.article_id = a.id
        ORDER BY raw.article_row
        """
    )
    suspend fun rawRows(): List<RawCopyRow>
}
