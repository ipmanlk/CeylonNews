package xyz.navinda.ceylonnews.data.db

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import androidx.room3.Transaction
import kotlinx.coroutines.flow.Flow
import xyz.navinda.ceylonnews.data.db.entity.SourceStateEntity

/** Stores source leases, validators, schedules and the last refresh outcome. */
@Dao
interface SourceStateDao {
    @Query("SELECT * FROM source_state ORDER BY source_id, language")
    fun observeAll(): Flow<List<SourceStateEntity>>

    @Query("SELECT * FROM source_state ORDER BY source_id, language")
    suspend fun snapshot(): List<SourceStateEntity>

    @Query("SELECT * FROM source_state WHERE source_id = :sourceId AND language = :language")
    suspend fun get(sourceId: String, language: String): SourceStateEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun ensure(state: SourceStateEntity)

    @Query(
        """
        UPDATE source_state
        SET lease_owner = :owner, lease_until = :until
        WHERE source_id = :sourceId AND language = :language
          AND (lease_until IS NULL OR lease_until <= :now OR lease_owner = :owner)
        """
    )
    suspend fun claimIfFree(
        sourceId: String,
        language: String,
        owner: String,
        now: Long,
        until: Long
    ): Int

    @Transaction
    suspend fun tryClaim(
        sourceId: String,
        language: String,
        owner: String,
        now: Long,
        until: Long
    ): Boolean {
        ensure(SourceStateEntity(sourceId = sourceId, language = language))
        return claimIfFree(sourceId, language, owner, now, until) == 1
    }

    @Query(
        """
        UPDATE source_state SET etag = :etag, last_modified = :lastModified,
          next_due_at = :nextDueAt, failure_count = 0, last_success_at = :now,
          last_error = NULL, discovered_count = :discoveredCount,
          accepted_count = :acceptedCount, transfer_bytes = :transferBytes,
          lease_owner = NULL, lease_until = NULL
        WHERE source_id = :sourceId AND language = :language AND lease_owner = :owner
        """
    )
    suspend fun complete(
        sourceId: String,
        language: String,
        owner: String,
        etag: String?,
        lastModified: String?,
        nextDueAt: Long,
        now: Long,
        discoveredCount: Int,
        acceptedCount: Int,
        transferBytes: Long
    ): Int

    @Query(
        """
        UPDATE source_state SET failure_count = failure_count + 1,
          last_error = :error, next_due_at = :nextDueAt,
          lease_owner = NULL, lease_until = NULL
        WHERE source_id = :sourceId AND language = :language AND lease_owner = :owner
        """
    )
    suspend fun fail(
        sourceId: String,
        language: String,
        owner: String,
        error: String,
        nextDueAt: Long
    ): Int

    @Query(
        "UPDATE source_state SET lease_owner = NULL, lease_until = NULL " +
            "WHERE source_id = :sourceId AND language = :language AND lease_owner = :owner"
    )
    suspend fun release(sourceId: String, language: String, owner: String): Int

    @Query(
        """
        UPDATE source_state SET archive_type = :type, archive_config_hash = :configHash,
          depth_cursor_at = NULL, depth_token = NULL, depth_exhausted = 0,
          gap_state = 'none', gap_reason = NULL, gap_target_at = NULL, gap_cursor_token = NULL
        WHERE source_id = :sourceId AND language = :language
        """
    )
    suspend fun resetArchive(sourceId: String, language: String, type: String, configHash: String)

    @Query(
        """
        UPDATE source_state SET depth_cursor_at = :cursorAt, depth_token = :token,
          depth_exhausted = :exhausted, archive_last_run_at = :now,
          archive_failures = 0, archive_empty_pages = :emptyPages
        WHERE source_id = :sourceId AND language = :language
        """
    )
    suspend fun recordDepthPage(
        sourceId: String,
        language: String,
        cursorAt: Long,
        token: String,
        exhausted: Boolean,
        emptyPages: Int,
        now: Long
    )

    @Query(
        """
        UPDATE source_state SET gap_state = :state, gap_reason = :reason,
          gap_target_at = :targetAt, gap_cursor_token = :token,
          gap_stop_urls = :stopUrls, archive_last_run_at = :now
        WHERE source_id = :sourceId AND language = :language
        """
    )
    suspend fun recordGap(
        sourceId: String,
        language: String,
        state: String,
        reason: String?,
        targetAt: Long?,
        token: String?,
        stopUrls: String?,
        now: Long
    )

    @Query(
        """
        UPDATE source_state SET head_urls = :urls, head_newest_at = :newestAt
        WHERE source_id = :sourceId AND language = :language
        """
    )
    suspend fun recordHead(sourceId: String, language: String, urls: String, newestAt: Long)

    @Query(
        "UPDATE source_state SET archive_failures = archive_failures + 1, last_error = :error " +
            "WHERE source_id = :sourceId AND language = :language"
    )
    suspend fun failArchive(sourceId: String, language: String, error: String)

    @Query("DELETE FROM source_state WHERE source_id = :sourceId")
    suspend fun deleteForSource(sourceId: String)

    @Query("DELETE FROM source_state WHERE source_id NOT IN (:sourceIds)")
    suspend fun deleteMissingSources(sourceIds: List<String>)
}
