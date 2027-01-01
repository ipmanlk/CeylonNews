package xyz.navinda.ceylonnews.data.settings

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** The publisher ids recommended by the active source bundle, grouped by language. */
data class RecommendedSources(val byLanguage: Map<String, Set<String>>) {
    /** Recommended ids for a language, or an empty set when the table has no usable list. */
    fun idsFor(language: String): Set<String> = byLanguage[language].orEmpty()

    companion object {
        val None = RecommendedSources(emptyMap())

        /** Reads only nonblank string ids and ignores malformed language entries. */
        fun from(table: JsonObject?): RecommendedSources {
            val lists = table ?: return None
            return RecommendedSources(
                lists.mapNotNull { (language, raw) ->
                    val ids = (raw as? JsonArray)
                        ?.mapNotNull { value ->
                            (value as? JsonPrimitive)
                                ?.takeIf { it.isString }
                                ?.contentOrNull
                                ?.trim()
                                ?.takeIf(String::isNotEmpty)
                        }
                        ?.toSet()
                        .orEmpty()
                    ids.takeIf { it.isNotEmpty() }?.let { language to it }
                }.toMap()
            )
        }
    }
}
