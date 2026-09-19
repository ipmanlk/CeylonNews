package xyz.navinda.ceylonnews.data.db

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import xyz.navinda.ceylonnews.data.db.entity.RemoteKeyEntity

/** The cursor bookkeeping that lets each list resume its own pagination. */
@Dao
interface RemoteKeyDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(keys: List<RemoteKeyEntity>)

    @Query(
        """
        SELECT next_cursor FROM remote_keys
        WHERE list_key = :listKey
        ORDER BY rowid DESC LIMIT 1
        """
    )
    suspend fun nextCursor(listKey: String): String?

    @Query("DELETE FROM remote_keys WHERE list_key = :listKey")
    suspend fun clearList(listKey: String)

    @Query("DELETE FROM remote_keys")
    suspend fun clearAll()
}
