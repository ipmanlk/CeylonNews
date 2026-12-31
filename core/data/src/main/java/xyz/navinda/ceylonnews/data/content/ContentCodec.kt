package xyz.navinda.ceylonnews.data.content

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonElement
import xyz.navinda.ceylonnews.data.serialization.CnJson

/** Stores and reloads the raw block JSON that sits between the API and the parser. */
internal object ContentCodec {
    fun encode(blocks: List<JsonElement>): String = CnJson.encodeToString(blocks)

    fun decode(json: String?): List<JsonElement> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            CnJson.decodeFromString<List<JsonElement>>(json)
        }.getOrDefault(emptyList())
    }
}
