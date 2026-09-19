package xyz.navinda.ceylonnews.data.db

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import xyz.navinda.ceylonnews.data.db.entity.FeedMetaEntity

/** Freshness and end-of-list state, one row per list. */
@Dao
interface FeedMetaDao {
    @Query("SELECT * FROM feed_meta WHERE list_key = :listKey")
    suspend fun get(listKey: String): FeedMetaEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(meta: FeedMetaEntity)

    @Query("DELETE FROM feed_meta")
    suspend fun clearAll()
}
