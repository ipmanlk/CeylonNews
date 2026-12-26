package xyz.navinda.ceylonnews.data.catalog

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/** A bundle version whose activation was refused, so the same bytes are not tried again. */
@Serializable
internal data class RefusedCatalogBundle(val version: Int, val sha256: String)

/** The update validators and refused bundles kept beside the catalog row. */
@Serializable
internal data class CatalogUpdateBookkeeping(
    val etags: Map<String, String> = emptyMap(),
    val refused: List<RefusedCatalogBundle> = emptyList(),
    val lastSuccessAt: Long? = null,
    val lastFailureAt: Long? = null,
    val lastAttemptAt: Long? = null,
    val engineLevel: Int? = null
) {
    /**
     * Reinterprets stored bookkeeping for the running app engine. Validators and
     * refusals belong to the engine that saved them, so an app update forgets both.
     */
    fun forEngineLevel(current: Int): CatalogUpdateBookkeeping {
        if (engineLevel == null || engineLevel == current) return copy(engineLevel = current)
        return CatalogUpdateBookkeeping(
            lastSuccessAt = lastSuccessAt,
            lastFailureAt = lastFailureAt,
            lastAttemptAt = lastAttemptAt,
            engineLevel = current
        )
    }
}

/** Reads and writes the small JSON document stored in `catalog_state.etags`. */
internal object CatalogUpdateBookkeepingCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun decode(text: String?): CatalogUpdateBookkeeping {
        if (text.isNullOrBlank()) return CatalogUpdateBookkeeping()
        return try {
            val element = json.parseToJsonElement(text)
            if (element !is JsonObject) return CatalogUpdateBookkeeping()
            if (
                element.containsKey("etags") ||
                element.containsKey("refused") ||
                element.containsKey("lastSuccessAt") ||
                element.containsKey("lastFailureAt") ||
                element.containsKey("lastAttemptAt") ||
                element.containsKey("engineLevel")
            ) {
                decodeDocument(element)
            } else {
                val etags = element.mapNotNull { (address, value) ->
                    val etag = (value as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
                    address to etag
                }.toMap()
                CatalogUpdateBookkeeping(etags = etags)
            }
        } catch (error: Exception) {
            CatalogUpdateBookkeeping()
        }
    }

    private fun decodeDocument(element: JsonObject): CatalogUpdateBookkeeping {
        val etags = (element["etags"] as? JsonObject).orEmpty().mapNotNull { (address, value) ->
            val etag = (value as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            address to etag
        }.toMap()
        val refused = when (val value = element["refused"]) {
            is JsonArray -> value.mapNotNull { item ->
                runCatching {
                    json.decodeFromJsonElement(RefusedCatalogBundle.serializer(), item)
                }.getOrNull()
            }

            is JsonObject -> listOfNotNull(
                runCatching {
                    json.decodeFromJsonElement(RefusedCatalogBundle.serializer(), value)
                }.getOrNull()
            )

            else -> emptyList()
        }
        return CatalogUpdateBookkeeping(
            etags = etags,
            refused = refused,
            lastSuccessAt = element.long("lastSuccessAt"),
            lastFailureAt = element.long("lastFailureAt"),
            lastAttemptAt = element.long("lastAttemptAt"),
            engineLevel = element.int("engineLevel")
        )
    }

    private fun JsonObject.long(name: String): Long? =
        (this[name] as? JsonPrimitive)?.longOrNull

    private fun JsonObject.int(name: String): Int? =
        (this[name] as? JsonPrimitive)?.intOrNull

    fun encode(bookkeeping: CatalogUpdateBookkeeping): String =
        json.encodeToString(bookkeeping)
}
