package xyz.navinda.ceylonnews.sources

import java.io.File
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.intOrNull
import xyz.navinda.ceylonnews.ingest.recipe.Bundle
import xyz.navinda.ceylonnews.ingest.recipe.BundlePolicy
import xyz.navinda.ceylonnews.ingest.recipe.OutputVersion
import xyz.navinda.ceylonnews.ingest.recipe.PipelineEntry
import xyz.navinda.ceylonnews.ingest.recipe.PipelineState
import xyz.navinda.ceylonnews.ingest.recipe.Recipe
import xyz.navinda.ceylonnews.ingest.recipe.RecipeJson
import xyz.navinda.ceylonnews.ingest.recipe.RecipeRevision
import xyz.navinda.ceylonnews.ingest.recipe.RetiredSource
import xyz.navinda.ceylonnews.ingest.recipe.SourceInfo
import xyz.navinda.ceylonnews.sources.recipe.AuthoringException
import xyz.navinda.ceylonnews.sources.recipe.BundleHashes
import xyz.navinda.ceylonnews.sources.recipe.FinishedRecipe
import xyz.navinda.ceylonnews.sources.recipe.PipelineRef
import xyz.navinda.ceylonnews.sources.recipe.RecipeAuthoring
import xyz.navinda.ceylonnews.sources.recipe.RecipeEngineLevels
import xyz.navinda.ceylonnews.sources.recipe.SharedTables
import xyz.navinda.ceylonnews.sources.recipe.WordTables

/** Builds the signed bundle's JSON from the authoring files. */
internal class BundleBuild(private val sourcesDirectory: File) {
    data class Built(val bundle: Bundle, val text: String, val warnings: List<String>)

    fun build(version: Int, keyId: String, publishedAt: String): Built {
        val authoring = RecipeAuthoring(sourcesDirectory)
        val words = WordTables(sourcesDirectory)
        val validation = BundleValidation(sourcesDirectory)
        val engineLevels = readEngineLevels()
        val tables = sortedMapOf<String, JsonObject>()
        val warnings = mutableListOf<String>()
        val problems = mutableListOf<BundleValidation.Problem>()
        val checkedTables = mutableSetOf<String>()
        problems += validation.publisherProblems()
        for (table in SharedTables(sourcesDirectory).tables()) {
            tables[table.key] = table.bundled
            problems += validation.sharedTableProblems(table)
        }
        val prepared = authoring.pipelines().sortedBy { it.id }.map { ref ->
            val revisions = authoring.buildRevisions(ref.publisherId, ref.language)
            val table = words.forLanguage(ref.language)
            tables[table.key] = table.json
            if (checkedTables.add(ref.language)) {
                problems += validation.wordsProblems(table.json, ref.language)
            }
            revisions.forEach { problems += validation.recipeProblems(it, table.json) }
            val levels = revisions.map { RecipeEngineLevels.minimum(it.recipe) }
            levels.forEachIndexed { index, level ->
                if (index > 0 && level >= levels[index - 1]) {
                    problems += BundleValidation.Problem(
                        ref.id,
                        "",
                        "",
                        "older[${index - 1}] needs engine level $level, " +
                            "not lower than ${levels[index - 1]}"
                    )
                }
            }
            if (levels.isEmpty()) {
                problems += BundleValidation.Problem(ref.id, "", "recipes", "no recipe revisions")
            }
            PreparedPipeline(ref, revisions, table, levels)
        }
        if (problems.isNotEmpty()) {
            throw AuthoringException(
                "source validation failed:\n" + problems.joinToString("\n")
            )
        }
        val entries = prepared.map { preparedPipeline ->
            val ref = preparedPipeline.ref
            val revisions = preparedPipeline.revisions
            val levels = preparedPipeline.levels
            val lowest = levels.min()
            for ((appVersion, appLevel) in engineLevels) {
                if (appLevel < lowest) {
                    warnings += "warning: ${ref.id} needs engine level $lowest; " +
                        "app version $appVersion (level $appLevel) cannot use it"
                }
            }
            val table = preparedPipeline.table
            val recipeRevisions = revisions.mapIndexed { index, finished ->
                RecipeRevision(
                    levels[index],
                    BundleHashes.of(finished.recipe, table.json, OutputVersion.CURRENT),
                    recipeOf(finished.recipe, table.key)
                )
            }
            val first = revisions.first()
            PipelineEntry(
                id = ref.id,
                source = SourceInfo(ref.publisherId, first.sourceName, first.homepage),
                language = ref.language,
                state = stateOf(first.state, ref.id),
                reason = first.reason,
                recipes = recipeRevisions
            )
        }
        val bundle = Bundle(
            version = version,
            publishedAt = publishedAt,
            keyId = keyId,
            updateUrls = readSettings()["update_urls"]?.let(::addresses),
            policy = readPolicy(),
            tables = tables,
            pipelines = entries,
            retired = readRetired()
        )
        val text = json.encodeToString(Bundle.serializer(), bundle) + "\n"
        val bundleProblems = validation.bundleProblems(text)
        if (bundleProblems.isNotEmpty()) {
            throw AuthoringException(
                "bundle validation failed:\n" + bundleProblems.joinToString("\n")
            )
        }
        return Built(bundle, text, warnings)
    }

