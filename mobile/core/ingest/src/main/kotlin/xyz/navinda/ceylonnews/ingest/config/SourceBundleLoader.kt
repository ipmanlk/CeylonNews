package xyz.navinda.ceylonnews.ingest.config

import java.io.InputStream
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

    fun load(stream: InputStream): SourceBundle =
        parse(stream.readBytes().toString(Charsets.UTF_8))
}

/** Thrown when a bundle parses but fails validation. */
class SourceConfigException(val errors: List<String>) :
    IllegalArgumentException(errors.joinToString("\n"))

/** Parses and validates in one step, reporting every error at once. */
fun SourceBundleLoader.loadValidated(stream: InputStream): SourceBundle {
    val bundle = load(stream)
    val errors = SourceValidator.validate(bundle)
    if (errors.isNotEmpty()) throw SourceConfigException(errors)
    return bundle
}
