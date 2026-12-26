package xyz.navinda.ceylonnews.ingest.net.policy

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import xyz.navinda.ceylonnews.ingest.recipe.BundleTables
import xyz.navinda.ceylonnews.ingest.recipe.SharedTableRules

/** The bundled ad and tracker domains, generated from the pinned MIT host list. */
object AdHostList {
    val domains: Set<String> by lazy {
        val stream = checkNotNull(AdHostList::class.java.getResourceAsStream("/ad-hosts.txt")) {
            "ad_host_list_missing"
        }
        stream.bufferedReader().useLines { lines ->
            lines.map(String::trim)
                .filter { it.isNotEmpty() && !it.startsWith("#") }
                .toCollection(sortedSetOf())
        }
    }

    /** Reads the extra ad hosts table from a bundle's tables, or gives none. */
    fun fromTables(tables: Map<String, JsonElement>): Set<String> =
        fromElement(tables[BundleTables.AD_HOSTS])

    /** Reads the extra ad hosts table from its JSON text, or gives none. */
    fun fromJson(text: String): Set<String> {
        val element = runCatching { Json.Default.parseToJsonElement(text) }.getOrNull()
        return fromElement(element)
    }

    /** Reads one ad hosts table, wrapped or as a bare list. Bad input gives none. */
    fun fromElement(element: JsonElement?): Set<String> {
        val wrapped = when (element) {
            null -> return emptySet()
            is JsonObject -> element
            is JsonArray -> JsonObject(mapOf("hosts" to element))
            else -> return emptySet()
        }
        if (SharedTableRules.problems(BundleTables.AD_HOSTS, wrapped).isNotEmpty()) {
            return emptySet()
        }
        val hosts = wrapped["hosts"] as? JsonArray ?: return emptySet()
        return hosts.mapNotNull { item ->
            (item as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content
        }.toSet()
    }
}
