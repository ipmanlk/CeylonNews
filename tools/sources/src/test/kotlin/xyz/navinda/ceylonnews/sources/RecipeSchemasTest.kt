package xyz.navinda.ceylonnews.sources

import com.fasterxml.jackson.databind.ObjectMapper
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.sources.recipe.RecipeAuthoring
import xyz.navinda.ceylonnews.sources.recipe.WordTables

/** The four schemas load, accept the real authoring files and report a path for each fault. */
class RecipeSchemasTest {
    private val sources: File by lazy {
        File(requireNotNull(System.getProperty("authoringSourcesDirectory")))
    }
    private val schemas: RecipeSchemas by lazy { RecipeSchemas(sources) }

    @Test
    fun `every publisher file fits the publisher schema`() {
        val files = sources.resolve("publishers").listFiles { file ->
            file.isFile && file.extension == "json"
        }?.sortedBy(File::getName).orEmpty()
        assertTrue(files.isNotEmpty())
        val failures = files.flatMap { file ->
            schemas.issues(schemas.publisher, ObjectMapper().readTree(file)).map {
                "${file.name} ${it.path}: ${it.message}"
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun `the merged word tables fit the words schema`() {
        val words = WordTables(sources)
        val failures = listOf("en", "si", "ta").flatMap { language ->
            schemas.issues(schemas.words, words.forLanguage(language).json).map {
                "$language ${it.path}: ${it.message}"
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun `a finished recipe fits the recipe schema`() {
        val finished = RecipeAuthoring(sources).build("ada/si")
        val issues = schemas.issues(schemas.recipe, finished.recipe)
        assertTrue(issues.toString(), issues.isEmpty())
    }

    @Test
    fun `the recipe schema names the unknown field's path`() {
        val finished = RecipeAuthoring(sources).build("ada/si")
        val document = JsonObject(finished.recipe + ("mystery" to JsonPrimitive(true)))
        val issues = schemas.issues(schemas.recipe, document)
        assertTrue(
            issues.toString(),
            issues.any {
                it.path == "mystery" && "mystery" in it.message
            }
        )
    }

    @Test
    fun `the bundle schema names a missing envelope part`() {
        val built = BundleBuild(sources).build(1, "test-key", "2020-01-01T00:00:00Z")
        val document = Json.parseToJsonElement(built.text).jsonObject
        val withoutPolicy = JsonObject(document - "policy")
        val issues = schemas.issues(schemas.bundle, withoutPolicy)
        assertTrue(issues.toString(), issues.any { it.path == "policy" && "policy" in it.message })
    }
}
