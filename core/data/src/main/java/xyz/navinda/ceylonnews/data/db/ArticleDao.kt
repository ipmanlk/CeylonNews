package xyz.navinda.ceylonnews.data.db

import androidx.paging.PagingSource
import androidx.room3.Dao
import androidx.room3.DaoReturnTypeConverters
import androidx.room3.Query
import androidx.room3.Upsert
import androidx.room3.paging.PagingSourceDaoReturnTypeConverter
import kotlinx.coroutines.flow.Flow
import xyz.navinda.ceylonnews.data.model.ArticleEntity
import xyz.navinda.ceylonnews.data.model.FeedItem

/**
 * The article reads and writes the repositories use. Reads are Flows so a row
 * written by a refresh repaints the screen without the screen polling.
 */
@Dao
@DaoReturnTypeConverters(PagingSourceDaoReturnTypeConverter::class)
interface ArticleDao {
    @Query("SELECT * FROM articles ORDER BY sort_at DESC, id DESC")
    fun feed(): Flow<List<ArticleEntity>>

    @Query(
        """
        SELECT source_id, language, published_raw, time_status, time_source
        FROM articles
        WHERE published_raw IS NOT NULL AND time_status IN ('missing', 'low')
        ORDER BY row_updated_at DESC
        LIMIT 10
        """
    )
    suspend fun timestampDiagnostics(): List<TimestampDiagnostic>

    @Query(
        "SELECT source_id, language, state AS outcome, COUNT(*) AS total " +
            "FROM articles GROUP BY source_id, language, state " +
            "ORDER BY source_id, language, state"
    )
    suspend fun extractionDiagnostics(): List<ExtractionDiagnosticCount>

    @Query(
        """
        SELECT a.*, EXISTS(SELECT 1 FROM read_history h WHERE h.article_id = a.id) AS is_read
        FROM articles a
        WHERE language = :language
          AND (:allSources = 1 OR source_id IN (:sourceIds))
          AND (:hideRead = 0 OR NOT EXISTS(SELECT 1 FROM read_history h WHERE h.article_id = a.id))
          AND a.state != 'rejected'
        ORDER BY sort_at DESC, id DESC
        """
    )
    fun feedPaging(
        language: String,
        sourceIds: List<String>,
        allSources: Int,
        hideRead: Int
    ): PagingSource<Int, FeedItem>

    /** Whether any read story matches the feed filter, so an empty feed can
     * offer the read stories instead of claiming the publisher has none. */
    @Query(
        """
        SELECT EXISTS(
            SELECT 1 FROM articles a
            WHERE a.language = :language
              AND (:allSources = 1 OR a.source_id IN (:sourceIds))
              AND a.state != 'rejected'
              AND EXISTS(SELECT 1 FROM read_history h WHERE h.article_id = a.id)
        )
        """
    )
    fun hasReadStories(
        language: String,
        sourceIds: List<String>,
        allSources: Int
    ): Flow<Boolean>

    @Query("SELECT * FROM articles WHERE id = :id")
    suspend fun byId(id: String): ArticleEntity?

    /** Rows ahead of [articleId] in the same order the feed pages use. */
    @Query(
        """
        SELECT COUNT(*) FROM articles a
        WHERE a.language = :language
          AND (:allSources = 1 OR a.source_id IN (:sourceIds))
          AND (:hideRead = 0 OR NOT EXISTS(
              SELECT 1 FROM read_history h WHERE h.article_id = a.id))
          AND a.state != 'rejected'
          AND (
              a.sort_at > (SELECT sort_at FROM articles WHERE id = :articleId)
              OR (
                  a.sort_at = (SELECT sort_at FROM articles WHERE id = :articleId)
                  AND a.id > (SELECT id FROM articles WHERE id = :articleId)
              )
          )
        """
    )
    suspend fun feedPosition(
        language: String,
        sourceIds: List<String>,
        allSources: Int,
        hideRead: Int,
        articleId: String
    ): Int

    @Query(
        "UPDATE articles SET image_url = :imageUrl, row_updated_at = :now " +
            "WHERE id = :articleId AND image_url IS NULL"
    )
    suspend fun fillMissingImage(articleId: String, imageUrl: String, now: Long): Int

