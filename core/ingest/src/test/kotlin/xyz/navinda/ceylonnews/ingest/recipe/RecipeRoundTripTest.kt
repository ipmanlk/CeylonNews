package xyz.navinda.ceylonnews.ingest.recipe

import java.io.FileNotFoundException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every finished recipe in the resources decodes and encodes without loss. The files
 * are the build's output for each sample publisher, with no page content.
 *
 * Entries that override a value stay sparse in the tree, so the encoding must return
 * exactly the same keys and values it read. A second round trip must settle too.
 */
class RecipeRoundTripTest {
    @Test
    fun `all finished recipes round trip without loss`() {
        val pipelines = pipelines()
        assertTrue(pipelines.isNotEmpty())

        val failures = mutableListOf<String>()
        pipelines.forEach { pipeline ->
            val input = RecipeJson.format.parseToJsonElement(resource(pipeline.resourceName()))
            val recipe = RecipeJson.format.decodeFromJsonElement(Recipe.serializer(), input)
            val output = RecipeJson.format.encodeToJsonElement(Recipe.serializer(), recipe)

            difference(input, output, "")?.let { failures += "$pipeline: $it" }

            val again = RecipeJson.format.encodeToJsonElement(
                Recipe.serializer(),
                RecipeJson.format.decodeFromJsonElement(Recipe.serializer(), output)
            )
            if (again != output) {
                failures += "$pipeline did not settle after one round trip"
            }
        }

        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun `every finished recipe names its own language as its word table`() {
        val pipelines = pipelines()
        assertEquals(pipelines.size, pipelines.toSet().size)
        pipelines.forEach { pipeline ->
            val recipe = RecipeJson.format.decodeFromString(
                Recipe.serializer(),
                resource(pipeline.resourceName())
            )
            assertEquals(pipeline, pipeline.substringAfter('/'), recipe.words)
        }
    }

    private fun pipelines(): List<String> = resource("/recipes/index.txt")
        .lineSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .toList()

    private fun String.resourceName(): String = "/recipes/${replace('/', '-')}.json"

    private fun resource(name: String): String {
        val stream = javaClass.getResourceAsStream(name)
            ?: throw FileNotFoundException("Missing test resource $name")
        return stream.use { it.readBytes().toString(Charsets.UTF_8) }
    }

    /** The first place the two trees differ, or null when they are the same tree. */
    private fun difference(expected: JsonElement, actual: JsonElement, path: String): String? {
        if (expected is JsonObject && actual is JsonObject) {
            val missing = expected.keys - actual.keys
            val added = actual.keys - expected.keys
            if (missing.isNotEmpty() || added.isNotEmpty()) {
                return "$path has missing keys $missing and extra keys $added"
            }
            expected.keys.forEach { key ->
                difference(expected.getValue(key), actual.getValue(key), "$path.$key")
                    ?.let { return it }
            }
            return null
        }
        if (expected is JsonArray && actual is JsonArray) {
            if (expected.size != actual.size) {
                return "$path holds ${actual.size} entries, expected ${expected.size}"
            }
            expected.indices.forEach { index ->
                difference(expected[index], actual[index], "$path[$index]")?.let { return it }
            }
            return null
        }
        if (expected is JsonPrimitive && actual is JsonPrimitive) {
            if (expected.isString != actual.isString) {
                return "$path changed type"
            }
            return if (expected.content == actual.content) {
                null
            } else {
                "$path is ${actual.content}, expected ${expected.content}"
            }
        }
        return "$path changed kind"
    }
}
