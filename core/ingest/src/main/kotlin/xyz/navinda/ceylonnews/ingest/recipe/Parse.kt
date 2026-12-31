package xyz.navinda.ceylonnews.ingest.recipe

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** How one answer is read into cards. */
@Serializable
data class Parse(
    @SerialName("as")
    val kind: ParseAs,
    val items: String? = null,
    val embedded: Embedded? = null,
    val base: String? = null,
    @SerialName("title_from_url")
    val titleFromUrl: Boolean? = null,
    val ref: Value? = null,
    val url: Value? = null,
    val title: Value? = null,
    val time: Value? = null,
    val excerpt: Value? = null,
    val image: Value? = null,
    val body: Value? = null
)

@Serializable
enum class ParseAs {
    @SerialName("rss")
    RSS,

    @SerialName("json")
    JSON,

    @SerialName("html")
    HTML,

    @SerialName("sitemap")
    SITEMAP
}

/** JSON that is inside a page. Everything is then read from that JSON. */
@Serializable
data class Embedded(
    val find: Value,
    val join: Boolean? = null,
    val decode: EmbeddedDecode? = null,
    val match: RecipePattern? = null
)

@Serializable
enum class EmbeddedDecode {
    @SerialName("none")
    NONE,

    @SerialName("js_string")
    JS_STRING
}

/** The older-story parser: its own, or the one `latest` uses. */
@Serializable(with = HistoryParseSerializer::class)
sealed interface HistoryParse {
    data object Latest : HistoryParse

    @Serializable
    data class Given(val parse: Parse) : HistoryParse
}

object HistoryParseSerializer : KSerializer<HistoryParse> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("HistoryParse")

    override fun serialize(encoder: Encoder, value: HistoryParse) {
        val jsonEncoder = encoder as? JsonEncoder
            ?: throw SerializationException("A parser can only be written as JSON")
        when (value) {
            HistoryParse.Latest -> jsonEncoder.encodeJsonElement(JsonPrimitive("latest"))

            is HistoryParse.Given ->
                jsonEncoder.encodeJsonElement(
                    jsonEncoder.json.encodeToJsonElement(Parse.serializer(), value.parse)
                )
        }
    }

    override fun deserialize(decoder: Decoder): HistoryParse {
        val jsonDecoder = decoder as? JsonDecoder
            ?: throw SerializationException("A parser can only be read as JSON")
        val element = jsonDecoder.decodeJsonElement()
        if (element is JsonPrimitive && element.isString && element.content == "latest") {
            return HistoryParse.Latest
        }
        if (element !is JsonObject) {
            throw SerializationException("A parser must be an object or the word latest")
        }
        val parse = jsonDecoder.json.decodeFromJsonElement(Parse.serializer(), element)
        return HistoryParse.Given(parse)
    }
}
