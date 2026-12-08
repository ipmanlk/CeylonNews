package xyz.navinda.ceylonnews.ingest.config

import kotlinx.serialization.json.Json

/** Decodes the generated source bundle. Unknown fields are a hard error so a
 * newer bundle cannot be silently half-read by an older app. */
object SourceBundleLoader {
    private val json = Json {
        ignoreUnknownKeys = false
        isLenient = false
        explicitNulls = false
    }

    fun parse(text: String): SourceBundle = json.decodeFromString(SourceBundle.serializer(), text)
}