    @Query(
        """
        UPDATE articles SET
          published_at = :publishedAt,
          time_precision = :precision,
          time_confidence = :confidence,
          time_source = :source,
          time_kind = :kind,
          time_status = :status,
          published_raw = :raw,
          published_zone = :zone,
          updated_at = :updatedAt,
          sort_at = :sortAt,
          row_updated_at = :now
        WHERE id = :articleId
          AND (
              published_at IS NULL
              OR time_status IN ('missing', 'lowconfidence')
              OR (time_status = 'dateonly' AND :precision != 'day')
          )
        """
    )
    suspend fun fillMissingTime(
        articleId: String,
        publishedAt: Long,
        precision: String,
        confidence: Int,
        source: String?,
        kind: String,
        status: String,
        raw: String?,
        zone: String?,
        updatedAt: Long?,
        sortAt: Long,
        now: Long
    ): Int

    /** Feed-discovered stories newer than the last notification cursor. */
    @Query(
        """
        SELECT * FROM articles
        WHERE language = :language
          AND (:allSources = 1 OR source_id IN (:sourceIds))
          AND discovered_via = 'feed'
          AND state != 'rejected'
          AND first_seen_at > :after
        ORDER BY first_seen_at DESC, id DESC
        LIMIT :limit
        """
    )
    suspend fun newFeedStories(
        language: String,
        sourceIds: List<String>,
        allSources: Int,
        after: Long,
        limit: Int
    ): List<ArticleEntity>

    @Query(
        """
        SELECT COUNT(*) FROM articles
        WHERE language = :language
          AND (:allSources = 1 OR source_id IN (:sourceIds))
          AND discovered_via = 'feed'
          AND state != 'rejected'
          AND first_seen_at > :after
        """
    )
    suspend fun newFeedStoryCount(
        language: String,
        sourceIds: List<String>,
        allSources: Int,
        after: Long
    ): Int

    @Query(
        """
        SELECT MAX(first_seen_at) FROM articles
        WHERE language = :language
          AND (:allSources = 1 OR source_id IN (:sourceIds))
          AND discovered_via = 'feed'
          AND state != 'rejected'
          AND first_seen_at > :after
        """
    )
    suspend fun newestFeedFirstSeen(
        language: String,
        sourceIds: List<String>,
        allSources: Int,
        after: Long
    ): Long?

    /** The newest cached articles for the headlines widget. */
    @Query(
        "SELECT * FROM articles " +
            "WHERE NOT (discovered_via = 'archive' AND published_at IS NULL) " +
            "ORDER BY sort_at DESC, id DESC LIMIT :limit"
    )
    suspend fun latest(limit: Int): List<ArticleEntity>

    @Query(
        """
        SELECT a.* FROM articles a
        LEFT JOIN article_content c ON c.article_id = a.id
        WHERE a.language = :language AND c.article_id IS NULL AND a.state != 'rejected'
          AND a.discovered_via != 'archive'
        ORDER BY a.sort_at DESC, a.id DESC
        LIMIT :limit
        """
    )
    suspend fun needingContent(language: String, limit: Int): List<ArticleEntity>

    @Query(
        """
        SELECT * FROM articles
        WHERE id != :articleId AND (:language IS NULL OR language = :language)
        ORDER BY CASE WHEN source_id = :sourceId THEN 0 ELSE 1 END,
          sort_at DESC, id DESC
        LIMIT :limit
        """
    )
    suspend fun related(
        articleId: String,
        sourceId: String,
        language: String?,
        limit: Int
    ): List<ArticleEntity>

    @Query("SELECT * FROM articles WHERE id = :id")
    fun observeById(id: String): Flow<ArticleEntity?>

    @Query("SELECT COUNT(*) FROM articles")
    suspend fun count(): Int

    @Upsert
    suspend fun upsertAll(articles: List<ArticleEntity>)

    /**
     * The detail freshness and reading-estimate stamps for the given ids, so a
     * summary write can carry stored detail data over instead of clearing it.
     */
    @Query(
        "SELECT id AS id, content_fetched_at AS contentFetchedAt, " +
            "word_count AS wordCount FROM articles WHERE id IN (:ids)"
    )
    suspend fun contentStamps(ids: List<String>): List<ArticleContentStamp>

    @Query(
        """
        UPDATE articles SET claim_owner = :owner, claim_until = :until
        WHERE id = :id AND (claim_until IS NULL OR claim_until <= :now OR claim_owner = :owner)
        """
    )
    suspend fun claimArticle(id: String, owner: String, now: Long, until: Long): Int

