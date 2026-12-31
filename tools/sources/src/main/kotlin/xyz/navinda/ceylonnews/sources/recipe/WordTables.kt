package xyz.navinda.ceylonnews.sources.recipe

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The word tables shared by pipelines, with English added and one entry per content. */
internal class WordTables(private val sourcesDirectory: File) {
    data class Table(val key: String, val json: JsonObject)

    private val wordsDirectory = sourcesDirectory.resolve("shared/words")
    private val interned = linkedMapOf<String, String>()

    fun forLanguage(language: String): Table {
        val own = read(language)
        val merged = if (language == ENGLISH) own else merge(own, read(ENGLISH), language)
        val text = JsonDigest.text(merged)
        val key = interned.getOrPut(text) { "words-$language-${JsonDigest.sha256(text).take(4)}" }
        return Table(key, merged)
    }

    private fun read(language: String): JsonObject {
        val file = wordsDirectory.resolve("$language.json")
        if (!file.isFile) {
            throw AuthoringException("word table not found: shared/words/$language.json")
        }
        val element = try {
            Json.parseToJsonElement(file.readText(Charsets.UTF_8))
        } catch (error: Exception) {
            throw AuthoringException(
                "shared/words/$language.json: not valid JSON: ${error.message}"
            )
        }
        return element as? JsonObject
            ?: throw AuthoringException("shared/words/$language.json: expected an object")
    }

    private fun merge(own: JsonObject, english: JsonObject, language: String): JsonObject {
        val fields = linkedMapOf<String, JsonElement>()
        fields["language"] = JsonPrimitive(language)
        fields["months"] = mergePositions(own, english, "months")
        fields["weekdays"] = mergePositions(own, english, "weekdays")
        for (name in WORD_LISTS) {
            fields[name] = mergeList(own[name], english[name])
        }
        fields["units"] = mergeUnits(own, english)
        fields["relative"] = mergeList(own["relative"], english["relative"])
        fields["date_labels"] = mergeList(own["date_labels"], english["date_labels"])
        fields["sentence_ends"] = mergeList(own["sentence_ends"], english["sentence_ends"])
        fields["phrases"] = mergePhrases(own, english)
        return JsonObject(fields)
    }

    private fun mergePositions(own: JsonObject, english: JsonObject, name: String): JsonArray {
        val ownPositions = (own[name] as? JsonArray)?.map {
            it as? JsonArray
                ?: JsonArray(emptyList())
        }
            .orEmpty()
        val englishPositions =
            (english[name] as? JsonArray)?.map { it as? JsonArray ?: JsonArray(emptyList()) }
                .orEmpty()
        return JsonArray(
            ownPositions.mapIndexed { index, position ->
                val other = englishPositions.getOrNull(index) ?: JsonArray(emptyList())
                mergeList(position, other)
            }
        )
    }

    private fun mergeUnits(own: JsonObject, english: JsonObject): JsonObject {
        val ownUnits = own["units"] as? JsonObject ?: JsonObject(emptyMap())
        val englishUnits = english["units"] as? JsonObject ?: JsonObject(emptyMap())
        return JsonObject(
            UNIT_NAMES.associateWith { name ->
                mergeList(ownUnits[name], englishUnits[name])
            }
        )
    }

    private fun mergePhrases(own: JsonObject, english: JsonObject): JsonObject {
        val ownPhrases = own["phrases"] as? JsonObject ?: JsonObject(emptyMap())
        val englishPhrases = english["phrases"] as? JsonObject ?: JsonObject(emptyMap())
        val names = (ownPhrases.keys + englishPhrases.keys).sorted()
        return JsonObject(
            names.associateWith { name -> mergeList(ownPhrases[name], englishPhrases[name]) }
        )
    }

    private fun mergeList(first: JsonElement?, second: JsonElement?): JsonArray {
        val seen = linkedSetOf<String>()
        val items = mutableListOf<JsonPrimitive>()
        for (element in listOf(first, second)) {
            val array = element as? JsonArray ?: continue
            for (item in array) {
                val text = item as? JsonPrimitive ?: continue
                if (text.isString && seen.add(text.content.lowercase())) {
                    items += text
                }
            }
        }
        return JsonArray(items)
    }

    private companion object {
        const val ENGLISH = "en"
        val WORD_LISTS = listOf("am", "pm", "now", "today", "yesterday", "one")
        val UNIT_NAMES = listOf("second", "minute", "hour", "day", "week", "month", "year")
    }
}
