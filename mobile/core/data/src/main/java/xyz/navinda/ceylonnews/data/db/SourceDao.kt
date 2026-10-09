package xyz.navinda.ceylonnews.data.db

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import androidx.room3.Transaction
import kotlinx.coroutines.flow.Flow
import xyz.navinda.ceylonnews.data.db.entity.SourceEntity

/** The cached source list that fills the filter row and prunes saved filters. */
@Dao
interface SourceDao {
    @Query("SELECT * FROM sources ORDER BY name")
    fun observeAll(): Flow<List<SourceEntity>>

    @Query("SELECT * FROM sources ORDER BY name")
    suspend fun all(): List<SourceEntity>

    @Query("SELECT MAX(fetched_at) FROM sources")
    suspend fun latestFetchedAt(): Long?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(sources: List<SourceEntity>)

    @Query("DELETE FROM sources")
    suspend fun deleteAll()

    @Transaction
    suspend fun replaceAll(sources: List<SourceEntity>) {
        deleteAll()
        upsertAll(sources)
    }
}
