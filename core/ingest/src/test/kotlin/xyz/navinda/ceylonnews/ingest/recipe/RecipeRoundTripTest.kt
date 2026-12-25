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
 * are the build's output for each draft publisher, with no page content.
 *
 * The build writes some defaulted fields only where a draft set them, while the reader
 * fills every default the format defines. Encoding is therefore allowed to spell a
 * default out, but it must never drop or change a value the file carries, and a
 * second round trip must produce exactly the same tree.
 */
class RecipeRoundTripTest {
    @Test
    fun `all fifty-six finished recipes round trip without loss`() {
        val pipelines = pipelines()
        assertEquals(56, pipelines.size)

        val failures = mutableListOf<String>()
        pipelines.forEach { pipeline ->
            val input = RecipeJson.format.parseToJsonElement(resource(pipeline.resourceName()))
            val recipe = RecipeJson.format.decodeFromJsonElement(Recipe.serializer(), input)
            val output = RecipeJson.format.encodeToJsonElement(Recipe.serializer(), recipe)

            loss(input, output, "")?.let { failures += "$pipeline lost $it" }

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
        assertEquals(56, pipelines.toSet().size)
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

    /** The first value the output drops or changes, or null when it carries all of them. */
    private fun loss(expected: JsonElement, actual: JsonElement, path: String): String? {
        if (expected is JsonObject) {
            if (actual !is JsonObject) {
                return "$path changed kind"
            }
            expected.keys.forEach { key ->
                val child = actual[key] ?: return "$path.$key is gone"
                loss(expected.getValue(key), child, "$path.$key")?.let { return it }
            }
            return null
        }
        if (expected is JsonArray) {
            if (actual !is JsonArray) {
                return "$path changed kind"
            }
            if (expected.size != actual.size) {
                return "$path holds ${actual.size} entries, expected ${expected.size}"
            }
            expected.indices.forEach { index ->
                loss(expected[index], actual[index], "$path[$index]")?.let { return it }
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
