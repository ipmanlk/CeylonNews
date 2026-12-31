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
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonObject

/**
 * One request. Its address must stay inside `site.domains` or `site.hosts`, and its
 * host and pager placeholders are filled by the engine when the request is made.
 */
@Serializable
data class Fetch(
    val url: String,
    val via: List<Via> = listOf(Via.HTTP),
    val method: HttpMethod = HttpMethod.GET,
    val query: Map<String, JsonElement>? = null,
    val headers: HeaderValues? = null,
    val body: FetchBody? = null,
    val prepare: Prepare? = null,
    val browser: BrowserOverride? = null
)

@Serializable
enum class Via {
    @SerialName("http")
    HTTP,

    @SerialName("browser")
    BROWSER
}

@Serializable
enum class HttpMethod {
    @SerialName("GET")
    GET,

    @SerialName("POST")
    POST
}

/** A POST body. Exactly one of a JSON value, a form or plain text. */
@Serializable(with = FetchBodySerializer::class)
sealed interface FetchBody {
    @Serializable
    data class Json(val json: JsonElement) : FetchBody

    @Serializable
    data class Form(val form: Map<String, String>) : FetchBody

    @Serializable
    data class Text(val text: String) : FetchBody
}

object FetchBodySerializer : KSerializer<FetchBody> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("FetchBody")

    override fun serialize(encoder: Encoder, value: FetchBody) {
        val jsonEncoder = encoder as? JsonEncoder
            ?: throw SerializationException("A request body can only be written as JSON")
        val element = when (value) {
            is FetchBody.Json -> jsonEncoder.json.encodeToJsonElement(
                FetchBody.Json.serializer(),
                value
            )

            is FetchBody.Form -> jsonEncoder.json.encodeToJsonElement(
                FetchBody.Form.serializer(),
                value
            )

            is FetchBody.Text -> jsonEncoder.json.encodeToJsonElement(
                FetchBody.Text.serializer(),
                value
            )
        }
        jsonEncoder.encodeJsonElement(element)
    }

    override fun deserialize(decoder: Decoder): FetchBody {
        val jsonDecoder = decoder as? JsonDecoder
            ?: throw SerializationException("A request body can only be read as JSON")
        val element = jsonDecoder.decodeJsonElement() as? JsonObject
            ?: throw SerializationException("A request body must be a JSON object")
        return when {
            element.containsKey("json") ->
                jsonDecoder.json.decodeFromJsonElement(FetchBody.Json.serializer(), element)

            element.containsKey("form") ->
                jsonDecoder.json.decodeFromJsonElement(FetchBody.Form.serializer(), element)

            element.containsKey("text") ->
                jsonDecoder.json.decodeFromJsonElement(FetchBody.Text.serializer(), element)

            else -> throw SerializationException("A request body needs json, form or text")
        }
    }
}

/** One earlier request whose answer is read into `take` placeholders, kept for 10 minutes. */
@Serializable
data class Prepare(val fetch: Fetch, val take: Map<String, Value>)
