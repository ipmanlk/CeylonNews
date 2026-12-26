package xyz.navinda.ceylonnews.data.store

import androidx.room3.ColumnInfo
import androidx.room3.Dao
import androidx.room3.Entity
import androidx.room3.Query
import androidx.room3.Upsert

/** How often a story page was opened without filling a field, per pipeline and key. */
@Entity(
    tableName = "fill_attempts",
    primaryKeys = ["pipeline_id", "key"]
)
data class FillAttemptEntity(
    @ColumnInfo(name = "pipeline_id")
    val pipelineId: String,
    @ColumnInfo(name = "key")
    val key: String,
    @ColumnInfo(name = "attempts")
    val attempts: Int = 0,
    @ColumnInfo(name = "last_attempt_at")
    val lastAttemptAt: Long? = null
)

/** One matched stored story or attempt row for a page's lookup keys. */
data class FillLookupRow(
    @ColumnInfo(name = "lookup_key")
    val lookupKey: String,
    @ColumnInfo(name = "row_id")
    val rowId: Long? = null,
    @ColumnInfo(name = "title")
    val title: String? = null,
    @ColumnInfo(name = "title_raw")
    val titleRaw: String? = null,
    @ColumnInfo(name = "image_url")
    val imageUrl: String? = null,
    @ColumnInfo(name = "image_width")
    val imageWidth: Int? = null,
    @ColumnInfo(name = "image_height")
    val imageHeight: Int? = null,
    @ColumnInfo(name = "published_at")
    val publishedAt: Long? = null,
    @ColumnInfo(name = "time_precision")
    val timePrecision: String? = null,
    @ColumnInfo(name = "time_confidence")
    val timeConfidence: Int? = null,
    @ColumnInfo(name = "time_source")
    val timeSource: String? = null,
    @ColumnInfo(name = "time_status")
    val timeStatus: String? = null,
    @ColumnInfo(name = "time_raw")
    val timeRaw: String? = null,
    @ColumnInfo(name = "time_zone")
    val timeZone: String? = null,
    @ColumnInfo(name = "placement")
    val placement: String? = null,
    @ColumnInfo(name = "attempts")
    val attempts: Int? = null,
    @ColumnInfo(name = "last_attempt_at")
    val lastAttemptAt: Long? = null
)

/** Reads stored story fields and page-fill attempts in one query for all keys of a page. */
@Dao
interface FillAttemptDao {
    @Query(
        """
        SELECT k.key AS lookup_key,
          a.row_id AS row_id,
          a.title AS title,
          a.title_raw AS title_raw,
          a.image_url AS image_url,
          a.image_width AS image_width,
          a.image_height AS image_height,
          a.published_at AS published_at,
          a.time_precision AS time_precision,
          a.time_confidence AS time_confidence,
          a.time_source AS time_source,
          a.time_status AS time_status,
          a.time_raw AS time_raw,
          a.time_zone AS time_zone,
          a.placement AS placement,
          f.attempts AS attempts,
          f.last_attempt_at AS last_attempt_at
        FROM article_keys k
        JOIN articles a ON a.row_id = k.article_row AND a.pipeline_id = :pipelineId
        LEFT JOIN fill_attempts f
          ON f.pipeline_id = :pipelineId AND f.key = k.key
        WHERE k.key IN (:keys)

        UNION ALL

        SELECT a.url AS lookup_key,
          a.row_id AS row_id,
          a.title AS title,
          a.title_raw AS title_raw,
          a.image_url AS image_url,
          a.image_width AS image_width,
          a.image_height AS image_height,
          a.published_at AS published_at,
          a.time_precision AS time_precision,
          a.time_confidence AS time_confidence,
          a.time_source AS time_source,
          a.time_status AS time_status,
          a.time_raw AS time_raw,
          a.time_zone AS time_zone,
          a.placement AS placement,
          f.attempts AS attempts,
          f.last_attempt_at AS last_attempt_at
        FROM articles a
        LEFT JOIN fill_attempts f
          ON f.pipeline_id = :pipelineId AND f.key = a.url
        WHERE a.pipeline_id = :pipelineId AND a.url IN (:keys)

        UNION ALL

        SELECT f.key AS lookup_key,
          NULL AS row_id,
          NULL AS title,
          NULL AS title_raw,
          NULL AS image_url,
          NULL AS image_width,
          NULL AS image_height,
          NULL AS published_at,
          NULL AS time_precision,
          NULL AS time_confidence,
          NULL AS time_source,
          NULL AS time_status,
          NULL AS time_raw,
          NULL AS time_zone,
          NULL AS placement,
          f.attempts AS attempts,
          f.last_attempt_at AS last_attempt_at
        FROM fill_attempts f
        WHERE f.pipeline_id = :pipelineId
          AND f.key IN (:keys)
          AND NOT EXISTS (
            SELECT 1 FROM article_keys k
            JOIN articles a ON a.row_id = k.article_row
            WHERE k.key = f.key AND a.pipeline_id = :pipelineId
          )
          AND NOT EXISTS (
            SELECT 1 FROM articles a
            WHERE a.pipeline_id = :pipelineId AND a.url = f.key
          )
        """
    )
    suspend fun lookup(pipelineId: String, keys: List<String>): List<FillLookupRow>

    @Query(
        "SELECT * FROM fill_attempts WHERE pipeline_id = :pipelineId AND key = :key"
    )
    suspend fun byKey(pipelineId: String, key: String): FillAttemptEntity?

    @Query("SELECT * FROM fill_attempts WHERE pipeline_id = :pipelineId")
    suspend fun rowsForPipeline(pipelineId: String): List<FillAttemptEntity>

    @Query("DELETE FROM fill_attempts WHERE pipeline_id = :pipelineId")
    suspend fun deletePipeline(pipelineId: String): Int

    @Query(
        """
        DELETE FROM fill_attempts
        WHERE last_attempt_at IS NOT NULL AND last_attempt_at < :beforeMillis
        """
    )
    suspend fun deleteOlderThan(beforeMillis: Long): Int

    @Upsert
    suspend fun save(attempt: FillAttemptEntity)

    @Upsert
    suspend fun saveAll(attempts: List<FillAttemptEntity>)
}
