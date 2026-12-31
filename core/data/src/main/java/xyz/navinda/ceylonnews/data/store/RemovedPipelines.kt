package xyz.navinda.ceylonnews.data.store

import androidx.room3.withWriteTransaction
import xyz.navinda.ceylonnews.data.article.ArticleMaintenance

/** What removing a pipeline the catalog no longer lists deleted. */
internal data class RemovedCleanup(
    val stories: Int,
    val files: Int,
    /** Whether anything at all was removed, so a leftover saved story is not counted twice. */
    val removed: Boolean
)

/**
 * Removes one pipeline the catalog no longer lists. Bookkeeping and coverage go first, then
 * unsaved and unread stories in batches, then the pipeline row and its raw files. Saved and
 * read stories stay, so the reader keeps anything they kept themselves. Cleanup and a
 * restore repair share this, so both drop the same rows in the same order and a kill
 * between steps only repeats a deleted-statement.
 */
internal class RemovedPipelines(
    private val database: NewsDatabase,
    private val maintenance: ArticleMaintenance?
) {
    suspend fun clean(pipelineId: String): RemovedCleanup {
        val hadRow = database.pipelineDao().byId(pipelineId) != null
        val hadRecipe = database.recipeStateDao().byPipeline(pipelineId) != null
        val coverage = database.coverageDao().deletePipeline(pipelineId)
        val attempts = database.fillAttemptDao().deletePipeline(pipelineId)
        val rejected = database.rejectedDao().deletePipeline(pipelineId)
        database.withWriteTransaction {
            database.recipeStateDao().delete(pipelineId)
        }
        val files = mutableListOf<String>()
        var stories = 0
        val candidates = database.articleDao().restoreCandidates(pipelineId)
        for (chunk in candidates.chunked(DELETE_BATCH)) {
            database.withWriteTransaction {
                files += database.articleContentDao().rawFilesForRows(chunk)
                database.articleSearchDao().deleteRows(chunk)
                stories += database.articleDao().deleteRows(chunk)
            }
        }
        database.withWriteTransaction { database.pipelineDao().delete(pipelineId) }
        maintenance?.deleteRawFiles(files)
        val removed = hadRow || hadRecipe || coverage > 0 || attempts > 0 || rejected > 0 ||
            stories > 0 || files.isNotEmpty()
        return RemovedCleanup(stories, files.size, removed)
    }

    private companion object {
        const val DELETE_BATCH = 400
    }
}
