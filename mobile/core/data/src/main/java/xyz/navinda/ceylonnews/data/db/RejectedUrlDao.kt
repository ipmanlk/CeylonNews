package xyz.navinda.ceylonnews.data.db

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import xyz.navinda.ceylonnews.data.db.entity.RejectedUrlEntity

/** Avoids repeating expensive extraction for recently rejected pages. */
@Dao
interface RejectedUrlDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun reject(row: RejectedUrlEntity)

    @Query(
        "SELECT EXISTS(SELECT 1 FROM rejected_urls " +
            "WHERE normalized_url = :url AND expires_at > :now)"
    )
    suspend fun isRejected(url: String, now: Long): Boolean

    @Query(
        "SELECT reason AS name, COUNT(*) AS total FROM rejected_urls " +
            "WHERE expires_at > :now GROUP BY reason ORDER BY total DESC"
    )
    suspend fun diagnosticReasonCounts(now: Long): List<DiagnosticCount>

    @Query("DELETE FROM rejected_urls WHERE expires_at <= :now")
    suspend fun pruneExpired(now: Long): Int
}
