package xyz.navinda.ceylonnews.ingest.recipe

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * One field's source: a single extractor, or several tried in order where the first
 * that gives something wins.
 */
@Serializable(with = ValueSerializer::class)
sealed interface Value {
    @Serializable
    data class One(val extractor: Extractor) : Value

    @Serializable
    data class Many(val items: List<Extractor>) : Value
}

object ValueSerializer : KSerializer<Value> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("Value")

    override fun serialize(encoder: Encoder, value: Value) {
        val jsonEncoder = encoder as? JsonEncoder
            ?: throw SerializationException("A value can only be written as JSON")
        val element = when (value) {
            is Value.One -> jsonEncoder.json.encodeToJsonElement(
                Extractor.serializer(),
                value.extractor
            )

            is Value.Many -> JsonArray(
                value.items.map {
                    jsonEncoder.json.encodeToJsonElement(Extractor.serializer(), it)
                }
            )
        }
        jsonEncoder.encodeJsonElement(element)
    }

    override fun deserialize(decoder: Decoder): Value {
        val jsonDecoder = decoder as? JsonDecoder
            ?: throw SerializationException("A value can only be read as JSON")
        return when (val element = jsonDecoder.decodeJsonElement()) {
            is JsonArray -> Value.Many(
                element.map { jsonDecoder.json.decodeFromJsonElement(Extractor.serializer(), it) }
            )

            is JsonObject -> Value.One(
                jsonDecoder.json.decodeFromJsonElement(Extractor.serializer(), element)
            )

            else -> throw SerializationException(
                "A value must be an extractor or a list of extractors"
            )
        }
    }
}

/**
 * How one text is read. Exactly one source is given; the rest of the fields apply
 * afterwards, in the order the recipe format lists them.
 */
@Serializable
data class Extractor(
    val css: String? = null,
    val json: String? = null,
    val xml: String? = null,
    val meta: String? = null,
    val ld: String? = null,
    val url: RecipePattern? = null,
    @SerialName("const")
    val constant: String? = null,
    val readable: Boolean? = null,
    val attr: String? = null,
    val text: ExtractorText? = null,
    val all: Boolean? = null,
    val match: RecipePattern? = null,
    val replace: List<Replacement>? = null,
    val then: Value? = null,
    val format: String? = null,
    val zone: String? = null
)

@Serializable
enum class ExtractorText {
    @SerialName("all")
    ALL,

    @SerialName("own")
    OWN,

    @SerialName("html")
    HTML
}

/** A pattern and its new text, written as a two-entry list. `$1` is group 1. */
@Serializable(with = ReplacementSerializer::class)
data class Replacement(val pattern: RecipePattern, val text: String)

object ReplacementSerializer : KSerializer<Replacement> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("Replacement")

    override fun serialize(encoder: Encoder, value: Replacement) {
        val jsonEncoder = encoder as? JsonEncoder
            ?: throw SerializationException("A replacement can only be written as JSON")
        jsonEncoder.encodeJsonElement(
            JsonArray(listOf(JsonPrimitive(value.pattern.source), JsonPrimitive(value.text)))
        )
    }

    override fun deserialize(decoder: Decoder): Replacement {
        val jsonDecoder = decoder as? JsonDecoder
            ?: throw SerializationException("A replacement can only be read as JSON")
        val element = jsonDecoder.decodeJsonElement() as? JsonArray
            ?: throw SerializationException("A replacement must be a two-entry list")
        if (element.size != 2) {
            throw SerializationException("A replacement must be a two-entry list")
        }
        val pattern = element[0].textOrNull("pattern")
        val text = element[1].textOrNull("text")
        return Replacement(RecipePattern(pattern), text)
    }

    private fun JsonElement.textOrNull(part: String): String {
        val primitive = this as? JsonPrimitive
            ?: throw SerializationException("A replacement's $part must be text")
        if (!primitive.isString) {
            throw SerializationException("A replacement's $part must be text")
        }
        return primitive.content
    }
}
