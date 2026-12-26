package xyz.navinda.ceylonnews.data.store

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.Query
import androidx.room3.Upsert
import kotlinx.coroutines.flow.Flow

/** Pipeline rows: recipe hashes, validators, refresh health and reader progress. */
@Dao
interface PipelineDao {
    @Insert
    suspend fun insert(pipeline: PipelineEntity): Long

    @Upsert
    suspend fun save(pipeline: PipelineEntity)

    @Query("SELECT * FROM pipelines WHERE id = :pipelineId")
    suspend fun byId(pipelineId: String): PipelineEntity?

    @Query("SELECT * FROM pipelines WHERE id IN (:pipelineIds)")
    suspend fun byIds(pipelineIds: List<String>): List<PipelineEntity>

    @Query("SELECT * FROM pipelines ORDER BY id")
    suspend fun all(): List<PipelineEntity>

    @Query("SELECT * FROM pipelines ORDER BY id")
    fun observeAll(): Flow<List<PipelineEntity>>

    @Query("DELETE FROM pipelines WHERE id = :pipelineId")
    suspend fun delete(pipelineId: String)

    @Query(
        """
        UPDATE pipelines SET
          latest_hash = :latestHash,
          history_hash = :historyHash,
          article_hash = :articleHash,
          card_hash = :cardHash
        WHERE id = :pipelineId
        """
    )
    suspend fun saveRecipeHashes(
        pipelineId: String,
        latestHash: String?,
        historyHash: String?,
        articleHash: String?,
        cardHash: String?
    ): Int

    @Query(
        "UPDATE pipelines SET etag = :etag, last_modified = :lastModified " +
            "WHERE id = :pipelineId"
    )
    suspend fun saveValidators(pipelineId: String, etag: String?, lastModified: String?): Int

    @Query("UPDATE pipelines SET etag = NULL, last_modified = NULL WHERE id = :pipelineId")
    suspend fun clearValidators(pipelineId: String): Int

    @Query(
        """
        UPDATE pipelines SET
          last_checked_at = :at,
          last_ok_at = :at,
          failures = 0,
          failure_kind = NULL,
          paused_until = NULL,
          first_ok_at = COALESCE(first_ok_at, :at)
        WHERE id = :pipelineId
        """
    )
    suspend fun recordSuccess(pipelineId: String, at: Long): Int

    @Query(
        """
        UPDATE pipelines SET
          last_checked_at = :at,
          failures = failures + 1,
          failure_kind = :kind,
          paused_until = :pausedUntil,
          next_due_at = :nextDueAt
        WHERE id = :pipelineId
        """
    )
    suspend fun recordFailure(
        pipelineId: String,
        at: Long,
        kind: String?,
        pausedUntil: Long?,
        nextDueAt: Long?
    ): Int

    @Query("UPDATE pipelines SET paused_until = :until WHERE id = :pipelineId")
    suspend fun pause(pipelineId: String, until: Long): Int

    @Query(
        "UPDATE pipelines SET failures = 0, failure_kind = NULL, paused_until = NULL " +
            "WHERE id = :pipelineId"
    )
    suspend fun clearFailures(pipelineId: String): Int

    @Query("UPDATE pipelines SET next_due_at = :at WHERE id = :pipelineId")
    suspend fun scheduleNext(pipelineId: String, at: Long): Int

    @Query("UPDATE pipelines SET announced_to = :sortAt WHERE id = :pipelineId")
    suspend fun setAnnouncedTo(pipelineId: String, sortAt: Long): Int

    @Query("SELECT MAX(announced_to) FROM pipelines")
    suspend fun latestAnnouncedTo(): Long?

    /**
     * Keeps the oldest point the reader reached in the last 48 hours for every pipeline.
     * Both columns change when no point is stored, the stored seen time is older than
     * 48 hours or in the future, or the new point is as deep or deeper. Otherwise neither
     * column changes.
     */
    @Query(
        """
        UPDATE pipelines SET
          deepest_at = :sortAt,
          deepest_seen_at = :seenAt
        WHERE id IN (:pipelineIds)
          AND (
            deepest_at IS NULL
            OR deepest_seen_at IS NULL
            OR deepest_seen_at < :seenAt - 172800000
            OR deepest_seen_at > :seenAt
            OR :sortAt <= deepest_at
          )
        """
    )
    suspend fun recordDeepestAll(pipelineIds: List<String>, sortAt: Long, seenAt: Long): Int
}

/** Publisher host pauses and the daily history-request count. */
@Dao
interface HostStateDao {
    @Query("SELECT * FROM host_state WHERE host = :host")
    suspend fun byHost(host: String): HostStateEntity?

    @Query("SELECT * FROM host_state ORDER BY host")
    fun observeAll(): Flow<List<HostStateEntity>>

    @Upsert
    suspend fun save(state: HostStateEntity)

    @Query("DELETE FROM host_state WHERE host = :host")
    suspend fun delete(host: String)

    /**
     * Counts one history request for [day], starting again when the stored day differs.
     * Returns the number of rows changed; the caller inserts the row when it is missing.
     */
    @Query(
        """
        UPDATE host_state SET
          history_requests = CASE WHEN day = :day THEN history_requests + 1 ELSE 1 END,
          day = :day
        WHERE host = :host
        """
    )
    suspend fun countHistoryRequest(host: String, day: Int): Int

    @Query("UPDATE host_state SET paused_until = :until WHERE host = :host")
    suspend fun pause(host: String, until: Long): Int
}

/** The last robots.txt answer for each host. */
@Dao
interface RobotsDao {
    @Query("SELECT * FROM robots WHERE host = :host")
    suspend fun byHost(host: String): RobotsEntity?

    @Upsert
    suspend fun save(robots: RobotsEntity)

    @Query("DELETE FROM robots WHERE host = :host")
    suspend fun delete(host: String)
}
