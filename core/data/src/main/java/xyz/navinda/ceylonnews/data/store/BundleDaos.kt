package xyz.navinda.ceylonnews.data.store

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Upsert
import kotlinx.coroutines.flow.Flow

/** The single row of bundle bookkeeping. */
@Dao
interface CatalogStateDao {
    @Query("SELECT * FROM catalog_state LIMIT 1")
    suspend fun read(): CatalogStateEntity?

    @Query("SELECT * FROM catalog_state LIMIT 1")
    fun observe(): Flow<CatalogStateEntity?>

    @Upsert
    suspend fun save(state: CatalogStateEntity)

    @Query("DELETE FROM catalog_state")
    suspend fun clear()

    @Query("UPDATE catalog_state SET etags = NULL")
    suspend fun clearEtags(): Int
}

/** Per-pipeline bundle choice, the last bundle that worked and undo bookkeeping. */
@Dao
interface RecipeStateDao {
    @Query("SELECT * FROM recipe_state WHERE pipeline_id = :pipelineId")
    suspend fun byPipeline(pipelineId: String): RecipeStateEntity?

    @Query("SELECT * FROM recipe_state ORDER BY pipeline_id")
    suspend fun all(): List<RecipeStateEntity>

    @Upsert
    suspend fun save(state: RecipeStateEntity)

    @Upsert
    suspend fun saveAll(states: List<RecipeStateEntity>)

    @Query(
        "UPDATE recipe_state SET active_bundle = :bundle WHERE pipeline_id = :pipelineId"
    )
    suspend fun setActiveBundle(pipelineId: String, bundle: Int): Int

    @Query("UPDATE recipe_state SET good_bundle = :bundle WHERE pipeline_id = :pipelineId")
    suspend fun setGoodBundle(pipelineId: String, bundle: Int): Int

    @Query(
        "UPDATE recipe_state SET recipe_failures = recipe_failures + 1, " +
            "active_bundle = COALESCE(:bundle, active_bundle) WHERE pipeline_id = :pipelineId"
    )
    suspend fun recordFailure(pipelineId: String, bundle: Int?): Int

    @Query("UPDATE recipe_state SET recipe_failures = 0 WHERE pipeline_id = :pipelineId")
    suspend fun clearFailures(pipelineId: String): Int

    @Query("UPDATE recipe_state SET undone_in = :bundle WHERE pipeline_id = :pipelineId")
    suspend fun setUndoneIn(pipelineId: String, bundle: Int): Int

    @Query("SELECT generation FROM recipe_state WHERE pipeline_id = :pipelineId")
    suspend fun generation(pipelineId: String): Long?

    @Query("SELECT recheck_pages FROM recipe_state WHERE pipeline_id = :pipelineId")
    suspend fun recheckPages(pipelineId: String): Int?

    @Query("UPDATE recipe_state SET recheck_pages = :pages WHERE pipeline_id = :pipelineId")
    suspend fun setRecheckPages(pipelineId: String, pages: Int): Int

    @Query("DELETE FROM recipe_state WHERE pipeline_id = :pipelineId")
    suspend fun delete(pipelineId: String)

    /** Moves every pipeline's generation on, so work that began before this cannot save. */
    @Query("UPDATE recipe_state SET generation = generation + 1")
    suspend fun raiseAllGenerations(): Int

    /** Sets one generation floor for every pipeline, used after a reset rebuilt its rows. */
    @Query("UPDATE recipe_state SET generation = :value")
    suspend fun setAllGenerations(value: Long): Int
}
