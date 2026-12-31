package xyz.navinda.ceylonnews.ingest.recipe

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/**
 * The signed envelope the app reads: shared tables, one entry per pipeline, and the
 * sources that were removed or renamed.
 */
@Serializable
data class Bundle(
    val format: Int = 1,
    val version: Int,
    @SerialName("published_at")
    val publishedAt: String,
    @SerialName("key_id")
    val keyId: String,
    @SerialName("update_urls")
    val updateUrls: List<String>? = null,
    val policy: BundlePolicy,
    val tables: Map<String, JsonObject> = emptyMap(),
    val pipelines: List<PipelineEntry>,
    val retired: List<RetiredSource> = emptyList()
)

/**
 * Limits the owner may lower but never raise. The app's own limits still apply.
 */
@Serializable
data class BundlePolicy(
    @SerialName("min_refresh_minutes")
    val minRefreshMinutes: Int,
    val prefetch: Boolean,
    @SerialName("history_per_day")
    val historyPerDay: Int
)

/**
 * One source in one language. A bundle reader decodes this type for each pipeline
 * separately, so one bad pipeline cannot break the others.
 */
@Serializable
data class PipelineEntry(
    val id: String,
    val source: SourceInfo,
    val language: String,
    val state: PipelineState,
    val reason: String? = null,
    val recipes: List<RecipeRevision>
)

@Serializable
data class SourceInfo(val id: String, val name: String, val homepage: String)

@Serializable
enum class PipelineState {
    @SerialName("active")
    ACTIVE,

    /** Stops fetching but keeps stories, coverage and the reader's selection. */
    @SerialName("paused")
    PAUSED
}

/** One finished recipe as the app receives it, newest engine first. */
@Serializable
data class RecipeRevision(
    @SerialName("min_engine")
    val minEngine: Int,
    val hashes: RecipeHashes,
    val recipe: Recipe
)

/** The four hashes the app compares to see what a new bundle changes. */
@Serializable
data class RecipeHashes(
    val card: String,
    val latest: String,
    val history: String,
    val article: String
)

/** A source that was removed or renamed. */
@Serializable
data class RetiredSource(
    val id: String,
    @SerialName("replaced_by")
    val replacedBy: String? = null
)
