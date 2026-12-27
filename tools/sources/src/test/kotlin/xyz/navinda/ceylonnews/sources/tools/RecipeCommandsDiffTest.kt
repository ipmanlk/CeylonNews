package xyz.navinda.ceylonnews.sources.tools

import java.io.File
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.recipe.Bundle
import xyz.navinda.ceylonnews.sources.BundleBuild

class RecipeCommandsDiffTest {
    @Test
    fun `changing one template selector shows only the pipelines that use it`() {
        val publishers = TestSources.publishersUsing("hiru")
        assertTrue("the configured sources still use the hiru template", publishers.isNotEmpty())
        val directory = TestSources.withPublishers(*publishers.toTypedArray())

        val baseline = build(directory)
        changeSelector(directory.resolve("shared/templates/hiru.json"))
        val current = build(directory)

        val changes = outputChanges(current, baseline)
        assertEquals(TestSources.pipelinesUsing("hiru"), changes.map { it.id })
        assertTrue(changes.isNotEmpty())
        changes.forEach { change ->
            assertEquals(listOf("article"), change.fields)
        }
    }

    private fun build(directory: File): Bundle =
        BundleBuild(directory).build(1, "source-tools-test", "1970-01-01T00:00:00Z").bundle

    /** Replaces the first article body selector, which every pipeline of this template shares. */
    private fun changeSelector(file: File) {
        val document = Json.parseToJsonElement(file.readText(Charsets.UTF_8)).jsonObject
        val article = document.getValue("article").jsonObject
        val body = article.getValue("body").jsonObject
        val first = body.getValue("\$first").jsonArray
        val head = first.firstOrNull() as? JsonObject ?: JsonObject(emptyMap())
        val changedHead = JsonObject(head + ("css" to JsonPrimitive("div.source-tools-test-body")))
        val changedBody = JsonObject(
            body + ("\$first" to JsonArray(listOf(changedHead) + first.drop(1)))
        )
        val changed = JsonObject(
            document + ("article" to JsonObject(article + ("body" to changedBody)))
        )
        file.writeText(
            Json.encodeToString(JsonElement.serializer(), changed) + "\n",
            Charsets.UTF_8
        )
    }
}
