package xyz.navinda.ceylonnews.data.store

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Transaction

/** The placement a story has when its date is only an estimate between two dated stories. */
const val ESTIMATED_PLACEMENT = "estimated"

/**
 * The stories a notification may still carry. A story is a candidate only when its
 * pipeline has announced nothing at or past its sort time, so a batch already claimed
 * is never offered again even after a process restart.
 */
@Dao
interface AlertDao {
    @Query(
        """
        SELECT a.* FROM articles a
        JOIN pipelines p ON p.id = a.pipeline_id
        WHERE a.announce = 1
          AND a.language = :language
          AND (:allSources = 1 OR a.source_id IN (:sourceIds))
          AND a.sort_at >= :cutoff
          AND (p.announced_to IS NULL OR a.sort_at > p.announced_to)
        ORDER BY a.sort_at DESC, a.row_id DESC
        """
    )
    suspend fun candidates(
        language: String,
        sourceIds: List<String>,
        allSources: Int,
        cutoff: Long
    ): List<StoredArticleEntity>

    @Query(
        """
        UPDATE pipelines SET announced_to =
          CASE WHEN announced_to IS NULL OR announced_to < :sortAt
            THEN :sortAt ELSE announced_to END
        WHERE id = :pipelineId
        """
    )
    suspend fun markAnnounced(pipelineId: String, sortAt: Long): Int

    @Query(
        "UPDATE articles SET announce = 0 " +
            "WHERE announce = 1 AND pipeline_id = :pipelineId AND sort_at <= :sortAt"
    )
    suspend fun clearAnnouncements(pipelineId: String, sortAt: Long): Int

    /**
     * Marks every pipeline up to the newest story it offered and clears those flags in
     * one transaction, so a kill between the claim and the post leaves no story twice.
     */
    @Transaction
    suspend fun claim(marks: Map<String, Long>) {
        marks.forEach { (pipelineId, sortAt) ->
            markAnnounced(pipelineId, sortAt)
            clearAnnouncements(pipelineId, sortAt)
        }
    }
}

/** The newest stored stories for the headlines widget, with estimated positions left out. */
@Dao
interface WidgetDao {
    @Query(
        """
        SELECT * FROM articles
        WHERE language = :language
          AND (placement IS NULL OR placement != :estimated)
        ORDER BY sort_at DESC, row_id DESC
        LIMIT :limit
        """
    )
    suspend fun newest(
        language: String,
        estimated: String,
        limit: Int
    ): List<StoredArticleEntity>
}