    private data class PreparedPipeline(
        val ref: PipelineRef,
        val revisions: List<FinishedRecipe>,
        val table: WordTables.Table,
        val levels: List<Int>
    )

    private fun recipeOf(recipe: JsonObject, words: String): Recipe =
        RecipeJson.format.decodeFromJsonElement(Recipe.serializer(), recipe).copy(words = words)

    private fun stateOf(value: String, pipeline: String): PipelineState = when (value) {
        "active" -> PipelineState.ACTIVE
        "paused" -> PipelineState.PAUSED
        else -> throw AuthoringException("pipeline $pipeline: unknown state $value")
    }

    private fun readSettings(): JsonObject = readObject("settings.json", required = true)

    private fun readPolicy(): BundlePolicy {
        val policy = readSettings()["policy"] as? JsonObject ?: JsonObject(emptyMap())
        return BundlePolicy(
            minRefreshMinutes = intOf(policy["min_refresh_minutes"]) ?: 30,
            prefetch = booleanOf(policy["prefetch"]) ?: true,
            historyPerDay = intOf(policy["history_per_day"]) ?: 60
        )
    }

    private fun addresses(value: kotlinx.serialization.json.JsonElement): List<String> {
        val array = value as? JsonArray
            ?: throw AuthoringException("settings.json: update_urls must be a list")
        return array.map { item ->
            (item as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content
                ?: throw AuthoringException("settings.json: update_urls must hold addresses")
        }
    }

    private fun readEngineLevels(): Map<String, Int> {
        val file = sourcesDirectory.resolve("engine-levels.json")
        if (!file.isFile) return emptyMap()
        val versions = readObject("engine-levels.json", required = true)["versions"] as? JsonObject
            ?: throw AuthoringException("engine-levels.json: versions must be an object")
        return versions.mapValues { (version, value) ->
            intOf(value)
                ?: throw AuthoringException("engine-levels.json: version $version needs a level")
        }
    }

    private fun readRetired(): List<RetiredSource> {
        val file = sourcesDirectory.resolve("retired.json")
        if (!file.isFile) return emptyList()
        val array = readJson("retired.json") as? JsonArray
            ?: throw AuthoringException("retired.json: expected a list")
        return array.map { item ->
            val entry = item as? JsonObject
                ?: throw AuthoringException("retired.json: entries must be objects")
            val id = textOf(entry["id"])
                ?: throw AuthoringException("retired.json: entry needs an id")
            RetiredSource(id, textOf(entry["replaced_by"]))
        }.sortedBy { it.id }
    }

    private fun readObject(name: String, required: Boolean): JsonObject {
        val file = sourcesDirectory.resolve(name)
        if (!file.isFile) {
            if (!required) return JsonObject(emptyMap())
            throw AuthoringException("authoring file not found: $name")
        }
        return readJson(name) as? JsonObject
            ?: throw AuthoringException("$name: expected an object")
    }

    private fun readJson(name: String): kotlinx.serialization.json.JsonElement {
        val file = sourcesDirectory.resolve(name)
        return try {
            Json.parseToJsonElement(file.readText(Charsets.UTF_8))
        } catch (error: Exception) {
            throw AuthoringException("$name: not valid JSON: ${error.message}")
        }
    }

    private fun intOf(value: kotlinx.serialization.json.JsonElement?): Int? =
        (value as? JsonPrimitive)?.intOrNull

    private fun booleanOf(value: kotlinx.serialization.json.JsonElement?): Boolean? =
        (value as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull()

    private fun textOf(value: kotlinx.serialization.json.JsonElement?): String? =
        (value as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content

    private companion object {
        val json = Json {
            explicitNulls = false
            encodeDefaults = true
        }
    }
}
