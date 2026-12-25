package xyz.navinda.ceylonnews.ingest.recipe

import kotlinx.serialization.json.JsonElement

/**
 * The envelope fields a reader checks before it looks at any pipeline. Tables stay
 * raw here, so a table that is not an object can be refused for the pipelines that
 * name it without losing the others.
 */
data class BundleEnvelope(
    val format: Int,
    val version: Int,
    val publishedAt: String,
    val keyId: String,
    val updateUrls: List<String>?,
    val policy: BundlePolicy,
    val tables: Map<String, JsonElement>,
    val pipelineIds: List<String>,
    val retired: List<RetiredSource>
)
