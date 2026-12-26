package xyz.navinda.ceylonnews.data.store

import androidx.room3.ColumnInfo
import androidx.room3.Dao
import androidx.room3.Query

/** A stored date the report may sample, without the story it belongs to. */
data class DateSampleRow(
    @ColumnInfo(name = "pipeline_id")
    val pipelineId: String?,
    @ColumnInfo(name = "time_raw")
    val timeRaw: String?,
    @ColumnInfo(name = "time_status")
    val timeStatus: String?,
    @ColumnInfo(name = "time_source")
    val timeSource: String?
)

/** How many stored article bodies one pipeline got from each extractor. */
data class ExtractorCountRow(
    @ColumnInfo(name = "pipeline_id")
    val pipelineId: String,
    @ColumnInfo(name = "extractor")
    val extractor: String?,
    @ColumnInfo(name = "count")
    val count: Int
)

/** A host pause that is still in force. */
data class HostPauseRow(
    @ColumnInfo(name = "host")
    val host: String,
    @ColumnInfo(name = "paused_until")
    val pausedUntil: Long?
)

/** A pipeline's stored rejection reason and how many rows carry it. */
data class RejectionCountRow(
    @ColumnInfo(name = "pipeline_id")
    val pipelineId: String,
    @ColumnInfo(name = "reason")
    val reason: String,
    @ColumnInfo(name = "count")
    val count: Int
)

/** Read-only questions the support report asks; none of them returns article text. */
@Dao
interface DiagnosticsDao {
    @Query(
        """
        SELECT pipeline_id, time_raw, time_status, time_source FROM articles
        WHERE time_raw IS NOT NULL AND time_raw != ''
        ORDER BY sort_at DESC LIMIT :limit
        """
    )
    suspend fun dateSamples(limit: Int): List<DateSampleRow>

    @Query(
        """
        SELECT pipeline_id, reason, COUNT(*) AS count FROM rejected
        WHERE reason IS NOT NULL AND reason != ''
        GROUP BY pipeline_id, reason
        """
    )
    suspend fun rejectionCounts(): List<RejectionCountRow>

    @Query(
        """
        SELECT a.pipeline_id AS pipeline_id, b.extractor AS extractor, COUNT(*) AS count
        FROM article_bodies b
        INNER JOIN articles a ON a.row_id = b.article_row
        GROUP BY a.pipeline_id, b.extractor
        """
    )
    suspend fun extractorCounts(): List<ExtractorCountRow>

    @Query("SELECT host, paused_until FROM host_state WHERE paused_until > :now ORDER BY host")
    suspend fun pausedHosts(now: Long): List<HostPauseRow>
}
