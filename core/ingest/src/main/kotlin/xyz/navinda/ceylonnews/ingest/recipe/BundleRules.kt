package xyz.navinda.ceylonnews.ingest.recipe

import java.time.Instant
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * The checks a whole bundle must pass. A broken pipeline is reported by its own id,
 * so a reader can drop that pipeline and keep every other one.
 */
object BundleRules {
    const val MAX_PIPELINES = 200
    const val MAX_BYTES = 2 * 1024 * 1024

    /** Problems in one decoded bundle. `sizeBytes` is its size on disk when known. */
    fun problems(bundle: Bundle, sizeBytes: Int? = null): List<RecipeProblem> {
        val envelope = BundleEnvelope(
            format = bundle.format,
            version = bundle.version,
            publishedAt = bundle.publishedAt,
            keyId = bundle.keyId,
            updateUrls = bundle.updateUrls,
            policy = bundle.policy,
            tables = bundle.tables,
            pipelineIds = bundle.pipelines.map { it.id },
            retired = bundle.retired
        )
        val problems = envelopeProblems(envelope, sizeBytes).toMutableList()
        val tableProblems = tableProblems(bundle.tables)
        problems += sharedTableProblems(bundle.tables)
        problems += recommendedPipelineProblems(bundle)
        problems += duplicatePipelineProblems(envelope.pipelineIds).values
        bundle.pipelines.forEachIndexed { index, entry ->
            problems += pipelineProblems(
                index = index,
                id = entry.id,
                sourceId = entry.source.id,
                language = entry.language,
                state = entry.state,
                reason = entry.reason,
                revisionCount = entry.recipes.size
            )
            var previous = Int.MAX_VALUE
            entry.recipes.forEachIndexed { revision, value ->
                val path = "pipelines[$index].recipes[$revision]"
                problems += revisionProblems(
                    pipeline = entry.id,
                    path = path,
                    previousMinEngine = previous,
                    revision = value,
                    tables = bundle.tables,
                    context = contextFor(bundle.tables, value.recipe.words)
                )
                problems += tableProblemsFor(
                    pipeline = entry.id,
                    path = path,
                    words = value.recipe.words,
                    tableProblems = tableProblems
                )
                previous = value.minEngine
            }
        }
        problems += retiredProblems(bundle.retired)
        return problems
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

    /** Problems in the envelope alone, for a reader that decodes pipelines one by one. */
    fun envelopeProblems(envelope: BundleEnvelope, sizeBytes: Int? = null): List<RecipeProblem> {
        val problems = mutableListOf<RecipeProblem>()
        fun bad(path: String, message: String) {
            problems += RecipeProblem("bundle", path, message)
        }

        if (envelope.format != 1) bad("format", "format must be 1")
        if (envelope.version < 1) bad("version", "version must be positive")
        if (envelope.keyId.isBlank()) bad("key_id", "key_id must name the signing key")
        if (runCatching { Instant.parse(envelope.publishedAt) }.isFailure) {
            bad("published_at", "published_at must be an ISO-8601 instant")
        }
        if (sizeBytes != null && sizeBytes > MAX_BYTES) {
            bad("", "the bundle is larger than 2 MB")
        }
        val policy = envelope.policy
        if (policy.minRefreshMinutes < MIN_REFRESH_MINUTES) {
            bad(
                "policy.min_refresh_minutes",
                "a bundle cannot refresh more often than 30 minutes"
            )
        }
        if (policy.historyPerDay < 0 || policy.historyPerDay > HISTORY_PER_DAY) {
            bad("policy.history_per_day", "history_per_day is 0 to 60")
        }
        envelope.tables.forEach { (key, _) ->
            if (key.isBlank()) bad("tables", "a table needs a name")
        }
        if (envelope.pipelineIds.isEmpty()) {
            bad("pipelines", "a bundle needs at least one pipeline")
        }
        if (envelope.pipelineIds.size > MAX_PIPELINES) {
            bad("pipelines", "a bundle holds at most $MAX_PIPELINES pipelines")
        }
        return problems
    }

    /** The problem for each pipeline whose id repeats an earlier one. */
    fun duplicatePipelineProblems(pipelineIds: List<String>): Map<Int, RecipeProblem> {
        val seen = mutableSetOf<String>()
        val problems = mutableMapOf<Int, RecipeProblem>()
        pipelineIds.forEachIndexed { index, id ->
            if (!seen.add(id)) {
                problems[index] = RecipeProblem(
                    "bundle",
                    "pipelines[$index].id",
                    "pipeline id $id appears twice"
                )
            }
        }
        return problems
    }

    /** Problems in one pipeline's own fields, without looking at its recipes. */
    fun pipelineProblems(
        index: Int,
        id: String,
        sourceId: String,
        language: String,
        state: PipelineState,
        reason: String?,
        revisionCount: Int
    ): List<RecipeProblem> {
        val problems = mutableListOf<RecipeProblem>()
        fun bad(path: String, message: String) {
            problems += RecipeProblem(id, "pipelines[$index].$path", message)
        }

        val parts = id.split('/')
        if (parts.size != 2 || parts.any(String::isEmpty)) {
            bad("id", "a pipeline id is publisher/language")
        } else {
            if (parts[1] != language) bad("language", "the language does not match the pipeline id")
            if (parts[0] !=
                sourceId
            ) {
                bad("source.id", "the source id does not match the pipeline id")
            }
        }
        if (state == PipelineState.PAUSED && reason.isNullOrBlank()) {
            bad("reason", "a paused pipeline needs a reason")
        }
        if (revisionCount == 0) bad("recipes", "a pipeline needs at least one recipe")
        return problems
    }

    /** Problems in every word table, computed once and keyed by the table's name. */
    fun tableProblems(tables: Map<String, JsonElement>): Map<String, List<RecipeProblem>> =
        tables.filterKeys { it !in BundleTables.SPECIAL }
            .mapValues { (name, value) -> WordTableRules.problems(name, value) }
            .filterValues { it.isNotEmpty() }

    /** Problems in the shared tables that are not word tables, reported for the bundle. */
    fun sharedTableProblems(tables: Map<String, JsonElement>): List<RecipeProblem> =
        tables.entries
            .filter { (name, _) -> name in BundleTables.SPECIAL }
            .sortedBy { it.key }
            .flatMap { (name, value) -> SharedTableRules.problems(name, value) }

    /** The recommendations and pipeline languages must agree in a source bundle. */
    fun recommendedPipelineProblems(bundle: Bundle): List<RecipeProblem> {
        val table = bundle.tables[BundleTables.RECOMMENDED] ?: return emptyList()
        val pipelineIdsByLanguage = bundle.pipelines
            .groupBy(PipelineEntry::language)
            .mapValues { (_, pipelines) -> pipelines.map { it.source.id }.toSet() }
        val problems = mutableListOf<RecipeProblem>()
        for ((language, ids) in pipelineIdsByLanguage) {
            if (language !in table) {
                problems += RecipeProblem(
                    "bundle",
                    "tables/${BundleTables.RECOMMENDED}/$language",
                    "$language has pipelines but no recommended publisher list"
                )
            }
        }
        for ((language, value) in table) {
            val ids = (value as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                .orEmpty()
            val pipelineIds = pipelineIdsByLanguage[language].orEmpty()
            for (id in ids) {
                if (id !in pipelineIds) {
                    problems += RecipeProblem(
                        "bundle",
                        "tables/${BundleTables.RECOMMENDED}/$language",
                        "$id has no $language pipeline in this bundle"
                    )
                }
            }
        }
        return problems
    }

    /** A table's problems restated for the pipeline revision that names it. */
    fun tableProblemsFor(
        pipeline: String,
        path: String,
        words: String,
        tableProblems: Map<String, List<RecipeProblem>>
    ): List<RecipeProblem> = tableProblems[words].orEmpty().map { problem ->
        RecipeProblem(pipeline, "$path.recipe.words", problem.message)
    }

    /**
     * Problems in one revision. `previousMinEngine` is the level of the revision above
     * it, so the first entry in a pipeline uses [Int.MAX_VALUE].
     */
    fun revisionProblems(
        pipeline: String,
        path: String,
        previousMinEngine: Int,
        revision: RecipeRevision,
        tables: Map<String, JsonElement>,
        context: RecipeContext
    ): List<RecipeProblem> {
        val problems = mutableListOf<RecipeProblem>()
        fun bad(field: String, message: String) {
            problems += RecipeProblem(pipeline, "$path.$field", message)
        }

        if (revision.minEngine < 1) bad("min_engine", "min_engine must be positive")
        if (revision.minEngine >= previousMinEngine) {
            bad(
                "min_engine",
                "older recipes come newest engine first and need a lower level"
            )
        }
        if (revision.hashes.card.isBlank() || revision.hashes.latest.isBlank() ||
            revision.hashes.history.isBlank() || revision.hashes.article.isBlank()
        ) {
            bad("hashes", "every hash must be filled")
        }
        val words = revision.recipe.words
        if (words in BundleTables.SPECIAL) {
            bad("recipe.words", "$words is not a word table")
        } else {
            when (val table = tables[words]) {
                null -> bad(
                    "recipe.words",
                    "the word table $words is not in the bundle"
                )

                !is JsonObject -> bad(
                    "recipe.words",
                    "the word table $words is not an object"
                )

                else -> Unit
            }
        }
        problems += RecipeRules.problems(pipeline, revision.recipe, context)
        return problems
    }

    /** The phrase lists the recipe's own word table adds to the defaults. */
    fun contextFor(tables: Map<String, JsonElement>, words: String): RecipeContext {
        val names = RecipeDefaults.PHRASE_LISTS.toMutableSet()
        val table = tables[words] as? JsonObject
        (table?.get("phrases") as? JsonObject)?.keys?.let(names::addAll)
        return RecipeContext(names)
    }

    /** Problems in the sources that were removed or renamed. */
    fun retiredProblems(retired: List<RetiredSource>): List<RecipeProblem> {
        val seen = mutableSetOf<String>()
        val problems = mutableListOf<RecipeProblem>()
        retired.forEachIndexed { index, entry ->
            val path = "retired[$index]"
            if (entry.id.isBlank()) {
                problems += RecipeProblem("bundle", "$path.id", "a retired source needs an id")
            } else if (!seen.add(entry.id)) {
                problems += RecipeProblem(
                    "bundle",
                    "$path.id",
                    "retired id ${entry.id} appears twice"
                )
            }
            val replacedBy = entry.replacedBy
            if (replacedBy != null) {
                if (replacedBy.isBlank()) {
                    problems += RecipeProblem(
                        "bundle",
                        "$path.replaced_by",
                        "replaced_by must name a source"
                    )
                } else if (replacedBy == entry.id) {
                    problems += RecipeProblem(
                        "bundle",
                        "$path.replaced_by",
                        "a source cannot replace itself"
                    )
                }
            }
        }
        return problems
    }

    private const val MIN_REFRESH_MINUTES = 30
    private const val HISTORY_PER_DAY = 60
}
