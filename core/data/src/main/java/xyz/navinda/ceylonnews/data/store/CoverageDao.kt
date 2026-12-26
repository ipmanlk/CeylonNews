package xyz.navinda.ceylonnews.data.store

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.Query
import androidx.room3.Update
import androidx.room3.withWriteTransaction
import xyz.navinda.ceylonnews.ingest.timeline.CoverageRange
import xyz.navinda.ceylonnews.ingest.timeline.ListCoverage

/** Coverage rows, newest range first within each list. */
@Dao
interface CoverageDao {
    @Query(
        "SELECT * FROM coverage WHERE pipeline_id = :pipelineId " +
            "ORDER BY list_id ASC, newest_at DESC"
    )
    suspend fun rowsForPipeline(pipelineId: String): List<CoverageEntity>

    @Query(
        "SELECT * FROM coverage WHERE pipeline_id = :pipelineId AND list_id = :listId " +
            "ORDER BY newest_at DESC"
    )
    suspend fun rowsForList(pipelineId: String, listId: String): List<CoverageEntity>

    @Query(
        "SELECT COUNT(*) FROM coverage WHERE pipeline_id = :pipelineId AND list_id = :listId"
    )
    suspend fun rangeCount(pipelineId: String, listId: String): Int

    @Query(
        "SELECT MAX(newest_at) FROM coverage WHERE pipeline_id = :pipelineId AND list_id = :listId"
    )
    suspend fun newestAt(pipelineId: String, listId: String): Long?

    @Query(
        "SELECT MAX(updated_at) FROM coverage WHERE pipeline_id = :pipelineId AND list_id = :listId"
    )
    suspend fun updatedAt(pipelineId: String, listId: String): Long?

    @Insert
    suspend fun insert(range: CoverageEntity): Long

    @Update
    suspend fun update(range: CoverageEntity): Int

    @Query("DELETE FROM coverage WHERE id = :id")
    suspend fun deleteById(id: Long): Int

    @Query("DELETE FROM coverage WHERE pipeline_id = :pipelineId AND list_id = :listId")
    suspend fun deleteList(pipelineId: String, listId: String): Int

    @Query("DELETE FROM coverage WHERE pipeline_id = :pipelineId")
    suspend fun deletePipeline(pipelineId: String): Int

    /** Removes ranges that sit entirely below [edge], which cleanup can no longer vouch for. */
    @Query("DELETE FROM coverage WHERE pipeline_id = :pipelineId AND newest_at <= :edge")
    suspend fun deleteBelow(pipelineId: String, edge: Long): Int

    /** Every pipeline that still claims coverage, so a restore can find unknown ones. */
    @Query("SELECT DISTINCT pipeline_id FROM coverage ORDER BY pipeline_id")
    suspend fun pipelineIds(): List<String>

    /** A range that lost its oldest stories can no longer claim the publisher has ended. */
    @Query("UPDATE coverage SET ended = NULL WHERE pipeline_id = :pipelineId")
    suspend fun clearEnded(pipelineId: String): Int
}

/** Reads and writes the complete coverage of a pipeline in list order. */
class CoverageStore(private val database: NewsDatabase) {
    private val coverage = database.coverageDao()

    suspend fun load(pipelineId: String): List<ListCoverage> =
        coverage.rowsForPipeline(pipelineId)
            .groupBy { it.listId }
            .map { (listId, rows) -> coverageOf(listId, rows) }

    suspend fun loadList(pipelineId: String, listId: String): ListCoverage =
        coverageOf(listId, coverage.rowsForList(pipelineId, listId))

    /**
     * Reads the rows into coverage. Rows that no longer form valid coverage come back as
     * a list with no ranges, so the list is simply joined again instead of failing every
     * load.
     */
    private fun coverageOf(listId: String, rows: List<CoverageEntity>): ListCoverage =
        runCatching { ListCoverage(listId, rows.map { it.toCoverageRange() }) }
            .getOrElse { ListCoverage(listId, emptyList()) }

    /**
     * Replaces the stored ranges of one list in one transaction. Ranges are rounded to
     * the stored milliseconds first, and saved places and end evidence travel in the row
     * text, so a later read gets the same value back.
     */
    suspend fun saveList(
        pipelineId: String,
        listId: String,
        ranges: List<CoverageRange>,
        updatedAt: Long
    ) {
        require(ranges.all { it.listId == listId }) { "Ranges must belong to the saved list" }
        val stored = ranges.toStoredRanges()
        database.withWriteTransaction {
            coverage.deleteList(pipelineId, listId)
            stored.forEach { coverage.insert(it.toCoverageEntity(pipelineId, updatedAt)) }
        }
    }
}
