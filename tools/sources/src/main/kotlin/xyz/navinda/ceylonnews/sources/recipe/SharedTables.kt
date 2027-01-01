package xyz.navinda.ceylonnews.sources.recipe

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import xyz.navinda.ceylonnews.ingest.recipe.BundleTables

/** The shared tables that are not word tables, as bundled and as test fixtures. */
internal class SharedTables(private val sourcesDirectory: File) {
    data class Table(
        val key: String,
        val bundled: JsonObject,
        val fixture: JsonElement,
        val origin: String
    )

    fun tables(): List<Table> = listOf(botChecks(), adHosts(), recommended())

    private fun botChecks(): Table {
        val key = BundleTables.BOT_CHECKS
        val origin = "shared/$key.json"
        val stripped = stripNotes(readJson(origin))
        val table = stripped as? JsonObject
            ?: throw AuthoringException("$origin: expected an object")
        return Table(key, bundled = table, fixture = table, origin = origin)
    }

    private fun adHosts(): Table {
        val key = BundleTables.AD_HOSTS
        val origin = "shared/$key.json"
        val stripped = stripNotes(readJson(origin))
        val hosts = stripped as? JsonArray
            ?: throw AuthoringException("$origin: expected a list")
        val wrapped = JsonObject(mapOf("hosts" to hosts))
        return Table(key, bundled = wrapped, fixture = hosts, origin = origin)
    }

    private fun recommended(): Table {
        val key = BundleTables.RECOMMENDED
        val origin = "shared/$key.json"
        val table = stripNotes(readJson(origin)) as? JsonObject
            ?: throw AuthoringException("$origin: expected an object")
        return Table(key, bundled = table, fixture = table, origin = origin)
    }

    private fun readJson(origin: String): JsonElement {
        val file = sourcesDirectory.resolve(origin)
        if (!file.isFile) throw AuthoringException("shared table not found: $origin")
        return try {
            Json.parseToJsonElement(file.readText(Charsets.UTF_8))
        } catch (error: Exception) {
            throw AuthoringException("$origin: not valid JSON: ${error.message}")
        }
    }

    private fun stripNotes(element: JsonElement): JsonElement = when (element) {
        is JsonObject -> JsonObject(
            element.entries
                .filter { (name, _) -> name != "note" && name != "\$schema" }
                .associate { (name, value) -> name to stripNotes(value) }
        )

        is JsonArray -> JsonArray(element.map { stripNotes(it) })

        else -> element
    }
}
