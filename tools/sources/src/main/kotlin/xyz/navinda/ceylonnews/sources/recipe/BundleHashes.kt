package xyz.navinda.ceylonnews.sources.recipe

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import xyz.navinda.ceylonnews.ingest.recipe.RecipeHashes

/**
 * The four hashes the app compares. Each covers the fields that change that part's
 * output and the word table content it reads; traffic and other settings are left out.
 */
internal object BundleHashes {
    private val HISTORY_SETTINGS = setOf("joins_home", "max_age_days", "recheck_days")
    private val FETCH_SETTINGS = setOf("via", "headers", "browser")

    fun of(recipe: JsonObject, table: JsonObject, outputVersion: Int): RecipeHashes {
        val site = outputOnly(recipe.getValue("site"), "site")
        val dates = recipe.getValue("dates")
        val dateWords = dateWords(table)
        val card = digest(
            JsonObject(
                mapOf(
                    "card" to outputOnly(recipe.getValue("card"), "card"),
                    "output_version" to JsonPrimitive(outputVersion)
                )
            )
        )
        val article = digest(
            JsonObject(
                mapOf(
                    "article" to outputOnly(recipe.getValue("article"), "article"),
                    "site" to site,
                    "dates" to dates,
                    "words" to table,
                    "output_version" to JsonPrimitive(outputVersion)
                )
            )
        )
        val history = historyHash(recipe, site, dates, dateWords)
        val latest = latestHash(recipe, site, dates, dateWords, history)
        return RecipeHashes(card = card, latest = latest, history = history, article = article)
    }

    private fun historyHash(
        recipe: JsonObject,
        site: JsonElement,
        dates: JsonElement,
        dateWords: JsonObject
    ): String {
        val fields = linkedMapOf(
            "history" to outputOnly(recipe.getValue("history"), "history"),
            "site" to site,
            "dates" to dates,
            "words" to dateWords
        )
        val history = recipe.getValue("history") as? JsonObject
        val parse = history?.get("parse")
        if ((parse as? JsonPrimitive)?.contentOrNull == "latest") {
            val latest = recipe["latest"] as? JsonObject
            for (name in listOf("parse", "links", "checks")) {
                val value = latest?.get(name) ?: continue
                fields["latest.$name"] = outputOnly(value, "latest.$name")
            }
        }
        return digest(JsonObject(fields))
    }

    private fun latestHash(
        recipe: JsonObject,
        site: JsonElement,
        dates: JsonElement,
        dateWords: JsonObject,
        history: String
    ): String {
        val latest = recipe.getValue("latest") as? JsonObject
        if (latest?.get("same_as") is JsonPrimitive) return history
        val fields = linkedMapOf(
            "latest" to outputOnly(recipe.getValue("latest"), "latest"),
            "site" to site,
            "dates" to dates,
            "words" to dateWords
        )
        return digest(JsonObject(fields))
    }

    private fun dateWords(table: JsonObject): JsonObject = JsonObject(
        table.filterKeys { name -> name != "sentence_ends" && name != "phrases" }
    )

    private fun digest(element: JsonElement): String = JsonDigest.sha256(JsonDigest.text(element))

    private fun outputOnly(element: JsonElement, path: String): JsonElement = when (element) {
        is JsonObject -> JsonObject(
            element.entries.filterNot { (name, _) -> leftOut(path, name) }
                .associate { (name, value) ->
                    name to outputOnly(value, childPath(path, name))
                }
        )

        is JsonArray -> JsonArray(element.map { value -> outputOnly(value, "$path[]") })

        else -> element
    }

    /** Drops only the recipe's own settings that format 17 leaves out, never a key an author named. */
    private fun leftOut(path: String, name: String): Boolean = when {
        path == "site" -> name == "robots" || name == "headers"
        path == "article.image" -> name == "referer"
        path == "latest" -> name == "every_minutes" || name == "limit"
        path == "history" -> name in HISTORY_SETTINGS
        path.endsWith("fetch") -> name in FETCH_SETTINGS
        path.endsWith("fill[]") -> name == "max"
        else -> false
    }

    private fun childPath(path: String, name: String): String =
        if (path.isEmpty()) name else "$path.$name"
}
