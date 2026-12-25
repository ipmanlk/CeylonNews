package xyz.navinda.ceylonnews.ingest.recipe

import java.time.Instant
import kotlinx.serialization.json.JsonObject

/**
 * The checks a whole bundle must pass. A broken pipeline is reported by its own id,
 * so a reader can drop that pipeline and keep every other one.
 */
object BundleRules {
    const val MAX_PIPELINES = 200
    const val MAX_BYTES = 2 * 1024 * 1024

    /** Problems in one decoded bundle. `sizeBytes` is its size on disk when known. */
    fun problems(bundle: Bundle, sizeBytes: Int? = null): List<RecipeProblem> {
        val check = Check(bundle, sizeBytes)
        check.run()
        return check.problems
    }

    /** Problems in one bundle written as JSON; a bundle that will not decode is itself a problem. */
    fun problems(text: String): List<RecipeProblem> {
        val size = text.toByteArray(Charsets.UTF_8).size
        val bundle = try {
            RecipeJson.format.decodeFromString(Bundle.serializer(), text)
        } catch (error: Exception) {
            val detail = error.message?.lineSequence()?.firstOrNull()?.takeIf { it.isNotBlank() }
                ?: "the decoder gave no reason"
            return listOf(RecipeProblem("bundle", "", "does not fit the bundle schema: $detail"))
        }
        return problems(bundle, size)
    }

    private class Check(private val bundle: Bundle, private val sizeBytes: Int?) {
        val problems = mutableListOf<RecipeProblem>()
        private val context: RecipeContext

        init {
            val names = RecipeDefaults.PHRASE_LISTS.toMutableSet()
            bundle.tables.values.forEach { table ->
                (table["phrases"] as? JsonObject)?.keys?.let(names::addAll)
            }
            context = RecipeContext(names)
        }

        fun run() {
            envelope()
            tables()
            pipelines()
            retired()
        }

        private fun bad(path: String, message: String) {
            problems += RecipeProblem("bundle", path, message)
        }

        private fun envelope() {
            if (bundle.format != 1) bad("format", "format must be 1")
            if (bundle.version < 1) bad("version", "version must be positive")
            if (bundle.keyId.isBlank()) bad("key_id", "key_id must name the signing key")
            if (runCatching { Instant.parse(bundle.publishedAt) }.isFailure) {
                bad("published_at", "published_at must be an ISO-8601 instant")
            }
            if (sizeBytes != null && sizeBytes > MAX_BYTES) {
                bad("", "the bundle is larger than 2 MB")
            }
            val policy = bundle.policy
            if (policy.minRefreshMinutes < MIN_REFRESH_MINUTES) {
                bad(
                    "policy.min_refresh_minutes",
                    "a bundle cannot refresh more often than 30 minutes"
                )
            }
            if (policy.historyPerDay < 0 || policy.historyPerDay > HISTORY_PER_DAY) {
                bad("policy.history_per_day", "history_per_day is 0 to 60")
            }
        }

        private fun tables() {
            bundle.tables.forEach { (key, _) ->
                if (key.isBlank()) bad("tables", "a table needs a name")
            }
        }

        private fun pipelines() {
            if (bundle.pipelines.isEmpty()) {
                bad("pipelines", "a bundle needs at least one pipeline")
            }
            if (bundle.pipelines.size > MAX_PIPELINES) {
                bad("pipelines", "a bundle holds at most $MAX_PIPELINES pipelines")
            }
            val seen = mutableSetOf<String>()
            bundle.pipelines.forEachIndexed { index, entry ->
                if (!seen.add(entry.id)) {
                    bad("pipelines[$index].id", "pipeline id ${entry.id} appears twice")
                    return@forEachIndexed
                }
                pipeline(index, entry)
            }
        }

        private fun pipeline(index: Int, entry: PipelineEntry) {
            val path = "pipelines[$index]"
            val parts = entry.id.split('/')
            if (parts.size != 2 || parts.any(String::isEmpty)) {
                bad("$path.id", "a pipeline id is publisher/language")
            } else {
                if (parts[1] != entry.language) {
                    bad("$path.language", "the language does not match the pipeline id")
                }
                if (parts[0] != entry.source.id) {
                    bad("$path.source.id", "the source id does not match the pipeline id")
                }
            }
            if (entry.state == PipelineState.PAUSED && entry.reason.isNullOrBlank()) {
                bad("$path.reason", "a paused pipeline needs a reason")
            }
            if (entry.recipes.isEmpty()) {
                bad("$path.recipes", "a pipeline needs at least one recipe")
            }
            var previous = Int.MAX_VALUE
            entry.recipes.forEachIndexed { revision, recipe ->
                val revisionPath = "$path.recipes[$revision]"
                if (recipe.minEngine < 1) {
                    bad("$revisionPath.min_engine", "min_engine must be positive")
                }
                if (recipe.minEngine >= previous) {
                    bad(
                        "$revisionPath.min_engine",
                        "older recipes come newest engine first and need a lower level"
                    )
                }
                previous = recipe.minEngine
                if (recipe.hashes.card.isBlank() || recipe.hashes.latest.isBlank() ||
                    recipe.hashes.history.isBlank() || recipe.hashes.article.isBlank()
                ) {
                    bad("$revisionPath.hashes", "every hash must be filled")
                }
                if (recipe.recipe.words !in bundle.tables) {
                    bad(
                        "$revisionPath.recipe.words",
                        "the word table ${recipe.recipe.words} is not in the bundle"
                    )
                }
                problems += RecipeRules.problems(entry.id, recipe.recipe, context)
            }
        }

        private fun retired() {
            val seen = mutableSetOf<String>()
            bundle.retired.forEachIndexed { index, entry ->
                val path = "retired[$index]"
                if (entry.id.isBlank()) {
                    bad("$path.id", "a retired source needs an id")
                } else if (!seen.add(entry.id)) {
                    bad("$path.id", "retired id ${entry.id} appears twice")
                }
                if (entry.replacedBy != null) {
                    if (entry.replacedBy.isBlank()) {
                        bad("$path.replaced_by", "replaced_by must name a source")
                    } else if (entry.replacedBy == entry.id) {
                        bad("$path.replaced_by", "a source cannot replace itself")
                    }
                }
            }
        }
    }

    private const val MIN_REFRESH_MINUTES = 30
    private const val HISTORY_PER_DAY = 60
}
