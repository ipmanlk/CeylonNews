package xyz.navinda.ceylonnews.data.db

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import androidx.room3.Transaction
import androidx.room3.Update
import xyz.navinda.ceylonnews.data.db.entity.SourceQuotaEntity

/** Reserves the daily archive attempt budget for a publisher. */
@Dao
interface SourceQuotaDao {
    @Query("SELECT * FROM source_quota WHERE source_id = :sourceId")
    suspend fun get(sourceId: String): SourceQuotaEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun write(quota: SourceQuotaEntity)

    @Update
    suspend fun update(quota: SourceQuotaEntity)

    @Query("DELETE FROM source_quota WHERE source_id = :sourceId")
    suspend fun delete(sourceId: String)

    @Query("DELETE FROM source_quota WHERE source_id NOT IN (:sourceIds)")
    suspend fun deleteMissing(sourceIds: List<String>)

    /**
     * Takes one attempt for [sourceId] on [day], resetting the counter when the
     * day rolls over. Returns false when the daily cap is already spent.
     */
    @Transaction
    suspend fun tryReserve(sourceId: String, day: Int, limit: Int): Boolean {
        val current = get(sourceId)
        if (current == null) {
            write(SourceQuotaEntity(sourceId, day, 1))
            return true
        }
        if (current.day != day) {
            update(current.copy(day = day, attempts = 1))
            return true
        }
        if (current.attempts >= limit) return false
        update(current.copy(attempts = current.attempts + 1))
        return true
    }
}
