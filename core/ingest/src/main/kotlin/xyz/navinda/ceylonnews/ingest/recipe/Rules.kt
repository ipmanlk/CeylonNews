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
import kotlinx.serialization.json.contentOrNull

/** One step on the story address; exactly one field is set. */
@Serializable
data class LinkOp(
    val keep: RecipePattern? = null,
    val drop: RecipePattern? = null,
    val replace: List<Replacement>? = null,
    @SerialName("strip_params")
    val stripParams: List<String>? = null
)

/** One check on a card or an article; exactly one look-at field and one rule. */
@Serializable
data class Check(
    val field: CheckField? = null,
    val value: Value? = null,
    val contains: String? = null,
    @SerialName("not_contains")
    val notContains: String? = null,
    val matches: RecipePattern? = null,
    @SerialName("not_matches")
    val notMatches: RecipePattern? = null,
    val equals: String? = null,
    @SerialName("not_equals")
    val notEquals: String? = null,
    @SerialName("min_chars")
    val minChars: Int? = null,
    @SerialName("max_chars")
    val maxChars: Int? = null
)

@Serializable
enum class CheckField {
    @SerialName("title")
    TITLE,

    @SerialName("url")
    URL,

    @SerialName("excerpt")
    EXCERPT,

    @SerialName("body")
    BODY
}

/**
 * One way to get fields a list does not carry: from the story page, or from another
 * listing matched by story key.
 */
@Serializable(with = FillSerializer::class)
sealed interface Fill {
    @Serializable
    data class FromPage(
        val fields: List<FillField>,
        @SerialName("from")
        val from: FillFrom = FillFrom.PAGE,
        val max: Int = RecipeDefaults.FILL_PAGE_MAX
    ) : Fill

    @Serializable
    data class FromListing(
        val fields: List<FillField>,
        val fetch: Fetch,
        val parse: Parse,
        @SerialName("from")
        val from: FillFrom = FillFrom.LISTING
    ) : Fill
}

@Serializable
enum class FillFrom {
    @SerialName("page")
    PAGE,

    @SerialName("listing")
    LISTING
}

@Serializable
enum class FillField {
    @SerialName("title")
    TITLE,

    @SerialName("time")
    TIME,

    @SerialName("image")
    IMAGE,

    @SerialName("excerpt")
    EXCERPT
}

object FillSerializer : KSerializer<Fill> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("Fill")

    override fun serialize(encoder: Encoder, value: Fill) {
        val jsonEncoder = encoder as? JsonEncoder
            ?: throw SerializationException("A fill step can only be written as JSON")
        val element = when (value) {
            is Fill.FromPage ->
                jsonEncoder.json.encodeToJsonElement(Fill.FromPage.serializer(), value)

            is Fill.FromListing ->
                jsonEncoder.json.encodeToJsonElement(Fill.FromListing.serializer(), value)
        }
        jsonEncoder.encodeJsonElement(element)
    }

    override fun deserialize(decoder: Decoder): Fill {
        val jsonDecoder = decoder as? JsonDecoder
            ?: throw SerializationException("A fill step can only be read as JSON")
        val element = jsonDecoder.decodeJsonElement() as? JsonObject
            ?: throw SerializationException("A fill step must be a JSON object")
        val from = (element["from"] as? JsonPrimitive)?.contentOrNull
        return when (from) {
            "page" -> jsonDecoder.json.decodeFromJsonElement(Fill.FromPage.serializer(), element)

            "listing" -> jsonDecoder.json.decodeFromJsonElement(
                Fill.FromListing.serializer(),
                element
            )

            else -> throw SerializationException("A fill step needs a known from")
        }
    }
}
