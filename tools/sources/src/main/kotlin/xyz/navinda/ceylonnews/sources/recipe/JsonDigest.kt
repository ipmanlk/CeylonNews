package xyz.navinda.ceylonnews.sources.recipe

import java.security.MessageDigest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** Stable JSON bytes and digests, with object keys sorted at every depth. */
internal object JsonDigest {
    private val json = Json

    fun canonical(element: JsonElement): JsonElement = when (element) {
        is JsonObject -> JsonObject(
            element.entries.sortedBy { (name, _) -> name }
                .associate { (name, value) -> name to canonical(value) }
        )

        is JsonArray -> JsonArray(element.map(::canonical))

        else -> element
    }

    fun text(element: JsonElement): String =
        json.encodeToString(JsonElement.serializer(), canonical(element))

    fun sha256(text: String): String = MessageDigest.getInstance("SHA-256")
        .digest(text.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
}