    @Query(
        "UPDATE articles SET claim_owner = NULL, claim_until = NULL " +
            "WHERE id = :id AND claim_owner = :owner"
    )
    suspend fun releaseArticle(id: String, owner: String): Int

    @Query("DELETE FROM articles")
    suspend fun deleteAll(): Int

    /**
     * Deletes every cached article row the user did not save and has not read.
     * Clearing the cache must never remove something the user kept.
     */
    @Query(
        """
        DELETE FROM articles
        WHERE id NOT IN (SELECT article_id FROM saved_articles)
          AND id NOT IN (SELECT article_id FROM read_history)
        """
    )
    suspend fun deleteCached(): Int

    /**
     * Drops cached rows older than the cutoff, but never a row the user saved or
     * read. The newest [keep] rows are always kept.
     */
    @Query(
        """
        DELETE FROM articles
        WHERE fetched_at < :cutoff
          AND id NOT IN (SELECT article_id FROM saved_articles)
          AND id NOT IN (SELECT article_id FROM read_history)
          AND id NOT IN (
              SELECT id FROM articles ORDER BY fetched_at DESC LIMIT :keep
          )
        """
    )
    suspend fun prune(cutoff: Long, keep: Int): Int

    @Query("SELECT DISTINCT language FROM articles ORDER BY language")
    suspend fun languagesWithArticles(): List<String>

    /** Keeps the newest unprotected summaries for one language and removes old rows. */
    @Query(
        """
        DELETE FROM articles
        WHERE language = :language
          AND id NOT IN (SELECT article_id FROM saved_articles)
          AND id NOT IN (SELECT article_id FROM read_history)
          AND (
            first_seen_at < :cutoff OR id IN (
              SELECT id FROM articles
              WHERE language = :language
                AND id NOT IN (SELECT article_id FROM saved_articles)
                AND id NOT IN (SELECT article_id FROM read_history)
              ORDER BY sort_at DESC, id DESC
              LIMIT -1 OFFSET :keepPerLanguage
            )
          )
        """
    )
    suspend fun pruneUnprotected(language: String, cutoff: Long, keepPerLanguage: Int): Int

    /**
     * Keeps the newest unprotected summaries per source and removes the rest.
     * Busy publishers cannot crowd the quieter ones out of the retained window.
     */
    @Query(
        """
        DELETE FROM articles
        WHERE language = :language
          AND id NOT IN (SELECT article_id FROM saved_articles)
          AND id NOT IN (SELECT article_id FROM read_history)
          AND id IN (
            SELECT id FROM (
              SELECT id,
                ROW_NUMBER() OVER (
                  PARTITION BY source_id ORDER BY sort_at DESC, id DESC
                ) AS position,
                sort_at
              FROM articles
              WHERE language = :language
                AND id NOT IN (SELECT article_id FROM saved_articles)
                AND id NOT IN (SELECT article_id FROM read_history)
            )
            WHERE position > :keepPerSource OR sort_at < :cutoff
          )
        """
    )
    suspend fun pruneUnprotectedPerSource(
        language: String,
        cutoff: Long,
        keepPerSource: Int
    ): Int

    /**
     * Removes the oldest unprotected archive summaries. It is the fallback when
     * the database grows past the cloud-backup ceiling, and it never touches a
     * saved row, a read row or a live-feed row.
     */
    @Query(
        """
        DELETE FROM articles
        WHERE id IN (
          SELECT id FROM articles
          WHERE discovered_via = 'archive'
            AND id NOT IN (SELECT article_id FROM saved_articles)
            AND id NOT IN (SELECT article_id FROM read_history)
          ORDER BY sort_at ASC, id ASC
          LIMIT :limit
        )
        """
    )
    suspend fun deleteOldestArchive(limit: Int): Int

    @Query(
        "SELECT MIN(sort_at) FROM articles " +
            "WHERE source_id = :sourceId AND language = :language AND state != 'rejected'"
    )
    suspend fun oldestSortAt(sourceId: String, language: String): Long?

    @Query(
        "SELECT MAX(sort_at) FROM articles " +
            "WHERE source_id = :sourceId AND language = :language AND state != 'rejected'"
    )
    suspend fun newestSortAt(sourceId: String, language: String): Long?
}
