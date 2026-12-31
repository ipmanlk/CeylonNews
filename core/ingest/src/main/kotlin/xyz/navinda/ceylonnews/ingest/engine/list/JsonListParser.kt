package xyz.navinda.ceylonnews.ingest.engine.list

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import xyz.navinda.ceylonnews.ingest.engine.extract.EmbeddedJson
import xyz.navinda.ceylonnews.ingest.engine.extract.ExtractionSource
import xyz.navinda.ceylonnews.ingest.engine.extract.JsonPath
import xyz.navinda.ceylonnews.ingest.recipe.Parse

/**
 * Reads a JSON list, either the whole answer or JSON embedded inside a page. Entries
 * are taken by path; an entry without a story address is ignored.
 */
internal object JsonListParser {
    private const val DEFAULT_ITEMS = "[*]"

    private val json = Json { ignoreUnknownKeys = true }

    fun parse(
        rules: Parse,
        answer: String,
        address: String,
        dates: ListDates
    ): ParsedList {
        if (answer.isBlank()) return ParsedList()
        val root = root(rules, answer, address) ?: return ParsedList()
        val entries = JsonPath.read(root, rules.items ?: DEFAULT_ITEMS)
        val items = entries.mapNotNull { entry ->
            runCatching { story(rules, entry, address, dates) }.getOrNull()
        }
        return ParsedList(items)
    }

    private fun root(rules: Parse, answer: String, address: String): JsonElement? {
        val embedded = rules.embedded
        if (embedded != null) {
            return EmbeddedJson.read(embedded, ExtractionSource.ofPage(answer, address))
        }
        return runCatching { json.parseToJsonElement(answer) }.getOrNull()
    }

    private fun story(
        rules: Parse,
        entry: JsonElement,
        address: String,
        dates: ListDates
    ): RawStory? {
        val source = ExtractionSource.ofJson(entry, address)
        return StoryReading.story(rules, source, dates)?.copy(source = source)
    }
}
