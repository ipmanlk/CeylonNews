package xyz.navinda.ceylonnews.data.store

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey

/**
 * One pipeline: a source and language pair with its recipe hashes, validators and
 * refresh health. `deepest_at` is the oldest story the reader scrolled to in the last
 * 48 hours, so cleanup never removes anything the reader is still reading through.
 */
@Entity(tableName = "pipelines")
data class PipelineEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "source_id")
    val sourceId: String? = null,
    @ColumnInfo(name = "language")
    val language: String? = null,
    @ColumnInfo(name = "latest_hash")
    val latestHash: String? = null,
    @ColumnInfo(name = "history_hash")
    val historyHash: String? = null,
    @ColumnInfo(name = "article_hash")
    val articleHash: String? = null,
    @ColumnInfo(name = "card_hash")
    val cardHash: String? = null,
    @ColumnInfo(name = "etag")
    val etag: String? = null,
    @ColumnInfo(name = "last_modified")
    val lastModified: String? = null,
    @ColumnInfo(name = "next_due_at")
    val nextDueAt: Long? = null,
    @ColumnInfo(name = "last_checked_at")
    val lastCheckedAt: Long? = null,
    @ColumnInfo(name = "last_ok_at")
    val lastOkAt: Long? = null,
    @ColumnInfo(name = "failures")
    val failures: Int = 0,
    @ColumnInfo(name = "failure_kind")
    val failureKind: String? = null,
    @ColumnInfo(name = "paused_until")
    val pausedUntil: Long? = null,
    @ColumnInfo(name = "first_ok_at")
    val firstOkAt: Long? = null,
    @ColumnInfo(name = "announced_to")
    val announcedTo: Long? = null,
    @ColumnInfo(name = "deepest_at")
    val deepestAt: Long? = null,
    @ColumnInfo(name = "deepest_seen_at")
    val deepestSeenAt: Long? = null
)

/** The one row of bundle bookkeeping: versions, per-address validators and the last check. */
@Entity(tableName = "catalog_state")
data class CatalogStateEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: Int = SINGLE_ROW,
    @ColumnInfo(name = "highest_seen")
    val highestSeen: Int? = null,
    @ColumnInfo(name = "downloaded")
    val downloaded: Int? = null,
    @ColumnInfo(name = "etags")
    val etags: String? = null,
    @ColumnInfo(name = "checked_at")
    val checkedAt: Long? = null,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long? = null,
    @ColumnInfo(name = "last_error")
    val lastError: String? = null
) {
    companion object {
        const val SINGLE_ROW = 0
    }
}

/** Which bundle each pipeline runs, which one last worked, and an undone bundle. */
@Entity(tableName = "recipe_state")
data class RecipeStateEntity(
    @PrimaryKey
    @ColumnInfo(name = "pipeline_id")
    val pipelineId: String,
    @ColumnInfo(name = "active_bundle")
    val activeBundle: Int? = null,
    @ColumnInfo(name = "good_bundle")
    val goodBundle: Int? = null,
    @ColumnInfo(name = "recipe_failures")
    val recipeFailures: Int = 0,
    @ColumnInfo(name = "undone_in")
    val undoneIn: Int? = null,
    /** Moves whenever the recipe this pipeline runs changes, so old work cannot save. */
    @ColumnInfo(name = "generation", defaultValue = "0")
    val generation: Long = 0,
    /** Older pages a recheck still owes after a recipe change. */
    @ColumnInfo(name = "recheck_pages", defaultValue = "0")
    val recheckPages: Int = 0
)

/**
 * One complete stretch of a list. [cursor] and [end] hold the JSON written by
 * [xyz.navinda.ceylonnews.ingest.timeline.Cursor] and
 * [xyz.navinda.ceylonnews.ingest.timeline.EndEvidence], so a saved place is restored
 * exactly as it was recorded.
 */
@Entity(
    tableName = "coverage",
    indices = [Index(value = ["pipeline_id", "list_id", "newest_at"])]
)
data class CoverageEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "id")
    val id: Long = 0,
    @ColumnInfo(name = "pipeline_id")
    val pipelineId: String,
    @ColumnInfo(name = "list_id")
    val listId: String,
    @ColumnInfo(name = "newest_at")
    val newestAt: Long,
    @ColumnInfo(name = "oldest_at")
    val oldestAt: Long,
    @ColumnInfo(name = "cursor")
    val cursor: String? = null,
    @ColumnInfo(name = "ended")
    val ended: String? = null,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long
)

/**
 * A story the recipe turned away. A changed recipe gives it another chance, which is
 * why the rule hash is kept, and the row expires so old rejections do not pile up.
 */
@Entity(
    tableName = "rejected",
    indices = [Index(value = ["pipeline_id"]), Index(value = ["expires_at"])]
)
data class RejectedEntity(
    @PrimaryKey
    @ColumnInfo(name = "key")
    val key: String,
    @ColumnInfo(name = "pipeline_id")
    val pipelineId: String? = null,
    @ColumnInfo(name = "reason")
    val reason: String? = null,
    @ColumnInfo(name = "rule_hash")
    val ruleHash: String? = null,
    @ColumnInfo(name = "sort_at")
    val sortAt: Long? = null,
    @ColumnInfo(name = "expires_at")
    val expiresAt: Long? = null
)
