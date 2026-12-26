package xyz.navinda.ceylonnews.data.store

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import androidx.room3.Upsert

/** Stories the recipe turned away, by key, with the rule that rejected them. */
@Dao
interface RejectedDao {
    @Query("SELECT * FROM rejected WHERE key = :key")
    suspend fun byKey(key: String): RejectedEntity?

    @Query("SELECT * FROM rejected WHERE pipeline_id = :pipelineId ORDER BY key")
    suspend fun rowsFor(pipelineId: String): List<RejectedEntity>

    @Query("SELECT key FROM rejected WHERE key IN (:keys)")
    suspend fun presentKeys(keys: List<String>): List<String>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnoring(rejected: RejectedEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveAll(rows: List<RejectedEntity>)

    @Upsert
    suspend fun save(rejected: RejectedEntity)

    @Query("DELETE FROM rejected WHERE key = :key")
    suspend fun delete(key: String): Int

    @Query("DELETE FROM rejected WHERE key IN (:keys)")
    suspend fun deleteKeys(keys: List<String>): Int

    @Query("DELETE FROM rejected WHERE pipeline_id = :pipelineId")
    suspend fun deletePipeline(pipelineId: String): Int

    @Query(
        "SELECT MIN(sort_at) FROM rejected WHERE pipeline_id = :pipelineId AND sort_at IS NOT NULL"
    )
    suspend fun oldestSortAt(pipelineId: String): Long?

    @Query("DELETE FROM rejected WHERE expires_at IS NOT NULL AND expires_at <= :before")
    suspend fun deleteExpired(before: Long): Int

    /** Drops rejections made under an older rule, giving those stories another chance. */
    @Query(
        "DELETE FROM rejected WHERE pipeline_id = :pipelineId AND rule_hash IS NOT :ruleHash"
    )
    suspend fun deleteOtherRules(pipelineId: String, ruleHash: String?): Int
}
