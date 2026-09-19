package xyz.navinda.ceylonnews.data.db

import androidx.paging.PagingSource
import androidx.room3.Dao
import androidx.room3.DaoReturnTypeConverters
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import androidx.room3.paging.PagingSourceDaoReturnTypeConverter
import xyz.navinda.ceylonnews.data.db.entity.SearchResultEntity

/** The stored order of one search's results. */
@Dao
@DaoReturnTypeConverters(PagingSourceDaoReturnTypeConverter::class)
interface SearchDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(results: List<SearchResultEntity>)

    @Query("DELETE FROM search_results WHERE list_key = :listKey")
    suspend fun clear(listKey: String)

    @Query("DELETE FROM search_results")
    suspend fun clearAll()

    @Query("SELECT COUNT(*) FROM search_results WHERE list_key = :listKey")
    suspend fun count(listKey: String): Int

    @Query("SELECT article_id FROM search_results WHERE list_key = :listKey ORDER BY position")
    suspend fun articleIds(listKey: String): List<String>

    @Query(
        """
        SELECT a.*, r.snippet AS snippet FROM articles a
        INNER JOIN search_results r ON a.id = r.article_id
        WHERE r.list_key = :listKey
        ORDER BY r.position
        """
    )
    fun paging(listKey: String): PagingSource<Int, SearchResultItem>
}
