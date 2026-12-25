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

/**
 * How the newest stories are listed. Either the first page of the older-story lists
 * serves as the newest list too, or the newest list has its own request.
 */
@Serializable(with = ListingSerializer::class)
sealed interface Listing {
    @Serializable
    data class SameAsHistory(
        @SerialName("same_as")
        val sameAs: ListingAlias = ListingAlias.HISTORY,
        @SerialName("every_minutes")
        val everyMinutes: Int = RecipeDefaults.LISTING_EVERY_MINUTES
    ) : Listing

    @Serializable
    data class Own(
        val fetch: Fetch,
        val parse: Parse,
        val links: List<LinkOp>? = null,
        val checks: List<Check>? = null,
        val fill: List<Fill>? = null,
        val lists: List<LatestList>? = null,
        val covers: List<String> = emptyList(),
        val limit: Int = RecipeDefaults.LISTING_LIMIT,
        @SerialName("every_minutes")
        val everyMinutes: Int = RecipeDefaults.LISTING_EVERY_MINUTES
    ) : Listing
}

@Serializable
enum class ListingAlias {
    @SerialName("history")
    HISTORY
}

/** One list of the newest stories, with its own variables and what it covers. */
@Serializable
data class LatestList(
    val id: String,
    val vars: Map<String, String>? = null,
    val covers: List<String>? = null
)

object ListingSerializer : KSerializer<Listing> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("Listing")

    override fun serialize(encoder: Encoder, value: Listing) {
        val jsonEncoder = encoder as? JsonEncoder
            ?: throw SerializationException("A listing can only be written as JSON")
        val element = when (value) {
            is Listing.SameAsHistory ->
                jsonEncoder.json.encodeToJsonElement(Listing.SameAsHistory.serializer(), value)

            is Listing.Own ->
                jsonEncoder.json.encodeToJsonElement(Listing.Own.serializer(), value)
        }
        jsonEncoder.encodeJsonElement(element)
    }

    override fun deserialize(decoder: Decoder): Listing {
        val jsonDecoder = decoder as? JsonDecoder
            ?: throw SerializationException("A listing can only be read as JSON")
        val element = jsonDecoder.decodeJsonElement() as? JsonObject
            ?: throw SerializationException("A listing must be a JSON object")
        return if (element.containsKey("same_as")) {
            jsonDecoder.json.decodeFromJsonElement(Listing.SameAsHistory.serializer(), element)
        } else {
            jsonDecoder.json.decodeFromJsonElement(Listing.Own.serializer(), element)
        }
    }
}
