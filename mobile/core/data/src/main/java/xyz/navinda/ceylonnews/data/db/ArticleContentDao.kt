package xyz.navinda.ceylonnews.data.db

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import kotlinx.coroutines.flow.Flow
import xyz.navinda.ceylonnews.data.db.entity.ArticleContentEntity

/** The converted article bodies, kept apart from the list rows. */
@Dao
interface ArticleContentDao {
    @Query("SELECT * FROM article_content WHERE article_id = :articleId")
    suspend fun byArticleId(articleId: String): ArticleContentEntity?

    @Query("SELECT * FROM article_content WHERE article_id = :articleId")
    fun observeByArticleId(articleId: String): Flow<ArticleContentEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(content: ArticleContentEntity)

    /**
     * Deletes cached bodies that belong to no saved article, so clearing the
     * cache never removes something the user kept. History entries keep their
     * list row in the articles table and refetch their body on open.
     */
    @Query(
        """
        DELETE FROM article_content
        WHERE article_id NOT IN (SELECT article_id FROM saved_articles)
        """
    )
    suspend fun deleteCached(): Int

    // The stored count includes compressed blocks, text and extracted HTML.
    @Query(
        """
        SELECT COALESCE(
          SUM(
            CASE WHEN body_bytes > 0 THEN body_bytes ELSE
              length(CAST(COALESCE(blocks_gzip, blocks_json) AS BLOB)) +
              length(CAST(COALESCE(content_text, '') AS BLOB)) +
              length(CAST(COALESCE(body_html, '') AS BLOB))
            END
          ),
          0
        )
        FROM article_content
        WHERE article_id NOT IN (SELECT article_id FROM saved_articles)
        """
    )
    suspend fun cachedBytes(): Long

    /** Keeps at most the newest unprotected bodies for one language and applies age limits. */
    @Query(
        """
        DELETE FROM article_content
        WHERE article_id IN (
          SELECT c.article_id FROM article_content c
          INNER JOIN articles a ON a.id = c.article_id
          LEFT JOIN read_history h ON h.article_id = c.article_id
          WHERE a.language = :language
            AND c.article_id NOT IN (SELECT article_id FROM saved_articles)
            AND ((h.article_id IS NULL AND c.fetched_at < :unreadCutoff)
              OR (h.article_id IS NOT NULL AND c.fetched_at < :readCutoff)
              OR c.article_id NOT IN (
                SELECT recent.article_id
                FROM article_content recent
                INNER JOIN articles recent_article ON recent_article.id = recent.article_id
                WHERE recent_article.language = :language
                  AND recent.article_id NOT IN (SELECT article_id FROM saved_articles)
                ORDER BY recent.fetched_at DESC, recent_article.sort_at DESC,
                  recent_article.id DESC
                LIMIT :keepPerLanguage
              ))
        )
        """
    )
    suspend fun pruneBodies(
        language: String,
        unreadCutoff: Long,
        readCutoff: Long,
        keepPerLanguage: Int
    ): Int

    /** Drops old non-saved bodies when the database crosses its hard budget. */
    @Query(
        """
        DELETE FROM article_content
        WHERE fetched_at < :cutoff
          AND article_id NOT IN (SELECT article_id FROM saved_articles)
        """
    )
    suspend fun pruneBodiesBefore(cutoff: Long): Int

    /** Drops prefetched bodies before any article the reader has opened. */
    @Query(
        """
        DELETE FROM article_content
        WHERE article_id NOT IN (SELECT article_id FROM saved_articles)
          AND article_id NOT IN (SELECT article_id FROM read_history)
        """
    )
    suspend fun deleteUnreadBodies(): Int
}
