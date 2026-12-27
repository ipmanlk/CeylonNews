package xyz.navinda.ceylonnews.sources.tools

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import java.nio.charset.StandardCharsets
import java.time.Instant
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecipeCommandsTryTest {
    private val clock = fixedClock(Instant.parse("2026-12-21T00:00:00Z"))

    @Test
    fun `a broken list selector names the failing phase`() {
        val sources = TestSources.withPublishers("newswire")
        breakItemsSelector(sources.resolve("shared/templates/wordpress.json"))
        val output = runCommand { out ->
            TryCommand(PipelineCatalog(sources), out).run(
                "newswire/en",
                clock = clock,
                client = fakeClient(FakeWordpressPublisher())
            )
        }
        assertFalse(output, output.contains("All phases passed"))
        assertTrue(output, output.contains("FAILED at latest (main)"))
    }

    @Test
    fun `a working pipeline prints every phase and passes`() {
        val sources = TestSources.withPublishers("newswire")
        val output = runCommand { out ->
            TryCommand(PipelineCatalog(sources), out).run(
                "newswire/en",
                clock = clock,
                client = fakeClient(FakeWordpressPublisher())
            )
        }
        assertTrue(output, output.contains("latest (main)"))
        assertTrue(output, output.contains("Cabinet approves the new tax plan"))
        assertTrue(output, output.contains("ok from json"))
        assertTrue(output, output.contains("All phases passed"))
    }

    @Test
    fun `a browser recipe asks for a phone instead of reading`() {
        val sources = TestSources.withPublishers("news-lk")
        val output = runCommand { out ->
            TryCommand(PipelineCatalog(sources), out).run("news-lk/en")
        }
        assertTrue(output, output.contains("needs a phone"))
    }

    private fun runCommand(block: suspend (PrintStream) -> Boolean): String {
        val bytes = ByteArrayOutputStream()
        val out = PrintStream(bytes, true, StandardCharsets.UTF_8)
        runBlocking { block(out) }
        out.flush()
        return bytes.toString(StandardCharsets.UTF_8)
    }

    private fun breakItemsSelector(file: File) {
        val document = Json.parseToJsonElement(file.readText(Charsets.UTF_8)).jsonObject
        val latest = document.getValue("latest").jsonObject
        val parse = latest.getValue("parse").jsonObject
        val brokenParse = JsonObject(parse + ("items" to JsonPrimitive("[*].missing_field")))
        val brokenLatest = JsonObject(latest + ("parse" to brokenParse))
        val changed = JsonObject(document + ("latest" to brokenLatest))
        file.writeText(
            Json.encodeToString(JsonElement.serializer(), changed) + "\n",
            Charsets.UTF_8
        )
    }
}
