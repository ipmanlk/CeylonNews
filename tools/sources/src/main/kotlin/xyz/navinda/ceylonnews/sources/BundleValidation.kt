package xyz.navinda.ceylonnews.sources

import com.fasterxml.jackson.databind.ObjectMapper
import java.io.File
import kotlinx.serialization.json.JsonObject
import xyz.navinda.ceylonnews.ingest.recipe.BundleRules
import xyz.navinda.ceylonnews.ingest.recipe.RecipeContext
import xyz.navinda.ceylonnews.ingest.recipe.RecipeDefaults
import xyz.navinda.ceylonnews.ingest.recipe.RecipeRules
import xyz.navinda.ceylonnews.ingest.recipe.SharedTableRules
import xyz.navinda.ceylonnews.ingest.recipe.WordTableRules
import xyz.navinda.ceylonnews.sources.recipe.FinishedRecipe
import xyz.navinda.ceylonnews.sources.recipe.SharedTables

/**
 * Runs the schemas and the shared recipe rules while building. Every problem names the
 * pipeline and the authoring file the value came from, and building stops only after
 * all of them are listed.
 */
internal class BundleValidation(private val sourcesDirectory: File) {
    data class Problem(
        val pipeline: String,
        val origin: String,
        val path: String,
        val message: String
    ) {
        override fun toString(): String = buildString {
            if (pipeline.isNotEmpty()) append(pipeline).append(": ")
            if (origin.isNotEmpty()) append(origin).append(": ")
            if (path.isNotEmpty()) append(path).append(": ")
            append(message)
        }
    }

    private val schemas = RecipeSchemas(sourcesDirectory)
    private val mapper = ObjectMapper()

    fun publisherProblems(): List<Problem> {
        val directory = sourcesDirectory.resolve("publishers")
        val files = directory.listFiles { file -> file.isFile && file.extension == "json" }
            ?.sortedBy(File::getName)
            .orEmpty()
        return files.flatMap { file ->
            val origin = "publishers/${file.name}"
            val document = try {
                mapper.readTree(file)
            } catch (error: Exception) {
                return@flatMap listOf(Problem("", origin, "", "not valid JSON: ${error.message}"))
            }
            schemas.issues(schemas.publisher, document).map {
                Problem("", origin, it.path, it.message)
            }
        }
    }

    fun wordsProblems(table: JsonObject, language: String): List<Problem> {
        val origin = "shared/words/$language.json"
        val schemaProblems = schemas.issues(schemas.words, table).map {
            Problem("", origin, it.path, it.message)
        }
        val ruleProblems = WordTableRules.problems(language, table).map {
            Problem("", origin, it.path, it.message)
        }
        return schemaProblems + ruleProblems
    }

    fun sharedTableProblems(table: SharedTables.Table): List<Problem> =
        SharedTableRules.problems(table.key, table.bundled).map { problem ->
            Problem("", table.origin, problem.path, problem.message)
        }

    fun recipeProblems(finished: FinishedRecipe, table: JsonObject): List<Problem> {
        val names = RecipeDefaults.PHRASE_LISTS.toMutableSet()
        (table["phrases"] as? JsonObject)?.keys?.let(names::addAll)
        val context = RecipeContext(names)
        val schemaProblems = schemas.issues(schemas.recipe, finished.recipe).map { issue ->
            Problem(
                finished.pipeline.id,
                origin(finished, issue.path),
                issue.path,
                issue.message
            )
        }
        val ruleProblems = RecipeRules.problems(
            finished.pipeline.id,
            finished.recipe.toString(),
            context
        ).map { problem ->
            Problem(
                finished.pipeline.id,
                origin(finished, problem.path),
                problem.path,
                problem.message
            )
        }
        return schemaProblems + ruleProblems
    }

    fun bundleProblems(text: String): List<Problem> {
        val document = try {
            mapper.readTree(text)
        } catch (error: Exception) {
            return listOf(Problem("", "", "", "not valid JSON: ${error.message}"))
        }
        val schemaProblems = schemas.issues(schemas.bundle, document).map { issue ->
            Problem("", "", issue.path, issue.message)
        }
        val ruleProblems = BundleRules.problems(text).map { problem ->
            Problem(problem.pipeline, "", problem.path, problem.message)
        }
        return schemaProblems + ruleProblems
    }

    /** The closest recorded file, else the pipeline's own authoring layer. */
    private fun origin(finished: FinishedRecipe, path: String): String {
        var key = path
        while (true) {
            finished.origins[key]?.let { return it }
            if (key.isEmpty()) return finished.origin
            key = when {
                key.endsWith("]") -> key.substringBeforeLast('[')
                '.' in key -> key.substringBeforeLast('.')
                else -> ""
            }
        }
    }
}
