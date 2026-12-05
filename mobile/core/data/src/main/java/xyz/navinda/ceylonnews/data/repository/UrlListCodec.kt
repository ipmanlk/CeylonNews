package xyz.navinda.ceylonnews.data.repository

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/** Encodes and decodes the URL lists kept in source state columns. */
internal object UrlListCodec {
    private val json = Json { ignoreUnknownKeys = true }

    fun encode(urls: List<String>): String =
        runCatching { json.encodeToString(ListSerializer(String.serializer()), urls) }
            .getOrDefault("[]")

    fun decode(raw: String?): Set<String> {
        if (raw.isNullOrBlank()) return emptySet()
        return runCatching {
            json.decodeFromString(ListSerializer(String.serializer()), raw).toSet()
        }.getOrDefault(emptySet())
    }
}
